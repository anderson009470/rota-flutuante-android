package com.example.rotaflutuante.config

import android.content.Context
import android.content.SharedPreferences

object AppPrefs {
    private const val PREFS_NAME = "rota_flutuante_prefs"

    const val KEY_SERVICE_ENABLED = "service_enabled"
    const val KEY_BUBBLE_ENABLED = "bubble_enabled"
    const val KEY_ALL_APPS = "all_apps_selected"
    const val KEY_SELECTED_APPS = "selected_apps"
    const val KEY_THEME_MODE = "theme_mode" // "auto", "light", "dark"

    const val PKG_IFOOD = "br.com.ifood.driver.app"
    const val PKG_99 = "com.taxis99.driver"
    const val PKG_UBER = "com.ubercab.driver"

    val DEFAULT_PACKAGES = listOf(PKG_IFOOD, PKG_99, PKG_UBER)

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isServiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SERVICE_ENABLED, true)

    fun setServiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SERVICE_ENABLED, enabled).apply()
    }

    fun isBubbleEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BUBBLE_ENABLED, true)

    fun setBubbleEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BUBBLE_ENABLED, enabled).apply()
    }

    fun getSelectedPackages(context: Context): MutableSet<String> {
        val saved = prefs(context).getStringSet(KEY_SELECTED_APPS, null)
        return if (saved == null) DEFAULT_PACKAGES.toMutableSet() else saved.toMutableSet()
    }

    fun setSelectedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit()
            .putStringSet(KEY_SELECTED_APPS, packages.toSet())
            .putBoolean(KEY_ALL_APPS, packages.containsAll(DEFAULT_PACKAGES))
            .apply()
    }

    fun getThemeMode(context: Context): String =
        prefs(context).getString(KEY_THEME_MODE, "auto") ?: "auto"

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode).apply()
    }
}
