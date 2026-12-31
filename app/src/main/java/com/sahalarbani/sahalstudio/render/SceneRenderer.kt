package com.sahalarbani.sahalstudio.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.PixelCopy
import android.util.Base64
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Jalur capture: WebView GPU menggambar seek(t), canvas dikembalikan
 * sebagai bytes JPEG biner lewat bridge toBlob (blob-bridge-540),
 * didekode, digambar ke surface encoder. Deterministik per frame;
 * biaya readback ikut terukur di fps. Mode dipilih dari probe nyata
 * sebelum encode (bridge -> PixelCopy -> dataURL), bukan dari flag.
 *
 * Adegan TIDAK dimuat lewat file:// — script module (import three)
 * diblokir CORS dari origin file (terbukti v1.0.0: __ready tidak pernah
 * true, pratinjau hitam). Adegan disajikan WebViewAssetLoader sebagai
 * https://appassets.androidplatform.net/scenes/<file> dari filesDir,
 * jadi module same-origin dan import relatif jalan.
 */
class SceneRenderer(
    private val webView: WebView,
    private val assetLoader: WebViewAssetLoader,
    private val onConsole: (String) -> Unit = {}
) {
    /** Error console/resource terakhir, ditampilkan ke UI biar tidak hitam diam. */
    val errors = mutableListOf<String>()

    // Jalur capture biner v1.0.5: canvas.toBlob async di JS, bytes JPEG
    // dikirim sebagai ArrayBuffer lewat WebMessageListener (tanpa base64,
    // tanpa encode JPEG sinkron di seek). Bukti v1.0.4: seek 181ms padahal
    // renderMs 48ms; selisihnya toDataURL+base64 di dalam seek.
    private val pendingJpeg = mutableMapOf<Int, CompletableDeferred<ByteArray>>()
    private var bridgeIndex = -1
    var bridgeSupported = false; private set
    /** Alasan bridge tidak terdaftar; dicatat ulang di log render. */
    var bridgeError: String? = null; private set
    var lastPixelCopyResult = -99; private set

    private fun record(msg: String) {
        errors += msg
        if (errors.size > 8) errors.removeAt(0)
        onConsole(msg)
    }

    init {
        registerBridge()
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val level = message.messageLevel()
                if (level == ConsoleMessage.MessageLevel.ERROR ||
                    level == ConsoleMessage.MessageLevel.WARNING
                ) {
                    record("JS ${level.name.lowercase()}: ${message.message()}")
                }
                return true
            }
        }
    }

    /**
     * Daftarkan listener bridge sebagai pemilik tunggal nama sahalCapture.
     *
     * Akar v1.0.5 di HP (log: fallback dataurl-fallback, seek 183ms):
     * SceneRenderer dibuat berkali-kali di WebView yang sama (pratinjau
     * saat aplikasi dibuka, impor, lalu render) dan tiap instance
     * mendaftarkan listener bernama sama. Instance render tidak pernah
     * jadi pemilik bridge yang bekerja, bridgeSupported tetap false,
     * dan kegagalannya tidak terlihat karena record() di init tertimpa
     * status berikutnya lalu errors.clear() di loadScene menghapusnya.
     * Probe verifikasi gerak sesudah itu hanya menguji PixelCopy, jadi
     * mode terkunci ke dataurl-fallback dan bridge tidak pernah dicoba.
     *
     * Perbaikan: lepas listener lama sebelum mendaftar (instance
     * terakhir selalu pemilik), dan simpan alasan gagal di bridgeError
     * supaya selalu tercatat di log render, tidak diam-diam dataURL.
     */
    private fun registerBridge() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            bridgeError = "WEB_MESSAGE_LISTENER tidak didukung WebView ini"
            return
        }
        try {
            try {
                WebViewCompat.removeWebMessageListener(webView, "sahalCapture")
            } catch (_: Exception) { /* belum ada listener lama */ }
            WebViewCompat.addWebMessageListener(webView, "sahalCapture",
                setOf("*")) { _, message, _, _, _ ->
                when (message.type) {
                    WebMessageCompat.TYPE_STRING -> {
                        val d = message.data ?: ""
                        if (d.startsWith("idx:")) bridgeIndex = d.drop(4).toIntOrNull() ?: -1
                        else if (d.startsWith("err:"))
                            pendingJpeg.remove(d.drop(4).toIntOrNull() ?: -1)
                                ?.completeExceptionally(IllegalStateException("toBlob gagal"))
                    }
                    WebMessageCompat.TYPE_ARRAY_BUFFER -> {
                        val bytes = message.arrayBuffer
                        pendingJpeg.remove(bridgeIndex)?.complete(bytes)
                        bridgeIndex = -1
                    }
                }
            }
            bridgeSupported = true
        } catch (e: Exception) {
            bridgeError = "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    suspend fun loadScene(file: File) {
        errors.clear()
        bridgeError?.let { record("bridge capture tidak terdaftar: $it") }
        val url = "https://appassets.androidplatform.net/scenes/" + file.name
        val done = suspendCancellableCoroutine<Boolean> { cont ->
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?, request: WebResourceRequest?
                ): WebResourceResponse? =
                    request?.let { assetLoader.shouldInterceptRequest(it.url) }

                override fun onReceivedError(
                    view: WebView?, request: WebResourceRequest?, error: WebResourceError?
                ) {
                    val u = request?.url?.toString() ?: ""
                    if (!u.contains("favicon")) record("muat gagal: $u ${error?.description}")
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (cont.isActive) cont.resume(true)
                }
            }
            webView.loadUrl(url)
        }
        check(done)
        // tunggu adegan siap (Three.js module selesai dieksekusi)
        repeat(150) {
            if (eval("window.__ready===true") == "true") {
                eval(CAPTURE_HELPER_JS); eval("window.renderFrame(0)"); return }
            kotlinx.coroutines.delay(100)
        }
        val detail = if (errors.isEmpty()) "tanpa error console"
            else errors.joinToString(" | ")
        error("adegan tidak siap: window.__ready tidak true ($detail)")
    }

    /** Diagnostik GPU adegan: renderer string, draw call, timing pose/render. */
    suspend fun diagnostics(): String {
        val script = "window.__diag?JSON.stringify(window.__diag()):" +
            "JSON.stringify((function(){var c=document.createElement('canvas');" +
            "var gl=c.getContext('webgl2')||c.getContext('webgl');" +
            "if(!gl)return{renderer:'WebGL tidak ada'};" +
            "var e=gl.getExtension('WEBGL_debug_renderer_info');" +
            "return{renderer:e?gl.getParameter(e.UNMASKED_RENDERER_WEBGL):gl.getParameter(gl.RENDERER)," +
            "vendor:e?gl.getParameter(e.UNMASKED_VENDOR_WEBGL):gl.getParameter(gl.VENDOR)," +
            "maxTexture:gl.getParameter(gl.MAX_TEXTURE_SIZE)};})())"
        val raw = eval(script).trim('"').replace("\\\"", "\"").replace("\\/", "/")
        return raw
    }

    /** Pratinjau sebagai bitmap hasil capture, bukan WebView mentah (hitam). */
    suspend fun previewBitmap(): Bitmap {
        val raw = eval("window.renderFrameDataUrl(0)")
        val dataUrl = raw.trim('"').replace("\\/", "/")
        val bytes = Base64.decode(dataUrl.substring(dataUrl.indexOf(',') + 1), Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: error("pratinjau gagal didekode")
    }

    private suspend fun pixelCopy(dest: Bitmap): Boolean =
        suspendCancellableCoroutine { cont ->
            try {
                // Window+rect; v1.0.5 layer hardware eksplisit dihapus dan
                // kode hasil dicatat. Hitam lagi -> blob bridge, tidak dipaksa.
                val activity = webView.context as? android.app.Activity
                    ?: throw IllegalStateException("bukan activity")
                val loc = IntArray(2); webView.getLocationInWindow(loc)
                val src = android.graphics.Rect(loc[0], loc[1],
                    loc[0] + webView.width, loc[1] + webView.height)
                PixelCopy.request(activity.window, src, dest,
                    PixelCopy.OnPixelCopyFinishedListener { result: Int ->
                        lastPixelCopyResult = result
                        if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                    }, Handler(Looper.getMainLooper()))
            } catch (e: Exception) {
                if (cont.isActive) cont.resume(false)
            }
        }

    private suspend fun eval(script: String): String =
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(script) { value ->
                if (cont.isActive) cont.resume(value ?: "null")
            }
        }

    private suspend fun nextFrame() = suspendCancellableCoroutine<Unit> { cont ->
        Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) }
    }

    /** Hash sampel piksel untuk verifikasi gerak (frame 0 vs tengah). */
    private fun frameHash(b: Bitmap): Long {
        var h = 1125899906842597L
        var y = 8
        while (y < b.height) { var x = 8
            while (x < b.width) { h = h * 31 + b.getPixel(x, y); x += 24 }
            y += 24 }
        return h
    }
    private fun brightness(b: Bitmap): Int {
        var sum = 0
        for (y in intArrayOf(b.height/4, b.height/2, b.height*3/4))
            for (x in intArrayOf(b.width/4, b.width/2, b.width*3/4))
                sum += android.graphics.Color.red(b.getPixel(x, y))
        return sum
    }
    /** Mulai PixelCopy async; selesai belakangan, produsen boleh seek frame berikut. */
    private fun pixelCopyAsync(dest: Bitmap): Deferred<Boolean> {
        val d = CompletableDeferred<Boolean>()
        try {
            val activity = webView.context as? android.app.Activity
                ?: throw IllegalStateException("bukan activity")
            val loc = IntArray(2); webView.getLocationInWindow(loc)
            val src = android.graphics.Rect(loc[0], loc[1],
                loc[0] + webView.width, loc[1] + webView.height)
            PixelCopy.request(activity.window, src, dest,
                PixelCopy.OnPixelCopyFinishedListener { r ->
                    lastPixelCopyResult = r
                    d.complete(r == PixelCopy.SUCCESS)
                }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) { d.complete(false) }
        return d
    }
    private suspend fun seekAndCapture(t: Double, dest: Bitmap): Boolean {
        eval("window.renderFrame($t)")
        webView.invalidate(); nextFrame(); nextFrame() // dua vsync
        return pixelCopyAsync(dest).await()
    }

    /**
     * Satu capture bridge nyata: seek + toBlob async, tunggu bytes JPEG
     * biner sampai. Null bila JS menolak (objek bridge tidak ada di
     * halaman), toBlob gagal, atau timeout — alasannya di bridgeProbeNote.
     * Indeks probe negatif supaya tidak tabrakan indeks frame render.
     */
    private var bridgeProbeNote = ""
    private suspend fun bridgeCapture(t: Double, idx: Int): ByteArray? {
        bridgeProbeNote = ""
        val deferred = CompletableDeferred<ByteArray>()
        pendingJpeg[idx] = deferred
        val raw = eval("window.__seekCapture($t,$idx)")
        if (!raw.contains("ok")) {
            pendingJpeg.remove(idx)
            bridgeProbeNote = "JS menolak capture bridge ($raw), objek sahalCapture=" +
                eval("typeof window.sahalCapture")
            return null
        }
        val bytes = try {
            withTimeoutOrNull(4000) { deferred.await() }
        } catch (e: Exception) {
            bridgeProbeNote = "toBlob gagal: ${e.message}"; null
        }
        if (bytes == null && bridgeProbeNote.isEmpty())
            bridgeProbeNote = "timeout 4 dtk menunggu bytes bridge"
        if (bytes == null) pendingJpeg.remove(idx)
        return bytes
    }

    private class FrameItem(val frame: Int, val t: Double, val bitmap: Bitmap,
        val copyDone: Deferred<Boolean>?, val dataUrl: String?, val captureStartNs: Long,
        val jpeg: Deferred<ByteArray>? = null)

    /**
     * Pipa GPU/CPU: produsen (main) seek+render GPU lalu memulai capture,
     * konsumen (thread CPU) menunggu capture selesai + encode frame
     * sebelumnya. Antrean+pool bitmap 3 = backpressure, urutan PTS tetap
     * karena konsumen memproses berurutan.
     */
    suspend fun render(job: RenderJob, outDir: File, onProgress: (Int, Int) -> Unit): RenderResult {
        outDir.mkdirs()
        val tmp = File(outDir, job.outputName() + ".tmp.mp4")
        val out = File(outDir, job.outputName())
        val encoder = Encoder(job, tmp)
        val startNs = System.nanoTime()
        var seekNs = 0L; var captureNs = 0L; var encodeNs = 0L
        var mode = "dataurl-fallback"
        val capW = 540; val capH = 960
        val mid = job.totalFrames / 2
        // --- verifikasi gerak sebelum encode: frame 0 vs tengah ---
        // Urutan probe: bridge dulu (jalur utama, seek hanya renderFrame
        // + mulai toBlob async), lalu PixelCopy, terakhir dataURL.
        // Mode hanya dikunci oleh bukti bytes/piksel probe itu sendiri,
        // bukan flag registrasi — v1.0.5 terkunci dataURL karena probe
        // tidak pernah mencoba bridge sama sekali.
        record("capture bridge: " + (if (bridgeSupported) "listener terdaftar, probe dimulai"
            else "tidak terdaftar (${bridgeError ?: "alasan tidak diketahui"})"))
        var bridgeNote = bridgeError ?: "tidak dicoba"
        if (bridgeSupported) {
            val b0 = bridgeCapture(job.frameTime(0), -1)
            val bMid = if (b0 != null) bridgeCapture(job.frameTime(mid), -2) else null
            if (b0 != null && bMid != null) {
                val bmp0 = BitmapFactory.decodeByteArray(b0, 0, b0.size)
                val bmpMid = BitmapFactory.decodeByteArray(bMid, 0, bMid.size)
                if (bmp0 != null && bmpMid != null) {
                    val bright0 = brightness(bmp0)
                    val hash0 = frameHash(bmp0); val hashMid = frameHash(bmpMid)
                    if (bright0 >= 30 && hash0 != hashMid) {
                        mode = "blob-bridge-540"
                        record("verifikasi gerak lolos via blob-bridge-540: bytes frame0=" +
                            "${b0.size} tengah=${bMid.size}, terang $bright0, hash beda")
                    } else bridgeNote = "probe bridge hitam/diam (terang $bright0, " +
                        "hash ${if (hash0 == hashMid) "identik" else "beda"})"
                    bmp0.recycle(); bmpMid.recycle()
                } else bridgeNote = "bytes bridge gagal didekode JPEG"
            } else bridgeNote = bridgeProbeNote.ifEmpty { "probe bridge gagal" }
            if (mode != "blob-bridge-540")
                record("probe blob-bridge gagal: $bridgeNote, coba PixelCopy")
        }
        if (mode != "blob-bridge-540") {
            val probe = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
            try {
                val ok0 = seekAndCapture(job.frameTime(0), probe)
                val hash0 = frameHash(probe); val bright0 = brightness(probe)
                val okMid = seekAndCapture(job.frameTime(mid), probe)
                val hashMid = frameHash(probe)
                when {
                    !ok0 || !okMid || bright0 < 30 -> record(
                        "verifikasi gerak: PixelCopy gagal/hitam (kode $lastPixelCopyResult, " +
                            "terang $bright0), fallback dataurl-fallback (bridge: $bridgeNote)")
                    hash0 == hashMid -> record(
                        "verifikasi gerak: frame 0 dan tengah identik (diam), " +
                            "fallback dataurl-fallback (bridge: $bridgeNote)")
                    else -> {
                        mode = "pixelcopy-540-pipa"
                        record("verifikasi gerak lolos: frame 0 != tengah, mode pixelcopy-540-pipa")
                    }
                }
            } finally { probe.recycle() }
        }

        val pool = Channel<Bitmap>(3)
        repeat(3) { pool.trySend(Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)) }
        val queue = Channel<FrameItem>(3)
        try {
            coroutineScope {
                val consumer = async(Dispatchers.Default) {
                    encoder.start() // konteks EGL milik thread konsumen
                    val canvasBmp = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(canvasBmp)
                    try {
                        for (item in queue) {
                            var mark = System.nanoTime()
                            val bmp: Bitmap
                            if (item.jpeg != null || item.dataUrl != null) {
                                val bytes = item.jpeg?.let {
                                    withTimeoutOrNull(15000) { it.await() }
                                        ?: error("frame ${item.frame} bytes bridge timeout 15 dtk (mode $mode)")
                                } ?: Base64.decode(
                                    item.dataUrl!!.substring(item.dataUrl.indexOf(',') + 1), Base64.DEFAULT)
                                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    ?: error("frame ${item.frame} gagal didekode")
                                canvas.drawBitmap(decoded, null,
                                    android.graphics.Rect(0, 0, capW, capH), null)
                                decoded.recycle(); bmp = canvasBmp
                            } else {
                                check(item.copyDone!!.await()) { "PixelCopy frame ${item.frame} gagal" }
                                bmp = item.bitmap
                            }
                            captureNs += System.nanoTime() - item.captureStartNs
                            mark = System.nanoTime()
                            encoder.drawFrame(bmp, (item.t * 1_000_000_000).toLong())
                            encodeNs += System.nanoTime() - mark
                            pool.trySend(item.bitmap)
                            onProgress(item.frame + 1, job.totalFrames)
                        }
                        encoder.finish()
                    } finally { canvasBmp.recycle() }
                }
                try {
                    for (frame in 0 until job.totalFrames) {
                        val t = job.frameTime(frame)
                        val bitmap = pool.receive() // backpressure: maks 3 frame di pipa
                        var mark = System.nanoTime()
                        if (mode == "blob-bridge-540") {
                            val deferred = CompletableDeferred<ByteArray>()
                            pendingJpeg[frame] = deferred
                            val capStart = System.nanoTime()
                            val raw = eval("window.__seekCapture($t,$frame)")
                            seekNs += System.nanoTime() - mark
                            check(raw.contains("ok")) { "frame $frame capture bridge ditolak: $raw" }
                            // encode JPEG async di JS tumpang tindih seek berikut;
                            // konsumen menunggu bytes-nya
                            queue.send(FrameItem(frame, t, bitmap, null, null, capStart, deferred))
                        } else if (mode == "dataurl-fallback") {
                            val raw = eval("window.renderFrameDataUrl($t)")
                            seekNs += System.nanoTime() - mark
                            val dataUrl = raw.trim('"').replace("\\/", "/")
                            check(dataUrl.indexOf(',') > 0) { "frame $frame bukan data URL" }
                            queue.send(FrameItem(frame, t, bitmap, null, dataUrl, System.nanoTime()))
                        } else {
                            eval("window.renderFrame($t)")
                            seekNs += System.nanoTime() - mark
                            webView.invalidate(); nextFrame(); nextFrame() // dua vsync
                            val capStart = System.nanoTime()
                            val copyDone = pixelCopyAsync(bitmap)
                            // tidak menunggu copy: seek frame berikut jalan
                            // sementara capture+encode frame ini di konsumen
                            queue.send(FrameItem(frame, t, bitmap, copyDone, null, capStart))
                        }
                    }
                    queue.close()
                } catch (e: Exception) {
                    queue.close(e); throw e
                }
                consumer.await()
            }
        } catch (e: Exception) {
            tmp.delete(); throw e
        } finally {
            pool.close()
            while (true) { val b = pool.tryReceive().getOrNull() ?: break; b.recycle() }
        }
        val elapsed = (System.nanoTime() - startNs) / 1e9
        check(encoder.samples > 0) { "encoder tidak menghasilkan sampel" }
        if (out.exists()) out.delete()
        check(tmp.renameTo(out)) { "gagal mengganti nama hasil" }
        val n = job.totalFrames.toDouble()
        return RenderResult(out.absolutePath, job.totalFrames, elapsed, out.length(), encoder.samples,
            seekNs / 1e6 / n, captureNs / 1e6 / n, encodeNs / 1e6 / n, mode)
    }

    companion object {
        // Disuntik sesudah adegan ready; generik untuk adegan impor juga
        // (kontrak renderFrame(t) menggambar ke canvas pertama).
        private const val CAPTURE_HELPER_JS =
            "window.__seekCapture=function(t,n){window.renderFrame(t);" +
            "var c=document.querySelector('canvas');" +
            "if(!c)return 'no-canvas';if(!window.sahalCapture)return 'no-bridge';" +
            "c.toBlob(function(b){if(!b){window.sahalCapture.postMessage('err:'+n);return;}" +
            "b.arrayBuffer().then(function(buf){" +
            "window.sahalCapture.postMessage('idx:'+n);" +
            "window.sahalCapture.postMessage(buf);});},'image/jpeg',0.85);" +
            "return 'ok';};'ok'"
    }
}
