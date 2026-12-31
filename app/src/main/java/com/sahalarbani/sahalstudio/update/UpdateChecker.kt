package com.sahalarbani.sahalstudio.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val version: String, val apkUrl: String, val sizeBytes: Long)

/** In-app update: cek rilis GitHub Sahalarbani/sahal-studio, unduh, install. */
object UpdateChecker {
    private const val API =
        "https://api.github.com/repos/Sahalarbani/sahal-studio/releases/latest"

    fun isNewer(latest: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split(".")
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(latest); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val conn = URL(API).openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "SahalStudio/$currentVersion")
        conn.connectTimeout = 15_000; conn.readTimeout = 15_000
        check(conn.responseCode == 200) { "GitHub HTTP ${conn.responseCode}" }
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val tag = json.optString("tag_name")
        if (!isNewer(tag, currentVersion)) return@withContext null
        val assets = json.optJSONArray("assets") ?: return@withContext null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) {
                return@withContext UpdateInfo(
                    tag.removePrefix("v"),
                    a.getString("browser_download_url"),
                    a.optLong("size")
                )
            }
        }
        null
    }

    suspend fun download(context: Context, info: UpdateInfo,
                         onProgress: (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val out = File(dir, "SahalStudio-v${info.version}.apk")
            // Sudah terunduh utuh (mis. installer kemarin gagal izin):
            // pakai ulang, jangan unduh lagi.
            if (info.sizeBytes > 0 && out.length() == info.sizeBytes) {
                onProgress(info.sizeBytes, info.sizeBytes); return@withContext out
            }
            val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "SahalStudio")
            conn.connectTimeout = 20_000; conn.readTimeout = 60_000
            check(conn.responseCode in 200..299) { "Unduh HTTP ${conn.responseCode}" }
            val total = if (info.sizeBytes > 0) info.sizeBytes else conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        output.write(buf, 0, n); done += n
                        onProgress(done, total)
                    }
                }
            }
            check(out.length() > 1_000_000) { "APK unduhan tidak utuh (${out.length()} byte)" }
            out
        }

    /** Izin pasang aplikasi dari sumber ini (Android 8+). Akar error
     *  v1.0.4: izin REQUEST_INSTALL_PACKAGES tidak ada di manifest dan
     *  tidak pernah dicek, installer menolak diam-diam lalu tombol
     *  mengunduh ulang. */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(context: Context) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Pasang APK; mengembalikan keterangan untuk log. Melempar dengan
     *  pesan terbaca bila berkas bukan paket kita / versi tidak lebih baru. */
    fun install(context: Context, apk: File): String {
        check(apk.length() > 1_000_000) { "berkas update tidak utuh (${apk.length()} byte)" }
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            ?: error("berkas update bukan APK sah")
        check(info.packageName == context.packageName) {
            "paket update ${info.packageName} bukan ${context.packageName}" }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".provider", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        return "installer dibuka untuk v${info.versionName} (code $code)"
    }
}
