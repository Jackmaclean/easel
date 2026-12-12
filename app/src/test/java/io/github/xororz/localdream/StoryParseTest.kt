package io.github.xororz.localdream

import io.github.xororz.localdream.service.EaselStoryEngine
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*

class StoryParseTest {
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
}
