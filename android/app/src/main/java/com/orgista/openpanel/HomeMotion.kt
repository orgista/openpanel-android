package com.orgista.openpanel

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

object HomeMotion {
    fun enabled(context: Context) = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
}

val LocalHomeVisible = staticCompositionLocalOf { true }
val LocalHomeMotion = staticCompositionLocalOf { true }
val LocalHomeEntrance = staticCompositionLocalOf<MutableSet<String>> { mutableSetOf() }

@Composable
fun rememberHomeMotion(): Boolean {
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(HomeMotion.enabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { enabled = HomeMotion.enabled(context) }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return enabled
}
