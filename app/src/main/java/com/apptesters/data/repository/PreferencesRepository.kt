package com.apptesters.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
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
    private val discoverBaselineMsKey = longPreferencesKey("discover_baseline_ms")
    private val seenAppIdsKey = stringPreferencesKey("seen_app_ids")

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

    val seenAppIdsFlow: Flow<Set<String>> = context.dataStore.data.map { prefs ->
        parseOrderedIds(prefs[seenAppIdsKey]).toSet()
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

    suspend fun getOrCreateDiscoverBaseline(): Long {
        var baseline = 0L
        context.dataStore.edit { prefs ->
            val existing = prefs[discoverBaselineMsKey]
            if (existing != null) {
                baseline = existing
            } else {
                val now = System.currentTimeMillis()
                prefs[discoverBaselineMsKey] = now
                baseline = now
            }
        }
        return baseline
    }

    suspend fun markAppSeen(appId: String) {
        val cleanId = appId.trim()
        if (cleanId.isEmpty()) return
        context.dataStore.edit { prefs ->
            val updated = parseOrderedIds(prefs[seenAppIdsKey]).toMutableList()
            updated.removeAll { it == cleanId }
            updated.add(cleanId)
            val capped = if (updated.size > MAX_SEEN_APP_IDS) {
                updated.takeLast(MAX_SEEN_APP_IDS)
            } else {
                updated
            }
            prefs[seenAppIdsKey] = capped.joinToString(",")
        }
    }

    private fun parseOrderedIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    private companion object {
        const val MAX_SEEN_APP_IDS = 500
    }
}
