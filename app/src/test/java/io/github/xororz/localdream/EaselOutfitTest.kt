package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselWords
import io.github.xororz.localdream.service.EaselEdit
import io.github.xororz.localdream.service.EaselEdit.Plan
import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.13: a new garment named in the words is not searched for in the picture; the clothes worn now are replaced. */
class EaselOutfitTest {
    private fun fix(target: String, paint: String, text: String, wear: String = "none") = EaselEdit.fixClothing(Plan("edit", target, paint, true, wear), text)

    @Test fun putHerInRaincoat() { val p = fix("raincoat", "yellow raincoat", "put her in a yellow raincoat"); assertEquals("her clothes", p.target); assertEquals(EaselWords.Garment.UPPER, p.garment()) }
    @Test fun dressHimInSuit() { val p = fix("suit", "black suit", "dress him in a black suit"); assertEquals("his clothes", p.target); assertEquals(EaselWords.Garment.FULL, p.garment()) }
    @Test fun wearingHoodie() { val p = fix("", "grey hoodie", "make her wear a grey hoodie"); assertEquals("her clothes", p.target); assertEquals(EaselWords.Garment.UPPER, p.garment()) }
    @Test fun putHerInJeans() { val p = fix("jeans", "blue jeans", "put her in blue jeans"); assertEquals(EaselWords.Garment.LOWER, p.garment()) }
    @Test fun recolorKeepsTarget() { val p = fix("her shirt", "red shirt", "make her shirt red"); assertEquals("her shirt", p.target) }
    @Test fun turnShirtIntoArmorKeepsTarget() { val p = fix("shirt", "plate armor", "turn her shirt into plate armor"); assertEquals("shirt", p.target) }
    @Test fun holdingNotWorn() { val p = fix("umbrella", "red umbrella", "put a red umbrella in her hands"); assertEquals("umbrella", p.target) }
    @Test fun pantsToSkirt() { val p = fix("her pants", "skirt", "change her pants to a skirt"); assertEquals(EaselWords.Garment.LOWER, p.garment()); assertEquals(true, p.swap) }
    @Test fun shirtRedKeepsUpper() { val p = fix("her shirt", "red shirt", "make her shirt red"); assertEquals(EaselWords.Garment.UPPER, p.garment()) }
}
