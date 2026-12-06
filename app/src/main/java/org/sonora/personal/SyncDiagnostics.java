package org.sonora.personal;

import android.content.*;
import android.os.Build;
import org.json.*;

/** Opt-in copyable sync outcomes: fixed codes/counts only, no identities, URLs or credentials. */
final class SyncDiagnostics {
    static String code(Exception failure){return failure instanceof NativeBridge.RequestException request?request.code:failure instanceof JSONException?"android_response_invalid":"android_read_failed";}
    static int message(String code){return switch(code){
        case "spotify_library_relogin","sync_unauthorized","yt_auth_rejected"->R.string.sync_reason_login;
        case "sync_forbidden"->R.string.sync_reason_forbidden;
        case "sync_rate_limited"->R.string.sync_reason_rate;
        case "sync_network_blocked"->R.string.sync_reason_blocked;
        case "sync_timeout"->R.string.sync_reason_timeout;
        case "sync_network"->R.string.sync_reason_network;
        case "sync_server_error"->R.string.sync_reason_server;
        case "sync_response_invalid","android_response_invalid"->R.string.sync_reason_format;
        case "storage_failed"->R.string.sync_reason_storage;
        default->R.string.sync_reason_source;
    };}
    static synchronized void record(Context context,String platform,String operation,String code,int count){
        record(context,platform,operation,code,count,"android");
    }
    static synchronized void record(Context context,String platform,String operation,String code,int count,String stage){
        try{var prefs=context.getSharedPreferences("sync_diagnostics",0);JSONArray old=new JSONArray(prefs.getString("records","[]")),records=new JSONArray();
            for(int i=Math.max(0,old.length()-29);i<old.length();i++)records.put(old.get(i));
            records.put(new JSONObject().put("time_ms",System.currentTimeMillis()).put("platform",platform).put("operation",operation).put("code",code).put("count",count).put("stage",stage));
            prefs.edit().putString("records",records.toString()).apply();
        }catch(JSONException ignored){}
    }
    static String report(Context context){
        try{return new JSONObject().put("app_version",context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName).put("android_api",Build.VERSION.SDK_INT)
            .put("abi",Build.SUPPORTED_ABIS[0]).put("records",new JSONArray(context.getSharedPreferences("sync_diagnostics",0).getString("records","[]"))).toString(2);
        }catch(Exception ignored){return "Sonora sync diagnostics unavailable";}
    }
    static void copy(Context context){((ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Sonora sync diagnostics",report(context)));android.widget.Toast.makeText(context,R.string.sync_diagnostics_copied,android.widget.Toast.LENGTH_LONG).show();}
}
