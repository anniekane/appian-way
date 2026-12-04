package com.annie.appianway.platform

import android.app.Activity
import android.os.SystemClock

internal class PermissionQuestion(private val activity: Activity?, private val permissions: Array<String>) {
    private var rationaleBefore = false
    private var askedAt = 0L

    fun asking() {
        rationaleBefore = rationale()
        askedAt = SystemClock.uptimeMillis()
    }

    fun canAskAgain(): Boolean = canAskAgain(rationaleBefore, rationale(), SystemClock.uptimeMillis() - askedAt)

    private fun rationale(): Boolean = activity != null && permissions.any { activity.shouldShowRequestPermissionRationale(it) }

    companion object {
        const val ANSWERED_WITHOUT_ASKING_MILLIS = 400L

        fun canAskAgain(rationaleBefore: Boolean, rationaleAfter: Boolean, millisTaken: Long): Boolean = when {
            rationaleAfter -> true
            rationaleBefore -> false
            else -> millisTaken >= ANSWERED_WITHOUT_ASKING_MILLIS
        }
    }
}
