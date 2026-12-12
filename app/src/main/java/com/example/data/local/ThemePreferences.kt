package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.earnUltimateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "earn_ultimate_preferences"
)

class ThemePreferences(private val context: Context) {

    private val isDarkModeKey = booleanPreferencesKey("is_dark_mode")
    private val adConsentGrantedKey = booleanPreferencesKey("ad_consent_granted")

    val isDarkModeFlow: Flow<Boolean> = context.earnUltimateDataStore.data.map { prefs ->
        prefs[isDarkModeKey] ?: true
    }

    val adConsentGrantedFlow: Flow<Boolean> = context.earnUltimateDataStore.data.map { prefs ->
        prefs[adConsentGrantedKey] ?: true
    }

    suspend fun setDarkMode(isDarkMode: Boolean) {
        context.earnUltimateDataStore.edit { prefs ->
            prefs[isDarkModeKey] = isDarkMode
        }
    }

    suspend fun setAdConsentGranted(granted: Boolean) {
        context.earnUltimateDataStore.edit { prefs ->
            prefs[adConsentGrantedKey] = granted
        }
    }
}
