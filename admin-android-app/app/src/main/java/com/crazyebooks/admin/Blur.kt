package com.crazyebooks.admin

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi

/**
 * Privacy blur, kept in its own class on purpose.
 *
 * RenderEffect only exists from Android 12 (API 31). If it is referenced directly inside an
 * activity method, older ART builds can fail to verify that method and the app dies with
 * NoClassDefFoundError on launch. Isolating it here means the class is only loaded when the
 * caller has already checked the SDK level, so pre-12 devices never touch it. The masked text
 * is the real protection either way; the blur is the second layer.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun View.applyPrivacyBlur(on: Boolean) {
    setRenderEffect(if (on) RenderEffect.createBlurEffect(5f, 5f, Shader.TileMode.CLAMP) else null)
}
