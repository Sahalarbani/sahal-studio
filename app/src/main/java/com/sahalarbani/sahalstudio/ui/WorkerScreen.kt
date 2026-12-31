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
import com.sahalarbani.sahalstudio.render.AudioMuxer
import com.sahalarbani.sahalstudio.render.SceneRenderer
import com.sahalarbani.sahalstudio.server.JobOutcome
import com.sahalarbani.sahalstudio.server.JobProtocol
import com.sahalarbani.sahalstudio.server.JobRequest
import com.sahalarbani.sahalstudio.server.JobServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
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
    var sceneDuration by remember { mutableStateOf(9.5) }
    var audioFile by remember { mutableStateOf<File?>(null) }
    var audioName by remember { mutableStateOf("") }
    var audioDuration by remember { mutableStateOf(0.0) }
    var serverStatus by remember { mutableStateOf("Server pekerjaan: menyiapkan...") }
    // Token pekerjaan: dibuat di aplikasi, disimpan privat, tampil di UI
    // untuk disalin user. Tidak pernah masuk repo/log (log bisa dibagikan
    // untuk debug; token di log = token bocor).
    val tokenPrefs = remember { context.getSharedPreferences("pekerjaan", 0) }
    val tokenState = remember {
        mutableStateOf(tokenPrefs.getString("token", null) ?: run {
            val bytes = ByteArray(18); SecureRandom().nextBytes(bytes)
            val fresh = bytes.joinToString("") { "%02x".format(it) }
            tokenPrefs.edit().putString("token", fresh).apply(); fresh
        })
    }
    var token by tokenState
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

    // Pustaka adegan disalin di samping tiap adegan: three + rig karakter
    // resmi (character.js), supaya adegan impor/pekerjaan boleh mengimpor
    // ./three.module.js dan ./character.js tanpa membawa salinannya.
    fun copySceneLibrary(dir: File) {
        for (name in listOf("three.module.js", "three.core.js", "character.js")) {
            context.assets.open("scene/$name").use { input ->
                File(dir, name).outputStream().use { input.copyTo(it) }
            }
        }
    }

    fun bundledScene(name: String = "tes-desa-senja.html"): File {
        val out = File(scenesDir, name)
        context.assets.open("scene/$name").use { input ->
            out.outputStream().use { input.copyTo(it) }
        }
        copySceneLibrary(scenesDir)
        return out
    }

    /**
     * Render satu adegan (+ mux audio original utuh bila ada). Dipakai
     * tombol UI dan server pekerjaan; harus jalan di main thread karena
     * WebView. Durasi video mengikuti audio supaya outro tidak terpotong.
     */
    suspend fun executeRender(
        file: File, label: String, durationSec: Double,
        fps: Int = 24, width: Int = 720, height: Int = 1280,
        audio: File? = null, onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): RenderResult {
        rendering = true; result = null; progress = 0f
        try {
            val renderer = SceneRenderer(webView, assetLoader) { msg -> status = msg }
            status = "Memuat adegan..."
            renderer.loadScene(file)
            val job = RenderJob(sceneFile = label, durationSec = durationSec,
                fps = fps, width = width, height = height)
            val outDir = File(context.getExternalFilesDir(null), "renders")
            var r = renderer.render(job, outDir) { done, total ->
                progress = done.toFloat() / total
                status = "Render $done dari $total frame"
                onProgress(done, total)
            }
            if (audio != null) {
                status = "Menggabungkan audio original utuh..."
                val videoFile = File(r.filePath)
                val muxTmp = File(outDir, videoFile.name.removeSuffix(".mp4") + ".mux.mp4")
                val mux = withContext(Dispatchers.IO) {
                    AudioMuxer.mux(videoFile, audio, muxTmp) { msg -> AppLog.add(context, msg) }
                }
                videoFile.delete()
                check(muxTmp.renameTo(videoFile)) { "gagal mengganti nama hasil mux" }
                r = r.copy(filePath = videoFile.absolutePath,
                    sizeBytes = videoFile.length())
                AppLog.add(context, "mux selesai mode ${mux.mode}, durasi hasil " +
                    String.format("%.2f", mux.durationSec) + " dtk (mengikuti audio)")
            }
            result = r; diag = "GPU: " + renderer.diagnostics()
            return r
        } finally { rendering = false }
    }

    // Server pekerjaan LAN+token (Bagian 4). Handler menulis adegan/audio
    // kiriman ke folder adegan, lalu render di main thread seperti UI.
    val jobServer = remember {
        JobServer(tokenProvider = { tokenState.value },
            version = BuildConfig.VERSION_NAME,
            onLog = { msg -> AppLog.add(context, msg) }) { request, onProgress ->
            val scene = File(scenesDir, "job-" + request.name + ".html")
            scene.writeBytes(request.sceneHtml)
            copySceneLibrary(scenesDir)
            val audio = request.audio?.let { bytes ->
                File(context.filesDir,
                    "job-audio." + JobProtocol.audioExtension(request.audioName))
                    .apply { writeBytes(bytes) }
            }
            val audioDur = audio?.let { AudioMuxer.probeDurationSec(it) } ?: 0.0
            if (audio != null && audioDur <= 0.0)
                error("durasi audio kiriman tidak terbaca")
            val duration = request.durationSec
                ?: if (audio != null) audioDur else 9.5
            val r = withContext(Dispatchers.Main) {
                // WebView satu: tolak bila user sedang render manual di UI
                check(!rendering) { "sedang render manual di UI, kirim ulang nanti" }
                sceneName = scene.name; sceneFile = scene
                executeRender(scene, request.name + ".html", duration,
                    request.fps, request.width, request.height, audio, onProgress)
            }
            JobOutcome(File(r.filePath), r.frames, r.elapsedSec,
                "selesai: ${r.frames} frame, " + String.format("%.1f", r.fps) +
                    " fps, " + String.format("%.2f", r.sizeBytes / 1048576.0) +
                    " MB, mode " + r.captureMode +
                    if (audio != null) ", audio utuh " +
                        String.format("%.2f", audioDur) + " dtk" else "")
        }
    }
    LaunchedEffect(Unit) {
        try { jobServer.start() } catch (e: Exception) {
            serverStatus = "Server pekerjaan gagal jalan: ${e.message}"
            AppLog.add(context, serverStatus)
        }
        while (true) {
            val alamat = JobServer.lanAddress()
            serverStatus = "Server pekerjaan: " +
                (if (jobServer.isRunning)
                    "http://${alamat ?: "alamat LAN tidak ketemu"}:${JobServer.DEFAULT_PORT}"
                 else "mati") +
                " · keadaan " + jobServer.state.name.lowercase() +
                if (jobServer.jobId.isNotEmpty()) " · " + jobServer.jobId +
                    " " + jobServer.progressDone + "/" + jobServer.progressTotal
                else ""
            kotlinx.coroutines.delay(1000)
        }
    }
    DisposableEffect(Unit) { onDispose { jobServer.stop() } }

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
                    // Pustaka (three + character.js) disalin di samping adegan impor
                    copySceneLibrary(dir)
                    sceneFile = out; sceneName = name; sceneDuration = 9.5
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

    val audioImporter = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    var display = "audio"
                    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        val idx = c.getColumnIndex(
                            android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) display = c.getString(idx) ?: display
                    }
                    val out = File(context.filesDir,
                        "audio-impor." + JobProtocol.audioExtension(display))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    } ?: error("berkas audio tidak terbaca")
                    val dur = withContext(Dispatchers.IO) {
                        AudioMuxer.probeDurationSec(out) }
                    check(dur > 0) { "durasi audio tidak terbaca" }
                    audioFile = out; audioName = display; audioDuration = dur
                    status = "Audio original siap: $display, " +
                        String.format("%.2f", dur) +
                        " detik. Durasi video mengikuti audio utuh termasuk outro."
                } catch (e: Exception) {
                    status = "Impor audio gagal: ${e.message}"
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
        val renderDuration = if (audioFile != null) audioDuration else sceneDuration
        val renderFrames = Math.round(renderDuration * 24).toInt()
        Button(onClick = {
            if (rendering) return@Button
            scope.launch {
                try {
                    val file = sceneFile ?: bundledScene()
                    val r = executeRender(file, sceneName, renderDuration,
                        audio = audioFile)
                    status = "Selesai: ${r.frames} frame, " +
                        String.format("%.1f", r.fps) + " fps, " +
                        String.format("%.1f", r.elapsedSec) + " detik, " +
                        String.format("%.2f", r.sizeBytes / 1048576.0) + " MB, " +
                        r.samples + " sampel \u00b7 " + r.captureMode +
                        " \u00b7 seek " + String.format("%.0f", r.seekMsPerFrame) +
                        "ms capture " + String.format("%.0f", r.captureMsPerFrame) +
                        "ms encode " + String.format("%.0f", r.encodeMsPerFrame) + "ms/frame" +
                        if (audioFile != null) " \u00b7 audio utuh " +
                            String.format("%.2f", audioDuration) + " dtk" else ""
                } catch (e: Exception) {
                    status = "Render gagal: ${e.message}"
                }
            }
        }, enabled = !rendering, modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp)) {
            Text(if (rendering) "Merender..." else
                "Render video \u00b7 $renderFrames frame" +
                    if (audioFile != null) " + audio" else "")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (rendering) return@OutlinedButton
                scope.launch {
                    try {
                        val file = bundledScene("tes-karakter.html")
                        sceneFile = file; sceneName = "tes-karakter.html"
                        sceneDuration = 6.0
                        val renderer = SceneRenderer(webView, assetLoader) { msg -> status = msg }
                        renderer.loadScene(file)
                        preview = renderer.previewBitmap()
                        diag = "GPU: " + renderer.diagnostics()
                        status = "Adegan tes karakter siap: rig resmi C + P2, 6 detik."
                    } catch (e: Exception) {
                        status = "Adegan karakter gagal: ${e.message}"
                    }
                }
            }, enabled = !rendering, modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp)) {
                Text("Tes karakter C+P2")
            }
            OutlinedButton(onClick = {
                audioImporter.launch(arrayOf("audio/*", "*/*"))
            }, enabled = !rendering, modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp)) {
                Text(if (audioFile != null) "Ganti audio" else "Impor audio")
            }
        }
        if (audioFile != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Audio: $audioName \u00b7 " + String.format("%.2f", audioDuration) +
                    " dtk (utuh termasuk outro)",
                    fontSize = 13.sp, color = Color.DarkGray,
                    modifier = Modifier.weight(1f))
                OutlinedButton(onClick = {
                    audioFile = null; audioName = ""; audioDuration = 0.0
                    status = "Audio dilepas, render tanpa suara."
                }, enabled = !rendering) { Text("Lepas") }
            }
        }
        OutlinedButton(onClick = { importer.launch(arrayOf("text/html", "*/*")) },
            enabled = !rendering, modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)) {
            Text("Impor file adegan")
        }
        Card(shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Koneksi pekerjaan (LAN + token)", fontWeight = FontWeight.SemiBold)
                Text(serverStatus, fontSize = 13.sp, color = Color.DarkGray)
                Text("Token (salin untuk Muse, jangan dibagikan):",
                    fontSize = 13.sp, color = Color.DarkGray)
                Text(token, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("Endpoint: POST /job \u00b7 GET /status \u00b7 GET /result " +
                    "(token wajib) \u00b7 GET /health (tanpa token). " +
                    "Aplikasi harus tetap di depan selama render.",
                    fontSize = 12.sp, color = Color.Gray)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val cm = context.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(ClipData.newPlainText("Sahal Studio token", token))
                        status = "Token pekerjaan disalin ke clipboard"
                    }, modifier = Modifier.weight(1f)) { Text("Salin token") }
                    OutlinedButton(onClick = {
                        val bytes = ByteArray(18); SecureRandom().nextBytes(bytes)
                        val fresh = bytes.joinToString("") { "%02x".format(it) }
                        token = fresh
                        tokenPrefs.edit().putString("token", fresh).apply()
                        status = "Token pekerjaan diganti, token lama tidak berlaku"
                        AppLog.add(context, "token pekerjaan diganti dari UI")
                    }, modifier = Modifier.weight(1f)) { Text("Token baru") }
                }
            }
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
