package com.example.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.yaFatouPrefs by preferencesDataStore(name = "ya_fatou_local_prefs")

class ThemePreferencesStore(private val context: Context) {
    private val displayNameKey = stringPreferencesKey("display_name")
    private val languageKey = stringPreferencesKey("language")
    private val schoolLevelKey = stringPreferencesKey("school_level")
    private val themeKey = stringPreferencesKey("theme_mode")
    private val webSearchDefaultKey = booleanPreferencesKey("web_search_default")
    private val autoReadAloudKey = booleanPreferencesKey("auto_read_aloud")
    private val reasoningModeKey = stringPreferencesKey("reasoning_mode")

    val themeModeFlow: Flow<AppThemeMode> = context.yaFatouPrefs.data.map { prefs ->
        val raw = prefs[themeKey]
        AppThemeMode.entries.firstOrNull { it.name == raw } ?: AppThemeMode.OBSIDIAN_NEON
    }

    val localProfileFlow: Flow<UserProfile> = context.yaFatouPrefs.data.map { prefs ->
        UserProfile(
            id = "local_guest",
            userId = "local_guest",
            displayName = prefs[displayNameKey]?.takeIf { it.isNotBlank() } ?: "Explorateur YA FATOU",
            email = null,
            language = prefs[languageKey] ?: "fr",
            schoolLevel = prefs[schoolLevelKey] ?: SchoolLevel.LYCEE.name,
            themeMode = prefs[themeKey] ?: AppThemeMode.OBSIDIAN_NEON.name,
            webSearchDefault = prefs[webSearchDefaultKey] ?: false,
            autoReadAloud = prefs[autoReadAloudKey] ?: false,
            reasoningMode = prefs[reasoningModeKey] ?: ReasoningMode.BALANCED.name
        )
    }

    suspend fun saveThemeMode(mode: AppThemeMode) {
        context.yaFatouPrefs.edit { prefs ->
            prefs[themeKey] = mode.name
        }
    }

    suspend fun saveLocalProfile(
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: String,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ) {
        context.yaFatouPrefs.edit { prefs ->
            prefs[displayNameKey] = displayName.trim().take(100).ifBlank { "Explorateur YA FATOU" }
            prefs[languageKey] = language.trim().take(30).ifBlank { "fr" }
            prefs[schoolLevelKey] = schoolLevel
            prefs[themeKey] = themeMode
            prefs[webSearchDefaultKey] = webSearchDefault
            prefs[autoReadAloudKey] = autoReadAloud
            prefs[reasoningModeKey] = reasoningMode
        }
    }
}
