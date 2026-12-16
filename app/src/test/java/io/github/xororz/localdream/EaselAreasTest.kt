package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselWords
import io.github.xororz.localdream.data.EaselWords.Garment
import io.github.xororz.localdream.service.EaselEdit
import io.github.xororz.localdream.service.EaselEdit.Plan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class EaselAreasTest {
    @After fun reset() { EaselWords.extra = emptyMap() }

    @Test fun areas() {
        assertEquals(Garment.FEET, EaselWords.garmentOf("black leather boots"))
        assertEquals(Garment.FEET, EaselWords.garmentOf("red high heels"))
        assertEquals(Garment.WAIST, EaselWords.garmentOf("a wide belt"))
        assertEquals(Garment.HANDS, EaselWords.garmentOf("white gloves"))
        assertEquals(Garment.HEAD, EaselWords.garmentOf("a straw hat"))
        assertEquals(Garment.NECK, EaselWords.garmentOf("a wool scarf"))
        assertEquals(Garment.TWO, EaselWords.garmentOf("a blue tracksuit"))
        assertEquals(Garment.TWO, EaselWords.garmentOf("a bikini"))
        assertEquals(Garment.UPPER, EaselWords.garmentOf("a parka"))
        assertEquals(Garment.LOWER, EaselWords.garmentOf("cargo shorts"))
        assertEquals(Garment.FULL, EaselWords.garmentOf("a cheongsam"))
    }
    @Test fun twoBeatsTop() { assertEquals(Garment.TWO, EaselWords.widestGarment("pajamas with a shirt")) }
    @Test fun shoesToBoots() {
        val p = EaselEdit.fixClothing(Plan("edit", "her shoes", "brown boots", true, "none"), "change her shoes to brown boots")
        assertEquals(Garment.FEET, p.garment())
    }
    @Test fun putInTracksuit() {
        val p = EaselEdit.fixClothing(Plan("edit", "tracksuit", "red tracksuit", true, "none"), "put him in a red tracksuit")
        assertEquals("his clothes", p.target); assertEquals(Garment.TWO, p.garment())
    }
    @Test fun hatRed() { val e = EaselWords.parse("make her hat red"); assertEquals(EaselWords.Part.CLOTHES, e.part); assertEquals(Garment.HEAD, e.garment) }
    @Test fun addedWords() {
        assertEquals(null, EaselWords.garmentOf("zoot"))
        EaselWords.extra = mapOf("full" to setOf("zoot"), "feet" to setOf("jika-tabi"))
        assertEquals(Garment.FULL, EaselWords.garmentOf("a purple zoot"))
        assertEquals(Garment.FEET, EaselWords.garmentOf("black jika tabi"))
    }
    @Test fun modelWear() {
        assertEquals(Garment.FEET, EaselWords.fromWear("feet")); assertEquals(Garment.TWO, EaselWords.fromWear("two")); assertEquals("neck", EaselWords.wearName(Garment.NECK))
    }
}
