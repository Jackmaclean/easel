package io.github.xororz.localdream.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 2.30: switches the user can flip in the app. Edit is ON by default (it was removed in 2.27 and is back, as a switch). */
object EaselFlags {
    private fun prefs(c: Context) = c.getSharedPreferences("easel_flags", Context.MODE_PRIVATE)
    var editOn by mutableStateOf(true)
        private set
    fun load(c: Context) { editOn = prefs(c).getBoolean("edit_on", true) }
    fun setEdit(c: Context, on: Boolean) { prefs(c).edit().putBoolean("edit_on", on).apply(); editOn = on }
}
