package org.sonora.personal

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast

/**
 * What the system's installer says of an update handed to it by [Updates]: it wants the listener's word, which
 * opens its own window asking for it, or the update was installed, or it was not.
 */
class UpdateReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val ask: Intent = (
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                ) ?: return
            try {
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w("Sonora", "update: the installer's window did not open: $e")
            }
            return
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            Log.i("Sonora", "update installed")
            return
        }
        Log.w("Sonora", "update not installed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        // Turned down by the listener is not a failure to tell them of.
        if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            Toast.makeText(context, Languages.string(context, R.string.update_install_failed), Toast.LENGTH_LONG).show()
        }
    }
}
