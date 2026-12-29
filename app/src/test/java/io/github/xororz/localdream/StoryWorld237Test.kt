package io.github.xororz.localdream

import io.github.xororz.localdream.service.EaselStoryEngine
import org.junit.Assert.*
import org.junit.Test

class StoryWorld237Test {
    @Test fun cleanAnswer() {
        val o = EaselStoryEngine.readWorld("TITLE: The Last Light\nSETTING: An island in 1890. Ships vanish.\nHERO: Mara\nLOOKS: old woman, grey braid\nGOAL: Save the ships\nSTART: Mara lights the lamp\nSKILLS: Wits=6; Climbing=3\nTRACK: Oil=5; Health=10\nCHARACTER: Edda = 24, woman, red hair; the assistant\nCHARACTER: Finn = 50, man; smuggler\nEVENT: When the lamp dies -> a ship crashes\nWIN: All ships land\nLOSE: The lamp is broken\nSTYLE: Moody\nART: dark")
        assertEquals("The Last Light", o.getString("title")); assertEquals("Wits=6\nClimbing=3", o.getString("skills")); assertEquals(2, o.getString("characters").lines().size)
        assertEquals("dark", o.getString("style")); assertEquals("All ships land", o.getString("victory")); assertEquals("Mara lights the lamp", o.getString("firstAction"))
    }
    @Test fun messyAnswer() {
        val o = EaselStoryEngine.readWorld("<think>SETTING: no</think>\nHere is your world:\n\n1. **TITLE:** \"Rust Moon\"\n**SETTING:** A frozen moon.\nA crew digs up a door.\n### CHARACTERS:\n- Ivo: 40, man, beard; the boss\n- Sel = 30, woman, black hair; medic\n**EVENTS:**\n- When the door opens -> the lights fail\n- When oxygen is low -> someone panics\n**ART:** cinematic or realistic")
        assertEquals("Rust Moon", o.getString("title")); assertEquals("A frozen moon. A crew digs up a door.", o.getString("premise"))
        assertTrue(o.getString("characters"), "Sel = 30" in o.getString("characters")); assertTrue(o.getString("characters"), "Ivo = 40" in o.getString("characters"))
        assertEquals(2, o.getString("events").lines().size); assertEquals("cinematic", o.getString("style"))
    }
    @Test fun nothingReadable() { assertEquals(0, EaselStoryEngine.readWorld("I cannot do that.").length()) }
}
