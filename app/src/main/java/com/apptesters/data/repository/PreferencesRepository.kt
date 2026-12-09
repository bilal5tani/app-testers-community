package com.apptesters.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

class PreferencesRepository(private val context: Context) {
    private val themeKey = stringPreferencesKey("theme")
    private val languageKey = stringPreferencesKey("language")
    private val communityGroupJoinedKey = booleanPreferencesKey("community_group_joined")
    private val communityGroupPromptSeenKey = booleanPreferencesKey("community_group_prompt_seen")

    val themeFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[themeKey] ?: "system"
    }

    val languageFlow: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[languageKey] ?: "en"
    }

    val communityGroupJoinedFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[communityGroupJoinedKey] ?: false
    }

    val communityGroupPromptSeenFlow: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[communityGroupPromptSeenKey] ?: false
    }

    suspend fun setTheme(theme: String) {
        context.dataStore.edit { prefs ->
            prefs[themeKey] = theme
        }
    }

    suspend fun setLanguage(language: String) {
        context.dataStore.edit { prefs ->
            prefs[languageKey] = language
        }
    }

    suspend fun setCommunityGroupJoined(joined: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[communityGroupJoinedKey] = joined
            if (joined) prefs[communityGroupPromptSeenKey] = true
        }
    }

    suspend fun setCommunityGroupPromptSeen(seen: Boolean = true) {
        context.dataStore.edit { prefs ->
            prefs[communityGroupPromptSeenKey] = seen
        }
    }
}
