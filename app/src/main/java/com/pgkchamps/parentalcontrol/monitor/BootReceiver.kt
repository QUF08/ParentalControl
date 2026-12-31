package com.pgkchamps.parentalcontrol.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pgkchamps.parentalcontrol.data.model.DeviceRole
import com.pgkchamps.parentalcontrol.data.security.LocalStorage

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val storage = LocalStorage(context)
            if (storage.getRole() == DeviceRole.CHILD && storage.getFamilyId() != null) {
                ChildMonitorService.start(context)
            }
        }
    }
}