package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselIntent
import io.github.xororz.localdream.data.EaselIntent.Kind
import io.github.xororz.localdream.data.EaselPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EaselIntentTest {
    private fun r(s: String) = EaselIntent.read(s)

    @Test fun wave() { val i = r("make her wave")!!; assertEquals(Kind.POSE, i.kind); assertEquals("wave", i.pose) }
    @Test fun raiseLeft() { val i = r("raise his left arm")!!; assertEquals("arms_up", i.pose); assertEquals("larm", i.group) }
    @Test fun raiseBoth() { val i = r("raise both arms")!!; assertEquals("arms_up", i.pose); assertEquals("arms", i.group) }
    @Test fun hips() { assertEquals("hips", r("put her hands on her hips")!!.pose) }
    @Test fun cross() { assertEquals("cross", r("make him cross his arms")!!.pose) }
    @Test fun sit() { val i = r("make her sit down")!!; assertEquals("sit", i.pose); assertEquals("all", i.group) }
    @Test fun notPoseWalkingDog() { val i = r("remove the man walking his dog"); assertTrue(i == null || i.kind != Kind.POSE) }
    @Test fun notPoseCast() { assertNull(r("Remove her cast, show her normal arm")) }
    @Test fun crowd() { assertEquals(Kind.CROWD, r("remove the people in the background")!!.kind) }
    @Test fun crowd2() { assertEquals(Kind.CROWD, r("get rid of everyone behind her")!!.kind) }
    @Test fun crowd3() { assertEquals(Kind.CROWD, r("remove the tourists")!!.kind) }
    @Test fun notCrowd() { assertNull(r("remove the man on the right")) }
    @Test fun sky() { val i = r("make the sky a sunset")!!; assertEquals(Kind.SKY, i.kind); assertTrue(i.text, i.text.contains("sunset")) }
    @Test fun sky2() { val i = r("replace the sky with storm clouds")!!; assertEquals(Kind.SKY, i.kind); assertTrue(i.text, i.text.contains("storm")) }
    @Test fun sky3() { val i = r("give it a stormy sky")!!; assertEquals(Kind.SKY, i.kind); assertTrue(i.text, i.text.contains("stormy")) }
    @Test fun smile() { val i = r("make her smile")!!; assertEquals(Kind.EXPRESSION, i.kind) }
    @Test fun eyes() { assertEquals(Kind.EXPRESSION, r("open his eyes")!!.kind) }
    @Test fun golden() { val i = r("make it golden hour")!!; assertEquals(Kind.RELIGHT, i.kind) }
    @Test fun studio() { assertEquals(Kind.RELIGHT, r("studio lighting")!!.kind) }
    @Test fun darkerDressNotLight() { assertNull(r("make her dress darker")) }
    @Test fun nightShort() { assertEquals(Kind.RELIGHT, r("night time")!!.kind) }
    @Test fun makeItNight() { assertEquals(Kind.RELIGHT, r("make it night")!!.kind) }
    @Test fun carRedNotIntent() { assertNull(r("make the car red")) }
    @Test fun dressNotIntent() { assertNull(r("make her dress red")) }
    @Test fun readBack() { assertEquals("Remove · find: the cast · paint: bare arm", EaselIntent.readBack("Remove", "the cast", "bare arm")) }

    @Test fun retargetKeepsLengths() {
        // a standing person, 400 px wide shoulders area, arms down
        val kp = Array(17) { floatArrayOf(0f, 0f, 1f) }
        fun set(i: Int, x: Float, y: Float) { kp[i] = floatArrayOf(x, y, 1f) }
        set(0, 500f, 140f); set(5, 590f, 240f); set(6, 410f, 240f); set(7, 620f, 380f); set(8, 380f, 380f); set(9, 630f, 510f); set(10, 370f, 510f)
        set(11, 550f, 520f); set(12, 450f, 520f); set(13, 550f, 710f); set(14, 450f, 710f); set(15, 550f, 900f); set(16, 450f, 900f)
        val up = EaselPose.retarget(kp, "arms_up", "arms")!!
        fun d(a: FloatArray, b: FloatArray) = Math.hypot((a[0] - b[0]).toDouble(), (a[1] - b[1]).toDouble())
        // same upper-arm length, now above the shoulder
        assertEquals(d(kp[5], kp[7]), d(up[5], up[7]), 0.5)
        assertTrue(up[9][1] < kp[5][1]); assertTrue(up[10][1] < kp[6][1])
        // legs and head unchanged
        assertEquals(kp[15][1], up[15][1], 0.01f); assertEquals(kp[0][0], up[0][0], 0.01f)
    }
    @Test fun allPresetsRetarget() {
        val kp = Array(17) { k -> floatArrayOf(EaselPose.presets[0].pts[k][0] * 1000, EaselPose.presets[0].pts[k][1] * 1000, 1f) }
        for (p in EaselPose.presets) assertNotNull(p.id, EaselPose.retarget(kp, p.id, "all"))
    }

    @Test fun tiltOfRotatedLines() {
        val w = 300; val h = 300
        for (deg in listOf(-4f, 0f, 3f)) {
            val g = IntArray(w * h)
            val t = Math.tan(Math.toRadians(deg.toDouble()))
            for (y in 0 until h) for (x in 0 until w) { val yy = y - (x - w / 2) * t; g[y * w + x] = (130 + 90 * Math.sin(yy / 40 * 2 * Math.PI)).toInt() }
            val got = EaselIntent.tilt(g, w, h)!!
            assertEquals("deg $deg", -deg, got, 0.4f)
        }
    }

    @Test fun sunglasses() { val i = r("give her black sunglasses")!!; assertEquals(Kind.WEAR, i.kind); assertEquals("black sunglasses", i.text); assertEquals("eyes", i.group) }
    @Test fun hat() { val i = r("put a red cowboy hat on him")!!; assertEquals(Kind.WEAR, i.kind); assertEquals("red cowboy hat", i.text); assertEquals("head", i.group) }
    @Test fun beard() { assertEquals("chin", r("give him a beard")!!.group) }
    @Test fun watchWrist() { assertEquals("wrist", r("add a gold watch")!!.group) }
    @Test fun removeGlassesNotWear() { val i = r("remove his glasses"); assertTrue(i == null || i.kind != Kind.WEAR) }
    @Test fun swordNotWear() { val i = r("give her a sword"); assertTrue(i == null || i.kind != Kind.WEAR) }
    @Test fun kinds() {
        assertEquals("woman", io.github.xororz.localdream.data.EaselWords.personKind("remove the woman on the left"))
        assertEquals("man", io.github.xororz.localdream.data.EaselWords.personKind("make his shirt red"))
        assertEquals(null, io.github.xororz.localdream.data.EaselWords.personKind("remove the person on the left"))
    }
    @Test fun positions() {
        val W = io.github.xororz.localdream.data.EaselWords
        assertEquals("smallest", W.parse("remove the man at the back").position)
        assertEquals("smallest", W.parse("remove the dog in the distance").position)
        assertEquals("tallest", W.parse("make the tallest man wear a hat").position)
        assertEquals("middle", W.parse("remove the dog in the middle").position)
    }

    @Test fun bodyThinner() { val i = r("make her thinner")!!; assertEquals(Kind.BODY, i.kind); assertEquals(0.89f, i.text.toFloat(), 0.001f) }
    @Test fun bodyBitFatter() { val i = r("make him a bit fatter")!!; assertEquals(Kind.BODY, i.kind); assertEquals(1.06f, i.text.toFloat(), 0.001f) }
    @Test fun dressLongerNotBody() { val i = r("make her dress bigger"); assertTrue(i == null || i.kind != Kind.BODY) }
    @Test fun hairThinnerNotBody() { val i = r("make her hair thinner"); assertTrue(i == null || i.kind != Kind.BODY) }
}
