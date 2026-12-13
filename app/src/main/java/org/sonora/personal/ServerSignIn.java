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
 * Signing in to a music server of one's own, to Plex and to Tidal, with the menu that leads there, the choice of libraries and Deezer's profiles. Moved out of MainActivity as it was; `a` is the activity.
 */
final class ServerSignIn {
    final MainActivity a;
    ServerSignIn(MainActivity a){this.a=a;}
    void serverActions(String kind){
        // Deezer and Apple Music sign in on the service's own website, as the desktop's sign-in window does.
        if(!MediaServer.ready(a,kind)){if(WebAccount.is(kind))a.startActivityForResult(new Intent(a,WebLoginActivity.class).putExtra(WebLoginActivity.KIND,kind),993);else if(kind.equals("tidal"))tidalLogin();else serverLogin(kind);return;}
        List<Integer> labels=new ArrayList<>(Arrays.asList(R.string.server_use,R.string.server_sync));
        List<Runnable> actions=new ArrayList<>(Arrays.<Runnable>asList(()->{a.selectSource(kind);a.open("home");},()->a.syncServer(kind)));
        if(MediaServer.own(kind)){labels.add(R.string.server_libraries);actions.add(()->chooseLibraries(kind));}
        if(kind.equals("jellyfin")){labels.add(R.string.remote_players);actions.add(()->a.pickPlayer(null));}
        if(kind.equals("deezer")){labels.add(R.string.deezer_profiles);actions.add(this::deezerProfiles);}
        labels.add(R.string.server_logout);actions.add(
            ()->a.confirmSignOut(R.string.server_logout,()->{
                if(PlaybackService.current!=null&&PlaybackService.current.source.equals(kind))PlaybackService.command(a,"stop");
                MediaServer.forget(a,kind);Offline.drop(a,kind);if(WebAccount.is(kind))a.forgetHome(kind);if(kind.equals("deezer"))a.getSharedPreferences("deezer",0).edit().clear().apply();a.library.synced(kind,Collections.emptyList());a.getSharedPreferences(kind+"_library",0).edit().clear().apply();a.loadPlaylists();
                if(a.source.equals(kind))a.source="all";a.drawTabs();a.showRows();}));
        a.choose(MediaServer.label(kind),labels,actions);
    }
    /** A Deezer family plan's profiles: each has its own songs and playlists, so the library is read again after a switch. */
    private void deezerProfiles(){
        a.notice(a.getString(R.string.loading));
        a.io.execute(()->{
            JSONArray found=null;try{found=WebMusic.deezerProfiles(a);}catch(Exception e){android.util.Log.w("Sonora","deezer profiles "+MainActivity.why(e));}
            JSONArray all=found;
            a.main.post(()->{
                if(!a.alive)return;a.notice("");
                if(all==null){a.toast(R.string.server_failed);return;}
                if(all.length()<2){a.toast(R.string.deezer_profiles_none);return;}
                String[] names=new String[all.length()];int current=-1;
                for(int i=0;i<all.length();i++){JSONObject one=all.optJSONObject(i);names[i]=one.optString("name")+(one.optString("detail").isEmpty()?"":" · "+one.optString("detail"));if(one.optBoolean("current"))current=i;}
                int on=current;
                a.dialog().setTitle(R.string.deezer_profiles).setSingleChoiceItems(names,current,(d,which)->{
                    d.dismiss();if(which==on)return;String id=all.optJSONObject(which).optString("id");
                    a.notice(a.getString(R.string.loading));
                    a.io.execute(()->{
                        boolean moved=true;try{WebMusic.deezerSwitch(a,id);}catch(Exception e){moved=false;android.util.Log.w("Sonora","deezer switch "+MainActivity.why(e));}
                        boolean done=moved;
                        a.main.post(()->{
                            if(!a.alive)return;a.notice("");
                            if(!done){a.toast(R.string.deezer_profile_failed);return;}
                            a.library.synced("deezer",Collections.emptyList());a.getSharedPreferences("deezer_library",0).edit().clear().apply();a.loadPlaylists();
                            a.forgetHome("deezer");a.deezerFollowed=null;a.deezerFollowedAsked=false;a.toast(R.string.deezer_profile_switched);a.showRows();a.syncServer("deezer");
                        });
                    });
                }).setNegativeButton(R.string.cancel,null).show();
            });
        });
    }
    /** Which of a server's music libraries are read. The server is read again once the choice changes. */
    private void chooseLibraries(String kind){
        a.notice(a.getString(R.string.loading));
        a.io.execute(()->{
            JSONArray found=null;try{found=MediaServer.libraries(a,kind);}catch(Exception e){android.util.Log.w("Sonora","server libraries "+MainActivity.why(e));}
            JSONArray all=found;List<String> chosen=MediaServer.chosen(a,kind);
            a.main.post(()->{
                if(!a.alive)return;a.notice("");
                if(all==null||all.length()==0){a.toast(R.string.server_failed);return;}
                String[] names=new String[all.length()];boolean[] on=new boolean[all.length()];
                for(int i=0;i<names.length;i++){JSONObject o=all.optJSONObject(i);names[i]=o.optString("name");on[i]=chosen.isEmpty()||chosen.contains(o.optString("id"));}
                a.dialog().setTitle(R.string.server_libraries).setMultiChoiceItems(names,on,(d,which,checked)->on[which]=checked).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
                    List<String> picked=new ArrayList<>();for(int i=0;i<on.length;i++)if(on[i])picked.add(all.optJSONObject(i).optString("id"));
                    if(picked.isEmpty()){a.toast(R.string.server_libraries_none);return;}
                    try{MediaServer.choose(a,kind,picked.size()==on.length?new ArrayList<>():picked);}catch(Exception e){a.toast(R.string.server_failed);return;}
                    a.syncServer(kind);
                }).show();
            });
        });
    }
    /** Plex signs in at plex.tv in the browser, as Tidal does on its own site; the account's servers are then found. */
    private void plexLogin(){
        LinearLayout form=a.vertical();form.setPadding(a.dp(22),a.dp(10),a.dp(22),0);
        TextView state=a.text(a.getString(R.string.plex_wait),14,a.MUTED);state.setPadding(a.dp(4),a.dp(8),a.dp(4),a.dp(8));form.addView(state);
        TextView note=a.text(a.getString(R.string.plex_note),12,a.MUTED);note.setLineSpacing(0,1.2f);note.setPadding(a.dp(4),a.dp(6),a.dp(4),0);form.addView(note);
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        android.app.AlertDialog shown=a.dialog().setTitle(R.string.plex).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.plex_open,null).show();
        shown.setOnDismissListener(d->cancelled.set(true));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);go.setEnabled(false);
        new Thread(()->{
            String failure=null;JSONArray servers=null;
            try{
                JSONObject pin=MediaServer.plexBegin();String link=MediaServer.plexLink(pin);
                a.main.post(()->{if(!a.alive||cancelled.get())return;state.setText(R.string.plex_ready);go.setEnabled(true);go.setOnClickListener(v->a.openUrl(link));});
                servers=MediaServer.plexFinish(pin,cancelled);
            }catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","plex sign in failed: "+e.getClass().getSimpleName()+" "+(failure.startsWith("HTTP ")||failure.equals("expired")||failure.equals("rejected")?failure:""));}
            String failed=failure;JSONArray found=servers;
            a.main.post(()->{
                if(!a.alive||"cancelled".equals(failed))return;
                shown.dismiss();
                if(failed!=null||found==null){a.toast("expired".equals(failed)?R.string.plex_expired:R.string.plex_failed);return;}
                if(found.length()==0){a.toast(R.string.plex_no_server);return;}
                if(found.length()==1){plexUse(found.optJSONObject(0));return;}
                String[] names=new String[found.length()];for(int i=0;i<names.length;i++)names[i]=found.optJSONObject(i).optString("name");
                a.dialog().setTitle(R.string.plex_pick).setItems(names,(d,which)->plexUse(found.optJSONObject(which))).setNegativeButton(R.string.cancel,null).show();
            });
        },"sonora-plex-sign-in").start();
    }
    private void plexUse(JSONObject server){
        a.notice(a.getString(R.string.server_connecting));
        a.io.execute(()->{
            String failure=null;try{MediaServer.plexUse(a,server);}catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","plex server "+e.getClass().getSimpleName());}
            String failed=failure;
            a.main.post(()->{if(!a.alive)return;a.notice("");if(failed!=null){a.toast(R.string.plex_unreachable);return;}a.showRows();a.syncServer("plex");});
        });
    }
    /** The server's address and the account on it. The password goes to the server once, for its token, and is not kept. */
    private void serverLogin(String kind){
        LinearLayout form=a.vertical();form.setPadding(a.dp(22),a.dp(6),a.dp(22),0);
        int text=android.text.InputType.TYPE_CLASS_TEXT;
        EditText address=a.field(R.string.server_address_hint,text|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        EditText user=a.field(kind.equals("plex")?R.string.server_plex_user:R.string.server_user,text|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText password=a.field(kind.equals("plex")?R.string.server_plex_password:R.string.server_password,text|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(address);form.addView(user);form.addView(password);
        TextView note=a.text(a.getString(kind.equals("plex")?R.string.server_plex_note:R.string.server_note),12,a.MUTED);note.setLineSpacing(0,1.2f);note.setPadding(a.dp(4),a.dp(10),a.dp(4),0);form.addView(note);
        AlertDialog.Builder asking=a.dialog().setTitle(MediaServer.label(kind)).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.server_connect,null);
        // Plex can also be signed in to on its own site, which finds the account's servers without an address.
        if(kind.equals("plex"))asking.setNeutralButton(R.string.plex_account,(d,w)->plexLogin());
        android.app.AlertDialog shown=asking.show();
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        go.setOnClickListener(v->{
            String where=address.getText().toString().trim(),who=user.getText().toString(),secret=password.getText().toString();
            if(where.isEmpty()||(secret.isEmpty()&&!kind.equals("jellyfin"))){a.toast(R.string.server_missing);return;}
            go.setEnabled(false);go.setText(R.string.server_connecting);
            a.io.execute(()->{
                String failure=null;
                try{MediaServer.connect(a,kind,where,who,secret);}catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","server sign in failed: "+e.getClass().getSimpleName());}
                String failed=failure;
                a.main.post(()->{
                    if(!a.alive)return;
                    if(failed!=null){go.setEnabled(true);go.setText(R.string.server_connect);a.toast(failed.equals("rejected")?R.string.server_rejected:R.string.server_failed);return;}
                    shown.dismiss();a.showRows();a.syncServer(kind);
                });
            });
        });
    }
    /** Tidal signs in with a short code approved on its own site, as the desktop does; no password is typed here. */
    private void tidalLogin(){
        LinearLayout form=a.vertical();form.setPadding(a.dp(22),a.dp(10),a.dp(22),0);form.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView code=a.text(a.getString(R.string.tidal_code_wait),15,a.MUTED);code.setGravity(Gravity.CENTER);code.setPadding(0,a.dp(8),0,a.dp(8));form.addView(code,new LinearLayout.LayoutParams(-1,-2));
        TextView note=a.text(a.getString(R.string.tidal_note),12,a.MUTED);note.setLineSpacing(0,1.2f);note.setPadding(a.dp(4),a.dp(6),a.dp(4),0);form.addView(note);
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        android.app.AlertDialog shown=a.dialog().setTitle(R.string.tidal).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.tidal_open,null).show();
        shown.setOnDismissListener(d->cancelled.set(true));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);go.setEnabled(false);
        new Thread(()->{
            String failure=null;
            try{
                JSONObject device=MediaServer.tidalBegin();String link=MediaServer.tidalLink(device);
                a.main.post(()->{if(!a.alive||cancelled.get())return;code.setText(device.optString("userCode"));code.setTextSize(30);code.setTextColor(a.TEXT);code.setTypeface(a.interBold);code.setLetterSpacing(0.12f);go.setEnabled(true);go.setOnClickListener(v->a.openUrl(link));});
                MediaServer.tidalFinish(a,device,cancelled);
            }catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","tidal sign in failed: "+e.getClass().getSimpleName()+" "+(failure.startsWith("HTTP ")||failure.equals("expired")||failure.equals("rejected")?failure:""));}
            String failed=failure;
            a.main.post(()->{
                if(!a.alive||"cancelled".equals(failed))return;
                shown.dismiss();
                if(failed!=null){a.toast(failed.equals("expired")?R.string.tidal_expired:failed.equals("rejected")?R.string.tidal_refused:R.string.tidal_failed);return;}
                a.showRows();a.syncServer("tidal");
            });
        },"sonora-tidal-sign-in").start();
    }
}
