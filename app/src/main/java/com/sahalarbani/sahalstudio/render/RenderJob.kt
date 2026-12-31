package com.sahalarbani.sahalstudio.render

data class RenderJob(
    val sceneFile: String,
    val durationSec: Double = 9.5,
    val fps: Int = 24,
    val width: Int = 720,
    val height: Int = 1280
) {
    val totalFrames: Int get() = Math.round(durationSec * fps).toInt()
    fun frameTime(frame: Int): Double = frame.toDouble() / fps
    fun outputName(): String = "sahal-render-" + sceneFile.substringBeforeLast('.') + ".mp4"
}

data class RenderResult(
    val filePath: String, val frames: Int, val elapsedSec: Double,
    val sizeBytes: Long, val samples: Int,
    val seekMsPerFrame: Double = 0.0, val captureMsPerFrame: Double = 0.0,
    val encodeMsPerFrame: Double = 0.0, val captureMode: String = ""
) {
    val fps: Double get() = if (elapsedSec > 0) frames / elapsedSec else 0.0
}
