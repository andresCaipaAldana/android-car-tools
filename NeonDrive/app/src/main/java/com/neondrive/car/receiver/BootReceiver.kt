package com.neondrive.car.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.overlay.CarDockOverlayService
import com.neondrive.car.ui.MainActivity

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON" ||
            action == "com.tw.action.ACC_ON" ||
            action == "com.ts.action.ACC_ON"
        ) {
            val prefs = NeonDriveApp.instance.prefs
            if (prefs.autoStartOnBoot && prefs.overlayEnabled) {
                CarDockOverlayService.startIfPermitted(context)
            }
            if (prefs.autoOpenAppOnBoot) {
                try {
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                    context.startActivity(launch)
                } catch (_: Throwable) {
                }
            }
        }
    }
}
