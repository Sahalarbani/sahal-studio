package com.sahalarbani.sahalstudio.ui

import android.content.Intent
import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import com.sahalarbani.sahalstudio.render.RenderJob
import com.sahalarbani.sahalstudio.render.RenderResult
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.sahalarbani.sahalstudio.BuildConfig
import com.sahalarbani.sahalstudio.log.AppLog
import com.sahalarbani.sahalstudio.render.SceneRenderer
import com.sahalarbani.sahalstudio.update.UpdateChecker
import com.sahalarbani.sahalstudio.update.UpdateInfo
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun WorkerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Siap. Adegan tes desa senja 9,5 detik.") }
    var progress by remember { mutableStateOf(0f) }
    var rendering by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<RenderResult?>(null) }
    var sceneName by remember { mutableStateOf("tes-desa-senja.html") }
    var diag by remember { mutableStateOf("Diagnostik GPU: memuat...") }
    var preview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var updateStatus by remember { mutableStateOf("Update: belum dicek") }
    var updating by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logText by remember { mutableStateOf("") }
    var sceneFile by remember { mutableStateOf<File?>(null) }
    val scenesDir = remember { File(context.filesDir, "scenes").apply { mkdirs() } }
    val assetLoader = remember {
        WebViewAssetLoader.Builder()
            .addPathHandler("/scenes/",
                WebViewAssetLoader.InternalStoragePathHandler(context, scenesDir))
            .build()
    }
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
        }
    }

    fun bundledScene(): File {
        val dir = scenesDir
        for (name in listOf("tes-desa-senja.html", "three.module.js", "three.core.js")) {
            val out = File(dir, name)
            context.assets.open("scene/$name").use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
        return File(dir, "tes-desa-senja.html")
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val dir = scenesDir
                    val name = "adegan-impor.html"
                    val out = File(dir, name)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    } ?: error("berkas tidak terbaca")
                    // three.module.js + three.core.js disalin di samping adegan impor
                    // (three.module.js mengimpor ./three.core.js; tanpa itu module gagal)
                    for (name in listOf("three.module.js", "three.core.js")) {
                        context.assets.open("scene/$name").use { input ->
                            File(dir, name).outputStream().use { input.copyTo(it) }
                        }
                    }
                    sceneFile = out; sceneName = name
                    val renderer = SceneRenderer(webView, assetLoader) { msg -> status = msg }
                    renderer.loadScene(out)
                    preview = renderer.previewBitmap(); diag = "GPU: " + renderer.diagnostics()
                    status = "Adegan impor siap dirender."
                } catch (e: Exception) {
                    status = "Impor gagal: ${e.message}"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            val renderer = SceneRenderer(webView, assetLoader) { msg -> status = msg }
            renderer.loadScene(bundledScene())
            preview = renderer.previewBitmap(); diag = "GPU: " + renderer.diagnostics()
            status = "Pratinjau siap. Adegan tes desa senja 9,5 detik."
            try {
                val u = UpdateChecker.check(BuildConfig.VERSION_NAME)
                update = u
                updateStatus = if (u != null) "Update v${u.version} tersedia" else "Update: sudah versi terbaru"
            } catch (e: Exception) { updateStatus = "Update: cek gagal (${e.message})" }
        } catch (e: Exception) {
            status = "Pratinjau gagal: ${e.message}"
        }
    }

    LaunchedEffect(status) {
        if (!status.matches(Regex("Render \\d+ dari \\d+ frame"))) AppLog.add(context, status)
    }
    LaunchedEffect(diag) { if (!diag.contains("memuat")) AppLog.add(context, diag) }
    LaunchedEffect(updateStatus) { AppLog.add(context, updateStatus) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = BiruIos)) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("Sahal Studio", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("Pekerja render GPU · v" + BuildConfig.VERSION_NAME, color = Color.White.copy(alpha = .85f), fontSize = 14.sp)
            }
        }
        Card(shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pratinjau adegan", fontWeight = FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth().height(420.dp)) {
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                    if (!rendering) preview?.let { bmp ->
                        Image(bitmap = bmp.asImageBitmap(), contentDescription = "Pratinjau adegan",
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                }
                Text(sceneName, fontSize = 13.sp, color = Color.Gray)
                Text(diag, fontSize = 12.sp, color = Color.DarkGray)
            }
        }
        if (rendering || progress > 0f) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        Text(status, fontSize = 14.sp)
        Button(onClick = {
            if (rendering) return@Button
            rendering = true; result = null; progress = 0f
            scope.launch {
                try {
                    val file = sceneFile ?: bundledScene()
                    val renderer = SceneRenderer(webView, assetLoader) { msg -> status = msg }
                    status = "Memuat adegan..."
                    renderer.loadScene(file)
                    val job = RenderJob(sceneFile = sceneName)
                    val outDir = File(context.getExternalFilesDir(null), "renders")
                    val r = renderer.render(job, outDir) { done, total ->
                        progress = done.toFloat() / total
                        status = "Render $done dari $total frame"
                    }
                    result = r; diag = "GPU: " + renderer.diagnostics()
                    status = "Selesai: ${r.frames} frame, " +
                        String.format("%.1f", r.fps) + " fps, " +
                        String.format("%.1f", r.elapsedSec) + " detik, " +
                        String.format("%.2f", r.sizeBytes / 1048576.0) + " MB, " +
                        r.samples + " sampel · " + r.captureMode +
                        " · seek " + String.format("%.0f", r.seekMsPerFrame) +
                        "ms capture " + String.format("%.0f", r.captureMsPerFrame) +
                        "ms encode " + String.format("%.0f", r.encodeMsPerFrame) + "ms/frame"
                } catch (e: Exception) {
                    status = "Render gagal: ${e.message}"
                } finally { rendering = false }
            }
        }, enabled = !rendering, modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp)) {
            Text(if (rendering) "Merender..." else "Render video tes · 228 frame")
        }
        OutlinedButton(onClick = { importer.launch(arrayOf("text/html", "*/*")) },
            enabled = !rendering, modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)) {
            Text("Impor file adegan")
        }
        Text(updateStatus, fontSize = 13.sp, color = Color.DarkGray)
        OutlinedButton(onClick = {
            if (updating) return@OutlinedButton
            updating = true
            scope.launch {
                try {
                    val u = update ?: UpdateChecker.check(BuildConfig.VERSION_NAME)
                    if (u == null) { updateStatus = "Update: sudah versi terbaru v" + BuildConfig.VERSION_NAME }
                    else {
                        update = u
                        updateStatus = "Mengunduh update v${u.version}..."
                        val apk = UpdateChecker.download(context, u) { done, total ->
                            updateStatus = "Mengunduh v${u.version}: " +
                                (done / 1048576) + " dari " + (total / 1048576) + " MB"
                        }
                        if (!UpdateChecker.canInstall(context)) {
                            updateStatus = "Update v${u.version} sudah terunduh. " +
                                "Izinkan pasang aplikasi dari Sahal Studio di setelan yang terbuka, " +
                                "lalu tekan tombol update lagi (tidak unduh ulang)."
                            UpdateChecker.requestInstallPermission(context)
                        } else {
                            updateStatus = "Unduhan selesai, " + UpdateChecker.install(context, apk)
                        }
                    }
                } catch (e: Exception) {
                    updateStatus = "Update gagal: ${e.message}"
                } finally { updating = false }
            }
        }, enabled = !updating && !rendering, modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)) {
            Text(if (updating) "Memproses update..." else
                if (update != null) "Unduh & pasang update v${update!!.version}" else "Cek update")
        }
        OutlinedButton(onClick = {
            showLog = !showLog
            if (showLog) logText = AppLog.read(context)
        }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
            Text(if (showLog) "Tutup log" else "Lihat log")
        }
        if (showLog) {
            Card(shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White)) {
                Column(Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Log aplikasi", fontWeight = FontWeight.SemiBold)
                    Text(logText, fontSize = 11.sp, color = Color.DarkGray,
                        modifier = Modifier.fillMaxWidth().height(260.dp)
                            .verticalScroll(rememberScrollState()))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("Sahal Studio log", AppLog.read(context)))
                            status = "Log disalin ke clipboard"
                        }, modifier = Modifier.weight(1f)) { Text("Salin log") }
                        OutlinedButton(onClick = {
                            AppLog.clear(context); logText = AppLog.read(context)
                            status = "Log dihapus"
                        }, modifier = Modifier.weight(1f)) { Text("Hapus log") }
                    }
                }
            }
        }
        result?.let { r ->
            OutlinedButton(onClick = {
                val uri = FileProvider.getUriForFile(context,
                    context.packageName + ".provider", File(r.filePath))
                context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "video/mp4")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Putar hasil")
            }
        }
    }
}
