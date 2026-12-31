package com.sahalarbani.sahalstudio.server

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Hasil satu pekerjaan selesai, untuk /status dan /result. */
data class JobOutcome(
    val file: File,
    val frames: Int,
    val elapsedSec: Double,
    val message: String
)

/**
 * Server HTTP lokal penerima pekerjaan (Bagian 4): LAN + token.
 *
 * Pola tunnel DevMCP (pekerjaan masuk dari Muse lewat internet)
 * butuh keputusan dan akun user, jadi tahap ini semaksimalnya di
 * jaringan lokal: server dengar di semua antarmuka pada [port],
 * semua endpoint kecuali GET /health wajib token yang dibuat di
 * aplikasi dan ditampilkan di UI untuk disalin user. Sisa pekerjaan
 * tunnel dicatat persis di README/STATE, tidak disamarkan.
 *
 * Satu pekerjaan dalam satu waktu (render memakai WebView yang sama
 * dengan UI); POST /job saat sibuk dijawab 409. Aplikasi harus tetap
 * di depan selama render — WebView latar bisa dijeda Android.
 */
class JobServer(
    private val port: Int = DEFAULT_PORT,
    private val tokenProvider: () -> String,
    private val version: String,
    private val onLog: (String) -> Unit = {},
    private val handler: suspend (JobRequest, (Int, Int) -> Unit) -> JobOutcome
) {
    enum class State { IDLE, RENDERING, DONE, ERROR }

    @Volatile var state: State = State.IDLE; private set
    @Volatile var jobId: String = ""; private set
    @Volatile var jobName: String = ""; private set
    @Volatile var progressDone: Int = 0; private set
    @Volatile var progressTotal: Int = 0; private set
    @Volatile var message: String = "belum ada pekerjaan"; private set
    @Volatile private var resultFile: File? = null
    @Volatile private var outcome: JobOutcome? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val counter = AtomicLong(0)
    private var serverSocket: ServerSocket? = null
    private val clients = Executors.newCachedThreadPool { r ->
        Thread(r, "job-server-client").apply { isDaemon = true }
    }
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        val socket = ServerSocket(port, 8)
        serverSocket = socket
        running = true
        Thread({
            while (running) {
                try {
                    val client = socket.accept()
                    clients.execute { handle(client) }
                } catch (e: Exception) {
                    if (running) onLog("server pekerjaan: terima koneksi gagal ${e.message}")
                }
            }
        }, "job-server-accept").apply { isDaemon = true }.start()
        onLog("server pekerjaan jalan di port $port (LAN, token wajib kecuali /health)")
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handle(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 60_000
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val headText = readHead(input) ?: return
                val head = JobProtocol.parseHead(headText)
                val out = socket.getOutputStream()
                when {
                    head.method == "GET" && head.path == "/health" ->
                        respond(out, 200, "application/json",
                            JobProtocol.healthJson(version, state.name.lowercase())
                                .toByteArray(Charsets.UTF_8))
                    !JobProtocol.authorized(head.headers, tokenProvider()) -> {
                        Thread.sleep(300) // perlambat tebak token
                        onLog("server pekerjaan: permintaan tanpa token sah ditolak " +
                            "(${head.method} ${head.path})")
                        respond(out, 401, "application/json",
                            JobProtocol.errorJson("token wajib: Authorization Bearer atau X-Token")
                                .toByteArray(Charsets.UTF_8))
                    }
                    head.method == "POST" && head.path == "/job" -> acceptJob(head, input, out)
                    head.method == "GET" && head.path == "/status" ->
                        respond(out, 200, "application/json",
                            statusJson().toByteArray(Charsets.UTF_8))
                    head.method == "GET" && head.path == "/result" -> sendResult(out)
                    else -> respond(out, 404, "application/json",
                        JobProtocol.errorJson("endpoint tidak ada: ${head.method} ${head.path}")
                            .toByteArray(Charsets.UTF_8))
                }
            } catch (e: IllegalArgumentException) {
                try {
                    respond(socket.getOutputStream(), 400, "application/json",
                        JobProtocol.errorJson(e.message ?: "permintaan tidak sah")
                            .toByteArray(Charsets.UTF_8))
                } catch (_: Exception) {}
            } catch (e: Exception) {
                onLog("server pekerjaan: koneksi gagal ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun acceptJob(head: JobProtocol.Head, input: BufferedInputStream,
                          out: java.io.OutputStream) {
        val length = head.headers["content-length"]?.toLongOrNull()
            ?: throw IllegalArgumentException(
                "Content-Length wajib ada (chunked tidak didukung)")
        require(length in 1..JobProtocol.MAX_BODY_BYTES.toLong()) {
            "badan pekerjaan terlalu besar (maks ${JobProtocol.MAX_BODY_BYTES / 1048576} MB)" }
        val body = ByteArray(length.toInt())
        var read = 0
        while (read < body.size) {
            val n = input.read(body, read, body.size - read)
            if (n < 0) throw IllegalArgumentException("badan pekerjaan terpotong")
            read += n
        }
        val contentType = head.headers["content-type"] ?: ""
        val request = if (contentType.startsWith("multipart/form-data"))
            JobProtocol.parseMultipartJob(body, contentType)
        else JobProtocol.parseJsonJob(body)
        synchronized(this) {
            if (state == State.RENDERING) {
                respond(out, 409, "application/json",
                    JobProtocol.errorJson("sedang merender pekerjaan $jobId, tunggu selesai")
                        .toByteArray(Charsets.UTF_8))
                return
            }
            jobId = "job-" + counter.incrementAndGet()
            jobName = request.name
            state = State.RENDERING
            progressDone = 0; progressTotal = 0
            message = "pekerjaan diterima, mulai render"
            resultFile = null; outcome = null
        }
        val id = jobId
        onLog("pekerjaan $id diterima: ${request.name}, adegan ${request.sceneHtml.size} byte" +
            (request.audio?.let { ", audio ${it.size} byte (${request.audioName ?: "tanpa nama"})" }
                ?: ", tanpa audio"))
        scope.launch {
            try {
                val result = handler(request) { done, total ->
                    progressDone = done; progressTotal = total
                }
                synchronized(this@JobServer) {
                    outcome = result; resultFile = result.file
                    state = State.DONE; message = result.message
                }
                onLog("pekerjaan $id selesai: ${result.message}")
            } catch (e: Exception) {
                synchronized(this@JobServer) {
                    state = State.ERROR
                    message = "gagal: ${e.message ?: e.javaClass.simpleName}"
                }
                onLog("pekerjaan $id gagal: ${e.message}")
            }
        }
        respond(out, 202, "application/json", JSONObject()
            .put("ok", true).put("jobId", id).put("state", "rendering")
            .toString().toByteArray(Charsets.UTF_8))
    }

    private fun statusJson(): String {
        val json = JSONObject()
            .put("ok", true)
            .put("state", state.name.lowercase())
            .put("jobId", jobId)
            .put("name", jobName)
            .put("progressDone", progressDone)
            .put("progressTotal", progressTotal)
            .put("message", message)
        outcome?.let {
            json.put("frames", it.frames)
                .put("elapsedSec", it.elapsedSec)
                .put("resultBytes", it.file.length())
                .put("resultName", it.file.name)
        }
        return json.toString()
    }

    private fun sendResult(out: java.io.OutputStream) {
        val file = resultFile
        when {
            state == State.RENDERING -> respond(out, 409, "application/json",
                JobProtocol.errorJson("pekerjaan masih dirender, cek /status")
                    .toByteArray(Charsets.UTF_8))
            file == null || !file.exists() -> respond(out, 404, "application/json",
                JobProtocol.errorJson("belum ada hasil, kirim POST /job dulu")
                    .toByteArray(Charsets.UTF_8))
            else -> {
                val head = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\n" +
                    "Content-Length: ${file.length()}\r\n" +
                    "Content-Disposition: attachment; filename=\"${file.name}\"\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.UTF_8))
                file.inputStream().use { it.copyTo(out) }
                out.flush()
            }
        }
    }

    /** Baca kepala HTTP sampai baris kosong; null bila koneksi kosong. */
    private fun readHead(input: BufferedInputStream): String? {
        val bytes = ArrayList<Byte>(1024)
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (bytes.size < 64 * 1024) {
            val b = input.read()
            if (b < 0) return if (bytes.isEmpty()) null
                else throw IllegalArgumentException("kepala permintaan terpotong")
            bytes.add(b.toByte())
            matched = if (b.toByte() == terminator[matched]) matched + 1
                else if (b.toByte() == terminator[0]) 1 else 0
            if (matched == terminator.size)
                return String(bytes.toByteArray(), Charsets.UTF_8)
        }
        throw IllegalArgumentException("kepala permintaan terlalu besar")
    }

    private fun respond(out: java.io.OutputStream, code: Int,
                        contentType: String, body: ByteArray) {
        val reason = when (code) {
            200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"
            401 -> "Unauthorized"; 404 -> "Not Found"; 409 -> "Conflict"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    companion object {
        const val DEFAULT_PORT = 8777

        /** Alamat IPv4 LAN pertama (Wi-Fi/ethernet), untuk ditampilkan di UI. */
        fun lanAddress(): String? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
        } catch (_: Exception) { null }
    }
}
