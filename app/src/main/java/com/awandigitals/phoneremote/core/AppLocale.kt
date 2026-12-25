package com.awandigitals.phoneremote.core

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import java.util.Locale

/** Bahasa aplikasi, terlepas dari bahasa sistem. Default: Inggris. */
enum class AppLanguage(val tag: String, val nativeName: String) {
    ENGLISH("en", "English"),
    INDONESIAN("id", "Bahasa Indonesia"),
}

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Context dengan resource sesuai bahasa pilihan pengguna. */
fun Context.localized(): Context {
    val config = Configuration(resources.configuration)
    config.setLocale(Locale.forLanguageTag(AppPreferences.readLanguage(this).tag))
    return createConfigurationContext(config)
}

/** Untuk teks di luar UI (service, repository): bahasa dibaca saat dipanggil. */
fun Context.tr(@StringRes id: Int, vararg args: Any): String = localized().getString(id, *args)
