package com.khodroyar.app.ui.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * 7.0.8: the app now declares CAMERA (the report scanner's live camera). Android then refuses the system camera
 * intent (ACTION_IMAGE_CAPTURE) too unless the permission is granted, so every camera button asks first.
 * Returns `gate(action)`: runs [action] at once when allowed, otherwise asks and runs it only after «اجازه».
 */
@Composable
fun rememberCameraGate(onDenied: () -> Unit): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val denied by rememberUpdatedState(onDenied)
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pending
        pending = null
        if (granted) action?.invoke() else denied()
    }
    return remember(launcher, context) {
        { action: () -> Unit ->
            if (hasCameraPermission(context)) action()
            else {
                pending = action
                runCatching { launcher.launch(Manifest.permission.CAMERA) }.onFailure { pending = null; denied() }
            }
        }
    }
}

fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
