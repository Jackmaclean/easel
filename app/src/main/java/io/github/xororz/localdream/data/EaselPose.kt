package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import io.github.xororz.localdream.service.EaselImport
import io.github.xororz.localdream.service.EaselTools
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * Pose control for SDXL (1.75). A small model finds the skeleton of the person in the picture. A T2I-Adapter turns the
 * skeleton picture into four feature maps, once per picture, and the SDXL model takes them through four extra inputs
 * (unet_t2i.mnn: the same graph as unet.mnn with those inputs added). So a repaint keeps the head, limbs and proportions.
 */
object EaselPose {
    private const val URL = "https://huggingface.co/TencentARC/t2i-adapter-openpose-sdxl-1.0/resolve/main/diffusion_pytorch_model.safetensors"
    private const val WEIGHT_BYTES = 316_112_640L
    private const val UNET_G = 3_205_792L          // the SDXL graph the edited graph was made from
    private const val PREFS = "easel_pose"

    fun dir(c: Context) = File(Model.getModelsDir(c), "controlnet/pose_xl")
    fun installed(c: Context) = File(dir(c), "t2i_pose.mnn").exists() && File(dir(c), "t2i_pose.mnn.weight").length() == WEIGHT_BYTES
    fun on(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
    fun setOn(c: Context, v: Boolean) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", v).apply()
    fun scale(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat("scale", 0.9f)
    fun setScale(c: Context, v: Float) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat("scale", v.coerceIn(0.1f, 1.5f)).apply()

    /** Downloads the adapter (316 MB) and builds its weight file. The download is removed afterwards. */
    fun install(c: Context, progress: (String) -> Unit) {
        if (installed(c)) { progress("Pose control is already installed"); return }
        val d = dir(c); d.mkdirs()
        val st = File(d, "adapter.safetensors")
        if (st.length() < 316_000_000L) {
            val tmp = File(d, "adapter.safetensors.part")
            EaselImport.download(URL, tmp) { mb -> progress("Downloading pose control: $mb MB of 316") }
            tmp.renameTo(st)
        }
        progress("Building pose control…")
        // the weight file is the tensors of the download, in the order of the table
        RandomAccessFile(st, "r").use { raf ->
            val lb = ByteArray(8); raf.readFully(lb)
            val n = java.nio.ByteBuffer.wrap(lb).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
            if (n <= 0 || n > 4_000_000) throw IllegalStateException("the download is not a safetensors file")
            val hb = ByteArray(n.toInt()); raf.readFully(hb)
            val header = JSONObject(String(hb)); val base = 8 + n
            val out = File(d, "t2i_pose.mnn.weight.part")
            out.outputStream().buffered(1 shl 20).use { os ->
                val buf = ByteArray(1 shl 20)
                c.assets.open("sdxl/t2i_pose_table.tsv").bufferedReader().forEachLine { line ->
                    val p = line.split('\t'); if (p.size < 3) return@forEachLine
                    val t = header.optJSONObject(p[1]) ?: throw IllegalStateException("the download lacks ${p[1]}")
                    val off = t.getJSONArray("data_offsets"); val b = off.getLong(0); val e = off.getLong(1)
                    if (e - b != p[2].toLong()) throw IllegalStateException("wrong size for ${p[1]}")
                    raf.seek(base + b); var left = e - b
                    while (left > 0) { val k = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (k <= 0) throw IllegalStateException("short read"); os.write(buf, 0, k); left -= k }
                }
            }
            if (out.length() != WEIGHT_BYTES) { out.delete(); throw IllegalStateException("pose control came out the wrong size") }
            out.renameTo(File(d, "t2i_pose.mnn.weight"))
        }
        c.assets.open("sdxl/t2i_pose.mnn").use { i -> File(d, "t2i_pose.mnn").outputStream().use { i.copyTo(it) } }
        st.delete()
        progress("Pose control ready")
    }

    /**
     * Builds models/<id>/unet_t2i.mnn: the graph with the adapter inputs, with this model's own small values (kept inside
     * unet.mnn) copied in. Returns null when the model does not have the standard SDXL graph.
     */
    fun ensureUnet(c: Context, modelId: String): File? {
        val md = File(Model.getModelsDir(c), modelId)
        val src = File(md, "unet.mnn")
        if (src.length() != UNET_G) return null
        val out = File(md, "unet_t2i.mnn")
        val assetSize = runCatching { c.assets.openFd("sdxl/unet_t2i.mnn").length }.getOrDefault(-1L)
        if (out.exists() && out.lastModified() >= src.lastModified() && (assetSize <= 0 || out.length() == assetSize)) return out
        val tmp = File(md, "unet_t2i.mnn.tmp")
        c.assets.open("sdxl/unet_t2i.mnn").use { i -> tmp.outputStream().use { i.copyTo(it) } }
        val table = JSONArray(c.assets.open("sdxl/unet_t2i_table.json").bufferedReader().use { it.readText() })
        RandomAccessFile(src, "r").use { from ->
            RandomAccessFile(tmp, "rw").use { to ->
                for (i in 0 until table.length()) {
                    val e = table.getJSONArray(i)
                    val buf = ByteArray(e.getInt(2)); from.seek(e.getLong(0)); from.readFully(buf); to.seek(e.getLong(1)); to.write(buf)
                }
            }
        }
        tmp.renameTo(out)
        return out
    }

    data class Person(val box: FloatArray, val score: Float, val kp: Array<FloatArray>)

    fun find(c: Context, backend: String, bmp: Bitmap): List<Person> {
        val body = JSONObject().put("image", EaselTools.pngB64(bmp)).put("model", EaselTools.assetModel(c, "yolo11n_pose.mnn").absolutePath).put("min_score", 0.35)
        val arr = EaselTools.postJsonPublic(backend, "/pose", body).getJSONArray("people")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i); val b = o.getJSONArray("box"); val k = o.getJSONArray("keypoints")
            Person(FloatArray(4) { b.getDouble(it).toFloat() }, o.getDouble("score").toFloat(),
                Array(17) { j -> k.getJSONArray(j).let { a -> floatArrayOf(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat()) } })
        }
    }

    // OpenPose body: 18 points made from the 17 COCO points (the neck is the middle of the shoulders)
    private val FROM_COCO = intArrayOf(0, -1, 6, 8, 10, 5, 7, 9, 12, 14, 16, 11, 13, 15, 2, 1, 4, 3)
    private val LIMBS = arrayOf(2 to 3, 2 to 6, 3 to 4, 4 to 5, 6 to 7, 7 to 8, 2 to 9, 9 to 10, 10 to 11, 2 to 12, 12 to 13, 13 to 14, 2 to 1, 1 to 15, 15 to 17, 1 to 16, 16 to 18)
    private val COLORS = arrayOf(intArrayOf(255, 0, 0), intArrayOf(255, 85, 0), intArrayOf(255, 170, 0), intArrayOf(255, 255, 0), intArrayOf(170, 255, 0), intArrayOf(85, 255, 0),
        intArrayOf(0, 255, 0), intArrayOf(0, 255, 85), intArrayOf(0, 255, 170), intArrayOf(0, 255, 255), intArrayOf(0, 170, 255), intArrayOf(0, 85, 255), intArrayOf(0, 0, 255),
        intArrayOf(85, 0, 255), intArrayOf(170, 0, 255), intArrayOf(255, 0, 255), intArrayOf(255, 0, 170), intArrayOf(255, 0, 85))

    /** The 18 OpenPose points of one person: x, y, confidence. */
    fun openpose(p: Person): Array<FloatArray> = Array(18) { i ->
        val m = FROM_COCO[i]
        if (m >= 0) p.kp[m] else floatArrayOf((p.kp[5][0] + p.kp[6][0]) / 2, (p.kp[5][1] + p.kp[6][1]) / 2, minOf(p.kp[5][2], p.kp[6][2]))
    }

    /** The skeleton picture the adapter was trained on: black, coloured limbs and joints. Null when no person is clear enough. */
    fun draw(people: List<Person>, w: Int, h: Int, minConf: Float = 0.5f): Bitmap? {
        val good = people.filter { p -> openpose(p).count { it[2] >= minConf } >= 6 }
        if (good.isEmpty()) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out); cv.drawColor(Color.BLACK)
        val stick = maxOf(w, h) / 128f          // 4 px at 512, as in the training pictures
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (p in good) {
            val pts = openpose(p)
            LIMBS.forEachIndexed { i, (a, b) ->
                val A = pts[a - 1]; val B = pts[b - 1]
                if (A[2] < minConf || B[2] < minConf) return@forEachIndexed
                val col = COLORS[i]
                paint.color = Color.rgb((col[0] * 0.6f).toInt(), (col[1] * 0.6f).toInt(), (col[2] * 0.6f).toInt())
                val mx = (A[0] + B[0]) / 2; val my = (A[1] + B[1]) / 2
                val len = Math.hypot((A[0] - B[0]).toDouble(), (A[1] - B[1]).toDouble()).toFloat()
                val ang = Math.toDegrees(Math.atan2((A[1] - B[1]).toDouble(), (A[0] - B[0]).toDouble())).toFloat()
                cv.save(); cv.rotate(ang, mx, my)
                cv.drawOval(mx - len / 2, my - stick, mx + len / 2, my + stick, paint)
                cv.restore()
            }
            pts.forEachIndexed { i, pt ->
                if (pt[2] < minConf) return@forEachIndexed
                val col = COLORS[i]; paint.color = Color.rgb(col[0], col[1], col[2])
                cv.drawCircle(pt[0], pt[1], stick, paint)
            }
        }
        return out
    }

    /**
     * Everything a 1024x1024 repaint needs for pose control, or null with [why] set. [picture] is the picture the
     * repaint starts from, at the size of the repaint.
     */
    class Control(val image: Bitmap, val dir: String, val scale: Float)
    @Volatile var why: String = ""
    fun control(c: Context, backend: String, modelId: String, picture: Bitmap): Control? {
        why = ""
        if (!on(c)) { why = "pose control is off"; return null }
        if (!installed(c)) { why = "pose control is not installed"; return null }
        if (picture.width != 1024 || picture.height != 1024) { why = "pose control needs a square 1024 repaint"; return null }
        if (ensureUnet(c, modelId) == null) { why = "this model's graph does not take pose control"; return null }
        val people = runCatching { find(c, backend, picture) }.getOrElse { why = "pose finder failed: ${it.message}"; return null }
        val sk = draw(people, 1024, 1024) ?: run { why = "no clear person found for pose control"; return null }
        why = "pose held (${people.size} person${if (people.size == 1) "" else "s"} found)"
        return Control(sk, dir(c).absolutePath, scale(c))
    }

    fun b64(b: Bitmap): String = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }
}
