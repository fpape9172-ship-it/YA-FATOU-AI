package com.example.core

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vocationalProgressPrefs by preferencesDataStore(name = "ya_fatou_vocational_progress")

/**
 * Device-local DataStore persistence for learner progression inside Formation Professionnelle.
 * Keeps no personal account requirement and does not alter the existing Room database schema.
 */
class VocationalProgressStore(private val context: Context) {
    private val completedKeysPref = stringSetPreferencesKey("completed_activity_keys")
    private val lastDomainPref = stringPreferencesKey("last_domain")
    private val lastLevelPref = stringPreferencesKey("last_level")
    private val lastUpdatedPref = longPreferencesKey("last_updated_ms")

    val progressFlow: Flow<VocationalProgressSnapshot> = context.vocationalProgressPrefs.data.map { prefs ->
        VocationalProgressSnapshot(
            completedKeys = prefs[completedKeysPref].orEmpty(),
            lastDomainName = prefs[lastDomainPref],
            lastLevelName = prefs[lastLevelPref],
            lastUpdatedAtMs = prefs[lastUpdatedPref] ?: 0L
        )
    }

    suspend fun markActivityCompleted(
        domain: VocationalDomain,
        level: VocationalLevel,
        activity: VocationalActivity
    ) {
        val key = VocationalProgressSnapshot.progressKey(domain, level, activity)
        context.vocationalProgressPrefs.edit { prefs ->
            val current = prefs[completedKeysPref].orEmpty()
            prefs[completedKeysPref] = current + key
            prefs[lastDomainPref] = domain.name
            prefs[lastLevelPref] = level.name
            prefs[lastUpdatedPref] = System.currentTimeMillis()
        }
    }

    suspend fun toggleActivityCompleted(
        domain: VocationalDomain,
        level: VocationalLevel,
        activity: VocationalActivity
    ) {
        val key = VocationalProgressSnapshot.progressKey(domain, level, activity)
        context.vocationalProgressPrefs.edit { prefs ->
            val current = prefs[completedKeysPref].orEmpty()
            prefs[completedKeysPref] = if (key in current) current - key else current + key
            prefs[lastDomainPref] = domain.name
            prefs[lastLevelPref] = level.name
            prefs[lastUpdatedPref] = System.currentTimeMillis()
        }
    }

    suspend fun resetProgress() {
        context.vocationalProgressPrefs.edit { prefs ->
            prefs.remove(completedKeysPref)
            prefs.remove(lastDomainPref)
            prefs.remove(lastLevelPref)
            prefs[lastUpdatedPref] = System.currentTimeMillis()
        }
    }
}
