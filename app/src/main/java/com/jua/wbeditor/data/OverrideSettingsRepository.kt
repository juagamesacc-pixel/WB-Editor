package com.jua.wbeditor.data

import android.content.Context
import com.jua.wbeditor.dsl.OverrideParseResult
import com.jua.wbeditor.dsl.OverrideScriptHelper
import com.jua.wbeditor.dsl.OverrideSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class OverrideSettingsRepository(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settingsScript = MutableStateFlow(loadInitialScript())
    val settingsScript: StateFlow<String> = _settingsScript.asStateFlow()

    private val _parsedResult = MutableStateFlow(OverrideScriptHelper.parseOverrideOnly(_settingsScript.value))
    val parsedResult: StateFlow<OverrideParseResult> = _parsedResult.asStateFlow()

    private fun loadInitialScript(): String {
        val saved = prefs.getString(KEY_OVERRIDE_SCRIPT, null)
        return if (saved != null) saved else OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
    }

    fun currentScript(): String = _settingsScript.value

    fun currentSpec(): OverrideSpec = _parsedResult.value.spec

    fun saveScript(newScript: String): OverrideParseResult {
        val normalized = newScript.replace("\r\n", "\n")
        val result = OverrideScriptHelper.parseOverrideOnly(normalized)
        prefs.edit().putString(KEY_OVERRIDE_SCRIPT, normalized).apply()
        _settingsScript.value = normalized
        _parsedResult.value = result
        return result
    }

    fun resetToDefault(): String {
        val def = OverrideScriptHelper.DEFAULT_SETTINGS_SCRIPT
        saveScript(def)
        return def
    }

    companion object {
        private const val PREFS_NAME = "scribeforge_override_prefs"
        private const val KEY_OVERRIDE_SCRIPT = "default_override_script"
    }
}
