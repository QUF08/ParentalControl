package com.pgkchamps.parentalcontrol.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.security.LocalStorage

class UpdateResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""

        if (intent.getBooleanExtra(EXTRA_REAPPLY_UNINSTALL_RESTRICTION, false)) {
            val storage = LocalStorage(context)
            DevicePolicyHelper(context).setInstallSessionRestrictionsEnabled(storage.hasInstallSessionActive())
        }

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirmIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
                    context.startActivity(it)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "PackageInstaller operation succeeded")
            }
            else -> {
                Log.e(TAG, "PackageInstaller status=$status: $message")
            }
        }
    }

    companion object {
        private const val TAG = "UpdateResultReceiver"
        const val EXTRA_REAPPLY_UNINSTALL_RESTRICTION = "extra_reapply_uninstall_restriction"
    }
}