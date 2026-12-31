package com.sahalarbani.sahalstudio.log

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Log tersimpan di filesDir/app.log, tampil di menu log, bisa disalin/dihapus. */
object AppLog {
    private const val MAX_BYTES = 256 * 1024
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private fun file(context: Context) = File(context.filesDir, "app.log")

    @Synchronized
    fun add(context: Context, message: String) {
        try {
            val f = file(context)
            if (f.exists() && f.length() > MAX_BYTES) {
                val tail = f.readText().takeLast(MAX_BYTES / 2)
                f.writeText(tail)
            }
            f.appendText("[${fmt.format(Date())}] $message\n")
        } catch (_: Exception) { /* log tidak boleh menjatuhkan app */ }
    }

    fun read(context: Context): String = try {
        val f = file(context)
        if (f.exists()) f.readText().trim().ifEmpty { "(log kosong)" } else "(log kosong)"
    } catch (e: Exception) { "(log tidak terbaca: ${e.message})" }

    @Synchronized
    fun clear(context: Context) {
        try { file(context).delete() } catch (_: Exception) {}
    }
}
