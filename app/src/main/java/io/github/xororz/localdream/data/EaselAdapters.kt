package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.xororz.localdream.service.EaselTools
import org.json.JSONObject
import java.io.File

/**
 * 1.107: layout control for SDXL (T2I-Adapters from TencentARC). They work the same way as pose control
 * ([EaselPose]): the adapter turns a control picture into four feature maps, once per picture, and the SDXL model
 * follows them. Each adapter is 316 MB on the phone and adds little time per step. Needs a square 1024 picture.
 *
 *  - sketch_xl:  a drawing or a rough sketch becomes a picture
 *  - lineart_xl: follows the lines of a drawing or picture closely
 *  - canny_xl:   keeps the exact outlines of a picture
 *  - depth_xl:   keeps the layout and distances of a picture (where things are, how near or far)
 */
object EaselAdapters {
    class Kind(val id: String, val label: String, val repo: String, val what: String, val scale: Float, val end: Float)

    val kinds = listOf(
        Kind("sketch_xl", "Sketch", "t2i-adapter-sketch-sdxl-1.0", "Turns a drawing or rough sketch into a picture.", 0.9f, 0.9f),
        Kind("lineart_xl", "Line art", "t2i-adapter-lineart-sdxl-1.0", "Follows the lines of a drawing or picture closely.", 0.8f, 0.8f),
        Kind("canny_xl", "Outlines", "t2i-adapter-canny-sdxl-1.0", "Keeps the exact outlines of a picture.", 0.8f, 1f),
        Kind("depth_xl", "Depth", "t2i-adapter-depth-midas-sdxl-1.0", "Keeps the layout and distances of a picture: where things are and how far.", 1f, 1f),
    )
    val ids = kinds.map { it.id }.toSet()
    fun kind(id: String) = kinds.firstOrNull { it.id == id }

    fun dir(c: Context, id: String) = File(Model.getModelsDir(c), "controlnet/$id")
    fun installed(c: Context, id: String) = File(dir(c, id), "t2i_pose.mnn").exists() &&
        File(dir(c, id), "t2i_pose.mnn.weight").length() == EaselPose.ADAPTER_BYTES

    fun install(c: Context, id: String, progress: (String) -> Unit) {
        val k = kind(id) ?: throw IllegalArgumentException("unknown layout control $id (known: ${ids.joinToString()})")
        if (installed(c, id)) { progress("${k.label} control is already installed"); return }
        EaselPose.installAdapter(c, "https://huggingface.co/TencentARC/${k.repo}/resolve/main/diffusion_pytorch_model.safetensors",
            dir(c, id), "${k.label.lowercase()} control", progress)
    }

    /** The picture the adapter was trained on, made from [picture], at 1024x1024. */
    fun controlImage(c: Context, backend: String, id: String, picture: Bitmap): Bitmap {
        val sq = if (picture.width == 1024 && picture.height == 1024) picture else Bitmap.createScaledBitmap(picture, 1024, 1024, true)
        val lineGuide = EaselTools.isLineGuide(sq)
        return when (id) {
            // a drawing goes in as its own lines; a photo or painting gives its edges
            "sketch_xl" -> if (lineGuide) EaselTools.linesControl(sq, 1) else EaselControl.controlFrom("lineart", sq)
            "lineart_xl" -> if (lineGuide) EaselTools.linesControl(sq, 0) else EaselControl.controlFrom("lineart", sq)
            "canny_xl" -> EaselControl.controlFrom("canny", sq)
            "depth_xl" -> {
                // Depth Anything V2 (already in Easel for Stories motion): near is bright, far is dark, as MiDaS
                val small = Bitmap.createScaledBitmap(sq, 768, 768, true)
                val body = JSONObject().put("image", EaselTools.pngB64(small))
                    .put("model", EaselTools.assetModel(c, "depth_da2s.mnn").absolutePath).put("size", 392)
                val b64 = EaselTools.postJsonPublic(backend, "/depth", body).getString("depth")
                val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                val g = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("the depth finder gave no picture")
                Bitmap.createScaledBitmap(g.copy(Bitmap.Config.ARGB_8888, false), 1024, 1024, true)
            }
            else -> throw IllegalArgumentException("unknown layout control $id")
        }
    }

    @Volatile var why: String = ""

    /** Everything a 1024x1024 picture needs for this layout control, or null with [why] set. */
    fun control(c: Context, backend: String, id: String, picture: Bitmap, scale: Float? = null, end: Float? = null): EaselPose.Control? {
        why = ""
        val k = kind(id) ?: run { why = "unknown layout control $id"; return null }
        if (!installed(c, id)) { why = "${k.label.lowercase()} control is not installed"; return null }
        val img = runCatching { controlImage(c, backend, id, picture) }.getOrElse { why = "${k.label.lowercase()} control picture failed: ${it.message}"; return null }
        why = "${k.label.lowercase()} control used"
        return EaselPose.Control(img, dir(c, id).absolutePath, scale ?: k.scale, end ?: k.end)
    }
}
