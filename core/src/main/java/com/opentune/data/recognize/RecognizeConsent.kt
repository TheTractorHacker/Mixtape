package com.opentune.data.recognize

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Naming a song by listening needs an outside service: a short audio fingerprint (never the recording) goes
 * to Shazam. Nothing else in the app talks to anyone but your own server, so this is off until the person
 * says yes, and can be turned off again in Settings. [Recognizer] asks [Shazam] only while this is on.
 */
object RecognizeConsent {
    private val _allowed = MutableStateFlow(false)
    val allowed: StateFlow<Boolean> = _allowed.asStateFlow()
    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences("recognize_consent", Context.MODE_PRIVATE)
        _allowed.value = prefs!!.getBoolean("shazam", false)
    }

    fun set(context: Context, value: Boolean) {
        init(context)
        prefs!!.edit().putBoolean("shazam", value).apply()
        _allowed.value = value
    }
}
