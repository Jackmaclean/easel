package io.github.xororz.localdream.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Easel styles ("style lock"): a saved look = LoRAs + prompt prefix/suffix +
 * negative prompt + optional model and settings. Used by Claude jobs
 * (style=name) and in the app (active style). The basic prompt enhancer
 * also lives here; it only runs when the user switches it on.
 */
object EaselStyles {
    private const val PREFS = "easel_styles"
    private const val KEY_STYLES = "styles"
    private const val KEY_ACTIVE = "active"
    private const val KEY_ENHANCE = "enhance"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(c: Context): JSONObject = try {
        JSONObject(prefs(c).getString(KEY_STYLES, "{}") ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    fun names(c: Context): List<String> = all(c).keys().asSequence().toList().sorted()

    fun get(c: Context, name: String): JSONObject? {
        val a = all(c)
        val key = a.keys().asSequence().firstOrNull { it.equals(name, true) } ?: return null
        return a.getJSONObject(key)
    }

    fun save(c: Context, name: String, style: JSONObject) {
        val a = all(c)
        a.put(name, style)
        prefs(c).edit().putString(KEY_STYLES, a.toString()).apply()
    }

    fun delete(c: Context, name: String) {
        val a = all(c)
        a.remove(name)
        prefs(c).edit().putString(KEY_STYLES, a.toString()).apply()
        if (active(c) == name) setActive(c, null)
    }

    fun active(c: Context): String? = prefs(c).getString(KEY_ACTIVE, null)
    fun setActive(c: Context, name: String?) = prefs(c).edit().putString(KEY_ACTIVE, name).apply()

    fun enhance(c: Context) = prefs(c).getBoolean(KEY_ENHANCE, false)
    fun setEnhance(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_ENHANCE, on).apply()

    /**
     * 2.34: a style for painting only a PART of a picture (an edit, a face): only the words that name the look ("digital painting"). Its other
     * words ("full body", "large wings", "icon of"), its LoRAs and its negative are for whole pictures and would spoil a small area.
     */
    fun partOf(style: JSONObject?): JSONObject? {
        if (style == null) return null
        val look = io.github.xororz.localdream.service.EaselStoryEngine.lookPhrases(style.optString("prefix")).take(2).joinToString(", ")
        return JSONObject().put("prefix", look)
    }

    /** prefix + prompt + suffix, without doubled commas. */
    fun wrap(prompt: String, style: JSONObject?): String {
        if (style == null) return prompt
        return listOf(style.optString("prefix"), prompt, style.optString("suffix"))
            .map { it.trim().trim(',') }.filter { it.isNotEmpty() }.joinToString(", ")
    }

    fun negative(neg: String, style: JSONObject?): String {
        val sn = style?.optString("negative").orEmpty().trim()
        return if (sn.isEmpty()) neg else listOf(neg.trim().trim(','), sn).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /**
     * Basic offline enhancer (only when switched on): tidies the prompt,
     * removes duplicate tags, adds the trigger tags of LoRAs in use, and adds
     * generic quality tags only if the prompt has none.
     */
    fun enhancePrompt(prompt: String, loraTriggers: List<String>): String {
        val tags = prompt.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (t in tags) if (seen.add(t.lowercase())) out.add(t)
        for (t in loraTriggers) if (t.isNotBlank() && seen.add(t.lowercase())) out.add(0, t)
        val quality = listOf("masterpiece", "best quality", "high quality", "highly detailed")
        if (out.none { o -> quality.any { o.lowercase().contains(it) } }) {
            out.add(0, "best quality")
            out.add(0, "masterpiece")
        }
        return out.joinToString(", ")
    }

    // ------------------------------------------------------------------
    // Enhance (negative side): prompt topics -> common SD 1.5 faults.
    // A guard fires when the prompt has one of its words AND (if set) one of
    // its "needs" words, so "cat holding a fish" never gets hand fixes.
    private class Guard(val words: List<String>, val faults: List<String>, val needs: List<String>? = null)

    private fun w(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private val PERSON = w(
        "woman, women, man, men, girl, girls, boy, boys, person, people, lady, ladies, gentleman, guy, child, children, " +
            "kid, kids, teen, adult, elderly, old man, old woman, grandma, grandpa, mother, father, mom, dad, wife, husband, " +
            "bride, groom, couple, family, friends, crowd, portrait, face, selfie, model, actor, actress, singer, dancer, " +
            "athlete, warrior, knight, soldier, wizard, witch, sorcerer, mage, princess, prince, queen, king, nurse, doctor, " +
            "chef, farmer, worker, student, teacher, adventurer, character, hero, heroine, villain, cowboy, pirate, ninja, " +
            "samurai, viking, monk, priest, nun, elf, dwarf, mermaid, vampire, zombie, cyborg, astronaut, detective, " +
            "1girl, 1boy, 2girls, 2boys, solo, he, she, his, her, someone, human, humans",
    )
    private val ANIMAL = w(
        "cat, cats, kitten, dog, dogs, puppy, horse, pony, cow, pig, sheep, goat, fox, wolf, bear, lion, tiger, leopard, " +
            "cheetah, deer, rabbit, bunny, mouse, rat, squirrel, raccoon, monkey, gorilla, elephant, giraffe, zebra, camel, " +
            "kangaroo, panda, koala, otter, seal, animal, animals, pet, creature, beast",
    )

    private val GUARDS: List<Guard> = listOf(
        // people
        Guard(PERSON, w("deformed face, asymmetric face, bad anatomy, poorly drawn face, disfigured")),
        Guard(
            w(
                "crying, cry, sobbing, weeping, tears, teary, screaming, scream, shouting, yelling, howling, laughing, " +
                    "laugh, grinning, grin, smiling, smile, smirking, smirk, frowning, frown, scowling, scowl, angry, anger, " +
                    "furious, rage, enraged, mad, shocked, shock, surprised, astonished, amazed, stunned, scared, terrified, " +
                    "afraid, fear, fearful, horrified, horror, panic, disgusted, disgust, sad, sadness, sorrow, grief, " +
                    "mourning, depressed, gloomy, happy, joyful, joy, excited, ecstatic, cheerful, pouting, pout, sneering, " +
                    "sneer, winking, wink, blushing, blush, embarrassed, shy, confused, puzzled, worried, anxious, nervous, " +
                    "bored, tired, exhausted, sleepy, yawning, drowsy, crazed, maniacal, insane, pain, painful, hurt, grimace, " +
                    "grimacing, wincing, gasping, gasp, open mouth, tongue out, biting lip, determined, serious, stern, smug, " +
                    "proud, confident, menacing, evil grin, sinister, longing, dreamy, pensive, thoughtful, curious, " +
                    "expression, emotional, emotion, upset, distressed, desperate, hopeful, relieved, lonely",
            ),
            w("distorted mouth, exaggerated expression, deformed lips, gaunt, hollow cheeks, sunken eyes, uncanny"),
            needs = PERSON,
        ),
        Guard(w("smile, smiling, grin, grinning, teeth, laughing, laugh, open mouth, screaming, mouth"), w("extra teeth, malformed teeth, deformed mouth"), needs = PERSON),
        Guard(w("eyes, eye, gaze, staring, looking at viewer, glance, eyelashes, pupils, close-up, closeup, portrait, face"), w("cross-eyed, asymmetric eyes, deformed pupils, lazy eye")),
        Guard(
            w("hand, hands, holding, holds, grip, gripping, waving, pointing, fingers, finger, fist, clapping, handshake, gloves, ring, rings, praying, peace sign, thumbs up, hugging, reaching, touching"),
            w("bad hands, extra fingers, fused fingers, missing fingers, extra hands, malformed hands"),
            needs = PERSON,
        ),
        Guard(
            w("full body, standing, walking, running, sitting, kneeling, lying, dancing, jumping, pose, posing, fighting, crouching, leaning, stretching, yoga, action, from behind, legs, feet, barefoot"),
            w("extra limbs, extra legs, extra arms, missing legs, long neck, disproportionate body, cropped feet, malformed limbs"),
            needs = PERSON,
        ),
        Guard(w("couple, group, crowd, two people, three people, friends, family, team, 2girls, 2boys, together, party, audience"), w("merged bodies, fused bodies, extra heads, duplicate face, clones"), needs = PERSON),
        Guard(w("hair, hairstyle, braid, ponytail, bangs, curly, long hair, short hair"), w("bad hair, merged hair, floating hair strands"), needs = PERSON),
        Guard(w("dress, shirt, jacket, coat, armor, armour, uniform, suit, robe, cloak, hoodie, clothes, outfit, costume, gown, hat, helmet, boots"), w("mismatched clothing, extra sleeves, malformed clothing, armor clipping"), needs = PERSON),
        // animals and creatures
        Guard(ANIMAL, w("extra legs, extra tails, mutated paws, deformed animal, extra heads, missing legs, malformed body")),
        Guard(w("bird, birds, eagle, owl, parrot, crow, raven, hawk, dove, swan, duck, chicken, penguin, wings, winged, angel, fairy, butterfly, bat"), w("extra wings, deformed wings, malformed feathers, extra heads")),
        Guard(w("fish, shark, whale, dolphin, octopus, squid, jellyfish, turtle, crab, lobster, seahorse, coral"), w("extra fins, malformed fins, deformed fish, extra tentacles")),
        Guard(w("spider, insect, bug, ant, bee, beetle, dragonfly, scorpion, mantis"), w("wrong number of legs, malformed insect, extra legs")),
        Guard(w("dragon, monster, demon, beast, griffin, unicorn, phoenix, kraken, hydra, golem, dinosaur, t-rex, werewolf"), w("extra heads, malformed wings, extra limbs, messy anatomy")),
        Guard(w("robot, mech, android, cyborg, machine, droid, automaton, exosuit"), w("melted metal, broken symmetry, malformed joints, messy mechanical details")),
        // places and things
        Guard(w("building, buildings, house, home, architecture, interior, room, bedroom, kitchen, bathroom, office, castle, tower, temple, church, cathedral, palace, bridge, skyscraper, cabin, hall, library, shop, cafe, restaurant"), w("warped lines, distorted perspective, crooked walls, melting structure, impossible architecture")),
        Guard(w("city, street, town, village, alley, market, cityscape, skyline, downtown, road"), w("warped buildings, distorted perspective, garbled signs, melting cars")),
        Guard(w("landscape, mountain, mountains, forest, woods, jungle, beach, ocean, sea, sky, field, meadow, lake, river, desert, valley, canyon, waterfall, island, scenery, sunset, sunrise, clouds, snow, nature"), w("oversaturated, washed out, muddy colors, flat lighting, blurry background")),
        Guard(w("water, reflection, reflections, mirror, lake, pond, puddle, glass, window, rain"), w("wrong reflection, distorted reflection, warped glass")),
        Guard(w("flower, flowers, rose, roses, tulip, plant, plants, tree, trees, leaves, garden, bouquet, bloom, blossom"), w("deformed petals, malformed leaves, merged flowers")),
        Guard(w("car, cars, truck, vehicle, motorcycle, bike, bicycle, bus, plane, airplane, jet, helicopter, ship, boat, train, tank, spaceship, spacecraft"), w("deformed wheels, asymmetric wheels, warped body, melted vehicle, extra wheels")),
        Guard(w("sword, swords, blade, knife, dagger, axe, spear, bow, arrow, gun, rifle, pistol, shield, staff, wand, weapon, weapons, hammer"), w("bent blade, broken weapon, extra blades, malformed weapon, floating weapon")),
        Guard(w("guitar, piano, violin, drum, drums, flute, saxophone, trumpet, instrument, microphone"), w("extra strings, deformed instrument, malformed keys")),
        Guard(w("chair, table, sofa, couch, bed, desk, shelf, furniture, lamp"), w("warped furniture, extra legs on furniture, floating furniture")),
        Guard(w("food, dish, meal, cake, pizza, burger, sushi, bread, fruit, soup, dessert, breakfast, cookie, pie"), w("unappetizing, plastic look, deformed food, melted food")),
        Guard(w("drink, coffee, tea, wine, beer, cocktail, cup, mug, glass, bottle, potion"), w("distorted glass, malformed cup, floating liquid")),
        Guard(w("jewelry, necklace, earrings, ring, crown, tiara, bracelet, gem, gemstone, crystal, diamond"), w("melted jewelry, malformed gems, asymmetric jewelry")),
        // formats and styles
        Guard(w("icon, icons, logo, ui, button, buttons, sticker, badge, emblem, sprite, game asset, item, inventory, hud, interface"), w("text, letters, watermark, signature, cluttered background, multiple objects, cropped, blurry edges")),
        Guard(w("text, sign, signs, letters, writing, words, title, poster, banner, label, book cover"), w("misspelled, garbled text, unreadable letters")),
        Guard(w("texture, seamless, pattern, tile, tileable, wallpaper, material, surface"), w("seam, vignette, perspective, large objects, shadows, uneven lighting")),
        Guard(w("anime, manga, cartoon, chibi, comic, cel shading, toon"), w("poorly drawn face, deformed eyes, bad proportions, extra fingers, off-model")),
        Guard(w("photo, photograph, photography, realistic, photorealistic, raw photo, dslr, portrait photo, cinematic, film still"), w("cgi, 3d render, plastic skin, airbrushed, doll, cartoon, painting")),
        Guard(w("painting, oil painting, watercolor, illustration, concept art, sketch, drawing, digital art, artwork"), w("muddy colors, messy strokes, unfinished, smudged")),
        Guard(w("close-up, closeup, headshot, portrait, face"), w("cropped face, out of frame, cut off head")),
        Guard(w("night, dark, moonlight, neon, low light, candlelight, shadows"), w("noise, grainy, muddy shadows, underexposed")),
    )
    private val ALWAYS = w("lowres, blurry, jpeg artifacts, worst quality, low quality, watermark")

    private fun hasAny(p: String, words: List<String>) = words.any { k ->
        p.contains(" $k ") || p.contains(" ${k}s ") || p.contains(" ${k}es ")
    }

    /** The faults Enhance would add to the negative prompt (for display). */
    fun guardAdds(prompt: String, negative: String): List<String> {
        val p = " " + prompt.lowercase().replace(Regex("[^a-z0-9 -]"), " ").replace(Regex("\\s+"), " ") + " "
        val have = negative.lowercase()
        val add = LinkedHashSet<String>()
        for (g in GUARDS) {
            if (hasAny(p, g.words) && (g.needs == null || hasAny(p, g.needs))) add.addAll(g.faults)
        }
        add.addAll(ALWAYS)
        return add.filter { !have.contains(it) }
    }

    /** Enhance (negative side): adds the faults that fit the prompt's topics. */
    fun guardNegatives(prompt: String, negative: String): String {
        val missing = guardAdds(prompt, negative)
        if (missing.isEmpty()) return negative
        return listOf(negative.trim().trim(','), missing.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(", ")
    }

    fun styleJsonForCatalog(c: Context): JSONArray {
        val a = all(c)
        return JSONArray(a.keys().asSequence().map { k -> JSONObject(a.getJSONObject(k).toString()).put("name", k) }.toList())
    }
}
