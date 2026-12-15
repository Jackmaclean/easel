package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselWords
import io.github.xororz.localdream.data.EaselWords.Action
import io.github.xororz.localdream.data.EaselWords.Part
import org.junit.Assert.assertEquals
import org.junit.Test

class EaselWordsTest {
    private fun p(s: String) = EaselWords.parse(s)

    @Test fun castOnArm() {
        val e = p("Remove the cast on her arm")
        assertEquals(Action.REPAINT, e.action); assertEquals("cast", e.label)
        assertEquals("bare arm, natural skin, same pose", e.newText); assertEquals(emptySet<Int>(), e.classes)
    }
    @Test fun removeHer() { val e = p("remove her"); assertEquals(Action.REMOVE, e.action); assertEquals(setOf(0), e.classes) }
    @Test fun removeHerJacket() { val e = p("remove her jacket"); assertEquals(Part.CLOTHES, e.part); assertEquals(setOf(0), e.classes); assertEquals("jacket", e.label) }
    @Test fun herDressRed() { val e = p("make her dress red"); assertEquals("red dress", e.newText); assertEquals(setOf(0), e.classes) }
    @Test fun manOnRight() { val e = p("remove the man on the right"); assertEquals(Action.REMOVE, e.action); assertEquals("right", e.position); assertEquals(setOf(0), e.classes) }
    @Test fun dogFox() { val e = p("turn the dog into a fox"); assertEquals("fox", e.newText); assertEquals(setOf(16), e.classes) }
    @Test fun giveHerSword() { val e = p("give her a sword"); assertEquals(setOf(0), e.classes) }
    @Test fun herHair() { val e = p("make her hair blonde"); assertEquals(Part.HAIR, e.part); assertEquals(setOf(0), e.classes) }
    @Test fun tattooArm() { val e = p("erase the tattoo from his left arm"); assertEquals("bare arm, natural skin, same pose", e.newText); assertEquals("tattoo", e.label) }
    @Test fun bareReplace() { val e = p("replace the cast"); assertEquals(Action.REPAINT, e.action); assertEquals("cast", e.label) }
    @Test fun bareReplaceObject() { val e = p("replace the car"); assertEquals(Action.REMOVE, e.action) }
    @Test fun replaceWith() { val e = p("replace the dog with a fox"); assertEquals(Action.REPAINT, e.action); assertEquals("fox", e.newText) }
    @Test fun herCastNormalArm() { val e = p("Remove her cast, show her normal arm"); assertEquals(Action.REPAINT, e.action); assertEquals("cast", e.label); assertEquals("bare arm, natural skin, same pose", e.newText) }
    @Test fun herCastClause() { val e = p("remove her cast"); assertEquals(Action.REPAINT, e.action); assertEquals("bare skin, natural skin, same pose", e.newText) }
    @Test fun hisGlasses() { val e = p("remove his glasses"); assertEquals("natural face and eyes, same pose", e.newText) }
    @Test fun removeCarStill() { val e = p("remove the car"); assertEquals(Action.REMOVE, e.action); assertEquals(setOf(2), e.classes) }
    @Test fun removeTreeStill() { val e = p("remove the tree"); assertEquals(Action.REMOVE, e.action) }
}
