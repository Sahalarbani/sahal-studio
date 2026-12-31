package com.sahalarbani.sahalstudio.server

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/** Satu pekerjaan render yang diterima server (Bagian 4). */
data class JobRequest(
    val name: String,
    val sceneHtml: ByteArray,
    val audio: ByteArray? = null,
    val audioName: String? = null,
    /** Null = ikuti durasi audio bila ada, selain itu bawaan adegan tes. */
    val durationSec: Double? = null,
    val fps: Int = 24,
    val width: Int = 720,
    val height: Int = 1280
) {
    override fun equals(other: Any?): Boolean =
        other is JobRequest && name == other.name &&
            sceneHtml.contentEquals(other.sceneHtml)
    override fun hashCode(): Int = 31 * name.hashCode() + sceneHtml.contentHashCode()
}

/**
 * Protokol HTTP pekerjaan, murni tanpa Android supaya bisa dites
 * offline: kepala permintaan, otorisasi token, badan JSON/multipart,
 * dan JSON status. Server soketnya di [JobServer].
 *
 * Kontrak (semua kecuali GET /health wajib token):
 * - GET  /health  -> {"ok":true,...} tanpa token, tanpa data sensitif
 * - POST /job     -> 202 {"jobId":...}; badan JSON atau multipart
 * - GET  /status  -> keadaan pekerjaan terakhir + progres frame
 * - GET  /result  -> MP4 hasil pekerjaan terakhir yang selesai
 * Token dikirim sebagai "Authorization: Bearer <token>" atau
 * header "X-Token: <token>".
 */
object JobProtocol {
    const val MAX_SCENE_BYTES = 16 * 1024 * 1024
    const val MAX_AUDIO_BYTES = 64 * 1024 * 1024
    const val MAX_BODY_BYTES = 96 * 1024 * 1024

    data class Head(val method: String, val path: String, val headers: Map<String, String>)

    /** Urai baris permintaan + header; header kunci huruf kecil. */
    fun parseHead(text: String): Head {
        val lines = text.split("\r\n", "\n").filter { it.isNotEmpty() }
        require(lines.isNotEmpty()) { "permintaan kosong" }
        val parts = lines[0].split(" ")
        require(parts.size >= 2) { "baris permintaan tidak sah: ${lines[0]}" }
        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] =
                line.substring(colon + 1).trim()
        }
        return Head(parts[0].uppercase(), parts[1].substringBefore('?'), headers)
    }

    /** Token wajib dan dibandingkan konstan-waktu. */
    fun authorized(headers: Map<String, String>, token: String): Boolean {
        if (token.isEmpty()) return false
        val given = headers["x-token"]
            ?: headers["authorization"]?.let {
                if (it.startsWith("Bearer ", ignoreCase = true)) it.substring(7).trim() else null
            }
            ?: return false
        return MessageDigest.isEqual(
            given.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8))
    }

    /** Nama pekerjaan aman untuk nama berkas: huruf/angka/-/_ saja. */
    fun sanitizeName(raw: String?): String {
        val cleaned = (raw ?: "").trim().lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-', '_')
            .take(48)
        return cleaned.ifEmpty { "pekerjaan" }
    }

    /** Ekstensi audio aman dari nama berkas kiriman. */
    fun audioExtension(audioName: String?): String {
        val ext = (audioName ?: "").substringAfterLast('.', "").lowercase()
            .filter { it.isLetterOrDigit() }.take(8)
        return ext.ifEmpty { "m4a" }
    }

    private fun validate(req: JobRequest): JobRequest {
        require(req.sceneHtml.isNotEmpty()) { "adegan HTML kosong" }
        require(req.sceneHtml.size <= MAX_SCENE_BYTES) { "adegan HTML terlalu besar" }
        require(req.audio == null || req.audio.size <= MAX_AUDIO_BYTES) {
            "audio terlalu besar" }
        require(req.durationSec == null || req.durationSec in 0.1..3600.0) {
            "durationSec di luar 0,1..3600" }
        require(req.fps in 1..60) { "fps di luar 1..60" }
        require(req.width in 16..2160 && req.width % 2 == 0) { "width harus genap 16..2160" }
        require(req.height in 16..2160 && req.height % 2 == 0) { "height harus genap 16..2160" }
        val sceneText = String(req.sceneHtml, Charsets.UTF_8)
        require(sceneText.contains("renderFrame")) {
            "adegan tidak memuat renderFrame (kontrak adegan tidak terpenuhi)" }
        return req
    }

    /**
     * Badan JSON:
     * {"name":"video1","sceneHtml":"<!doctype html>...",
     *  "audioBase64":"...","audioName":"suara.m4a",
     *  "durationSec":31.5,"fps":24,"width":720,"height":1280}
     * sceneHtml boleh diganti "sceneHtmlBase64". durationSec boleh
     * kosong bila ada audio (durasi mengikuti audio utuh).
     */
    fun parseJsonJob(body: ByteArray): JobRequest {
        val json = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (e: Exception) {
            throw IllegalArgumentException("badan bukan JSON sah: ${e.message}")
        }
        val scene = when {
            json.has("sceneHtml") ->
                json.getString("sceneHtml").toByteArray(Charsets.UTF_8)
            json.has("sceneHtmlBase64") -> decode64(json.getString("sceneHtmlBase64"), "sceneHtmlBase64")
            else -> throw IllegalArgumentException("sceneHtml atau sceneHtmlBase64 wajib ada")
        }
        val audio = if (json.has("audioBase64") && !json.isNull("audioBase64"))
            decode64(json.getString("audioBase64"), "audioBase64") else null
        return validate(JobRequest(
            name = sanitizeName(json.optString("name", "pekerjaan")),
            sceneHtml = scene,
            audio = audio,
            audioName = json.optString("audioName").ifEmpty { null },
            durationSec = if (json.has("durationSec") && !json.isNull("durationSec"))
                json.getDouble("durationSec") else null,
            fps = json.optInt("fps", 24),
            width = json.optInt("width", 720),
            height = json.optInt("height", 1280)
        ))
    }

    private fun decode64(text: String, field: String): ByteArray = try {
        Base64.getDecoder().decode(text)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("$field bukan base64 sah")
    }

    /**
     * Badan multipart/form-data: bagian berkas "scene" (HTML) dan
     * "audio" (opsional), bagian teks name/durationSec/fps/width/height.
     */
    fun parseMultipartJob(body: ByteArray, contentType: String): JobRequest {
        val boundary = contentType.substringAfter("boundary=", "")
            .trim().trim('"')
        require(boundary.isNotEmpty()) { "multipart tanpa boundary" }
        val fields = mutableMapOf<String, ByteArray>()
        val filenames = mutableMapOf<String, String>()
        val delimiter = ("--$boundary").toByteArray(Charsets.UTF_8)
        var pos = indexOf(body, delimiter, 0)
        require(pos >= 0) { "boundary multipart tidak ditemukan" }
        while (true) {
            var start = pos + delimiter.size
            // "--" sesudah delimiter = penutup akhir
            if (start + 1 < body.size && body[start] == '-'.code.toByte() &&
                body[start + 1] == '-'.code.toByte()) break
            if (start + 1 < body.size && body[start] == '\r'.code.toByte() &&
                body[start + 1] == '\n'.code.toByte()) start += 2
            val next = indexOf(body, delimiter, start)
            require(next > start) { "bagian multipart tidak tertutup" }
            var end = next
            if (end >= 2 && body[end - 2] == '\r'.code.toByte() &&
                body[end - 1] == '\n'.code.toByte()) end -= 2
            val headerEnd = indexOf(body, "\r\n\r\n".toByteArray(Charsets.UTF_8), start)
            require(headerEnd in start until end) { "header bagian multipart rusak" }
            val headerText = String(body, start, headerEnd - start, Charsets.UTF_8)
            val disposition = headerText.lineSequence()
                .firstOrNull { it.startsWith("Content-Disposition:", ignoreCase = true) }
                ?: throw IllegalArgumentException("bagian multipart tanpa Content-Disposition")
            val fieldName = Regex("""name="([^"]+)"""").find(disposition)?.groupValues?.get(1)
                ?: throw IllegalArgumentException("bagian multipart tanpa name")
            Regex("""filename="([^"]*)"""").find(disposition)?.groupValues?.get(1)
                ?.takeIf { it.isNotEmpty() }?.let { filenames[fieldName] = it }
            val dataStart = headerEnd + 4
            fields[fieldName] = body.copyOfRange(dataStart, end)
            pos = next
        }
        val scene = fields["scene"]
            ?: throw IllegalArgumentException("bagian berkas scene wajib ada")
        fun text(name: String): String? =
            fields[name]?.let { String(it, Charsets.UTF_8).trim() }?.ifEmpty { null }
        return validate(JobRequest(
            name = sanitizeName(text("name") ?: filenames["scene"]
                ?.substringBeforeLast('.') ?: "pekerjaan"),
            sceneHtml = scene,
            audio = fields["audio"]?.takeIf { it.isNotEmpty() },
            audioName = filenames["audio"],
            durationSec = text("durationSec")?.toDoubleOrNull()
                ?: text("durationSec")?.let {
                    throw IllegalArgumentException("durationSec bukan angka: $it") },
            fps = text("fps")?.toIntOrNull() ?: 24,
            width = text("width")?.toIntOrNull() ?: 720,
            height = text("height")?.toIntOrNull() ?: 1280
        ))
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty() || haystack.size - from < needle.size) return -1
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    fun healthJson(version: String, state: String): String = JSONObject()
        .put("ok", true).put("app", "sahal-studio")
        .put("version", version).put("state", state).toString()

    fun errorJson(message: String): String =
        JSONObject().put("ok", false).put("error", message).toString()
}
