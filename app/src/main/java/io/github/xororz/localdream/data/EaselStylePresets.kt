package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

/** Built-in looks for the style gallery. Previews are painted on the phone with the current model. */
object EaselStylePresets {
    data class Preset(val name: String, val prefix: String, val suffix: String, val negative: String)

    val presets = listOf(
        Preset("Photo", "raw photo, dslr", "natural light, sharp focus, detailed skin, high quality", "cgi, 3d render, cartoon, painting, plastic skin, airbrushed"),
        Preset("Cinematic", "cinematic film still", "dramatic lighting, shallow depth of field, film grain, color graded", "cartoon, flat, oversaturated"),
        Preset("Portrait studio", "studio portrait photo", "soft studio lighting, plain backdrop, 85mm", "cartoon, painting, harsh shadows"),
        Preset("Anime", "anime artwork, cel shading", "vibrant colors, clean lineart, detailed", "photo, realistic, 3d, blurry"),
        Preset("Watercolor", "watercolor painting", "soft washes, paper texture, delicate", "photo, 3d render, harsh lines"),
        Preset("Oil painting", "oil painting on canvas", "visible brush strokes, rich colors, classical", "photo, 3d render, flat"),
        Preset("Comic", "comic book art", "bold ink outlines, halftone shading, dynamic", "photo, realistic, blurry"),
        Preset("Pixel art", "pixel art, 16-bit", "limited palette, crisp pixels, retro game", "blurry, smooth, photo, realistic"),
        Preset("3D render", "3d render, octane", "soft global illumination, clay materials, cute", "photo, flat, sketch"),
        Preset("Fantasy art", "epic fantasy art", "dramatic sky, intricate detail, painterly", "photo, modern, plain"),
        Preset("Flat vector", "flat vector illustration", "bold shapes, clean edges, minimal shading", "photo, realistic, texture, blurry"),
        Preset("Pencil sketch", "pencil sketch", "graphite shading, paper texture, hand drawn", "color, photo, 3d"),
    )

    const val SAMPLE = "a woman with a red scarf walking through a garden, autumn"

    fun previewFile(c: Context, model: String, name: String) =
        File(c.filesDir, "easel/style_previews/$model/${name.replace(' ', '_')}.png")

    fun preview(c: Context, model: String, name: String): Bitmap? =
        previewFile(c, model, name).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }

    fun savePreview(c: Context, model: String, name: String, bmp: Bitmap) {
        val f = previewFile(c, model, name); f.parentFile?.mkdirs()
        val small = Bitmap.createScaledBitmap(bmp, 256, (256f * bmp.height / bmp.width).toInt(), true)
        f.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    /** Saves the preset as an Easel style and makes it active. */
    fun apply(c: Context, p: Preset) {
        EaselStyles.save(c, p.name, JSONObject().put("prefix", p.prefix).put("suffix", p.suffix).put("negative", p.negative))
        EaselStyles.setActive(c, p.name)
    }
}
