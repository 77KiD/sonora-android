package org.sonora.personal;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Scrobbling in the settings: the page of services a play is reported to, the form a service asks for and what follows its approval. Moved out of MainActivity as it was; `a` is the activity, whose onActivityResult hands the approval back here.
 */
final class ScrobbleSettings {
    final MainActivity a;
    ScrobbleSettings(MainActivity a){this.a=a;}
    private static final String[] SCROBBLE_NAMES={"Last.fm","Libre.fm","ListenBrainz","Maloja","teal.fm"};
    static String scrobbleName(String service){return SCROBBLE_NAMES[Math.max(0,Arrays.asList(Scrobbler.SERVICES).indexOf(service))];}
    private String scrobbleDetail(String service){
        return switch(service){case "lastfm"->a.getString(R.string.scrobble_lastfm_detail);case "listenbrainz"->a.getString(R.string.scrobble_listenbrainz_detail);case "maloja"->a.getString(R.string.scrobble_maloja_detail);case "tealfm"->a.getString(R.string.scrobble_tealfm_detail);default->null;};
    }
    void scrobblingPage(){
        TextView crumb=a.text("‹  "+a.getString(R.string.settings),12,a.MUTED);crumb.setPadding(a.dp(2),a.dp(14),0,0);crumb.setOnClickListener(v->a.open("settings"));a.rows.addView(crumb);
        a.pageTitle(R.string.scrobbling);
        for(String service:Scrobbler.SERVICES){
            if(!Scrobbler.linked(a,service)){a.settingRow(scrobbleName(service),scrobbleDetail(service),a.valueChevron(a.getString(R.string.scrobble_connect)),()->scrobbleConnect(service));continue;}
            String who=Scrobbler.name(a,service);
            String detail=Scrobbler.keyRefused(a,service)?a.getString(R.string.scrobble_key_refused):who.isEmpty()?a.getString(R.string.scrobble_on):a.getString(R.string.scrobble_as,who);
            // The switch pauses the service; a tap on the row offers to unlink it.
            a.settingRow(scrobbleName(service),detail,a.toggleSwitch(Scrobbler.enabled(a,service),on->Scrobbler.setEnabled(a,service,on)),
                ()->a.dialog().setTitle(scrobbleName(service)).setMessage(detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.scrobble_disconnect,(d,w)->{Scrobbler.forget(a,service);a.showRows();}).show());
        }
        // A service that already reports its own plays is switched off here, so no listen counts twice.
        List<String> sources=new ArrayList<>();if(a.youtube.ready)sources.add("youtube");if(a.account.ready)sources.add("spotify");for(String kind:MediaServer.KINDS)if(MediaServer.ready(a,kind))sources.add(kind);
        if(sources.isEmpty())return;
        a.settingGroup(R.string.streaming_services);
        for(String from:sources){String label=a.getString(a.sourceLabel(from));
            a.settingRow(a.getString(R.string.scrobble_source,label),a.getString(R.string.scrobble_source_detail,label),a.toggleSwitch(Scrobbler.scrobbles(a,from),on->Scrobbler.setScrobbles(a,from,on)),null);}
    }
    /** What was typed for the service being approved on its own page, held until that page comes back. */
    private JSONObject scrobbleTyped;private String scrobbleFor;
    /** The form a service asks for. What is typed goes to the service once, for the account it makes, and is not kept. */
    private void scrobbleConnect(String service){
        LinearLayout form=a.vertical();form.setPadding(a.dp(22),a.dp(6),a.dp(22),0);
        int plain=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,hidden=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,address=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI;
        // Each field by the name the native side reads it under; a field of the last kind may be left empty.
        String[] names;int[] hints,kinds;int needed;int asks=0;String signup=null;
        switch(service){
            case "lastfm"->{names=new String[]{"key","secret"};hints=new int[]{R.string.scrobble_api_key,R.string.scrobble_secret};kinds=new int[]{plain,hidden};needed=2;asks=R.string.scrobble_request;signup="https://www.last.fm/api/account/create";}
            case "listenbrainz"->{names=new String[]{"token","server"};hints=new int[]{R.string.scrobble_token,R.string.scrobble_server_optional};kinds=new int[]{hidden,address};needed=1;asks=R.string.scrobble_token_request;signup="https://listenbrainz.org/settings/";}
            case "maloja"->{names=new String[]{"server","key"};hints=new int[]{R.string.scrobble_server_address,R.string.scrobble_api_key};kinds=new int[]{address,hidden};needed=2;}
            case "tealfm"->{names=new String[]{"identifier","password"};hints=new int[]{R.string.scrobble_handle,R.string.scrobble_app_password};kinds=new int[]{plain,hidden};needed=2;asks=R.string.scrobble_password_request;signup="https://bsky.app/settings/app-passwords";}
            default->{names=new String[0];hints=new int[0];kinds=new int[0];needed=0;}
        }
        EditText[] boxes=new EditText[names.length];
        for(int i=0;i<names.length;i++){boxes[i]=a.field(hints[i],kinds[i]);form.addView(boxes[i]);}
        String detail=scrobbleDetail(service);
        if(detail!=null){TextView note=a.text(detail,12,a.MUTED);note.setLineSpacing(0,1.2f);note.setPadding(a.dp(4),a.dp(10),a.dp(4),0);form.addView(note);}
        AlertDialog.Builder asking=a.dialog().setTitle(a.getString(R.string.scrobble_title,scrobbleName(service))).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.scrobble_connect,null);
        if(signup!=null)asking.setNeutralButton(asks,null);
        android.app.AlertDialog shown=asking.show();
        // The page that makes a key opens beside the form, which stays to take the key.
        String where=signup;if(where!=null)shown.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->a.openUrl(where));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        go.setOnClickListener(v->{
            JSONObject typed=new JSONObject();
            try{for(int i=0;i<names.length;i++){String value=boxes[i].getText().toString().trim();if(value.isEmpty()&&i<needed){boxes[i].requestFocus();return;}typed.put(names[i],value);}}catch(JSONException e){return;}
            go.setEnabled(false);go.setText(R.string.server_connecting);
            boolean approved=service.equals("lastfm")||service.equals("librefm");
            a.io.execute(()->{
                String failure=null;JSONObject step=null;
                try{if(approved)step=Scrobbler.begin(service,typed);else Scrobbler.connect(a,service,typed);}
                catch(Exception e){failure=SyncDiagnostics.code(e);android.util.Log.w("Sonora","scrobble "+service+" link failed: "+failure);}
                String failed=failure;JSONObject next=step;
                a.main.post(()->{
                    if(!a.alive)return;
                    if(failed!=null){go.setEnabled(true);go.setText(R.string.scrobble_connect);a.toast(failed.equals("scrobble_key_refused")?R.string.scrobble_key_refused:R.string.scrobble_failed);return;}
                    shown.dismiss();
                    if(next==null){a.showRows();return;}
                    scrobbleTyped=typed;scrobbleFor=service;
                    a.startActivityForResult(new Intent(a,ScrobbleLoginActivity.class).putExtra(ScrobbleLoginActivity.URL,next.optString("url")).putExtra(ScrobbleLoginActivity.CALLBACK,next.optString("callback"))
                        .putExtra(ScrobbleLoginActivity.TITLE,a.getString(R.string.scrobble_title,scrobbleName(service))),MainActivity.SCROBBLE);
                });
            });
        });
    }
    /** The approval page came back: its token is traded for the account. Without one the link was given up. */
    void scrobbleApproved(String token){
        String service=scrobbleFor;JSONObject typed=scrobbleTyped;scrobbleFor=null;scrobbleTyped=null;
        if(token==null||service==null||typed==null)return;
        a.io.execute(()->{
            String failure=null;
            try{Scrobbler.finish(a,service,typed,token);}catch(Exception e){failure=SyncDiagnostics.code(e);android.util.Log.w("Sonora","scrobble "+service+" link failed: "+failure);}
            String failed=failure;
            a.main.post(()->{if(!a.alive)return;if(failed!=null)a.toast(failed.equals("scrobble_key_refused")?R.string.scrobble_key_refused:R.string.scrobble_failed);if(a.page.equals("scrobbling")||a.page.equals("settings"))a.showRows();});
        });
    }
}
