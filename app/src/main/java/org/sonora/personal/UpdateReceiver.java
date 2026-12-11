package org.sonora.personal;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.util.Log;
import android.widget.Toast;

/**
 * What the system's installer says of an update handed to it by {@link Updates}: it wants the listener's word, which
 * opens its own window asking for it, or the update was installed, or it was not.
 */
public final class UpdateReceiver extends BroadcastReceiver {
    @SuppressWarnings("deprecation")
    @Override public void onReceive(Context context,Intent intent){
        int status=intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);
        if(status==PackageInstaller.STATUS_PENDING_USER_ACTION){
            Intent ask=Build.VERSION.SDK_INT>=33?intent.getParcelableExtra(Intent.EXTRA_INTENT,Intent.class):intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if(ask==null)return;
            try{context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
            catch(Exception e){Log.w("Sonora","update: the installer's window did not open: "+e);}
            return;
        }
        if(status==PackageInstaller.STATUS_SUCCESS){Log.i("Sonora","update installed");return;}
        Log.w("Sonora","update not installed: "+status+" "+intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        // Turned down by the listener is not a failure to tell them of.
        if(status!=PackageInstaller.STATUS_FAILURE_ABORTED)Toast.makeText(context,Languages.string(context,R.string.update_install_failed),Toast.LENGTH_LONG).show();
    }
}
