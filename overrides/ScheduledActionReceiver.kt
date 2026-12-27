package com.botcore.vox
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ScheduledActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                VoxScheduleManager.restore(context)
                return
            }
        }
        val command = intent?.getStringExtra("command")?.trim().orEmpty()
        if (command.isBlank()) return
        val id = intent?.getIntExtra("id", -1) ?: -1
        val service = Intent(context, FloatingService::class.java)
            .putExtra("vox_scheduled_command", command).putExtra("vox_scheduled_id", id)
        try {
            context.startForegroundService(service)
        } catch (_: Exception) {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            launch.putExtra("vox_scheduled_command", command).putExtra("vox_scheduled_id", id)
            try { context.startActivity(launch) } catch (_: Exception) { }
        }
    }
}
