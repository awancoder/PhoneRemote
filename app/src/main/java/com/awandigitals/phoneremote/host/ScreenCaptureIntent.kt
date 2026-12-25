package com.awandigitals.phoneremote.host

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build

/** Intent izin rekam layar; Android 14+ langsung meminta seluruh layar. */
fun screenCaptureIntent(context: Context): Intent {
    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    return if (Build.VERSION.SDK_INT >= 34) {
        mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        mgr.createScreenCaptureIntent()
    }
}
