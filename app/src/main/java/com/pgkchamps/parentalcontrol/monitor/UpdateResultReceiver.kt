package com.pgkchamps.parentalcontrol.monitor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.pgkchamps.parentalcontrol.R
import com.pgkchamps.parentalcontrol.admin.DevicePolicyHelper
import com.pgkchamps.parentalcontrol.data.security.LocalStorage

class UpdateResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""

        if (intent.getBooleanExtra(EXTRA_REAPPLY_UNINSTALL_RESTRICTION, false)) {
            val storage = LocalStorage(context)
            DevicePolicyHelper(context).setInstallSessionRestrictionsEnabled(storage.hasInstallSessionActive())
            return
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
                Toast.makeText(context.applicationContext, "Обновление успешно установлено", Toast.LENGTH_LONG).show()
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                Log.w(TAG, "Update aborted by user")
            }
            else -> {
                val text = "Ошибка обновления ($status): $message"
                Log.e(TAG, text)
                Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
                showErrorNotification(context, text)
            }
        }
    }

    private fun showErrorNotification(context: Context, message: String) {
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            val channelId = "update_status_channel"
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Статус обновлений", NotificationManager.IMPORTANCE_HIGH)
            )
            val notif = android.app.Notification.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Ошибка установки обновления")
                .setContentText(message)
                .setAutoCancel(true)
                .build()
            nm.notify(2025, notif)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "UpdateResultReceiver"
        const val EXTRA_REAPPLY_UNINSTALL_RESTRICTION = "extra_reapply_uninstall_restriction"
    }
}