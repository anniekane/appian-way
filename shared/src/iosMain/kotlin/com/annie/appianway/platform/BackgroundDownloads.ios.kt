package com.annie.appianway.platform

import androidx.compose.runtime.Composable
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid

// iOS doesn't like background downloads so it asks for a bit of time to finish download or cleanly pause when app goes to bg
internal object GraceBackedDownloads : BackgroundDownloads {
    private var active = false
    private var watching = false
    private var task: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var leftUnattended: (() -> Unit)? = null

    override fun onLeftUnattended(tell: () -> Unit) {
        leftUnattended = tell
    }

    override fun setActive(active: Boolean) {
        this.active = active
        if (!active) {
            end()
            return
        }
        if (watching) return
        watching = true
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            if (this.active) begin()
        }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            end()
        }
    }

    private fun begin() {
        if (task != UIBackgroundTaskInvalid) return
        task = UIApplication.sharedApplication.beginBackgroundTaskWithName("Offline base map download") {
            if (active) leftUnattended?.invoke()
            end()
        }
    }

    private fun end() {
        val current = task
        if (current == UIBackgroundTaskInvalid) return
        task = UIBackgroundTaskInvalid
        UIApplication.sharedApplication.endBackgroundTask(current)
    }
}

@Composable
actual fun rememberNotificationPermissionRequest(): () -> Unit = {}
