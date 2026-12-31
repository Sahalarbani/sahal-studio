package com.sahalarbani.sahalstudio.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Jalur capture prototipe: WebView GPU menggambar seek(t), canvas
 * dikembalikan sebagai data URL JPEG, didekode, digambar ke surface
 * encoder. Deterministik per frame; biaya readback ikut terukur di fps.
 */
class SceneRenderer(private val webView: WebView) {

    suspend fun loadScene(file: File) {
        val done = suspendCancellableCoroutine<Boolean> { cont ->
            webView.webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (cont.isActive) cont.resume(true)
                }
            }
            webView.loadUrl("file://" + file.absolutePath)
        }
        check(done)
        // tunggu adegan siap (Three.js module selesai dieksekusi)
        repeat(100) {
            if (eval("window.__ready===true") == "true") return
            kotlinx.coroutines.delay(100)
        }
        error("adegan tidak siap: window.__ready tidak true")
    }

    private suspend fun eval(script: String): String =
        suspendCancellableCoroutine { cont ->
            webView.evaluateJavascript(script) { value ->
                if (cont.isActive) cont.resume(value ?: "null")
            }
        }

    suspend fun render(job: RenderJob, outDir: File, onProgress: (Int, Int) -> Unit): RenderResult {
        outDir.mkdirs()
        val tmp = File(outDir, job.outputName() + ".tmp.mp4")
        val out = File(outDir, job.outputName())
        val encoder = Encoder(job, tmp)
        val startNs = System.nanoTime()
        try {
            encoder.start()
            for (frame in 0 until job.totalFrames) {
                val t = job.frameTime(frame)
                val raw = eval("window.renderFrame($t)")
                val dataUrl = raw.trim('"').replace("\\/", "/")
                val comma = dataUrl.indexOf(',')
                check(comma > 0) { "frame $frame bukan data URL" }
                val bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("frame $frame gagal didekode")
                encoder.drawFrame(bitmap)
                bitmap.recycle()
                onProgress(frame + 1, job.totalFrames)
            }
            encoder.finish()
        } catch (e: Exception) {
            tmp.delete(); throw e
        }
        val elapsed = (System.nanoTime() - startNs) / 1e9
        check(encoder.samples > 0) { "encoder tidak menghasilkan sampel" }
        if (out.exists()) out.delete()
        check(tmp.renameTo(out)) { "gagal mengganti nama hasil" }
        return RenderResult(out.absolutePath, job.totalFrames, elapsed, out.length(), encoder.samples)
    }
}
