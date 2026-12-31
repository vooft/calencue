package io.github.vooft.calencue.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/**
 * Renders [content] off-screen and writes it to `build/screenshots/<name>.png`, for looking at the UI without
 * starting the app. Several frames are rendered so that launched effects (initial scroll positions) settle.
 */
fun renderScreenshot(name: String, width: Int, height: Int, content: @Composable () -> Unit): File {
    val scene = ImageComposeScene(width = width, height = height, density = Density(1f), content = content)
    try {
        var image = scene.render(0)
        for (frame in 1..6) image = scene.render(frame * 16_000_000L)
        val file = File("build/screenshots/$name.png")
        file.parentFile.mkdirs()
        file.writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed" }.bytes)
        return file
    } finally {
        scene.close()
    }
}
