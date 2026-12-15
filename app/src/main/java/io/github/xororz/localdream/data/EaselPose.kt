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
        installAdapter(c, URL, dir(c), "pose control", progress)
    }

    /**
     * 1.107: every TencentARC SDXL T2I-Adapter (pose, sketch, lineart, canny, depth) has the same design: the same 38
     * tensors, the same sizes. So one graph (t2i_pose.mnn) and one table serve all of them; only the weights differ.
     * The graph keeps its name in every folder, because the engine looks for "t2i_pose.mnn".
     */
    fun installAdapter(c: Context, url: String, d: File, label: String, progress: (String) -> Unit) {
        d.mkdirs()
        val st = File(d, "adapter.safetensors")
        if (st.length() < 316_000_000L) {
            val tmp = File(d, "adapter.safetensors.part")
            EaselImport.download(url, tmp) { mb -> progress("Downloading $label: $mb MB of 316") }
            tmp.renameTo(st)
        }
        progress("Building $label…")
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
            if (out.length() != WEIGHT_BYTES) { out.delete(); throw IllegalStateException("$label came out the wrong size") }
            out.renameTo(File(d, "t2i_pose.mnn.weight"))
        }
        c.assets.open("sdxl/t2i_pose.mnn").use { i -> File(d, "t2i_pose.mnn").outputStream().use { i.copyTo(it) } }
        st.delete()
        progress("${label.replaceFirstChar { it.uppercase() }} ready")
    }

    const val ADAPTER_BYTES = WEIGHT_BYTES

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
    class Control(val image: Bitmap, val dir: String, val scale: Float, val end: Float = 1f)
    @Volatile var why: String = ""
    fun control(c: Context, backend: String, modelId: String, picture: Bitmap): Control? {
        why = ""
        if (!on(c)) { why = "pose control is off"; return null }
        if (!installed(c)) { why = "pose control is not installed"; return null }
        if (picture.width != 1024 || picture.height != 1024) { why = "pose control needs a square 1024 repaint"; return null }
        val people = runCatching { find(c, backend, picture) }.getOrElse { why = "pose finder failed: ${it.message}"; return null }
        val sk = draw(people, 1024, 1024) ?: run { why = "no clear person found for pose control"; return null }
        why = "skeleton of ${people.size} person${if (people.size == 1) "" else "s"} sent"
        return Control(sk, dir(c).absolutePath, scale(c))
    }

    fun b64(b: Bitmap): String = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }

    // ---- 1.101: ready poses for Create (the pose guide). COCO-17 points on a 0..1 square: nose, eyes (left, right),
    // ears (left, right), shoulders, elbows, wrists, hips, knees, ankles; "left" is the person's own left, which is on the
    // right of the picture when they face the viewer. A point with x < 0 is hidden.
    class Preset(val id: String, val label: String, val pts: Array<FloatArray>)
    private fun pz(vararg v: Float): Array<FloatArray> = Array(17) { k -> floatArrayOf(v[k * 2], v[k * 2 + 1]) }
    val presets: List<Preset> = listOf(
        Preset("stand", "Standing", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .62f,.38f, .38f,.38f, .63f,.51f, .37f,.51f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("walk", "Walking", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .61f,.37f, .39f,.37f, .62f,.48f, .40f,.50f, .55f,.52f, .45f,.52f, .56f,.70f, .46f,.70f, .60f,.87f, .44f,.90f)),
        Preset("arms_up", "Arms raised", pz(.50f,.20f, .52f,.185f, .48f,.185f, .54f,.195f, .46f,.195f,
            .59f,.30f, .41f,.30f, .64f,.20f, .36f,.20f, .62f,.08f, .38f,.08f, .55f,.56f, .45f,.56f, .55f,.74f, .45f,.74f, .55f,.92f, .45f,.92f)),
        Preset("sit", "Sitting", pz(.50f,.20f, .52f,.185f, .48f,.185f, .54f,.195f, .46f,.195f,
            .59f,.31f, .41f,.31f, .63f,.45f, .37f,.45f, .58f,.56f, .42f,.56f, .55f,.58f, .45f,.58f, .57f,.66f, .43f,.66f, .57f,.88f, .43f,.88f)),
        Preset("kneel", "Kneeling", pz(.50f,.30f, .52f,.285f, .48f,.285f, .54f,.295f, .46f,.295f,
            .58f,.41f, .42f,.41f, .61f,.53f, .39f,.53f, .60f,.63f, .40f,.63f, .55f,.64f, .45f,.64f, .56f,.86f, .44f,.86f, -1f,0f, -1f,0f)),
        Preset("back", "Lying on the back", pz(.14f,.50f, .13f,.48f, .13f,.52f, .15f,.45f, .15f,.55f,
            .26f,.41f, .26f,.59f, .40f,.38f, .40f,.62f, .52f,.38f, .52f,.62f, .55f,.45f, .55f,.55f, .72f,.45f, .72f,.55f, .89f,.45f, .89f,.55f)),
        Preset("side", "Lying on the side", pz(.15f,.46f, .14f,.44f, .14f,.48f, .16f,.42f, .16f,.50f,
            .27f,.41f, .27f,.55f, .40f,.44f, .30f,.63f, .52f,.46f, .18f,.59f, .55f,.46f, .55f,.56f, .70f,.62f, .70f,.68f, .86f,.58f, .86f,.64f)),
        Preset("portrait", "Head and shoulders", pz(.50f,.30f, .54f,.27f, .46f,.27f, .58f,.29f, .42f,.29f,
            .68f,.52f, .32f,.52f, .73f,.80f, .27f,.80f, -1f,0f, -1f,0f, -1f,0f, -1f,0f, -1f,0f, -1f,0f, -1f,0f, -1f,0f)),
        // 2.9: more ready poses (also used to change the pose of a person in a photo)
        Preset("wave", "Waving", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .68f,.17f, .38f,.38f, .70f,.06f, .37f,.51f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("hips", "Hands on hips", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .68f,.37f, .32f,.37f, .57f,.50f, .43f,.50f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("cross", "Arms crossed", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .61f,.37f, .39f,.37f, .44f,.33f, .56f,.34f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("point", "Pointing", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .73f,.25f, .38f,.38f, .87f,.25f, .37f,.51f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("think", "Hand on chin", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .60f,.37f, .38f,.38f, .51f,.20f, .37f,.51f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("cheer", "Cheering, fists up", pz(.50f,.17f, .52f,.155f, .48f,.155f, .54f,.165f, .46f,.165f,
            .59f,.27f, .41f,.27f, .70f,.22f, .30f,.22f, .69f,.09f, .31f,.09f, .55f,.54f, .45f,.54f, .55f,.73f, .45f,.73f, .55f,.91f, .45f,.91f)),
        Preset("run", "Running", pz(.52f,.14f, .54f,.125f, .50f,.125f, .56f,.135f, .48f,.135f,
            .60f,.24f, .43f,.24f, .66f,.34f, .35f,.32f, .62f,.43f, .30f,.24f, .56f,.51f, .47f,.51f, .66f,.66f, .40f,.68f, .60f,.82f, .30f,.80f)),
        Preset("jump", "Jumping", pz(.50f,.12f, .52f,.105f, .48f,.105f, .54f,.115f, .46f,.115f,
            .59f,.22f, .41f,.22f, .68f,.14f, .32f,.14f, .72f,.04f, .28f,.04f, .55f,.48f, .45f,.48f, .62f,.62f, .38f,.62f, .58f,.78f, .42f,.78f)),
        Preset("squat", "Crouching", pz(.50f,.34f, .52f,.325f, .48f,.325f, .54f,.335f, .46f,.335f,
            .59f,.44f, .41f,.44f, .62f,.57f, .38f,.57f, .58f,.66f, .42f,.66f, .55f,.68f, .45f,.68f, .64f,.72f, .36f,.72f, .57f,.92f, .43f,.92f)),
        Preset("cross_legs", "Sitting cross-legged", pz(.50f,.24f, .52f,.225f, .48f,.225f, .54f,.235f, .46f,.235f,
            .59f,.35f, .41f,.35f, .63f,.48f, .37f,.48f, .58f,.62f, .42f,.62f, .55f,.66f, .45f,.66f, .70f,.76f, .30f,.76f, .44f,.80f, .56f,.80f)),
        Preset("salute", "Saluting", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .61f,.37f, .30f,.17f, .62f,.50f, .43f,.10f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
        Preset("arms_out", "Arms out wide", pz(.50f,.14f, .52f,.125f, .48f,.125f, .54f,.135f, .46f,.135f,
            .59f,.24f, .41f,.24f, .73f,.24f, .27f,.24f, .87f,.24f, .13f,.24f, .55f,.52f, .45f,.52f, .55f,.71f, .45f,.71f, .55f,.90f, .45f,.90f)),
    )

    // ---- 2.9: change the pose of a person in a photo
    /** Limb chains in COCO-17 order: shoulder/hip, elbow/knee, wrist/ankle. */
    val CHAINS = mapOf("larm" to intArrayOf(5, 7, 9), "rarm" to intArrayOf(6, 8, 10), "lleg" to intArrayOf(11, 13, 15), "rleg" to intArrayOf(12, 14, 16))
    fun chainsOf(group: String): List<String> = when (group) {
        "larm" -> listOf("larm"); "rarm" -> listOf("rarm"); "arms" -> listOf("larm", "rarm"); "legs" -> listOf("lleg", "rleg")
        else -> listOf("larm", "rarm", "lleg", "rleg")
    }

    /**
     * The person's own keypoints [kp] (COCO-17, x, y, confidence) with the limbs in [group] bent like the ready pose
     * [presetId]. Head, torso and limb lengths stay the person's own. Null when the person's shoulders (or hips, for
     * legs) are not clear.
     */
    fun retarget(kp: Array<FloatArray>, presetId: String, group: String): Array<FloatArray>? {
        val pr = presets.firstOrNull { it.id == presetId } ?: return null
        val out = Array(17) { kp[it].copyOf() }
        val ok = { i: Int -> kp[i][2] >= 0.3f }
        fun d(a: FloatArray, b: FloatArray) = Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble()).toFloat()
        // the person's scale: shoulder width, else torso height
        val sw = if (ok(5) && ok(6)) d(kp[5], kp[6]) else 0f
        val pw = d(pr.pts[5], pr.pts[6])
        val scale = if (sw > 1f && pw > 0f) sw / pw else {
            if (!(ok(5) && ok(11))) return null
            d(kp[5], kp[11]) / maxOf(1e-3f, d(pr.pts[5], pr.pts[11]))
        }
        for (name in chainsOf(group)) {
            val ch = CHAINS[name] ?: continue
            if (!ok(ch[0])) return null
            for (k in 1..2) {
                val a = ch[k - 1]; val b = ch[k]
                val pa = pr.pts[a]; val pb = pr.pts[b]
                if (pa[0] < 0f || pb[0] < 0f) { out[b] = floatArrayOf(0f, 0f, 0f); continue }
                // the person's own segment length when it is visible, else the preset's at the person's scale
                val own = if (ok(a) && ok(b)) d(kp[a], kp[b]) else 0f
                val len = if (own > 1f) own else d(pa, pb) * scale
                val dx = pb[0] - pa[0]; val dy = pb[1] - pa[1]; val n = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1e-4f)
                val from = out[a]
                out[b] = floatArrayOf(from[0] + dx / n * len, from[1] + dy / n * len, 1f)
            }
        }
        return out
    }

    /** 2.10: the body part nearest to a point, from the person's keypoints ("forearm and wrist"), or "" when none is near. */
    fun limbAt(kp: Array<FloatArray>, x: Float, y: Float): String {
        val segs = listOf(Triple(5, 7, "upper arm"), Triple(6, 8, "upper arm"), Triple(7, 9, "forearm and wrist"), Triple(8, 10, "forearm and wrist"),
            Triple(11, 13, "thigh"), Triple(12, 14, "thigh"), Triple(13, 15, "lower leg and ankle"), Triple(14, 16, "lower leg and ankle"))
        var best = ""; var bd = Float.MAX_VALUE
        for ((a, b, name) in segs) {
            val A = kp[a]; val B = kp[b]
            if (A[2] < 0.3f || B[2] < 0.3f) continue
            val vx = B[0] - A[0]; val vy = B[1] - A[1]; val l2 = (vx * vx + vy * vy).coerceAtLeast(1e-3f)
            val t = (((x - A[0]) * vx + (y - A[1]) * vy) / l2).coerceIn(0f, 1f)
            val d = Math.hypot((x - (A[0] + t * vx)).toDouble(), (y - (A[1] + t * vy)).toDouble()).toFloat() / Math.sqrt(l2.toDouble()).toFloat()
            if (d < bd) { bd = d; best = name }
        }
        return if (bd < 0.6f) best else ""
    }

    /** Words to a ready pose and the limbs it changes ("make her wave" -> wave, arms). Null when no pose is asked for. */
    fun fromWords(raw: String): Pair<String, String>? {
        val t = " " + raw.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
        fun has(vararg k: String) = k.any { Regex(" $it ").containsMatchIn(t) }
        val side = when { has("(?:her|his|their|the) left (?:arm|hand)", "left arm", "left hand") -> "larm"; has("(?:her|his|their|the) right (?:arm|hand)", "right arm", "right hand") -> "rarm"; else -> "" }
        return when {
            has("hands? on (?:her|his|their|the)? ?hips") -> "hips" to "arms"
            has("cross(?:es|ed)? (?:her|his|their)? ?arms", "arms crossed", "folded arms", "fold(?:s|ed)? (?:her|his|their)? ?arms") -> "cross" to "arms"
            has("salut(?:e|es|ing)") -> "salute" to "arms"
            has("wav(?:e|es|ing)") -> "wave" to (side.ifEmpty { "larm" })
            has("point(?:s|ing)?(?: at| to)?") && !has("pointy", "point of") -> "point" to (side.ifEmpty { "larm" })
            has("hand on (?:her|his|their)? ?chin", "thinking pose", "thinker") -> "think" to "arms"
            has("cheer(?:s|ing)?", "fists? up", "fist pump") -> "cheer" to "arms"
            has("arms? out", "arms wide", "spread (?:her|his|their)? ?arms", "t pose") -> "arms_out" to "arms"
            has("rais(?:e|es|ing) (?:her|his|their|the|both)? ?(?:left |right )?(?:arms?|hands?)", "arms? up", "hands? up", "arms raised", "hands raised", "lift (?:her|his|their)? ?(?:arms?|hands?)") ->
                "arms_up" to (if (has("arms", "hands", "both")) "arms" else side.ifEmpty { "arms" })
            has("lower (?:her|his|their)? ?arms?", "arms? down", "arms by (?:her|his|their) sides?", "relax(?:ed)? arms") -> "stand" to (side.ifEmpty { "arms" })
            has("cross ?legged", "legs crossed") -> "cross_legs" to "all"
            has("sit(?:s|ting)?(?: down)?", "seated") -> "sit" to "all"
            has("kneel(?:s|ing)?", "on (?:her|his|their) knees") -> "kneel" to "all"
            has("crouch(?:es|ing)?", "squat(?:s|ting)?") -> "squat" to "all"
            has("jump(?:s|ing)?") -> "jump" to "all"
            has("run(?:s|ning)?") -> "run" to "all"
            has("walk(?:s|ing)?") -> "walk" to "all"
            has("stand(?:s|ing)?(?: up)?(?: straight)?") && has("make", "have", "change", "pose") -> "stand" to "all"
            else -> null
        }
    }

    /** The pose guide for a ready pose, or null (pose control not installed, or no such pose). */
    fun presetControl(c: Context, id: String, size: Int = 1024): Control? {
        if (!installed(c)) return null
        val pr = presets.firstOrNull { it.id == id } ?: return null
        val kp = Array(17) { k -> val q = pr.pts[k]; if (q[0] < 0f) floatArrayOf(0f, 0f, 0f) else floatArrayOf(q[0] * size, q[1] * size, 1f) }
        val img = draw(listOf(Person(floatArrayOf(0f, 0f, size.toFloat(), size.toFloat()), 1f, kp)), size, size) ?: return null
        return Control(img, dir(c).absolutePath, scale(c))
    }
}
