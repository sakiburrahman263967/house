package com.sakib.mymoviehouse.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object ThemeStore {
    private const val PREFS_NAME = "mmh_theme_prefs"
    private const val KEY_LIGHT_MODE = "is_light_neomorphism_v1"

    private var prefs: android.content.SharedPreferences? = null
    private val _isLight = MutableStateFlow(false)
    val isLight: StateFlow<Boolean> = _isLight.asStateFlow()

    var isLightCompose by mutableStateOf(false)
        private set

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val saved = sp.getBoolean(KEY_LIGHT_MODE, false)
        _isLight.value = saved
        isLightCompose = saved
    }

    fun toggle() {
        setLight(!_isLight.value)
    }

    fun setLight(light: Boolean) {
        _isLight.value = light
        isLightCompose = light
        prefs?.edit()?.putBoolean(KEY_LIGHT_MODE, light)?.apply()
    }
}
