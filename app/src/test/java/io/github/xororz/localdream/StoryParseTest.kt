package io.github.xororz.localdream

import io.github.xororz.localdream.service.EaselStoryEngine
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class StoryParseTest {
    @Test fun factCheckAnswers() {
        val n = "Coffey looks up at you and says, \"Welcome back.\" She pours you a drink and waits."
        assertNull(EaselStoryEngine.parseFactCheck("OK", n))
        assertNull(EaselStoryEngine.parseFactCheck("ok.", n))
        assertNull(EaselStoryEngine.parseFactCheck("BROKEN: Coffey is mute\n", n))       // no rewrite: keep the turn
        assertNull(EaselStoryEngine.parseFactCheck("BROKEN: Coffey is mute\nShe nods.", n)) // too short: keep the turn
        val r = EaselStoryEngine.parseFactCheck("BROKEN: Coffey is mute.\nCoffey looks up at you and signs a welcome with her hands. She pours you a drink and waits.", n)
        assertEquals("Coffey is mute", r!!.first)
        assertTrue(r.second.startsWith("Coffey looks up at you and signs"))
    }

    @Test fun parsesBadSmallModelAnswer() {
        val raw = """
CPU Group: [ 0 1 2 3 ], 820000 - 1950000
CPU Group: [ 7 ], 700000 - 3105000
(last_midr & (CPUINFO_ARM_MIDR_IMPLEMENTER_MASK | CPUINFO_ARM_MIDR_PART_MASK))=0x 4100d820 in _getInfoArm, 1250
RESULT: SUCCESS
PLACE: a ruined temple, dusk
The opening scene begins as your protagonist stumbles backward through the damp room. Dust drifts in the lamp light.

Two women step out of the smoke and look at you.
THE HERO WINS WHEN: You grasp the lamp and drain it.
CHOICES:
1. Ask who they are
2. Put the lamp down
3. Run for the stairs
SECRET: The lamp is cracked.
FOCUS: Amelia
PICTURE: ruined temple, Amelia stepping from green smoke, you holding a brass lamp, dusk light
NEW: Amelia = woman, 25, red hair, grey dress
CHANGED: PLAYER = woman, 35, torn khaki shirt
END: WIN
""".trimIndent()
        val o = EaselStoryEngine.parse(raw)
        println(o.toString(2))
        val n = o.getString("narrative")
        check(!n.contains("CPU") && !n.contains("_getInfoArm")) { "noise left" }
        check(!n.contains("WINS WHEN")) { "echo left" }
        check(n.startsWith("You stumble backward") && !n.contains("opening scene")) { "meta left: $n" }
        check(o.getJSONArray("choices").length() == 3)
        check(o.getJSONObject("changed").has("HERO"))
        check(o.getString("end") == "WIN")
    }

    @Test fun loraSkipWords() {
        val d = EaselStoryEngine.SKIP_LORA_WORDS
        check(EaselStoryEngine.skipByWords("eyes_face_skin", d))
        check(EaselStoryEngine.skipByWords("UI1", d))
        check(EaselStoryEngine.skipByWords("game_interface", d))
        check(EaselStoryEngine.skipByWords("GUI activity pop-up", d))
        check(!EaselStoryEngine.skipByWords("fantasy_armors", d))
        check(!EaselStoryEngine.skipByWords("ghibli_style", d))
        check(!EaselStoryEngine.skipByWords("western_dragons", d))
        check(EaselStoryEngine.skipByWords("CityLora10", "city"))
        check(!EaselStoryEngine.skipByWords("silavra_creatures", d))
    }

    @Test fun fullBodyAndAdults() {
        val w = JSONObject().put("style", "cgi").put("hero", "Rachel").put("hero_look", "woman, 35, khaki shirt")
            .put("cast", JSONObject().put("Amelia", "woman, 25, red hair").put("Twins", "identical twin girls, black hair"))
        val p1 = EaselStoryEngine.buildPrompt(w, "ruined temple, Amelia stepping from smoke, dusk", "Amelia")
        val p2 = EaselStoryEngine.buildPrompt(w, "two girls in smoke, temple", "scene")
        println(p1); println(p2)
        check(p1.contains("full body") && !p1.contains("portrait")) { p1 }
        check(p2.contains("two girls")) { "normal scenes are left alone: $p2" }
        // child safety only for sexual pictures
        check(EaselStoryEngine.safety("a family picnic, a little girl with a kite").second.not())
        val (sp, guard) = EaselStoryEngine.safety("naked woman, two girls, bedroom")
        check(guard && sp.contains("young women") && !sp.contains("girls")) { sp }
        var refused = false
        try { EaselStoryEngine.safety("nude, a teen on a bed") } catch (e: IllegalStateException) { refused = true }
        check(refused)
    }

    @Test fun safetyIsUserControlled() {
        val off = org.json.JSONObject().put("safety_mode", "off")
        assertEquals(false, EaselStoryEngine.safety("naked woman, two girls", off).second)
        val always = org.json.JSONObject().put("safety_mode", "always").put("safety_swap", false)
        val r = EaselStoryEngine.safety("a picnic with two girls", always)
        assertEquals(true, r.second); assertTrue(r.first.contains("two girls"))
        val trig = org.json.JSONObject().put("safety_triggers", "bikini")
        assertEquals(true, EaselStoryEngine.safety("woman in a bikini", trig).second)
        try { EaselStoryEngine.safety("nude, a teen", off); fail("must refuse") } catch (e: IllegalStateException) {}
    }

    @Test fun clothedForNonSexual() {
        // 1.55: off by default for adults, on only when the user turns it on; always on for scenes naming a child
        assertEquals("photo, a man in a city", EaselStoryEngine.clothed("photo, a man in a city"))
        val on = org.json.JSONObject().put("keep_clothed", true)
        assertEquals("photo, fully clothed, a man in a city", EaselStoryEngine.clothed("photo, a man in a city", on))
        val off = org.json.JSONObject().put("keep_clothed", false)
        assertEquals("photo, a man in a city", EaselStoryEngine.clothed("photo, a man in a city", off))
        assertTrue(EaselStoryEngine.clothed("photo, a family picnic with two kids", off).contains("fully clothed"))
        assertEquals("photo, nude woman", EaselStoryEngine.clothed("photo, nude woman"))
    }

    @Test fun editBoxAndRules() {
        val H = io.github.xororz.localdream.data.EaselHome
        // 0..1000 relative (what the vision model is asked for)
        val a = H.parseBox("""{"bbox_2d":[250, 100, 750, 900],"label":"coat"}""", 896, 672)!!
        assertEquals(0.25f, a[0], 0.001f); assertEquals(0.1f, a[1], 0.001f); assertEquals(0.75f, a[2], 0.001f); assertEquals(0.9f, a[3], 0.001f)
        // fractions, and corners in the wrong order
        val b = H.parseBox("bbox: [0.8, 0.6, 0.2, 0.1]", 896, 672)!!
        assertEquals(0.2f, b[0], 0.001f); assertEquals(0.1f, b[1], 0.001f)
        // pixels larger than 1000 are read against the sent size
        val c = H.parseBox("[100, 50, 1100, 600]", 1200, 800)!!
        assertEquals(1100f / 1200f, c[2], 0.001f); assertEquals(0.75f, c[3], 0.001f)
        // nothing found, a degenerate box, and the whole picture are all "not found"
        org.junit.Assert.assertNull(H.parseBox("""{"bbox_2d":null}""", 896, 672))
        org.junit.Assert.assertNull(H.parseBox("[500,500,502,503]", 896, 672))
        org.junit.Assert.assertNull(H.parseBox("[0,0,1000,1000]", 896, 672))
        val E = io.github.xororz.localdream.service.EaselEdit
        assertEquals("remove", E.rules("remove the lamp on the desk").op)
        assertEquals("lamp on the desk", E.rules("remove the lamp on the desk").target.removePrefix("the "))
        assertEquals("style", E.rules("make it night and raining").op)
        assertEquals("add", E.rules("add a lantern on the table").op)
    }

    @Test fun clothesChangeIsOneEdit() {
        val D = io.github.xororz.localdream.data.EaselDirector
        val REMOVE = io.github.xororz.localdream.data.EaselDirector.Tool.REMOVE
        val EDIT = io.github.xororz.localdream.data.EaselDirector.Tool.EDIT
        val S = { t: io.github.xororz.localdream.data.EaselDirector.Tool, x: String, c: String -> io.github.xororz.localdream.data.EaselDirector.Step(t, x, c) }
        // the failing case from the phone: two steps become one edit, found by "pants", painted as "panties"
        val m = D.mergeClothing(listOf(S(REMOVE, "", "Remove her pants"), S(EDIT, "panties", "give her panties")))
        assertEquals(1, m.size); assertEquals(EDIT, m[0].tool); assertEquals("panties", m[0].text); assertEquals("Remove her pants", m[0].clause)
        // different body areas stay two steps; removing a person stays a remove
        assertEquals(2, D.mergeClothing(listOf(S(REMOVE, "", "remove her jacket"), S(EDIT, "red skirt", "give her a red skirt"))).size)
        assertEquals(REMOVE, D.mergeClothing(listOf(S(REMOVE, "", "remove the man"), S(EDIT, "red hat", "give her a red hat")))[0].tool)
        val W = io.github.xororz.localdream.data.EaselWords
        assertEquals("LOWER", W.garmentOf("give her panties")?.name); assertEquals("LOWER", W.garmentOf("blue jeans")?.name)
        assertEquals("UPPER", W.garmentOf("a leather jacket")?.name); assertEquals("FULL", W.garmentOf("a red dress")?.name)
        assertEquals("HEAD", W.garmentOf("a red hat")?.name); org.junit.Assert.assertNull(W.garmentOf("a red car on the table"))
        // the rule planner (no AI) gives one edit too
        val r = D.rules("Remove her pants, give her panties", true).steps
        assertEquals(1, r.size); assertEquals(EDIT, r[0].tool)
    }

    @Test fun colorPrepKinds() {
        val E = io.github.xororz.localdream.service.EaselEdit
        assertEquals("tint", E.prepKind("red tunic"))
        assertEquals("grey", E.prepKind("red and teal suit, two-tone"))          // two colors: take the old color out, do not pick one
        assertEquals("grey", E.prepKind("leather armor"))                        // a new material
        assertEquals("grey", E.prepKind("chainmail over bare skin"))
        assertEquals("grey", E.prepKind("sheer lace sleeve, rainbow glistening"))
        assertEquals("tint", E.prepKind("brown leather armor"))                  // one color wins over the material rule
        assertEquals("", E.prepKind("denim shorts, hips and legs".replace("denim ", "")))
        assertEquals(0xC62828, E.colorOf("a red hat"))
    }

    @Test fun addBoxAndGrades() {
        val E = io.github.xororz.localdream.service.EaselEdit
        val B = { a: Float, b: Float, c: Float, d: Float -> io.github.xororz.localdream.data.EaselWords.Box(a, b, c, d, 1f, -1) }
        // the failing case: the finder boxed the whole tree (a tall strip). It becomes a modest square inside the picture.
        val t = E.addBox(B(0f, 0f, 102f, 1022f), 1024, 1024)
        val side = t.x2 - t.x1
        assertEquals(side, t.y2 - t.y1, 0.5f); assertTrue(side >= 1024 * 0.14f && side <= 1024 * 0.32f); assertTrue(t.x1 >= 0f && t.y2 <= 1024f)
        // a sensible small box is left alone
        val ok = B(400f, 300f, 560f, 480f); assertEquals(ok, E.addBox(ok, 1024, 1024))
        org.junit.Assert.assertNotNull(E.gradeFor("night, full moon, dark sky")); org.junit.Assert.assertNotNull(E.gradeFor("heavy rain, storm"))
        org.junit.Assert.assertNotNull(E.gradeFor("make it winter")); org.junit.Assert.assertNull(E.gradeFor("watercolor painting"))
        org.junit.Assert.assertNull(E.gradeFor("a knight in armor"))   // "night" inside another word does not count
        assertTrue(E.gradeFor("night")!![0] < 0.6f)
    }

    @Test fun lookWords() {
        val H = io.github.xororz.localdream.data.EaselHome
        assertEquals("painting", H.parseLook("Painting."))
        assertEquals("photo", H.parseLook("photo\n"))
        assertEquals("anime", H.parseLook("The style is anime, not a photo"))
        assertEquals(null, H.parseLook("I cannot tell"))
    }

    @Test fun stageTimesAddUp() {
        val t = EaselStoryEngine.stageTimes(listOf("Loading X" to 0L, "Painting 1/6" to 40_000L, "Painting 2/6" to 90_000L, "Face 1/8" to 200_000L), 260_000L)
        assertEquals("Loading X 40 s · Painting 160 s · Face 60 s", t)
    }
    @Test fun twoPeopleSceneFirst() {
        val w = org.json.JSONObject().put("style", "painted").put("cast", org.json.JSONObject().put("Amelia", "looks: young woman, brown curls").put("Coffey", "tall woman, black hair"))
        val p = EaselStoryEngine.buildPrompt(w, "hallway, brass lamp, silver smoke, Amelia, Coffey", "scene")
        assertTrue(p.indexOf("brass lamp") < p.indexOf("brown curls"))
        assertTrue(!p.contains("looks:"))
    }

    @Test fun gownIsClothesNotObject() {
        val E = io.github.xororz.localdream.service.EaselEdit
        val a = E.fixClothing(io.github.xororz.localdream.service.EaselEdit.Plan("add", "her", "flowing rainbow evening gown", true), "give her a flowing rainbow evening gown")
        assertEquals("edit", a.op); assertEquals("her clothes", a.target)
        val b = E.fixClothing(io.github.xororz.localdream.service.EaselEdit.Plan("add", "", "a red dress on the chair", true), "add a red dress on the chair")
        assertEquals("add", b.op)
        val c = E.fixClothing(io.github.xororz.localdream.service.EaselEdit.Plan("add", "tree", "glowing lantern", true), "add a glowing lantern hanging from the tree")
        assertEquals("add", c.op)
    }

    @Test fun outfitChange() {
        val W = io.github.xororz.localdream.data.EaselWords
        assertEquals(true, W.isOutfitChange("her clothes", "flowing rainbow evening gown, sequins"))
        assertEquals(false, W.isOutfitChange("her green tunic", "red tunic, smooth cotton fabric"))
        assertEquals(true, W.isOutfitChange("her tunic", "blue dress"))
        assertEquals(false, W.isOutfitChange("her dress", "red dress"))
        assertEquals(false, W.isOutfitChange("her clothes", "red clothes"))
        assertEquals(false, W.isOutfitChange("the wall", "blue wall"))
    }

    @Test fun compoundClothingWords() {
        val W = io.github.xororz.localdream.data.EaselWords
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.FULL, W.garmentOf("rainbow flowing sundress"))
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.FULL, W.garmentOf("a black ballgown"))
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.LOWER, W.garmentOf("red miniskirt"))
        assertEquals(null, W.garmentOf("a stop sign on the laptop"))
        assertEquals(true, W.isOutfitChange("her clothes", "rainbow flowing sundress"))
    }

    @Test fun modelDecidesClothingArea() {
        val P = { op: String, t: String, paint: String, wear: String, swap: Boolean -> io.github.xororz.localdream.service.EaselEdit.Plan(op, t, paint, true, wear, swap) }
        // a word the list does not know: the model's answer is used
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.FULL, P("edit", "her clothes", "rainbow flowing zentai", "whole", true).garment())
        assertEquals(true, P("edit", "her clothes", "rainbow flowing zentai", "whole", true).outfitChange())
        assertEquals(false, P("edit", "her tunic", "red tunic", "top", false).outfitChange())
        assertEquals(null, P("edit", "the wall", "blue wall", "none", false).garment())
        // no model answer: the word list decides
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.FULL, io.github.xororz.localdream.service.EaselEdit.Plan("edit", "her clothes", "red sundress", false).garment())
        val g = io.github.xororz.localdream.service.EaselEdit.fixClothing(P("add", "her", "glittering zentai", "whole", false), "give her a glittering zentai")
        assertEquals("edit", g.op); assertEquals(true, g.outfitChange())
    }

    @Test fun plannerAnswersFromTheHomeServer() {
        // the real answers of the language model on violin3 (2026-12-13), and what Easel makes of them
        val E = io.github.xororz.localdream.service.EaselEdit
        val G = io.github.xororz.localdream.data.EaselWords.Garment.FULL
        fun P(op: String, t: String, paint: String, wear: String, swap: Boolean) = io.github.xororz.localdream.service.EaselEdit.Plan(op, t, paint, true, wear, swap)
        val gown = E.fixClothing(E.barePhrase(P("add", "her", "flowing rainbow evening gown, layered fabric, shimmering colors", "whole", true), "give her a flowing rainbow evening gown"), "give her a flowing rainbow evening gown")
        assertEquals("edit", gown.op); assertEquals(true, gown.outfitChange()); assertEquals(G, gown.garment())
        val bikini = P("edit", "her clothes", "chainmail bikini, metallic links, fitted top and bottom, chainmail over bare skin", "bottom", true)
        assertEquals(io.github.xororz.localdream.data.EaselWords.Garment.TWO, bikini.garment()); assertEquals(true, bikini.outfitChange())
        val bare = E.barePhrase(P("edit", "rainbow flowing sundress", "rainbow colors, flowing fabric, layered ruffles", "whole", false), "rainbow flowing sundress")
        assertEquals("the clothes", bare.target); assertEquals(true, bare.outfitChange()); assertTrue(bare.paint.contains("sundress"))
        val red = E.barePhrase(P("edit", "her dress", "red dress", "whole", false), "make her dress red")
        assertEquals(false, red.outfitChange()); assertEquals("her dress", red.target)
        val wall = E.barePhrase(P("edit", "the wall", "blue wall, smooth surface", "none", false), "blue wall")
        assertEquals("the wall", wall.target)
    }

    @Test fun pictureShowsWhatThePlayerSees() {
        val w = org.json.JSONObject().put("style", "painted").put("hero", "Rachel").put("hero_look", "a 19 year old woman, jet-black hair")
            .put("cast", org.json.JSONObject().put("Amelia", "young woman, brown curls").put("Coffey", "tall woman, silver braid"))
        // the player and one other: the other is shown, the player is not
        val a = EaselStoryEngine.buildPrompt(w, "hallway, you facing Amelia, brass lamp", "Rachel")
        assertTrue(a.contains("brown curls")); assertTrue(!a.contains("jet-black"))
        // two others: both shown, the player is not
        val b = EaselStoryEngine.buildPrompt(w, "hallway, Amelia and Coffey beside you, smoke", "scene")
        assertTrue(b.contains("brown curls")); assertTrue(b.contains("silver braid")); assertTrue(!b.contains("jet-black"))
        // alone: the player is shown
        val c = EaselStoryEngine.buildPrompt(w, "empty hallway, you holding a brass lamp", "Rachel")
        assertTrue(c.contains("jet-black"))
        // setting "always": the player first, as before
        val d = EaselStoryEngine.buildPrompt(org.json.JSONObject(w.toString()).put("hero_pics", "always"), "hallway, you facing Amelia", "scene")
        assertTrue(d.contains("jet-black")); assertTrue(d.indexOf("jet-black") < d.indexOf("brown curls"))
        // setting "never"
        val e = EaselStoryEngine.buildPrompt(org.json.JSONObject(w.toString()).put("hero_pics", "never"), "empty hallway, you holding a brass lamp", "Rachel")
        assertTrue(!e.contains("jet-black"))
    }

    @Test fun peopleOrderFollowsTheTags() {
        val w = org.json.JSONObject().put("style", "painted").put("hero", "Rachel").put("hero_look", "a woman, black hair")
            .put("cast", org.json.JSONObject().put("Amelia", "young woman, brown curls").put("Coffey", "tall woman, silver braid"))
        val tags = "hallway, Coffey on the left with arms crossed, Amelia beside her, brass lamp"
        val (who, _) = EaselStoryEngine.pickPeople(w, tags, "scene")
        assertEquals(2, who.size)
        assertEquals(listOf("Coffey", "Amelia"), EaselStoryEngine.personOrder(w, tags, who.keys.toList()))
    }
}

class StoryGluedLabelTest {
    @org.junit.Test fun strayWordBeforeLabel() {
        val r = EaselStoryEngine.parse("NullRESULT: SUCCESS\nPLACE: a hall\nThe door opens.\nCHOICES:\n1. Go in\n2. Wait")
        org.junit.Assert.assertEquals("SUCCESS", r.optString("result"))
        org.junit.Assert.assertEquals("The door opens.", r.optString("narrative"))
        org.junit.Assert.assertEquals("The door opens.", EaselStoryEngine.liveStory("NullRESULT: SUCCESS\nPLACE: a hall\nThe door opens."))
        // a normal story line starting with "None" is kept
        org.junit.Assert.assertEquals("None of them move.", EaselStoryEngine.cleanLine("None of them move."))
    }
}

class StoryStyleLoraFaceTest {
    private val E = io.github.xororz.localdream.service.EaselStoryEngine
    @org.junit.Test fun illustrationStoryNeverGetsPhotoLoras() {
        val look = E.storyLook("painted", "")
        org.junit.Assert.assertEquals(io.github.xororz.localdream.service.EaselStoryEngine.Look.ILLUSTRATION, look)
        val photo = E.loraLook("real_humans_xl", listOf("photo", "portrait"), emptyList())
        val skin = E.loraLook("skin_detail_xl", listOf("detail"), emptyList())
        val pov = E.loraLook("nsfw_pov_all_in_one_mini", emptyList(), listOf("realistic", "1girl"))
        val detail = E.loraLook("detail_tweaker_xl", listOf("detail"), emptyList())
        val ghibli = E.loraLook("ghibli_xl", listOf("anime"), emptyList())
        org.junit.Assert.assertFalse(E.lookFits(look, photo)); org.junit.Assert.assertFalse(E.lookFits(look, skin)); org.junit.Assert.assertFalse(E.lookFits(look, pov))
        org.junit.Assert.assertTrue(E.lookFits(look, detail)); org.junit.Assert.assertTrue(E.lookFits(look, ghibli))
        // and the other way round
        val ph = E.storyLook("realistic", "")
        org.junit.Assert.assertFalse(E.lookFits(ph, ghibli)); org.junit.Assert.assertTrue(E.lookFits(ph, photo))
        // a custom style is read from its words
        org.junit.Assert.assertEquals(io.github.xororz.localdream.service.EaselStoryEngine.Look.ILLUSTRATION, E.storyLook("custom", "digital illustration, painterly"))
        org.junit.Assert.assertEquals(io.github.xororz.localdream.service.EaselStoryEngine.Look.PHOTO, E.storyLook("custom", "photo, realistic"))
        org.junit.Assert.assertEquals(io.github.xororz.localdream.service.EaselStoryEngine.Look.ANY, E.storyLook("custom", ""))
    }
    @org.junit.Test fun facePromptKeepsWholePhrases() {
        val p = "digital painting, close-up, a 19 year old woman, jet-black straight hair, pale skin, wearing a red cloak, forest background, curly hair tied back"
        val ph = E.facePhrases(p)
        org.junit.Assert.assertTrue(ph.contains("a 19 year old woman"))
        org.junit.Assert.assertTrue(ph.contains("jet-black straight hair"))
        org.junit.Assert.assertTrue(ph.contains("pale skin"))
        org.junit.Assert.assertFalse(ph.any { it.contains("cloak") || it.contains("forest") })
        org.junit.Assert.assertFalse(ph.contains("old")); org.junit.Assert.assertFalse(ph.contains("black hair"))
    }
}

class FaceFix232Test {
    private val T = io.github.xororz.localdream.service.EaselTools
    private fun head(cx: Float, cy: Float, e: Float, nose: Float = 0f) = Array(17) { floatArrayOf(0f, 0f, 0f) }.also {
        it[0] = floatArrayOf(cx + nose * e, cy + 0.6f * e, 0.9f)
        it[1] = floatArrayOf(cx + e / 2, cy, 0.9f); it[2] = floatArrayOf(cx - e / 2, cy, 0.9f)
        it[3] = floatArrayOf(cx + 1.15f * e, cy + 0.1f * e, 0.8f); it[4] = floatArrayOf(cx - 1.15f * e, cy + 0.1f * e, 0.8f)
    }
    private fun near(a: Float, b: Float, d: Float) = org.junit.Assert.assertTrue("$a vs $b", Math.abs(a - b) <= d)
    @org.junit.Test fun frontFace() { val f = T.faceFromPoints(head(500f, 120f, 30f))!!; near(f.eyes, 30f, 1.5f); near(f.cx, 500f, 1f); near(f.yaw!!, 0f, 0.05f); near(f.roll, 0f, 1f) }
    @org.junit.Test fun backOfHeadIsNoFace() { val k = head(500f, 120f, 30f); k[0][2] = 0.05f; k[1][2] = 0.05f; k[2][2] = 0.05f; org.junit.Assert.assertNull(T.faceFromPoints(k)) }
    @org.junit.Test fun profileKeepsItsSize() {   // one eye, one ear, nose
        val k = head(500f, 120f, 30f); k[2][2] = 0f; k[4][2] = 0f; k[0] = floatArrayOf(475f, 138f, 0.9f); k[1] = floatArrayOf(484f, 120f, 0.9f); k[3] = floatArrayOf(524f, 125f, 0.8f)
        val f = T.faceFromPoints(k)!!; near(f.eyes, 30f, 4f); org.junit.Assert.assertTrue(f.yaw!! > 0.3f) }
    @org.junit.Test fun repaintThatMovesOrLosesTheFaceIsRefused() {
        val a = T.faceFromPoints(head(512f, 480f, 190f))
        org.junit.Assert.assertTrue(T.faceHeld(a, T.faceFromPoints(head(520f, 490f, 185f))))
        org.junit.Assert.assertFalse(T.faceHeld(a, T.faceFromPoints(head(640f, 480f, 190f))))   // moved
        org.junit.Assert.assertFalse(T.faceHeld(a, T.faceFromPoints(head(512f, 480f, 110f))))   // a small head squeezed in
        org.junit.Assert.assertFalse(T.faceHeld(a, null)); org.junit.Assert.assertTrue(T.faceHeld(null, null)) }
    @org.junit.Test fun speedLoraOnlyForNormalModelsAtFewSteps() {
        val E = io.github.xororz.localdream.service.EaselStoryEngine
        for (m in listOf("WaiIllustrious_XL", "JuggernautRagnarok_XL", "LomoXL_V2", "CyberRealistic_Pony_v18")) org.junit.Assert.assertTrue(m, E.needsSpeedLora(m, 6, 1f, false))
        for (m in listOf("DreamShaperXL_Lightning", "RealVisXL_V5_Lightning", "PonyV6_Turbo_XL", "Lustify_Endgame_DMD2")) org.junit.Assert.assertFalse(m, E.needsSpeedLora(m, 8, 1f, false))
        org.junit.Assert.assertFalse(E.needsSpeedLora("WaiIllustrious_XL", 25, 5f, false)); org.junit.Assert.assertFalse(E.needsSpeedLora("WaiIllustrious_XL", 8, 1f, true)) }
}

class Groups233Test {
    private val P = io.github.xororz.localdream.service.EaselPeople
    private val T = io.github.xororz.localdream.service.EaselTools
    private val E = io.github.xororz.localdream.service.EaselStoryEngine
    private fun eq(a: Any?, b: Any?, m: String = "") = org.junit.Assert.assertEquals(m, a, b)
    @org.junit.Test fun countsPeopleInWords() {
        val want = mapOf("a tall woman with red hair and a bearded man in a tavern" to 2, "two women drinking tea" to 2, "three old armored knights on a hill" to 3, "2girls, 1boy, park" to 3,
            "a woman, portrait of a woman, red hair" to 1, "a woman and another woman" to 2, "a castle on a hill at night" to 0, "a man in a crowd" to 0, "an elderly couple on a bench" to 2, "1girl, solo" to 1,
            "a knight, a wizard, an elf and a dwarf at a campfire" to 4)
        for ((t, n) in want) eq(n, P.count(t), t)
    }
    @org.junit.Test fun layoutKeepsPeopleApartAndInside() {
        for ((w, h) in listOf(1024 to 768, 768 to 1024, 1024 to 1024)) for (n in 2..4) {
            val l = P.layout(n, w, h, "standing in a hall")!!; eq(n, l.size)
            for (kp in l) for (q in kp) if (q[2] > 0f) org.junit.Assert.assertTrue("$w $h $n ${q[0]} ${q[1]}", q[0] in 0f..w.toFloat() && q[1] in 0f..h.toFloat())
            for (i in 0 until n - 1) org.junit.Assert.assertTrue("overlap $w $h $n", l[i].filter { it[2] > 0 }.maxOf { it[0] } <= l[i + 1].filter { it[2] > 0 }.minOf { it[0] } + 2f)
        }
        org.junit.Assert.assertNull(P.layout(2, 1024, 768, "two people hugging")); org.junit.Assert.assertNull(P.layout(2, 1024, 768, "close-up of two women")); org.junit.Assert.assertNull(P.layout(5, 1024, 768, "five men"))
    }
    @org.junit.Test fun mirroredPersonKeepsSides() {   // person's left shoulder (5) is right of the right one (6) for everyone who faces us
        for (kp in P.layout(4, 1024, 1024, "standing")!!) org.junit.Assert.assertTrue(kp[5][0] > kp[6][0]) }
    @org.junit.Test fun fourPeopleInAStory() {
        val w = org.json.JSONObject().put("style", "painted").put("cast", org.json.JSONObject().put("Mara", "red hair").put("Tom", "tall man").put("Ilse", "old woman").put("Bren", "dwarf").put("Extra", "guard"))
        eq(4, E.pickPeople(w, "Mara, Tom, Ilse, Bren and Extra at a table").first.size)
        org.junit.Assert.assertTrue(E.buildPrompt(w, "Mara, Tom, Ilse and Bren at a table").contains("four people together"))
        eq(2, E.pickPeople(w.put("max_people", 2), "Mara, Tom, Ilse at a table").first.size)
    }
    @org.junit.Test fun editKeepsTheLook() {
        val t = io.github.xororz.localdream.service.EaselTune
        val drawn = t.editWords("a blue hat, realistic, photo", "2d digital illustration, a woman in a park", null)
        org.junit.Assert.assertTrue(drawn, drawn.contains("digital illustration") && !drawn.contains("photo") && !drawn.contains("realistic"))
        org.junit.Assert.assertTrue(t.editWords("a blue hat, photo", "", null).contains("photo"))
        org.junit.Assert.assertTrue(t.editWords("a blue hat", "", "anime").contains("anime"))
        eq("a watercolor painting of a hat", t.editWords("a watercolor painting of a hat", "photo of a man", null)) }
    @org.junit.Test fun seamShiftAndBodyCheck() {
        val base = IntArray(100) { 0xFF646464.toInt() }; val patch = IntArray(100) { 0xFF5A5A5A.toInt() }; val mask = IntArray(100) { if (it < 50) -1 else 0xFF000000.toInt() }
        eq(listOf(10, 10, 10), T.ringShift(base, patch, mask)!!.toList()); org.junit.Assert.assertNull(T.ringShift(base, patch, IntArray(100) { -1 }))
        val a = Array(17) { floatArrayOf(100f + it, 50f * it, 0.9f) }; eq(0f, T.bodyDrift(a, a)); eq(1f, T.bodyDrift(a, null))
        org.junit.Assert.assertTrue(T.bodyDrift(a, Array(17) { floatArrayOf(a[it][0] + (if (it < 8) 300f else 0f), a[it][1], 0.9f) }) > 0.34f) }
}

class EditFill234Test {
    @org.junit.Test fun fillerWordsPickNoSubject() {
        // the words Easel itself adds to an edit must never look like a subject, or a LoRA for that subject is added
        org.junit.Assert.assertEquals(emptyMap<String, Int>(), io.github.xororz.localdream.data.EaselCards.read("natural continuation of the surrounding area, same light, same style"))
        org.junit.Assert.assertEquals(emptyMap<String, Int>(), io.github.xororz.localdream.data.EaselCards.read("")) }
}

class StylePart234Test {
    @org.junit.Test fun aPartGetsOnlyTheLook() {
        val st = org.json.JSONObject().put("prefix", "dragon, fantasy illustration, digital painting").put("suffix", "full body, large wings").put("negative", "photo").put("loras", org.json.JSONArray().put(org.json.JSONObject().put("name", "western_dragons_xl")))
        val p = io.github.xororz.localdream.data.EaselStyles.partOf(st)
        val w = io.github.xororz.localdream.data.EaselStyles.wrap("green eyes", p)
        org.junit.Assert.assertEquals("fantasy illustration, digital painting, green eyes", w)
        org.junit.Assert.assertFalse(p!!.has("loras")); org.junit.Assert.assertNull(io.github.xororz.localdream.data.EaselStyles.partOf(null)) }
}

class Manage236Test {
    private val M = io.github.xororz.localdream.data.EaselManage
    @org.junit.Test fun typedValuesKeepTheirType() {
        org.junit.Assert.assertEquals(true, M.parse(false, "on")); org.junit.Assert.assertNull(M.parse(false, "maybe"))
        org.junit.Assert.assertEquals(12, M.parse(3, " 12 ")); org.junit.Assert.assertNull(M.parse(3, "1.5")); org.junit.Assert.assertEquals(0.5f, M.parse(1f, "0,5"))
        org.junit.Assert.assertEquals(setOf("a", "b"), M.parse(setOf("x"), "a\n\nb")); org.junit.Assert.assertEquals("hello", M.parse("old", "hello"))
        org.junit.Assert.assertNull("broken JSON must not replace the styles", M.parse("{\"a\":1}", "{\"a\":")); org.junit.Assert.assertEquals("{}", M.parse("{\"a\":1}", "{}")) }
    @org.junit.Test fun secretsAreHidden() { for (k in listOf("relay_token", "civitai", "server_key", "home_key")) org.junit.Assert.assertTrue(k, M.secret("easel_home", k)); org.junit.Assert.assertFalse(M.secret("easel_home", "watch_folder")) }
    @org.junit.Test fun jsonFilesStayReadable() { org.junit.Assert.assertFalse(M.checkText(java.io.File("a.json"), "{oops")); org.junit.Assert.assertTrue(M.checkText(java.io.File("a.json"), "[1]")); org.junit.Assert.assertTrue(M.checkText(java.io.File("a.txt"), "{oops")) }
    @org.junit.Test fun savedValuesComeBackAsTheyWere() {
        for (v in listOf<Any>(true, 5, 7L, 0.5f, "text", setOf("a"))) { val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Set<*> -> "s"; else -> "t" }
            val o = org.json.JSONObject(org.json.JSONObject().put("t", t).put("v", if (v is Set<*>) org.json.JSONArray(v.toList()) else v).toString()); org.junit.Assert.assertEquals(v, M.fromTag(o.getString("t"), o)) } }
}
