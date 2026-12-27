package com.botcore.vox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class ScheduledActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val command = intent?.getStringExtra("command") ?: return
        val service = Intent(context, FloatingService::class.java).putExtra("vox_scheduled_command", command)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
        } catch (_: Exception) {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launch.putExtra("vox_scheduled_command", command)
            try { context.startActivity(launch) } catch (_: Exception) {}
        }
        context.getSharedPreferences("vox_scheduled", Context.MODE_PRIVATE).edit().remove(intent.getIntExtra("id", -1).toString()).apply()
    }
}
