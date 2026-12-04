package com.annie.appianway.platform

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

private const val ASKED_FOR_FROM = 37

private const val LOCAL_NETWORK = Manifest.permission.ACCESS_LOCAL_NETWORK

internal class AndroidLocalNetworkAccess(private val context: Context) : LocalNetworkAccess {

    override fun isBlocked(): Boolean =
        Build.VERSION.SDK_INT >= ASKED_FOR_FROM && context.checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    override fun openSystemSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // doesnt exist on this device
        }
    }
}

@Composable
actual fun rememberLocalNetworkPermissionRequest(onAnswer: (PermissionAnswer) -> Unit): () -> Unit {
    val activity = LocalActivity.current
    val callback by rememberUpdatedState(onAnswer)
    val question = remember(activity) { PermissionQuestion(activity, arrayOf(LOCAL_NETWORK)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        callback(if (granted) PermissionAnswer.Granted else PermissionAnswer.Denied(canAskAgain = question.canAskAgain()))
    }
    return remember(launcher, question) {
        {
            if (Build.VERSION.SDK_INT >= ASKED_FOR_FROM) {
                question.asking()
                launcher.launch(LOCAL_NETWORK)
            } else {
                callback(PermissionAnswer.Granted)
            }
        }
    }
}
