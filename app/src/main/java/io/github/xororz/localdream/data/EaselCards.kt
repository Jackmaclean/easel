package io.github.xororz.localdream.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Auto mode.
 *  - A "card" for every model and LoRA: what it is good at, best settings, trigger words.
 *    Easel guesses a card from the file name; Geoffrey can edit each card in Models.
 *  - The planner reads the prompt, picks the model, up to 3 LoRAs and the settings, and explains why.
 *    It never changes the prompt text: trigger words are only suggested.
 */
object EaselCards {
    /** What a prompt or a card can be about. */
    val CATS = listOf(
        "photo", "portrait", "people", "anime", "semi-real", "painting", "fantasy", "landscape",
        "architecture", "interior", "creature", "vehicle", "armor", "ui", "hands", "detail", "ghibli",
        "isometric", "pixel", "map", "texture",
    )

    data class Card(
        val id: String,
        val kind: String,               // "model" or "lora"
        val cats: List<String>,
        val steps: Int = 0,             // 0 = keep the user's setting
        val cfg: Float = 0f,
        val scheduler: String = "",
        val weight: Float = 0.7f,       // LoRA weight
        val triggers: String = "",
        val notes: String = "",
        val guessed: Boolean = true,    // true = from the file name, not edited yet
        val title: String = "",         // 2.12: display name (the file name stays the id)
    ) {
        /** What the screen shows: the card's own name, else the built-in one, else the file name. */
        val shown: String get() = title.ifBlank { TITLES["$kind:$id"] ?: id }
        fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("cats", JSONArray(cats))
            .put("steps", steps).put("cfg", cfg.toDouble()).put("scheduler", scheduler).put("weight", weight.toDouble())
            .put("triggers", triggers).put("notes", notes).put("guessed", guessed).put("title", title)
    }

    /** 2.12: built-in display names (file names stay as ids). A card's own title, set on the phone, wins. */
    val TITLES: Map<String, String> = mapOf(
        "model:DreamShaperXL_Lightning" to "Painted fantasy (DreamShaper)",
        "model:JuggernautRagnarok_DMD2_XL" to "Realistic photo, all-round (Juggernaut)",
        "model:Lustify_Endgame_DMD2_XL" to "Realistic people, adult (Lustify)",
        "model:mopMix_LomoXL" to "Film photo of places (mopMix, no LoRAs)",
        "model:PMaster_Lightning_XL" to "Cinematic scenes (PMaster)",
        "model:PonyV6_Turbo_XL" to "Pony base: for Pony LoRAs",
        "model:RealVisXL_V5_Lightning" to "Realistic photo of people (RealVis)",
        "model:WaiIllustrious_XL" to "Anime and illustration (Wai)",
        "lora:Majestic-Fantasy-Architecture-V2_ponyXL_LOREVER" to "Fantasy castles and buildings (Pony)",
        "lora:ahegao_pony" to "Ahegao face (Pony)",
        "lora:autopsy_v2_pony" to "Autopsy, open body (Pony)",
        "lora:blood_pony" to "Blood and gore (Pony)",
        "lora:corpse_v2_pony" to "Dead body v2 (Pony, unchecked)",
        "lora:corpse_v3_pony" to "Dead body v3 (Pony)",
        "lora:corpse_v4_pony" to "Dead body v4 (Pony, unchecked)",
        "lora:creampie_pony" to "Creampie (Pony)",
        "lora:crying_xl" to "Crying and tears (slider)",
        "lora:cyber_ui_xl" to "Sci-fi screens and HUD",
        "lora:decapitation_v2_pony" to "Decapitation (Pony, unchecked)",
        "lora:detail_tweaker_xl" to "More detail",
        "lora:detail_xl" to "More detail (seems a copy of the one above)",
        "lora:detailed_pussy_pony" to "Female genital detail (Pony)",
        "lora:dmd2_speed_xl" to "Speed: few steps (plain SDXL only)",
        "lora:dnd_art_xl" to "D&D book art style",
        "lora:doggystyle_behind_sdxl" to "Sex position: from behind",
        "lora:epic_fantasy_xl" to "Epic fantasy heroes and armor",
        "lora:fabric_wrinkles_sdxl" to "Realistic cloth folds",
        "lora:face_detailer_xl" to "Sharper, detailed faces",
        "lora:fantasy_monsters_xl" to "Fantasy monsters",
        "lora:game_assets_xl" to "Game icons with round frames",
        "lora:ghibli_xl" to "Studio Ghibli look",
        "lora:hands_xl" to "Better hands (slider)",
        "lora:hanged_v5_pony" to "Hanging (anime XL, unchecked)",
        "lora:headshot_pony" to "Headshot wound (Pony, unchecked)",
        "lora:high_angle_pony" to "Camera from above (Pony)",
        "lora:horror_gore_sdxl" to "WRONG FILE: SD 1.5 anime character, won't work",
        "lora:hud_elements_xl" to "HUD rings and gauges",
        "lora:icons_xl" to "App and game icons",
        "lora:interiors_xl" to "Room interiors",
        "lora:isometric_xl" to "Isometric scenes",
        "lora:labiaplasty_innie_sdxl" to "Female genital shape (photoreal)",
        "lora:mating_press_pony" to "Sex position: mating press (Pony)",
        "lora:necro_v4_pony" to "Necro (Pony, unchecked)",
        "lora:nsfw_pov_all_in_one_mini" to "Adult POV scenes",
        "lora:nsfw_pov_mini" to "Adult POV scenes (seems a copy)",
        "lora:orgasm_face_pony" to "Character 'datmai', not an orgasm face (Pony)",
        "lora:pastel_gore_pony" to "Pastel-colored gore (Pony)",
        "lora:perfect_ass_slider_pony" to "Hip and butt size (slider, Pony)",
        "lora:pixel_art_xl" to "Pixel art",
        "lora:proper_hands_xl" to "Better hands",
        "lora:real_humans_xl" to "Ordinary real-looking people",
        "lora:real_penis_pony" to "Male genital detail (Pony)",
        "lora:rough_sex_pony" to "Rough sex, manga motion lines (Pony)",
        "lora:rpg_items_xl" to "RPG potions and items",
        "lora:ruined_orgasm_pony" to "Ruined orgasm (Pony)",
        "lora:show_pussy_side_pony" to "Explicit pose, lying on side (Pony)",
        "lora:slimy_fluid_illustrious" to "Slime and goo (Illustrious)",
        "lora:texture_topdown_xl" to "Top-down game textures",
        "lora:throat_slitting_pony" to "Throat cut (anime XL, unchecked)",
        "lora:uncensored_pony" to "Uncensored anatomy (Pony)",
        "lora:unrestricted_blood_gore" to "WRONG FILE: SD 1.5 gore, won't work",
        "lora:western_dragons_xl" to "Western dragons",
    )

    private fun file(c: Context) = File(c.filesDir, "easel_cards.json")
    private fun subjectsFile(c: Context) = File(c.filesDir, "easel_subjects.json")

    /** Geoffrey's own subjects: name -> prompt words that mean it. */
    fun customSubjects(c: Context): Map<String, List<String>> = runCatching {
        val o = JSONObject(subjectsFile(c).readText())
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it).lowercase().trim() }.filter { it.isNotEmpty() } } }
    }.getOrDefault(emptyMap())
    fun addSubject(c: Context, name: String, words: List<String>) {
        val n = name.trim().lowercase().replace(Regex("[^a-z0-9 -]"), "").take(24)
        if (n.isBlank() || n in CATS) return
        val o = runCatching { JSONObject(subjectsFile(c).readText()) }.getOrDefault(JSONObject())
        val ws = (words.map { it.trim().lowercase() } + n).filter { it.isNotEmpty() }.distinct()
        o.put(n, JSONArray(ws)); subjectsFile(c).writeText(o.toString(2))
        if (isWordList(n)) refreshWear(c)
    }
    fun removeSubject(c: Context, name: String) {
        val o = runCatching { JSONObject(subjectsFile(c).readText()) }.getOrDefault(JSONObject())
        o.remove(name); subjectsFile(c).writeText(o.toString(2))
        refreshWear(c)
    }
    /** 2.22/2.23: words added by Geoffrey, Claude or Grok. Clothing areas are subjects "wear-<area>",
     *  the other lists "words-<list>" (body, worn, people, same, hair, face, remove, acc-<area>). */
    val WEAR_AREAS = listOf("upper", "lower", "full", "two", "feet", "waist", "hands", "head", "neck")
    val WORD_LISTS = listOf("body", "worn", "people", "same", "hair", "face", "remove") + EaselIntent.ACC_AREAS.map { "acc-$it" }
    fun subjectName(list: String) = if (list in WEAR_AREAS) "wear-$list" else "words-$list"
    private fun isWordList(n: String) = n.startsWith("wear-") || n.startsWith("words-")
    fun refreshWear(c: Context) {
        val subs = customSubjects(c)
        EaselWords.extra = (WEAR_AREAS + WORD_LISTS).associateWith { l ->
            val n = subjectName(l)
            subs[n].orEmpty().filter { it != n }.map { w -> if (l == "remove") w.trim() else w.trim().replace(Regex(" *= *"), "=").replace(' ', '-') }.toSet()
        }
    }
    fun setWear(c: Context, list: String, words: List<String>) {
        val ws = words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (ws.isEmpty()) removeSubject(c, subjectName(list)) else { addSubject(c, subjectName(list), ws); refreshWear(c) }
    }
    fun wearWords(c: Context, list: String): List<String> = subjectName(list).let { n -> customSubjects(c)[n].orEmpty().filter { it != n } }
    fun allCats(c: Context): List<String> = CATS + customSubjects(c).keys.filter { !isWordList(it) }.sorted()

    fun hasSaved(c: Context, kind: String, id: String) = saved(c).has("$kind:$id")
    private fun saved(c: Context): JSONObject = runCatching { JSONObject(file(c).readText()) }.getOrDefault(JSONObject())

    private fun fromJson(o: JSONObject): Card {
        val a = o.optJSONArray("cats") ?: JSONArray()
        return Card(
            o.getString("id"), o.optString("kind", "model"), (0 until a.length()).map { a.getString(it) },
            o.optInt("steps", 0), o.optDouble("cfg", 0.0).toFloat(), o.optString("scheduler", ""),
            o.optDouble("weight", 0.7).toFloat(), o.optString("triggers", ""), o.optString("notes", ""), o.optBoolean("guessed", false), o.optString("title", ""),
        )
    }

    fun save(c: Context, card: Card) {
        val all = saved(c)
        all.put(card.kind + ":" + card.id, card.copy(guessed = false).toJson())
        file(c).writeText(all.toString(2))
    }

    fun reset(c: Context, kind: String, id: String) {
        val all = saved(c); all.remove("$kind:$id"); file(c).writeText(all.toString(2))
    }

    fun model(c: Context, id: String): Card =
        saved(c).optJSONObject("model:$id")?.let { fromJson(it) } ?: guessModel(id)

    fun lora(c: Context, name: String): Card =
        saved(c).optJSONObject("lora:$name")?.let { fromJson(it) } ?: guessLora(name)

    // ---------------------------------------------------------------- guesses from the file name

    private fun n(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    fun guessModel(id: String): Card {
        val k = n(id)
        fun c(cats: List<String>, steps: Int, cfg: Float, sch: String = "dpm_karras", notes: String = "") =
            Card(id, "model", cats, steps, cfg, sch, notes = notes)
        return when {
            "xsmerge" in k || ("architectural" in k && "lora" !in k) -> c(listOf("architecture", "interior", "photo"), 25, 7f, notes = "Buildings and rooms, photoreal")
            "prov8" in k || "pornmaster" in k -> c(emptyList(), 0, 0f, "", notes = "Adult model: Auto never picks it. Choose it yourself.")
            "realisticvision" in k || "realvis" in k -> c(listOf("photo", "portrait", "people"), 25, 5.5f, notes = "Photoreal people")
            "cyberrealistic" in k -> c(listOf("photo", "portrait", "people"), 25, 6f, notes = "Clean modern photoreal")
            "epicrealism" in k -> c(listOf("photo", "portrait", "people"), 25, 5.5f, notes = "Natural skin")
            "meina" in k -> c(listOf("anime", "people", "portrait"), 25, 7f, notes = "Anime")
            "darksushi" in k -> c(listOf("anime", "semi-real", "people"), 25, 7f, notes = "2.5D anime")
            "realcartoon" in k -> c(listOf("semi-real", "people", "fantasy"), 25, 7f, notes = "Semi-real game art")
            "cheese" in k || ("landscape" in k && "lora" !in k) -> c(listOf("landscape"), 25, 7f, notes = "Landscapes")
            "fantasyworld" in k -> c(listOf("fantasy", "landscape", "painting"), 25, 7f, notes = "Fantasy concept art")
            "revanimated" in k -> c(listOf("fantasy", "semi-real", "painting", "creature"), 25, 7f, notes = "Fantasy, game art")
            "dreamshaper" in k -> c(listOf("painting", "fantasy", "people", "landscape", "portrait", "creature"), 25, 7f, notes = "All-rounder")
            "uiicon" in k || "icon" in k -> c(listOf("ui"), 25, 7f, notes = "Icons")
            else -> c(listOf("painting", "people"), 0, 0f, "", notes = "Unknown model: edit this card")
        }
    }

    fun guessLora(name: String): Card {
        val k = n(name)
        fun c(cats: List<String>, w: Float, notes: String) = Card(name, "lora", cats, weight = w, notes = notes)
        fun t(cats: List<String>, w: Float, trig: String, notes: String) = Card(name, "lora", cats, weight = w, triggers = trig, notes = notes)
        return when {
            "flux" in k -> c(emptyList(), 0.7f, "Made for Flux: it does nothing here. Delete it.")
            k == "goodhands" -> t(listOf("hands"), 0.7f, "good hands", "Better hands")
            k == "detailedeyes" -> t(listOf("portrait", "people"), 0.5f, "", "Sharper eyes")
            k == "eyesfaceskin" -> t(listOf("portrait", "photo"), 0.5f, "", "Eyes, face and skin detail")
            k == "portraitlighting" -> t(listOf("portrait"), 0.6f, "", "Portrait light (above 0.8 can cause artifacts)")
            k == "fantasyarmors" -> t(listOf("armor"), 0.7f, "wearing MHmix", "Fantasy armor (keep at 0.8 or less)")
            k == "gameinterface" -> t(listOf("ui"), 0.7f, "game interface, game icon", "Game screens and UI")
            k == "ghiblistyle" -> t(listOf("ghibli"), 0.9f, "StdGBRedmAF", "Studio Ghibli look (only when the prompt says ghibli)")
            k == "silavracreatures" -> t(listOf("creature"), 0.7f, "silavra", "Creature design")
            k == "westerndragons" -> t(listOf("creature"), 0.8f, "dragon", "Western dragons")
            k == "widebodycars" -> t(listOf("vehicle"), 0.8f, "widebody sports car", "Widebody cars")
            k == "xsarchminimalist" -> t(listOf("architecture"), 0.75f, "architectural photography, building", "Minimalist architecture")
            k == "xsarchmoderninterior" -> t(listOf("interior"), 0.75f, "", "Modern interiors")
            "isometric" in k -> t(listOf("isometric"), 0.7f, "isometric_setting", "Isometric scenes")
            "pixelart" in k -> t(listOf("pixel"), 0.8f, "pixel art", "Pixel art")
            "citylora" in k -> t(listOf("map"), 0.7f, "citymap", "City maps")
            "ancientmap" in k -> t(listOf("map"), 0.8f, "klw ancientmap", "Old maps")
            "texgen" in k -> t(listOf("texture"), 0.8f, "texture", "Seamless textures")
            "rpgicons" in k || k == "ui1" || "guiactivity" in k -> c(listOf("ui"), 0.7f, "Game icons and UI")
            "noiseoffset" in k -> c(emptyList(), 0.5f, "Darker darks and brighter lights; add by hand when you want contrast")
            "lcm" in k -> c(emptyList(), 1f, "Speed LoRA: used by Fast, not by Auto")
            "detail" in k || "moredetails" in k -> c(listOf("detail"), 0.6f, "Adds fine detail")
            "hand" in k -> c(listOf("hands"), 0.7f, "Better hands")
            "eye" in k -> c(listOf("portrait"), 0.6f, "Better eyes")
            "skin" in k -> c(listOf("photo", "portrait"), 0.4f, "Skin detail")
            "light" in k -> c(listOf("portrait"), 0.6f, "Portrait light")
            "xsarch" in k || "architect" in k || "interior" in k -> c(listOf("architecture", "interior"), 0.75f, "Buildings and rooms")
            "armor" in k || "armour" in k -> c(listOf("armor"), 0.7f, "Fantasy armor")
            "dragon" in k -> c(listOf("creature"), 0.75f, "Dragons")
            "creature" in k || "monster" in k -> c(listOf("creature"), 0.7f, "Creatures")
            "widebody" in k || "car" in k -> c(listOf("vehicle"), 0.8f, "Cars")
            "ghibli" in k -> c(listOf("ghibli"), 0.9f, "Ghibli style (only when the prompt says ghibli)")
            "interface" in k || "gameui" in k || "uielement" in k -> c(listOf("ui"), 0.7f, "Game UI")
            "landscape" in k -> c(listOf("landscape"), 0.6f, "Landscapes")
            else -> c(emptyList(), 0.7f, "Unknown LoRA: edit this card so Auto can use it")
        }
    }

    // ---------------------------------------------------------------- reading the prompt

    private val KEYS = mapOf(
        "photo" to listOf("photo", "photograph", "realistic", "photoreal", "dslr", "35mm", "raw photo", "cinematic", "film grain", "8k"),
        "portrait" to listOf("portrait", "face", "headshot", "close-up", "closeup", "close up"),
        "people" to listOf("woman", "man", "girl", "boy", "person", "people", "lady", "guy", "warrior", "knight", "character", "soldier", "queen", "king", "wizard", "elf"),
        "anime" to listOf("anime", "manga", "chibi", "cel shaded", "cel-shaded", "waifu"),
        "semi-real" to listOf("2.5d", "semi-realistic", "semi realistic", "game art", "3d render", "stylized"),
        "painting" to listOf("painting", "oil painting", "watercolor", "watercolour", "illustration", "concept art", "artwork"),
        "fantasy" to listOf("fantasy", "dragon", "elf", "wizard", "magic", "castle", "sorcerer", "mythical", "dwarf", "orc", "fairy", "enchanted"),
        "landscape" to listOf("landscape", "mountain", "valley", "forest", "lake", "river", "ocean", "beach", "sunset", "scenery", "vista", "meadow", "desert", "waterfall", "canyon"),
        "architecture" to listOf("building", "house", "architecture", "city", "skyscraper", "temple", "cathedral", "villa", "facade", "street"),
        "interior" to listOf("room", "interior", "kitchen", "bedroom", "living room", "office", "bathroom"),
        "creature" to listOf("creature", "monster", "beast", "dragon", "demon", "golem"),
        "vehicle" to listOf("car", "truck", "vehicle", "motorcycle", "racecar", "race car", "spaceship"),
        "armor" to listOf("armor", "armour", "plate mail", "knight"),
        "ui" to listOf(" ui ", "button", "icon", "interface", "hud", "menu", "game ui", "banner", "app icon"),
        "hands" to listOf("hand", "hands", "holding", "fingers"),
        "ghibli" to listOf("ghibli"),
        "isometric" to listOf("isometric"),
        "pixel" to listOf("pixel art", "pixel", "8-bit", "16-bit", "sprite"),
        "map" to listOf("map", "city map", "world map", "dungeon map"),
        "texture" to listOf("texture", "seamless", "tileable"),
    )

    // ---------------------------------------------------------------- 2.3: which LoRAs fit which model

    /** Family of a model: pony, illustrious or sdxl. */
    fun modelFamily(id: String): String { val n = id.lowercase(); return when {
        "pony" in n -> "pony"; "illustrious" in n || n.startsWith("wai") || "noob" in n -> "illustrious"; else -> "sdxl" } }
    /** Family of a LoRA by its name: pony, illustrious or sdxl (plain SDXL LoRAs work on every SDXL model). */
    fun loraFamily(name: String): String { val n = name.lowercase(); return when {
        "pony" in n -> "pony"; "illustrious" in n || "noob" in n -> "illustrious"; else -> "sdxl" } }
    private val SPEED = Regex("lightning|turbo|hyper|dmd|lcm", RegexOption.IGNORE_CASE)
    /** A fast model or a speed LoRA, by its name. */
    fun isSpeed(name: String) = SPEED.containsMatchIn(name)
    /** Why a LoRA does not fit a model, or null when it fits. */
    fun misfit(lora: String, model: String): String? {
        val lf = loraFamily(lora); val mf = modelFamily(model)
        if (SPEED.containsMatchIn(lora) && SPEED.containsMatchIn(model)) return "the model is already a fast model; a speed LoRA on it gives burnt pictures"
        if (lf != "sdxl" && lf != mf) return "made for ${lf.replaceFirstChar { it.uppercase() }} models; on this model it does little or looks wrong"
        return null
    }
    /** A LoRA that only improves quality (detail, hands, faces): its card names no subject. */
    fun isImprover(card: Card) = card.cats.isNotEmpty() && card.cats.all { it in setOf("detail", "hands") }

    fun read(prompt: String, extra: Map<String, List<String>> = emptyMap()): Map<String, Int> {
        val t = " " + prompt.lowercase() + " "
        val out = HashMap<String, Int>()
        for ((cat, ws) in KEYS + extra) {
            val hits = ws.count { w -> if (w.startsWith(" ")) t.contains(w) else Regex("(^|[^a-z])" + Regex.escape(w) + "([^a-z]|$)").containsMatchIn(t) }
            if (hits > 0) out[cat] = hits
        }
        // anime words mean not a photo
        if ((out["anime"] ?: 0) > 0) out.remove("photo")
        return out
    }

    // ---------------------------------------------------------------- the plan

    data class Plan(
        val modelId: String,
        val modelName: String,
        val loras: List<Pair<String, Float>>,
        val steps: Int, val cfg: Float, val scheduler: String,
        val faceFix: Boolean,
        val triggers: List<String>,
        val why: List<String>,
        val subjects: List<String> = emptyList(),
        val tall: Boolean = false,   // full-body people: paint a tall picture so the face gets more pixels
        val yours: Set<String> = emptySet(),            // 2.3: the LoRAs you ticked yourself
        val modelScores: List<Pair<String, Float>> = emptyList(),   // 2.3: every model's fit for this prompt, best first
    )

    /**
     * [models]: (id, name) of usable picture models (no inpainting models). [current]: the model in use,
     * kept when nothing fits better. [loras]: installed LoRA names.
     */
    fun plan(c: Context, prompt: String, models: List<Pair<String, String>>, current: String,
             loras: List<String>, steps0: Int, cfg0: Float, sch0: String, ticked: Map<String, Float> = emptyMap()): Plan? {
        if (models.isEmpty()) return null
        val want = read(prompt, customSubjects(c).filterKeys { !isWordList(it) }).toMutableMap()
        val styles = setOf("photo", "anime", "painting", "semi-real", "pixel", "ghibli")
        // no look named: pictures of people default to realistic (Geoffrey's usual wish)
        var implied: String? = null
        if (want.keys.none { it in styles } && ("people" in want || "portrait" in want)) { implied = "photo"; want["photo"] = 1 }
        val why = ArrayList<String>()
        if (want.isEmpty()) why.add("The prompt names no clear subject, so Easel keeps your model.")
        else why.add("The prompt is about: " + want.keys.sortedByDescending { want[it] }.joinToString(", "))

        // model: most matching subjects wins; the current model wins a tie
        val scored = models.map { (id, name) ->
            val card = model(c, id)
            var s = 0f
            // the look you ask for (realistic, anime, painted...) counts most; a model with a different look loses points
            for ((cat, hits) in want) if (cat in card.cats) s += (if (cat == implied) 1.5f else if (cat in styles) 2.5f else 1f) + 0.25f * (hits - 1)
            val askedStyles = want.keys.filter { it in styles }
            if (askedStyles.isNotEmpty() && askedStyles.none { it in card.cats } && card.cats.any { it in styles }) s -= 1.5f
            // a model that is only for one thing (landscapes, icons) should not win a portrait
            val off = card.cats.size <= 2 && want.isNotEmpty() && want.keys.none { it in card.cats }
            if (off) s -= 1f
            if (id == current) s += 0.15f   // only breaks an exact tie
            if (!card.guessed) s += 0.1f
            s += 0.8f * EaselLearn.score(c, "model", want.keys, id)   // learned from corrections
            Triple(id, name, s)
        }
        val best = scored.maxByOrNull { it.third }!!
        val card = model(c, best.first)
        why.add("Model: ${best.second}" + (card.notes.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""))

        // LoRAs. 2.3: the LoRAs you ticked come first and stay (a misfit gets a warning, it is not removed). Then up to
        // 3 suggestions in all, each one fitting the model's family, and each about a subject of the prompt, named by its
        // own trigger words, or a pure improver (detail / hands only). A concept LoRA is never added as "detail".
        val picks = ArrayList<Pair<String, Float>>()
        val trig = ArrayList<String>()
        val pl = prompt.lowercase()
        for ((n, w) in ticked) if (n in loras) {
            picks.add(n to w)
            lora(c, n).triggers.split(',').map { it.trim().trim('[', ']', '"') }.filter { it.isNotEmpty() && !pl.contains(it.lowercase()) }.forEach { trig.add(it) }
            misfit(n, best.first)?.let { why.add("Your LoRA $n: $it") }
        }
        val learnedL = loras.associateWith { EaselLearn.score(c, "lora", want.keys, it) }
        fun triggerHit(l: Card) = l.triggers.split(',').map { it.trim().trim('[', ']', '"').lowercase() }.any { it.length >= 4 && Regex("(^|[^a-z])" + Regex.escape(it) + "([^a-z]|$)").containsMatchIn(pl) }
        val loraCards = loras.map { lora(c, it) }.filter {
            it.id !in ticked && misfit(it.id, best.first) == null &&
                (it.cats.isNotEmpty() || triggerHit(it) || (learnedL[it.id] ?: 0f) >= 1f) && (learnedL[it.id] ?: 0f) > -1f
        }
        val people = "people" in want || "portrait" in want
        fun rank(l: Card): Int = when {
            triggerHit(l) -> 0                                                          // the prompt names it
            l.cats.any { it in want && it !in setOf("detail", "hands") } -> 0          // about the subject
            "hands" in l.cats && people && "anime" !in want -> 1                       // people: better hands
            isImprover(l) -> 2
            else -> 3
        }
        for (lc in loraCards.sortedWith(compareBy<Card>({ rank(it) }, { l -> -l.cats.sumOf { want[it] ?: 0 } }))) {
            if (picks.size >= maxOf(3, ticked.size)) break
            val match = triggerHit(lc) || lc.cats.any { it in want && it !in setOf("detail", "hands") } || (learnedL[lc.id] ?: 0f) >= 1f ||
                (isImprover(lc) && "hands" in lc.cats && people && "anime" !in want && "ui" !in want) ||
                (isImprover(lc) && "detail" in lc.cats && want.keys.any { it in setOf("photo", "landscape", "fantasy", "portrait", "architecture") })
            if (!match) continue
            if (picks.any { lora(c, it.first).cats == lc.cats }) continue  // one per kind
            picks.add(lc.id to lc.weight)
            if (lc.triggers.isNotBlank()) lc.triggers.split(',').map { it.trim() }.filter { it.isNotEmpty() && !prompt.lowercase().contains(it.lowercase()) }.forEach { trig.add(it) }
        }
        if (picks.isNotEmpty()) why.add("LoRAs: " + picks.joinToString(", ") { "${it.first} ${"%.2f".format(it.second)}" })
        else why.add("No LoRA fits this prompt" + if (loras.isNotEmpty() && loraCards.isEmpty()) " (LoRA cards are empty: edit them in Models > LoRAs)" else "")

        val steps = if (card.steps > 0) card.steps else steps0
        val cfg = if (card.cfg > 0f) card.cfg else cfg0
        val sch = card.scheduler.ifBlank { sch0 }
        val face = ("people" in want || "portrait" in want) && "anime" !in want && "ui" !in want
        if (face) why.add("Face fix on: the picture has people")
        val tall = ("people" in want || "portrait" in want) && Regex("full[ -]?body|whole body|standing|stands|tall|legs|head to toe|full length", RegexOption.IGNORE_CASE).containsMatchIn(prompt)
        if (tall) why.add("Full body: tall picture (512×768) so the face gets more pixels")
        if (implied != null) why.add("No look named, so realistic (add painting, anime or 2.5D to change it)")
        if (EaselLearn.count(c) > 0) why.add("Uses what Easel learned from your corrections")
        return Plan(best.first, best.second, picks, steps, cfg, sch, face || tall, trig, why, want.keys.toList(), tall,
            yours = ticked.keys.filter { it in loras }.toSet(), modelScores = scored.sortedByDescending { it.third }.map { it.first to it.third })
    }

    /** The pick for an EDIT. [look]: the look of the picture ("photo", "painting", "anime", "pixel") or null when not known.
     *  The model follows the look of the picture, so the new part matches the rest. Without a look the current model stays.
     *  LoRAs: only those about a subject named in [text] (no detail or hands LoRA: a LoRA change costs minutes). */
    data class EditPick(val modelId: String, val modelName: String, val loras: Map<String, Float>, val steps: Int, val cfg: Float, val scheduler: String, val triggers: List<String>, val why: String)
    fun planEdit(c: Context, text: String, look: String?, models: List<Pair<String, String>>, current: String, loras: List<String>, steps0: Int, cfg0: Float, sch0: String): EditPick? {
        if (models.isEmpty()) return null
        val want = read(text, customSubjects(c).filterKeys { !isWordList(it) }).keys - setOf("detail", "hands")
        val styles = setOf("photo", "anime", "painting", "semi-real", "pixel", "ghibli")
        var id = current
        if (look != null && model(c, current).cats.let { look !in it }) {
            // another model has this look: the one that also knows most of the subjects wins
            models.filter { look in model(c, it.first).cats }.maxByOrNull { m -> model(c, m.first).cats.count { it in want } + (if (!model(c, m.first).guessed) 0.5f else 0f) }?.let { id = it.first }
        }
        val name = models.firstOrNull { it.first == id }?.second ?: id
        val card = model(c, id)
        val picks = LinkedHashMap<String, Float>(); val trig = ArrayList<String>()
        for (lc in loras.map { lora(c, it) }.sortedByDescending { l -> l.cats.count { it in want } }) {
            if (picks.size >= 2) break
            val subj = lc.cats.filter { it !in setOf("detail", "hands") && it !in styles }
            if (subj.none { it in want }) continue
            picks[lc.id] = lc.weight
            lc.triggers.split(',').map { it.trim() }.filter { it.isNotEmpty() && !text.lowercase().contains(it.lowercase()) }.forEach { trig.add(it) }
        }
        val why = "Edit model: $name" + (if (look != null) " (the picture looks like: $look)" else " (the model that is open stays)") +
            (if (picks.isNotEmpty()) ". LoRA: " + picks.keys.joinToString(", ") else ". No LoRA fits these words")
        return EditPick(id, name, picks, if (id != current && card.steps > 0) card.steps else steps0, if (id != current && card.cfg > 0f) card.cfg else cfg0,
            if (id != current) card.scheduler.ifBlank { sch0 } else sch0, trig, why)
    }

    // ---------------------------------------------------------------- link tools (Claude reads and writes cards)

    fun dump(c: Context): JSONObject {
        val models = JSONArray()
        Model.getModelsDir(c).listFiles()?.filter { it.isDirectory && !EaselModels.isInpaint(c, it.name) }?.sortedBy { it.name }?.forEach { d ->
            models.put(model(c, d.name).toJson())
        }
        val loras = JSONArray()
        LoraLibrary.names(c).sorted().forEach { loras.put(lora(c, it).toJson()) }
        val subs = JSONObject(); customSubjects(c).forEach { (k, v) -> subs.put(k, JSONArray(v)) }
        return JSONObject().put("subjects", JSONArray(CATS)).put("custom_subjects", subs).put("models", models).put("loras", loras)
    }

    fun setFromJson(c: Context, p: JSONObject): JSONObject {
        p.optJSONObject("new_subjects")?.let { ns ->
            ns.keys().forEach { k -> val a = ns.optJSONArray(k) ?: JSONArray(); addSubject(c, k, (0 until a.length()).map { a.getString(it) }) }
        }
        val kind = p.optString("kind", "model"); val id = p.getString("id")
        val old = if (kind == "lora") lora(c, id) else model(c, id)
        val cats = p.optJSONArray("cats")?.let { a -> (0 until a.length()).map { a.getString(it).lowercase().trim() } } ?: old.cats
        val known = allCats(c)
        val card = old.copy(
            cats = cats.filter { it in known },
            steps = if (p.has("steps")) p.optInt("steps") else old.steps,
            cfg = if (p.has("cfg")) p.optDouble("cfg").toFloat() else old.cfg,
            scheduler = if (p.has("scheduler")) p.optString("scheduler") else old.scheduler,
            weight = if (p.has("weight")) p.optDouble("weight").toFloat() else old.weight,
            triggers = if (p.has("triggers")) p.optString("triggers") else old.triggers,
            notes = if (p.has("notes")) p.optString("notes") else old.notes,
            title = if (p.has("title")) p.optString("title").trim().take(60) else old.title,
        )
        save(c, card)
        val unknown = cats.filter { it !in known }
        return JSONObject().put("saved", card.copy(guessed = false).toJson()).apply { if (unknown.isNotEmpty()) put("ignored_unknown_subjects", JSONArray(unknown)) }
    }
}
