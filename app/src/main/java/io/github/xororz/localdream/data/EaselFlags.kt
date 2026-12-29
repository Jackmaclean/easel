package io.github.xororz.localdream.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 2.30: switches the user can flip in the app (Models > Add-ons). Edit is ON by default (it was removed in 2.27 and is back, as a switch). */
object EaselFlags {
    private fun prefs(c: Context) = c.getSharedPreferences("easel_flags", Context.MODE_PRIVATE)
    var editOn by mutableStateOf(true); private set
    /** 2.33: speed LoRA for normal models at few steps. */
    var speedLora by mutableStateOf(true); private set
    /** 2.33: first steps that hold the look (0 = off). */
    var guideSteps by mutableIntStateOf(2); private set
    /** 2.33: skeletons for groups, and one more try when a person is missing. */
    var groups by mutableStateOf(true); private set
    /** 2.33: look at an edit after painting and try once more when nothing changed or a body moved. */
    var checkEdits by mutableStateOf(true); private set
    /** 2.33: strength of the detail pass. */
    var detail by mutableFloatStateOf(0.3f); private set
    fun load(c: Context) { val p = prefs(c)
        editOn = p.getBoolean("edit_on", true); speedLora = p.getBoolean("speed_lora", true); guideSteps = p.getInt("guide_steps", 2)
        groups = p.getBoolean("groups", true); checkEdits = p.getBoolean("check_edits", true); detail = p.getFloat("detail", 0.3f) }
    fun setEdit(c: Context, on: Boolean) { prefs(c).edit().putBoolean("edit_on", on).apply(); editOn = on }
    fun setSpeed(c: Context, on: Boolean) { prefs(c).edit().putBoolean("speed_lora", on).apply(); speedLora = on }
    fun setGuide(c: Context, n: Int) { guideSteps = n.coerceIn(0, 6); prefs(c).edit().putInt("guide_steps", guideSteps).apply() }
    fun setGroupHelp(c: Context, on: Boolean) { prefs(c).edit().putBoolean("groups", on).apply(); groups = on }
    fun setCheck(c: Context, on: Boolean) { prefs(c).edit().putBoolean("check_edits", on).apply(); checkEdits = on }
    fun setDetailStrength(c: Context, v: Float) { detail = v.coerceIn(0.15f, 0.55f); prefs(c).edit().putFloat("detail", detail).apply() }
}
