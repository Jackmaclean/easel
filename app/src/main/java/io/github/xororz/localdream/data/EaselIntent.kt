package io.github.xororz.localdream.data

/**
 * 2.9: edits that are not "change one thing" or "remove one thing": a new pose, a new sky, new light, clearing the
 * people in the background, a new facial expression. Rule based (works offline); read before the normal word reader.
 */
object EaselIntent {
    enum class Kind { POSE, SKY, RELIGHT, CROWD, EXPRESSION, WEAR, BODY }
    /** [pose]: a ready pose id (EaselPose.presets); [group]: "arms", "larm", "rarm", "legs" or "all". WEAR: [group] = body area. */
    data class Intent(val kind: Kind, val text: String = "", val pose: String = "", val group: String = "")

    private fun norm(raw: String) = " " + raw.lowercase().replace(Regex("[^a-z0-9' -]"), " ").replace(Regex("\\s+"), " ").trim() + " "
    private fun has(t: String, vararg k: String) = k.any { Regex(" " + it + " ").containsMatchIn(t) }

    private val REMOVE = "(?:remove|erase|delete|get rid of|take out|clear|clean up|lose)"
    private val CROWD_RX = Regex(" $REMOVE (?:all )?(?:of )?(?:the )?(?:everyone|everybody|other people|others|crowd|tourists|strangers|photobombers?|people|persons|bystanders|passers-?by)(?: in the background| behind (?:her|him|them|me|us)| in the back| around (?:her|him|them))? ")
    private val CROWD_RX2 = Regex(" $REMOVE .*(?:people|everyone|everybody|person|crowd) (?:in the background|behind|in the back) ")

    private val EXPR = linkedMapOf(
        "big smile" to "big happy smile, teeth showing", "smile" to "gentle smile, happy expression", "smiling" to "gentle smile, happy expression",
        "laugh" to "laughing, joyful expression", "laughing" to "laughing, joyful expression", "grin" to "wide grin",
        "frown" to "frowning, unhappy expression", "sad" to "sad expression", "angry" to "angry expression, furrowed brows",
        "surprised" to "surprised expression, raised eyebrows", "shocked" to "shocked expression, open mouth", "serious" to "serious neutral expression",
        "neutral" to "neutral relaxed expression", "wink" to "winking one eye", "winking" to "winking one eye",
    )

    private val LIGHT = linkedMapOf(
        "golden hour" to "golden hour sunlight, warm low sun, long soft shadows", "sunset" to "sunset light, warm orange glow",
        "sunrise" to "sunrise light, soft warm morning glow", "night" to "night time, dark sky, moonlight, artificial lights",
        "nighttime" to "night time, dark sky, moonlight, artificial lights", "blue hour" to "blue hour, cool twilight light",
        "studio light" to "studio lighting, softbox key light, clean even light", "studio lighting" to "studio lighting, softbox key light, clean even light",
        "dramatic light" to "dramatic lighting, strong contrast, deep shadows", "dramatic lighting" to "dramatic lighting, strong contrast, deep shadows",
        "soft light" to "soft diffuse light", "overcast" to "overcast day, soft diffuse light", "moody" to "moody low-key lighting",
        "candlelight" to "warm candlelight", "neon" to "neon lights, colorful glow", "brighter" to "bright, well lit, airy",
        "darker" to "darker, low light", "warmer" to "warm color temperature", "cooler" to "cool color temperature",
        "rim light" to "rim lighting, backlit edges",
    )

    /** 2.14: worn things that are not clothing, and the body area they go on. */
    val ACC_AREAS = listOf("eyes", "face", "head", "ears", "neck", "chin", "wrist", "hands")
    val ACCESSORY0 = linkedMapOf(
        "sunglasses" to "eyes", "glasses" to "eyes", "spectacles" to "eyes", "goggles" to "eyes", "eyepatch" to "eyes", "monocle" to "eyes", "mask" to "face",
        "hat" to "head", "cap" to "head", "helmet" to "head", "crown" to "head", "tiara" to "head", "beanie" to "head", "headband" to "head", "bandana" to "head",
        "hood" to "head", "halo" to "head", "horns" to "head", "bow" to "head", "wreath" to "head", "veil" to "head",
        "earrings" to "ears", "earring" to "ears", "headphones" to "ears", "earbuds" to "ears",
        "necklace" to "neck", "pendant" to "neck", "scarf" to "neck", "tie" to "neck", "bowtie" to "neck", "choker" to "neck", "collar" to "neck", "chain" to "neck", "medal" to "neck",
        "beard" to "chin", "mustache" to "chin", "moustache" to "chin", "goatee" to "chin", "stubble" to "chin",
        "watch" to "wrist", "bracelet" to "wrist", "bracelets" to "wrist", "wristband" to "wrist", "gloves" to "hands", "glove" to "hands", "ring" to "hands", "rings" to "hands",
    )
    /** 2.23: editable on the phone and by Claude/Grok ("words-acc-<area>"). */
    val ACCESSORY: Map<String, String> get() = ACCESSORY0 + ACC_AREAS.flatMap { a -> io.github.xororz.localdream.data.EaselWords.extra["acc-$a"].orEmpty().map { it to a } }
    private val WEAR_VERB = Regex("^ (?:please )?(?:give|put|add|draw|paint|place|make (?:her|him|them|it|the \\w+) wear|dress (?:her|him|them) (?:up )?(?:in|with))\\b| (?:wearing|wears|with) (?:a |an |some )?")

    fun read(raw: String): Intent? {
        val t = norm(raw)
        // 2.15: body shape: warp, do not repaint. text = the width factor; "a bit" / "much" scale it.
        Regex(" (thinner|slimmer|skinnier|leaner|narrower|slim|slender|skinny|thin|fatter|heavier|bigger|wider|chubbier|curvier|plumper|fuller|larger|fat|chubby|curvy|plump) ").find(t)?.let { m ->
            if (Regex(" (?:make|have|let) (?:her|him|them|the (?:woman|man|girl|boy|person|lady|guy)) (?:look )?(?:a (?:bit|little) |much |a lot |slightly |way |more |less )*").containsMatchIn(t) &&
                !Regex(" (?:her|his|their|the) (?:hair|dress|shirt|skirt|coat|jacket|pants|trousers|hat|eyes|lips|face|nose|beard) ").containsMatchIn(t)) {
                val thin = m.groupValues[1] in setOf("thinner", "slimmer", "skinnier", "leaner", "narrower", "slim", "slender", "skinny", "thin")
                val amt = when {
                    Regex(" (?:a (?:bit|little|touch)|slightly|somewhat) ").containsMatchIn(t) -> 0.06f
                    Regex(" (?:much|a lot|way|very|really|far) ").containsMatchIn(t) -> 0.18f
                    else -> 0.11f
                }
                return Intent(Kind.BODY, text = (if (thin) 1f - amt else 1f + amt).toString(), group = if (thin) "thinner" else "wider")
            }
        }
        // a worn thing that is not in the picture yet: put it on the body area, do not search for it
        if (WEAR_VERB.containsMatchIn(t) && !Regex("^ (?:please )?$REMOVE ").containsMatchIn(t) && !Regex(" (?:holding|in (?:her|his|their) hands?) ").containsMatchIn(t)) {
            val words = t.trim().split(' ')
            val idx = words.indexOfFirst { it in ACCESSORY }
            if (idx >= 0) {
                val stop = setOf("give", "put", "add", "draw", "paint", "place", "make", "dress", "wear", "wearing", "wears", "with", "her", "him", "them", "his", "their", "a", "an", "some", "the", "on", "up", "in", "please", "it")
                val adj = words.subList(maxOf(0, idx - 3), idx).dropWhile { it in stop }.filter { it !in stop }
                val item = (adj + words[idx]).joinToString(" ")
                return Intent(Kind.WEAR, text = item, group = ACCESSORY.getValue(words[idx]))
            }
        }
        // clear the background people
        if (CROWD_RX.containsMatchIn(t) || CROWD_RX2.containsMatchIn(t)) return Intent(Kind.CROWD)
        // a new pose
        // only when the words ask for a pose ("make her wave", "raise his arms"), not when they describe someone
        // ("remove the man walking his dog")
        val asksPose = !Regex("^ (?:please )?$REMOVE ").containsMatchIn(t) &&
            (Regex(" (?:make|have|let|get|change|pose|put|turn|show) ").containsMatchIn(t) ||
                Regex("^ (?:please )?(?:wave|raise|lift|lower|cross|fold|sit|kneel|crouch|squat|salute|point|jump|run|walk|stand|cheer|spread)").containsMatchIn(t))
        if (asksPose) EaselPose.fromWords(raw)?.let { (id, g) -> return Intent(Kind.POSE, pose = id, group = g) }
        // a new sky
        if (has(t, "sky", "skies", "clouds")) {
            val after = Regex(" (?:sky|skies|clouds) (?:with|to|into|to be|for|as) (?:a |an )?(.+)$").find(t)?.groupValues?.get(1)?.trim()
            val before = Regex(" (?:make|turn|change|replace|give) (?:the |a |an )?(?:sky|skies|clouds) (?!with|to|into|for|as)([a-z ]+)$").find(t)?.groupValues?.get(1)?.trim()
            val adj = Regex(" (?:a |an )?([a-z -]+?) (?:sky|skies) ").find(t)?.groupValues?.get(1)?.trim()
                ?.split(' ')?.filter { it !in setOf("the", "make", "give", "add", "change", "replace", "turn", "her", "his", "it", "a", "an", "with", "into", "to", "me", "us", "please") }?.joinToString(" ")
            val what = listOf(after, before, adj).firstOrNull { !it.isNullOrBlank() }.orEmpty()
            return Intent(Kind.SKY, text = (if (what.isBlank()) "beautiful sky" else "$what sky").replace(Regex("\\bsky sky\\b"), "sky").trim())
        }
        // a new expression (face only, light touch)
        if (Regex(" (?:make|have|get) (?:her|him|them|the \\w+|it) ").containsMatchIn(t) || has(t, "expression", "face", "look happier", "look sad")) {
            EXPR.entries.firstOrNull { has(t, it.key) }?.let { return Intent(Kind.EXPRESSION, text = it.value) }
        }
        if (has(t, "open (?:her|his|their) eyes", "eyes open")) return Intent(Kind.EXPRESSION, text = "eyes open, looking at the viewer")
        if (has(t, "close (?:her|his|their) eyes", "eyes closed")) return Intent(Kind.EXPRESSION, text = "eyes closed, peaceful")
        if (has(t, "look at the camera", "looking at the camera", "look at me", "look at the viewer")) return Intent(Kind.EXPRESSION, text = "looking at the viewer, eyes on camera")
        // new light for the whole picture (no object named)
        LIGHT.entries.firstOrNull { has(t, it.key) }?.let { (k, v) ->
            // only for the whole picture: "make it golden hour", "studio lighting", or just the light words ("night time");
            // not "make her dress darker"
            val short = t.trim().split(' ').size <= 4 && EaselWords.parse(raw).classes.isEmpty() && EaselWords.garmentNoun(raw) == null
            if ((has(t, "light", "lighting", "lit", "make it", "turn it", "change it to", "time", "hour", "at night") || short) && !has(t, "sky")) return Intent(Kind.RELIGHT, text = v)
        }
        return null
    }

    /** One line in plain words of what Easel will do, shown before it paints (2.9 read-back). */
    fun readBack(action: String, target: String, paint: String): String = buildString {
        append(action)
        if (target.isNotBlank()) append(" · find: ").append(target)
        if (paint.isNotBlank()) append(" · paint: ").append(paint)
    }

    /**
     * The tilt of a photo in degrees (positive = turn the picture clockwise to fix it), from its near-level and
     * near-upright edges. [gray] is 0..255, row by row. Null when there are not enough straight edges.
     */
    fun tilt(gray0: IntArray, w: Int, h: Int, maxDeg: Float = 12f): Float? {
        // a light 3x3 blur first: pixel staircases on slanted edges read as level edges otherwise
        val gray = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0; var n = 0
            for (dy in -1..1) for (dx in -1..1) { val yy = y + dy; val xx = x + dx; if (yy in 0 until h && xx in 0 until w) { sum += gray0[yy * w + xx]; n++ } }
            gray[y * w + x] = sum / n
        }
        val bins = FloatArray((maxDeg * 8).toInt() * 2 + 1)   // 0.125 degree bins, -max..+max
        val mid = bins.size / 2
        var total = 0f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = (gray[i - w + 1] + 2 * gray[i + 1] + gray[i + w + 1]) - (gray[i - w - 1] + 2 * gray[i - 1] + gray[i + w - 1])
            val gy = (gray[i + w - 1] + 2 * gray[i + w] + gray[i + w + 1]) - (gray[i - w - 1] + 2 * gray[i - w] + gray[i - w + 1])
            val mag = Math.hypot(gx.toDouble(), gy.toDouble()).toFloat()
            if (mag < 60f) continue
            // the edge runs at 90 degrees to the gradient; fold it to -45..45 around level or upright
            var a = Math.toDegrees(Math.atan2(gy.toDouble(), gx.toDouble())).toFloat() + 90f
            while (a > 45f) a -= 90f
            while (a < -45f) a += 90f
            if (kotlin.math.abs(a) > maxDeg) continue
            val b = (mid + Math.round(a * 8)).coerceIn(0, bins.size - 1)
            bins[b] += mag; total += mag
        }
        if (total <= 0f) return null
        // smooth, then the strongest direction; a peak at zero means it is already straight
        val sm = FloatArray(bins.size) { k -> (-4..4).sumOf { d -> bins.getOrElse(k + d) { 0f }.toDouble() * (5 - kotlin.math.abs(d)) }.toFloat() }
        val best = sm.indices.maxByOrNull { sm[it] } ?: return null
        if (sm[best] < total * 0.05f) return null
        return -(best - mid) / 8f
    }
}
