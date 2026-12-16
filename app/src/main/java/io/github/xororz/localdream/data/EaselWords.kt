package io.github.xororz.localdream.data

/**
 * Edit with words: turns a plain instruction into an edit.
 *   "remove the man on the right"          -> REMOVE, person, rightmost
 *   "make her dress red"                   -> REPAINT, person (clothes only), "red dress"
 *   "turn the dog into a fox"              -> REPAINT, dog, "a fox"
 *   "change the second person's shirt to a tuxedo" -> REPAINT, person #2 from left (clothes), "a tuxedo"
 * Rule based, so it works offline without the LLM.
 */
object EaselWords {
    enum class Action { REMOVE, REPAINT }
    enum class Part { WHOLE, CLOTHES, HAIR, FACE }

    data class Edit(
        val action: Action,
        val classes: Set<Int>,        // COCO class ids to look for (empty = not understood)
        val targetWord: String,       // the word the user used ("man", "dog")
        val position: String?,        // left, right, middle, top, bottom, biggest, smallest, or "n:2" / "rn:2"
        val part: Part,
        val newText: String,          // what to paint (REPAINT)
        val partWord: String = "",    // the clothing / hair / face word ("jacket", "hair")
        val garment: Garment? = null, // which body area the clothing covers
    ) {
        /** The word to show the user: "jacket" for "remove her jacket", "man" for "remove the man". */
        val label: String get() = partWord.ifBlank { targetWord.ifBlank { "that" } }
        /** Taking off clothes, hair or a face: the area needs something painted in, so ask what. */
        val asksFill: Boolean get() = action == Action.REMOVE && part != Part.WHOLE
    }
    /** 2.22: the body area a worn thing covers. TWO = a top and a bottom (bikini, tracksuit): both, not the skin between. */
    enum class Garment { UPPER, LOWER, FULL, TWO, FEET, WAIST, HANDS, HEAD, NECK }

    /** COCO-80 names in model order. */
    val COCO = listOf(
        "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat", "traffic light",
        "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat", "dog", "horse", "sheep", "cow",
        "elephant", "bear", "zebra", "giraffe", "backpack", "umbrella", "handbag", "tie", "suitcase", "frisbee",
        "skis", "snowboard", "sports ball", "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket", "bottle",
        "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple", "sandwich", "orange",
        "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair", "couch", "potted plant", "bed",
        "dining table", "toilet", "tv", "laptop", "mouse", "remote", "keyboard", "cell phone", "microwave", "oven",
        "toaster", "sink", "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush",
    )

    /** 2.14: the kind of person the words ask for, when it can tell people apart: "woman", "man", "child", or null. */
    fun personKind(text: String): String? {
        val t = " " + text.lowercase().replace(Regex("[^a-z ]"), " ").replace(Regex("\\s+"), " ") + " "
        return when {
            Regex(" (woman|women|girl|girls|lady|ladies|she|her|hers|bride|mom|mother|wife|sister|daughter|grandma|grandmother|aunt) ").containsMatchIn(t) -> "woman"
            Regex(" (man|men|guy|guys|boy|boys|he|him|his|gentleman|dude|groom|dad|father|husband|brother|son|grandpa|grandfather|uncle) ").containsMatchIn(t) -> "man"
            Regex(" (kid|kids|child|children|baby|toddler) ").containsMatchIn(t) -> "child"
            else -> null
        }
    }
    private val PERSON_WORDS = setOf(
        "person", "people", "man", "men", "woman", "women", "guy", "guys", "girl", "girls", "boy", "boys", "lady", "ladies",
        "kid", "kids", "child", "children", "baby", "him", "her", "his", "hers", "their", "them", "he", "she", "someone", "somebody", "dude", "gentleman",
        "bride", "groom", "friend", "mom", "dad", "mother", "father", "husband", "wife", "teen", "teenager", "player",
    )
    private val SYNONYMS = mapOf(
        "puppy" to "dog", "doggo" to "dog", "kitten" to "cat", "kitty" to "cat", "auto" to "car", "vehicle" to "car",
        "bike" to "bicycle", "motorbike" to "motorcycle", "plane" to "airplane", "sofa" to "couch", "plant" to "potted plant",
        "table" to "dining table", "television" to "tv", "phone" to "cell phone", "mug" to "cup", "glass" to "wine glass",
        "bag" to "handbag", "purse" to "handbag", "ball" to "sports ball", "teddy" to "teddy bear", "fridge" to "refrigerator",
        "computer" to "laptop", "doughnut" to "donut", "pony" to "horse", "lamb" to "sheep", "calf" to "cow",
    )
    private val UPPER0 = setOf("shirt", "jacket", "coat", "top", "sweater", "hoodie", "blouse", "tshirt", "t-shirt", "tee", "vest", "cardigan",
        "blazer", "sweatshirt", "tanktop", "tank-top", "bra", "bralette", "corset", "bustier", "armor", "armour", "cape", "cloak", "mantle", "shawl", "tunic", "jersey",
        "polo", "breastplate", "cuirass", "poncho", "camisole", "cami", "raincoat", "overcoat", "trenchcoat", "parka", "anorak", "windbreaker", "peacoat", "waistcoat",
        "undershirt", "crop-top", "croptop", "chainmail", "hauberk", "brigandine", "gambeson", "doublet", "jerkin", "bodice", "halter", "turtleneck", "pullover",
        "jumper", "fleece", "puffer", "bomber", "kimono-top", "shrug", "bolero", "tabard", "surcoat", "pauldrons", "sports-bra", "henley", "flannel", "smock")
    private val LOWER0 = setOf("pants", "jeans", "skirt", "shorts", "trousers", "leggings", "slacks", "sweatpants", "joggers", "tights", "stockings",
        "kilt", "underwear", "panties", "briefs", "boxers", "thong", "trunks", "greaves", "breeches", "chaps", "miniskirt", "underpants", "loincloth",
        "culottes", "capris", "chinos", "cargos", "khakis", "bloomers", "hakama", "sarong", "skort", "jeggings", "yoga-pants", "board-shorts", "hotpants",
        "pantyhose", "petticoat", "maxi-skirt", "midi-skirt", "pencil-skirt", "tutu", "dungarees-bottom", "lederhosen", "cuisses", "tassets", "faulds")
    private val FULL0 = setOf("dress", "outfit", "clothes", "clothing", "robe", "suit", "uniform", "costume", "gown", "swimsuit", "jumpsuit", "kimono",
        "lingerie", "sundress", "minidress", "nightdress", "ballgown", "catsuit", "playsuit", "romper", "tuxedo", "nightgown", "toga", "sari", "saree",
        "wetsuit", "spacesuit", "bodysuit", "leotard", "overalls", "dungarees", "coveralls", "boilersuit", "onesie", "cassock", "habit", "abaya", "kaftan",
        "caftan", "hanbok", "qipao", "cheongsam", "dirndl", "chemise", "negligee", "teddy", "unitard", "armor-suit", "plate-armor", "spacesuit", "hazmat",
        "lab-coat", "apron", "smock-dress", "wedding-dress", "evening-gown", "prom-dress", "pinafore")
    private val TWO0 = setOf("bikini", "two-piece", "tracksuit", "pajamas", "pyjamas", "tankini", "co-ord", "coord", "matching-set", "scrubs", "gi",
        "karate-gi", "sweatsuit", "loungewear", "swimwear")
    private val FEET0 = setOf("shoes", "shoe", "boots", "boot", "sneakers", "sneaker", "trainers", "sandals", "sandal", "heels", "high-heels", "stilettos",
        "pumps", "flats", "loafers", "slippers", "flip-flops", "clogs", "moccasins", "socks", "sock", "booties", "wellies", "galoshes", "sabatons", "cleats",
        "oxfords", "brogues", "espadrilles", "mules", "wedges", "platforms", "footwear", "geta", "tabi")
    private val WAIST0 = setOf("belt", "sash", "obi", "cummerbund", "girdle", "waistband", "fanny-pack", "utility-belt", "baldric", "garter")
    private val HANDS0 = setOf("gloves", "glove", "mittens", "mitten", "gauntlets", "gauntlet", "bracers", "vambraces", "wristbands", "fingerless-gloves")
    private val HEAD0 = setOf("hat", "cap", "helmet", "crown", "tiara", "beanie", "headband", "bandana", "hood", "beret", "fedora", "sombrero", "turban",
        "hijab", "headscarf", "veil", "circlet", "diadem", "visor", "bonnet", "top-hat", "cowboy-hat", "baseball-cap", "headdress", "wreath", "headwrap", "durag")
    private val NECK0 = setOf("scarf", "tie", "necktie", "bowtie", "bow-tie", "necklace", "choker", "collar", "pendant", "cravat", "ascot", "gorget", "neckerchief", "lanyard", "amulet")

    // 2.22: words added on the phone (Models › Clothing words) or by Claude/Grok (set_card new_subjects "wear-feet": [...])
    @Volatile var extra: Map<String, Set<String>> = emptyMap()
    private fun ext(k: String) = extra[k].orEmpty()
    private val UPPER get() = UPPER0 + ext("upper")
    private val LOWER get() = LOWER0 + ext("lower")
    private val FULL get() = FULL0 + ext("full")
    private val TWO get() = TWO0 + ext("two")
    private val FEET get() = FEET0 + ext("feet")
    private val WAIST get() = WAIST0 + ext("waist")
    private val HANDS get() = HANDS0 + ext("hands")
    private val HEAD get() = HEAD0 + ext("head")
    private val NECK get() = NECK0 + ext("neck")
    /** 2.22: area <-> the word the language model and the plan use. */
    fun wearName(g: Garment?): String = when (g) {
        Garment.UPPER -> "top"; Garment.LOWER -> "bottom"; Garment.FULL -> "whole"; Garment.TWO -> "two"; Garment.FEET -> "feet"
        Garment.WAIST -> "waist"; Garment.HANDS -> "hands"; Garment.HEAD -> "head"; Garment.NECK -> "neck"; null -> ""
    }
    fun fromWear(w: String): Garment? = when {
        w.startsWith("top") || w.startsWith("up") -> Garment.UPPER; w.startsWith("bot") || w.startsWith("low") -> Garment.LOWER
        w.startsWith("whole") || w.startsWith("full") -> Garment.FULL; w.startsWith("two") -> Garment.TWO; w.startsWith("feet") || w.startsWith("foot") -> Garment.FEET
        w.startsWith("waist") -> Garment.WAIST; w.startsWith("hand") -> Garment.HANDS; w.startsWith("head") -> Garment.HEAD; w.startsWith("neck") -> Garment.NECK
        else -> null
    }
    /** Built-in words for each area (for the editor). */
    val BUILT_IN: Map<String, Set<String>> get() = mapOf("upper" to UPPER0, "lower" to LOWER0, "full" to FULL0, "two" to TWO0, "feet" to FEET0,
        "waist" to WAIST0, "hands" to HANDS0, "head" to HEAD0, "neck" to NECK0)
    private fun areaOf(k: String): Garment? = when (k) {
        in TWO -> Garment.TWO; in FULL -> Garment.FULL; in UPPER -> Garment.UPPER; in LOWER -> Garment.LOWER; in FEET -> Garment.FEET
        in WAIST -> Garment.WAIST; in HANDS -> Garment.HANDS; in HEAD -> Garment.HEAD; in NECK -> Garment.NECK; else -> null
    }
    private fun known(w: String) = areaOf(w) != null
    /** Hyphen or space: "high heels" and "high-heels" are the same word. */
    private fun words(text: String): List<String> {
        val ws = text.lowercase().split(Regex("[^a-z-]+")).filter { it.isNotEmpty() }
        return ws.indices.flatMap { i -> listOfNotNull(ws.getOrNull(i + 1)?.let { "${ws[i]}-$it" }, ws[i]) }
    }
    private fun clothingWord(w: String): String? {
        if (known(w)) return w
        val one = w.removeSuffix("s")
        if (known(one)) return one
        return null
    }
    private val GENERIC = setOf("clothes", "clothing", "outfit")
    /** The clothing word in the text ("gown", "tunic"), or null. A plain word like "clothes" is returned only when no other is there. */
    fun garmentNoun(text: String): String? {
        var generic: String? = null
        for (w in words(text)) {
            val k = clothingWord(w) ?: continue
            if (k in GENERIC) { generic = generic ?: k; continue }
            return k
        }
        return generic
    }
    /**
     * True when the edit swaps one kind of clothing for another kind (trousers and tunic -> a gown), not a new color or
     * material for the same piece. [target] is what is changed, [paint] is what it becomes.
     */
    fun isOutfitChange(target: String, paint: String): Boolean {
        val to = garmentNoun(paint) ?: return false
        if (to in GENERIC) return false
        val from = garmentNoun(target) ?: return false
        return from != to
    }

    /** The widest body area of the clothing words in the text: whole when any word is a whole-body piece, or when a top and a bottom are both named. */
    fun widestGarment(text: String): Garment? {
        var up = false; var low = false; var other: Garment? = null
        for (w in words(text)) {
            val k = clothingWord(w) ?: continue
            when (val g = areaOf(k)) {
                Garment.FULL -> if (k !in GENERIC) return Garment.FULL
                Garment.TWO -> return Garment.TWO
                Garment.UPPER -> up = true
                Garment.LOWER -> low = true
                else -> other = other ?: g
            }
        }
        return if (up && low) Garment.FULL else if (up) Garment.UPPER else if (low) Garment.LOWER else other
    }

    /** Which body area a piece of clothing named in the text covers (the first clothing word wins), or null. */
    fun garmentOf(text: String): Garment? {
        for (w in words(text)) { val k = clothingWord(w) ?: continue; return areaOf(k) }
        return null
    }
    private val CLOTHES get() = UPPER + LOWER + FULL + TWO + FEET + WAIST + HANDS + HEAD + NECK
    /** Outer layers: when taken off, something is usually under them. */
    private val OUTER = setOf("jacket", "coat", "hoodie", "cardigan", "blazer", "vest", "sweater", "sweatshirt", "cape", "cloak", "armor", "armour")
    private val HAIR = setOf("hair", "hairstyle", "haircut", "beard")
    private val FACE = setOf("face", "expression", "smile", "eyes")
    private val POSSESSIVE = setOf("her", "his", "their", "my", "your")
    val BODY = setOf("arm", "arms", "forearm", "wrist", "hand", "hands", "leg", "legs", "knee", "ankle", "foot", "feet", "face", "cheek", "forehead",
        "neck", "head", "shoulder", "shoulders", "chest", "back", "belly", "stomach", "finger", "fingers", "thigh", "shin", "nose", "chin", "lip", "lips", "skin")
    /** Things worn on the body: taken off, the body under them is painted. */
    val ON_BODY = setOf("cast", "bandage", "bandages", "brace", "splint", "sling", "wrap", "tattoo", "tattoos", "bruise", "scar", "cut", "wound",
        "watch", "bracelet", "glove", "gloves", "ring", "glasses", "sunglasses", "goggles", "mask", "hat", "cap", "helmet", "hood", "necklace", "piercing", "band-aid", "bandaid")
    private val REMOVE_VERBS = listOf("remove", "delete", "erase", "get rid of", "take out", "take away", "cut out", "eliminate", "hide")
    private val ORD = mapOf("first" to 1, "1st" to 1, "second" to 2, "2nd" to 2, "third" to 3, "3rd" to 3, "fourth" to 4, "4th" to 4, "fifth" to 5, "5th" to 5)

    fun parse(raw: String): Edit {
        val t = " " + raw.lowercase().replace(Regex("[^a-z0-9' -]"), " ").replace(Regex("\\s+"), " ").trim() + " "
        // "replace the cast" with no "with …" says nothing about the new thing: it is taken out (2.5)
        val bareReplace = Regex("^ (?:please )?(?:replace|swap out) ").containsMatchIn(t) && !Regex(" (?:with|by|for|into|to) ").containsMatchIn(t)
        val action = if (bareReplace || REMOVE_VERBS.any { t.contains(" $it ") }) Action.REMOVE else Action.REPAINT
        val words = t.trim().split(' ').map { it.removeSuffix("'s").removeSuffix("s'") }

        // 2.4: "remove the cast on her arm": "her" before a noun only says whose it is; the thing is "cast", on her arm.
        val bodyPart = Regex(" (?:on|from|off|around) (?:her|his|their|the|my) (?:left |right )?([a-z]+) ").find(t)?.groupValues?.get(1)?.takeIf { it in BODY }
        val owned = HashSet<Int>()
        words.forEachIndexed { i, w -> if (w in POSSESSIVE && i + 1 < words.size && words[i + 1] !in setOf("", "and", "please", "a", "an", "the", "some", "to", "into", "look", "be")) owned.add(i) }
        val ownedOnly = owned.isNotEmpty() && words.indices.none { it !in owned && words[it] in PERSON_WORDS }
        // target object
        var classes = emptySet<Int>(); var targetWord = ""
        for ((i, w) in words.withIndex()) {
            if (i in owned) continue
            if (bodyPart != null && w == bodyPart) continue
            if (w in PERSON_WORDS) { classes = setOf(0); targetWord = w; break }
            val name = SYNONYMS[w] ?: w
            val idx = COCO.indexOf(name).takeIf { it >= 0 } ?: COCO.indexOf(name.removeSuffix("s"))
            if (idx >= 0) { classes = setOf(idx); targetWord = w; break }
        }
        // two-word COCO names ("teddy bear", "potted plant")
        if (classes.isEmpty()) COCO.forEachIndexed { i, n -> if (n.contains(' ') && t.contains(" $n ")) { classes = setOf(i); targetWord = n } }

        // a possessive with no other noun ("make her hair red", "remove her jacket") still means that person
        val ownerWord = owned.firstOrNull()?.let { words[it] }
        val partWord = words.firstOrNull { it in CLOTHES } ?: words.firstOrNull { it in HAIR } ?: words.firstOrNull { it in FACE } ?: ""
        val part = when (partWord) {
            in CLOTHES -> Part.CLOTHES
            in HAIR -> Part.HAIR
            in FACE -> Part.FACE
            else -> Part.WHOLE
        }
        val garment = if (partWord in CLOTHES) areaOf(partWord) else null
        if (classes.isEmpty() && part != Part.WHOLE) { classes = setOf(0); targetWord = ownerWord ?: "person" }

        // position
        var pos: String? = null
        val ordM = Regex("(first|1st|second|2nd|third|3rd|fourth|4th|fifth|5th)( one)?( person| man| woman| guy| girl| from)?( the)? (right|left)?").find(t)
        if (ordM != null) {
            val n = ORD[ordM.groupValues[1]] ?: 1
            pos = if (ordM.groupValues[5] == "right" || t.contains("from the right") || t.contains("from right")) "rn:$n" else "n:$n"
        }
        if (pos == null) pos = when {
            Regex(" (on the |at the |to the )?(far )?left(most)? ").containsMatchIn(t) -> "left"
            Regex(" (on the |at the |to the )?(far )?right(most)? ").containsMatchIn(t) -> "right"
            Regex(" (middle|center|centre) ").containsMatchIn(t) -> "middle"
            Regex(" (top|upper) ").containsMatchIn(t) -> "top"
            Regex(" (bottom|lower) ").containsMatchIn(t) -> "bottom"
            Regex(" (tallest) ").containsMatchIn(t) -> "tallest"
            Regex(" (shortest) ").containsMatchIn(t) -> "shortest"
            Regex(" (biggest|largest|closest|nearest|front|foreground) ").containsMatchIn(t) -> "biggest"
            // 2.14: "at the back", "behind", "far", "in the distance": the farthest one (smallest)
            Regex(" (smallest|tiny|farthest|furthest|background|at the back|in the back|in back|behind (?:the others|everyone|them)|far away|far off|in the distance|distant) ").containsMatchIn(t) -> "smallest"
            else -> null
        }

        // "remove the second from the right": a position with no noun means a person
        if (classes.isEmpty() && pos != null && (pos.startsWith("n:") || pos.startsWith("rn:"))) { classes = setOf(0); targetWord = "person" }
        // not a known object ("the sky"): keep the word so the text still reads right; the UI asks for a tap
        if (targetWord.isEmpty()) targetWord = Regex(" (?:the|my|his|her|their|that|this|a) ([a-z]+) ").find(t)?.groupValues?.get(1)?.takeIf { it != bodyPart } ?: ""
        // only a possessive and nothing else to find ("remove her"): the person
        if (targetWord.isEmpty() && ownedOnly && ownerWord != null) { classes = setOf(0); targetWord = ownerWord }
        // taking a thing off a body part (a cast, a bandage, a tattoo): the skin under it is painted, not the person removed
        // 2.5: also "remove her cast, show her normal arm" (body part later in the text) and "remove her cast" (a thing she wears)
        val anyBody = bodyPart ?: words.firstOrNull { it in BODY }
        val worn = targetWord in ON_BODY || ownerWord != null
        if (action == Action.REMOVE && part == Part.WHOLE && targetWord.isNotEmpty() && targetWord !in PERSON_WORDS && classes.isEmpty() &&
            (anyBody != null || worn)) {
            val under = when (targetWord) {
                "glasses", "sunglasses", "goggles", "mask" -> "natural face and eyes"
                "hat", "cap", "helmet", "hood" -> "natural hair"
                else -> "bare ${anyBody ?: "skin"}, natural skin"
            }
            return Edit(Action.REPAINT, emptySet(), targetWord, null, Part.WHOLE, "$under, same pose", "", null)
        }

        // what to paint
        val stop = setOf("the", "a", "an", "on", "left", "right", "middle", "one", "please", "some")
        val anchor = partWord.ifBlank { targetWord }
        var newText = ""
        if (action == Action.REPAINT) {
            val m = Regex(" (?:into|to be|to|with|as|wearing) (.+)$").find(" " + t.substringAfter(" $anchor ", t.substringAfter(" $targetWord ", t)))
            val give = Regex(" give (?:the |him |her |them )?(?:[a-z]+ )*?(?:a |an )?(.+)$").find(t)
            newText = when {
                t.contains(" give ") && give != null -> {
                    val what = (if (t.contains(" $targetWord ")) t.substringAfter(" $targetWord ") else give.groupValues[1]).trim()
                        .split(' ').filter { it !in stop }.joinToString(" ")
                    "$targetWord wearing $what".trim()
                }
                m != null -> {
                    val got = m.groupValues[1].trim()
                    val gw = got.split(' ').filter { it.isNotBlank() }
                    // "change his jacket to red" -> "red jacket"; "turn her shirt into a bikini" -> "bikini"
                    if (partWord.isNotBlank() && gw.firstOrNull() !in setOf("a", "an", "some") && gw.size <= 2 && gw.none { it in CLOTHES || it in HAIR })
                        (gw + partWord).joinToString(" ") else got
                }
                else -> {
                    val after = t.substringAfter(" $anchor ", "").trim().split(' ').filter { it.isNotBlank() }
                    if (after.firstOrNull() in setOf("a", "an", "some")) {
                        // "make her shirt a bikini" -> "bikini" (the new thing replaces the old)
                        after.drop(1).filter { it !in stop }.joinToString(" ")
                    } else {
                        // "make her dress red" -> "red dress"; "make the car blue" -> "blue car"
                        val noun = partWord.ifBlank { targetWord }
                        val adjs = after.filter { it !in stop && it != noun && it !in CLOTHES && it !in HAIR }
                        (adjs + noun).joinToString(" ").trim()
                    }
                }
            }
            newText = newText.removePrefix("a ").removePrefix("an ").trim().let { if (it.isNotBlank()) it else raw.trim() }
        } else if (part == Part.CLOTHES && partWord in OUTER) {
            // "remove her jacket": suggest what is usually under it; the user can change it
            newText = "plain t-shirt"
        }
        return Edit(action, classes, targetWord, pos, part, newText, partWord, garment)
    }

    data class Box(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val score: Float, val cls: Int) {
        val cx get() = (x1 + x2) / 2; val cy get() = (y1 + y2) / 2; val area get() = (x2 - x1) * (y2 - y1)
    }

    /** Picks the target among detections. Null when several match and the instruction doesn't say which. */
    fun pick(edit: Edit, dets: List<Box>): Pair<Box?, List<Box>> {
        val c = dets.filter { it.cls in edit.classes }.sortedBy { it.cx }
        if (c.isEmpty()) return null to emptyList()
        if (c.size == 1) return c[0] to c
        val p = edit.position ?: return null to c
        val chosen = when {
            p.startsWith("n:") -> c.getOrNull(p.substringAfter(':').toInt() - 1)
            p.startsWith("rn:") -> c.getOrNull(c.size - p.substringAfter(':').toInt())
            p == "left" -> c.first()
            p == "right" -> c.last()
            p == "middle" -> c.minByOrNull { kotlin.math.abs(it.cx - (c.first().x1 + c.last().x2) / 2) }
            p == "top" -> c.minByOrNull { it.cy }
            p == "bottom" -> c.maxByOrNull { it.cy }
            p == "tallest" -> c.maxByOrNull { it.y2 - it.y1 }
            p == "shortest" -> c.minByOrNull { it.y2 - it.y1 }
            p == "biggest" -> c.maxByOrNull { it.area }
            p == "smallest" -> c.minByOrNull { it.area }
            else -> null
        }
        return chosen to c
    }
}
