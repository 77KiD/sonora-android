package org.sonora.personal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Opt-in copyable sync outcomes: fixed codes/counts only, no identities, URLs or credentials. */
object SyncDiagnostics {
    @JvmStatic
    fun code(failure: Exception?): String = when (failure) {
        is NativeBridge.RequestException -> failure.code
        is JSONException -> "android_response_invalid"
        else -> "android_read_failed"
    }

    @JvmStatic
    fun message(code: String): Int = when (code) {
        "spotify_library_relogin", "sync_unauthorized", "yt_auth_rejected" -> R.string.sync_reason_login
        "sync_forbidden" -> R.string.sync_reason_forbidden
        "sync_rate_limited" -> R.string.sync_reason_rate
        "sync_network_blocked" -> R.string.sync_reason_blocked
        "sync_timeout" -> R.string.sync_reason_timeout
        "sync_network" -> R.string.sync_reason_network
        "sync_server_error" -> R.string.sync_reason_server
        "sync_response_invalid", "android_response_invalid" -> R.string.sync_reason_format
        "storage_failed" -> R.string.sync_reason_storage
        else -> R.string.sync_reason_source
    }

    @JvmStatic
    @Synchronized
    fun record(context: Context, platform: String?, operation: String?, code: String?, count: Int) {
        record(context, platform, operation, code, count, "android")
    }

    @JvmStatic
    @Synchronized
    fun record(context: Context, platform: String?, operation: String?, code: String?, count: Int, stage: String?) {
        try {
            val prefs = context.getSharedPreferences("sync_diagnostics", 0)
            val old = JSONArray(prefs.getString("records", "[]"))
            val records = JSONArray()
            for (i in maxOf(0, old.length() - 29) until old.length()) records.put(old.get(i))
            records.put(
                JSONObject().put("time_ms", System.currentTimeMillis()).put("platform", platform).put("operation", operation)
                    .put("code", code).put("count", count).put("stage", stage)
            )
            prefs.edit().putString("records", records.toString()).apply()
        } catch (ignored: JSONException) {
        }
    }

    @JvmStatic
    fun report(context: Context): String = try {
        JSONObject().put("app_version", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("android_api", Build.VERSION.SDK_INT)
            .put("abi", Build.SUPPORTED_ABIS[0])
            .put("records", JSONArray(context.getSharedPreferences("sync_diagnostics", 0).getString("records", "[]")))
            .toString(2)
    } catch (ignored: Exception) {
        "Sonora sync diagnostics unavailable"
    }

    @JvmStatic
    fun copy(context: Context) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Sonora sync diagnostics", report(context)))
        Toast.makeText(context, R.string.sync_diagnostics_copied, Toast.LENGTH_LONG).show()
    }
}
