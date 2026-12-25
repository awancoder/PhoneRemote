package com.awandigitals.phoneremote.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent

/** Mencari [Activity] pemilik dari sebuah [Context] Compose. */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Membuka layar pengaturan; bila tidak tersedia di perangkat/OEM ini, coba [fallback]. */
fun Context.startActivitySafely(intent: Intent, fallback: Intent? = null) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        if (fallback != null) {
            try {
                startActivity(fallback)
            } catch (_: ActivityNotFoundException) {
                // tidak ada yang bisa dibuka
            }
        }
    } catch (_: SecurityException) {
        fallback?.let { runCatching { startActivity(it) } }
    }
}
