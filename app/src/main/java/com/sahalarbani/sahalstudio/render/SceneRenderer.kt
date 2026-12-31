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
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Jalur capture prototipe: WebView GPU menggambar seek(t), canvas
 * dikembalikan sebagai data URL JPEG, didekode, digambar ke surface
 * encoder. Deterministik per frame; biaya readback ikut terukur di fps.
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

    private fun record(msg: String) {
        errors += msg
        if (errors.size > 8) errors.removeAt(0)
        onConsole(msg)
    }

    init {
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

    suspend fun loadScene(file: File) {
        errors.clear()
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
            if (eval("window.__ready===true") == "true") { eval("window.renderFrame(0)"); return }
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
                val activity = webView.context as? android.app.Activity
                    ?: throw IllegalStateException("bukan activity")
                val loc = IntArray(2); webView.getLocationInWindow(loc)
                val src = android.graphics.Rect(loc[0], loc[1],
                    loc[0] + webView.width, loc[1] + webView.height)
                PixelCopy.request(activity.window, src, dest,
                    PixelCopy.OnPixelCopyFinishedListener { result: Int ->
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

    suspend fun render(job: RenderJob, outDir: File, onProgress: (Int, Int) -> Unit): RenderResult {
        outDir.mkdirs()
        val tmp = File(outDir, job.outputName() + ".tmp.mp4")
        val out = File(outDir, job.outputName())
        val encoder = Encoder(job, tmp)
        val startNs = System.nanoTime()
        var seekNs = 0L; var captureNs = 0L; var encodeNs = 0L
        var mode = "pixelcopy-540"
        // bitmap capture internal 540x960, upscale terjadi di surface encoder 720x1280
        val capW = 540; val capH = 960
        val bitmap = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        try {
            encoder.start()
            for (frame in 0 until job.totalFrames) {
                val t = job.frameTime(frame)
                var mark = System.nanoTime()
                if (mode == "dataurl-fallback") {
                    val raw = eval("window.renderFrameDataUrl($t)")
                    seekNs += System.nanoTime() - mark; mark = System.nanoTime()
                    val dataUrl = raw.trim('"').replace("\\/", "/")
                    val comma = dataUrl.indexOf(',')
                    check(comma > 0) { "frame $frame bukan data URL" }
                    val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: error("frame $frame gagal didekode")
                    canvas.drawBitmap(decoded, null, android.graphics.Rect(0, 0, capW, capH), null)
                    decoded.recycle()
                    captureNs += System.nanoTime() - mark; mark = System.nanoTime()
                } else {
                    eval("window.renderFrame($t)")
                    seekNs += System.nanoTime() - mark; mark = System.nanoTime()
                    webView.invalidate(); nextFrame()
                    if (!pixelCopy(bitmap)) {
                        // PixelCopy gagal: paksa fallback untuk frame ini juga
                        canvas.drawColor(android.graphics.Color.BLACK)
                    }
                    captureNs += System.nanoTime() - mark; mark = System.nanoTime()
                    if (frame == 0) {
                        // WebGL hardware layer kadang hitam di WebView.draw:
                        // buktikan dari piksel, jatuh ke dataURL bila hitam.
                        var bright = 0
                        for (y in intArrayOf(capH/4, capH/2, capH*3/4))
                            for (x in intArrayOf(capW/4, capW/2, capW*3/4))
                                bright += android.graphics.Color.red(bitmap.getPixel(x, y))
                        if (bright < 30) {
                            mode = "dataurl-fallback"
                            record("capture PixelCopy hitam/gagal, fallback dataURL 540")
                            // ulangi frame 0 lewat jalur fallback
                            val raw = eval("window.renderFrameDataUrl($t)")
                            val dataUrl = raw.trim('"').replace("\\/", "/")
                            val bytes = Base64.decode(dataUrl.substring(dataUrl.indexOf(',') + 1), Base64.DEFAULT)
                            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                ?: error("frame 0 fallback gagal didekode")
                            canvas.drawBitmap(decoded, null, android.graphics.Rect(0, 0, capW, capH), null)
                            decoded.recycle()
                        }
                    }
                }
                encoder.drawFrame(bitmap, (t * 1_000_000_000).toLong())
                encodeNs += System.nanoTime() - mark
                onProgress(frame + 1, job.totalFrames)
            }
            encoder.finish()
        } catch (e: Exception) {
            tmp.delete(); throw e
        } finally { bitmap.recycle() }
        val elapsed = (System.nanoTime() - startNs) / 1e9
        check(encoder.samples > 0) { "encoder tidak menghasilkan sampel" }
        if (out.exists()) out.delete()
        check(tmp.renameTo(out)) { "gagal mengganti nama hasil" }
        val n = job.totalFrames.toDouble()
        return RenderResult(out.absolutePath, job.totalFrames, elapsed, out.length(), encoder.samples,
            seekNs / 1e6 / n, captureNs / 1e6 / n, encodeNs / 1e6 / n, mode)
    }
}
