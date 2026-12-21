package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselIntent
import io.github.xororz.localdream.data.EaselWords
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EaselListsTest {
    @After fun reset() { EaselWords.extra = emptyMap() }

    @Test fun places() {
        for (w in listOf("elbow", "eyelash", "eyelashes", "belly button", "belly-button", "knee cap", "kneecap", "knees", "calf", "toes", "earlobe", "collarbone", "navel"))
            assertNotNull(w, EaselWords.placeOf(w))
        assertEquals("kneecap", EaselWords.placeOf("knee-cap")?.alias)
        assertNull(EaselWords.placeOf("table"))
        assertTrue("elbow" in EaselWords.BODY); assertTrue("belly-button" in EaselWords.BODY)
    }
    @Test fun elbowIsTarget() {
        val e = EaselWords.parse("make her elbow red")
        assertEquals("elbow", e.targetWord)
    }
    @Test fun addedBodyWord() {
        assertNull(EaselWords.placeOf("dimple"))
        EaselWords.extra = mapOf("body" to setOf("dimple=cheek", "pinky"))
        assertNotNull(EaselWords.placeOf("dimple")); assertTrue("pinky" in EaselWords.BODY); assertNull(EaselWords.placeOf("pinky"))
    }
    @Test fun addedLists() {
        EaselWords.extra = mapOf("acc-head" to setOf("fascinator"), "people" to setOf("knight"), "same" to setOf("pupper=dog"), "remove" to setOf("wipe away"))
        assertEquals("head", EaselIntent.ACCESSORY["fascinator"])
        assertEquals(EaselWords.Action.REMOVE, EaselWords.parse("wipe away the lamp").action)
        assertEquals(setOf(16), EaselWords.parse("remove the pupper").classes)
        assertEquals(setOf(0), EaselWords.parse("remove the knight").classes)
    }
    @Test fun builtInHasAll() {
        for (k in listOf("upper", "body", "worn", "people", "same", "hair", "face", "remove", "acc-eyes", "acc-wrist")) assertTrue(k, EaselWords.BUILT_IN[k].orEmpty().isNotEmpty())
    }
}
class EaselOwnedBodyTest {
    @Test fun owned() {
        fun b(t: String) = EaselWords.parse(t).bodyWord
        assertEquals("", b("make the back wall blue")); assertEquals("", b("paint the chest of drawers white"))
        assertEquals("", b("make the neck of the guitar red")); assertEquals("back", b("make her back tattooed"))
        assertEquals("belly-button", b("give her belly button a piercing")); assertEquals("elbow", b("make the man's elbow red"))
        val k = EaselWords.parse("make his left knee bloody"); assertEquals("knee", k.bodyWord); assertEquals("left", k.bodySide); assertEquals(null, k.position)
        assertEquals(setOf(0), k.classes)
        // the cast is the thing, the arm only says where
        assertEquals("cast", EaselWords.parse("remove the cast on her arm").targetWord)
        assertEquals("", EaselWords.parse("remove the cast on her arm").bodyWord)
        // "at the back" is a place in the picture, not a body
        assertTrue(!EaselWords.parse("remove the lamp at the back").newText.contains("bare"))
    }
}

class StoryFaceWordsTest {
    @Test fun yearOldIsNotAnOldFace() {
        val m = io.github.xororz.localdream.service.EaselStoryEngine::class.java.getDeclaredMethod("facePrompt", String::class.java, String::class.java, String::class.java)
        m.isAccessible = true
        val inst = io.github.xororz.localdream.service.EaselStoryEngine
        fun t(p: String) = (m.invoke(inst, p, "", "") as Pair<*, *>).first as String
        // 2.30: phrases stay whole ("19 year old" is kept as one phrase); "old" must never be a loose word of its own
        assertTrue(!Regex("(^|, )old(,|$)").containsMatchIn(t("a 19 year old female architect, green eyes")))
        assertTrue(t("a 19 year old female architect, green eyes").contains("19 year old"))
        assertTrue(!Regex("(^|, )old(,|$)").containsMatchIn(t("a 30 year-old woman")))
        assertTrue(Regex("\\bold\\b").containsMatchIn(t("an old man with a beard")))
    }
}
