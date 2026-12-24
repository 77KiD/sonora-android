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
 * The computer this phone is paired with, apart from following what plays there: offering and making the pairing, keeping favorites and history in step, the playback device menu, and handing a song to the computer, to this phone or to Soloist. Moved out of MainActivity as it was; `act` is the activity (syncDesktop has a local named a), which keeps what follows the computer's player (the lyrics read it).
 */
final class DesktopHandoff {
    final MainActivity act;
    DesktopHandoff(MainActivity act){this.act=act;}
    // ---- The Sonora on the computer, reached over the local network.
    /** On opening, a Sonora found on this network that the phone is not paired with yet is offered once. */
    void offerDesktop(){
        if(DesktopLink.paired(act)||act.view().getBoolean("desktop_never",false))return;
        act.io.execute(()->{
            Map<String,String> found=DesktopLink.find();if(found.isEmpty())return;
            String name=found.values().iterator().next();
            act.main.post(()->{
                if(!act.alive||act.isFinishing()||DesktopLink.paired(act))return;
                act.dialog().setTitle(R.string.desktop_link).setMessage(act.getString(R.string.desktop_offer,name))
                    .setPositiveButton(R.string.desktop_offer_yes,(d,w)->pairDesktop())
                    .setNegativeButton(R.string.desktop_offer_later,null)
                    .setNeutralButton(R.string.desktop_offer_never,(d,w)->act.view().edit().putBoolean("desktop_never",true).apply()).show();
            });
        });
    }
    /** The connection the computer pushes a song over. It is held only while this app is in front. */
    private java.net.Socket[] desktopWait;
    /** The key by the heart that opens the playback device menu shows only while a computer is paired. */
    private void showDeviceKeys(){int shown=DesktopLink.paired(act)?View.VISIBLE:View.GONE;if(act.barDevice!=null)act.barDevice.setVisibility(shown);}
    void awaitDesktop(){
        act.startFollowing();
        if(desktopWait!=null||!DesktopLink.paired(act))return;
        java.net.Socket[] open={new java.net.Socket()};desktopWait=open;
        new Thread(()->DesktopLink.await(act.getApplicationContext(),open,()->act.main.post(()->{if(act.alive&&act.foreground&&desktopWait==open)takeFromDesktop();}),()->FavoriteLink.sync(act.getApplicationContext(),act.library,this::favoritesMoved),()->FavoriteLink.sync(act.getApplicationContext(),act.library,this::favoritesMoved),()->act.main.post(()->{if(desktopWait==open)act.askComputer();}),said->act.main.post(()->{if(act.alive&&desktopWait==open)takeHanded(said);})),"desktop-link").start();
    }
    /** Favorites changed on the computer and were taken over here. */
    private void favoritesMoved(){act.main.post(()->{if(!act.alive)return;act.showRows();act.updatePlayer();});}
    void leaveDesktop(){
        act.stopFollowing();
        java.net.Socket[] open=desktopWait;desktopWait=null;if(open==null)return;
        java.net.Socket socket;synchronized(open){socket=open[0];open[0]=null;}
        act.io.execute(()->{try{if(socket!=null)socket.close();}catch(Exception ignored){}});
    }
    private boolean desktopSyncing;
    /** Brings favorites and history in step with the computer, for the service the computer is on: its liked songs
     *  become favorites here, favorites of that service here are liked there, and what played there joins the
     *  history after this phone's own plays. Nothing is ever taken away on either side. */
    private void syncDesktop(){
        if(desktopSyncing)return;desktopSyncing=true;act.toast(R.string.desktop_syncing);
        act.io.execute(()->{
            try{
                String[] source={null};
                List<Track> liked=DesktopLink.listed(act,"favorites",source);
                if(source[0]==null){act.later(R.string.desktop_sync_service);return;}
                String service=source[0];
                Set<String> there=new HashSet<>();for(Track t:liked)there.add(t.key());
                List<Track> missing=new ArrayList<>();for(Track t:act.library.favorites(service))if(!there.contains(t.key()))missing.add(t);
                int here=act.library.addFavorites(liked),sent=0,refused=0;
                for(Track t:missing){
                    String link=DesktopLink.link(t);if(link==null)continue;
                    try{DesktopLink.likeThere(act,link);sent++;}
                    catch(DesktopLink.Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked"))throw e;refused++;}
                }
                int plays=act.library.addHistory(DesktopLink.listed(act,"history",source));
                int a=here,b=sent,c=plays,d=refused;
                act.main.post(()->{if(!act.alive)return;act.showRows();Toast.makeText(act,act.getString(R.string.desktop_synced,act.getString(act.sourceLabel(service)),a,b,c)+(d>0?act.getString(R.string.desktop_sync_refused,d):""),Toast.LENGTH_LONG).show();});
            }catch(Exception e){act.later(desktopTrouble(e));}
            finally{act.main.post(()->desktopSyncing=false);}
        });
    }
    void desktopActions(){
        if(!DesktopLink.paired(act)){pairDesktop();return;}
        // With several computers paired the menu also changes over to another one, and its actions name the one
        // they are about.
        List<String[]> all=DesktopLink.all(act);String host=DesktopLink.host(act),name=DesktopLink.name(act);boolean several=all.size()>1;
        List<String> labels=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
        labels.add(act.getString(act.followOn()?R.string.desktop_follow_stop:R.string.desktop_follow_start));actions.add(act::switchFollowing);
        labels.add(act.getString(R.string.desktop_sync));actions.add(this::syncDesktop);
        for(String[] other:all)if(!other[0].equals(host)){labels.add(act.getString(R.string.desktop_use,other[1].isEmpty()?other[0]:other[1]));actions.add(()->{useDesktop(other[0]);Toast.makeText(act,act.getString(R.string.desktop_used,other[1].isEmpty()?other[0]:other[1]),Toast.LENGTH_SHORT).show();});}
        labels.add(act.getString(R.string.desktop_add));actions.add(this::pairDesktop);
        labels.add(several?act.getString(R.string.desktop_unpair_named,name.isEmpty()?host:name):act.getString(R.string.desktop_unpair));
        actions.add(()->{leaveDesktop();DesktopLink.forget(act);if(DesktopLink.paired(act))FavoriteLink.changed(act);else FavoriteLink.forget(act);act.toast(R.string.desktop_unpaired);showDeviceKeys();act.showRows();if(act.foreground)awaitDesktop();});
        act.dialog().setTitle(several?act.getString(R.string.desktop_link)+" · "+(name.isEmpty()?host:name):act.getString(R.string.desktop_link))
            .setItems(labels.toArray(new String[0]),(d,which)->actions.get(which).run()).setNegativeButton(R.string.cancel,null).show();
    }
    /** Makes another paired computer the one in use: the one this phone follows, steers and keeps favorites in step with. */
    private void useDesktop(String host){
        if(host.equals(DesktopLink.host(act)))return;
        leaveDesktop();
        if(!DesktopLink.choose(act,host))return;
        FavoriteLink.changed(act);act.showRows();
        if(act.foreground)awaitDesktop();
    }
    static int desktopTrouble(Exception e){
        String why=e instanceof DesktopLink.Refused refused?refused.why:"";
        return switch(why){case "refused"->R.string.desktop_wrong_code;case "locked"->R.string.desktop_locked;case "unreachable","unpaired"->R.string.desktop_unreachable;case "version"->R.string.desktop_version;case "signed-out"->R.string.desktop_signed_out;default->R.string.desktop_failed;};
    }
    private static String desktopWhy(Exception e){return e instanceof DesktopLink.Refused refused?refused.why:e.getClass().getSimpleName();}
    /** Asks for the computer's address and the code `sonora link` printed there. The address is filled in when a
     *  Sonora answers on this network; the code is only ever typed. */
    private void pairDesktop(){
        LinearLayout form=act.vertical();form.setPadding(act.dp(22),act.dp(6),act.dp(22),0);
        EditText host=act.field(R.string.desktop_address_hint,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);form.addView(host);
        EditText code=act.field(R.string.desktop_code_hint,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);form.addView(code);
        TextView note=act.text(act.getString(R.string.desktop_pair_note),12,act.MUTED);note.setLineSpacing(0,1.25f);note.setPadding(act.dp(4),act.dp(10),act.dp(4),0);form.addView(note);
        ScrollView scroll=new ScrollView(act);scroll.addView(form);
        String[] found={""};
        act.io.execute(()->{Map<String,String> all=DesktopLink.find();act.main.post(()->{
            if(!act.alive||all.isEmpty())return;Map.Entry<String,String> first=all.entrySet().iterator().next();
            // A computer not paired with yet is the one meant, when one answers.
            Set<String> known=new HashSet<>();for(String[] each:DesktopLink.all(act))known.add(each[0]);
            for(Map.Entry<String,String> each:all.entrySet())if(!known.contains(each.getKey())){first=each;break;}
            Map.Entry<String,String> meant=first;found[0]=meant.getValue();
            if(host.getText().length()==0)host.setText(meant.getKey());
            note.setText(act.getString(R.string.desktop_found,meant.getValue())+"\n\n"+act.getString(R.string.desktop_pair_note));
        });});
        android.app.AlertDialog shown=act.dialog().setTitle(R.string.desktop_pair).setView(scroll).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.desktop_pair_now,null).show();
        shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String at=host.getText().toString().trim(),typed=code.getText().toString().trim().toUpperCase(Locale.ROOT);
            if(at.isEmpty()||typed.isEmpty()){act.toast(R.string.desktop_pair_missing);return;}
            v.setEnabled(false);
            act.io.execute(()->{
                try{
                    DesktopLink.ask(at,typed,new JSONObject().put("playback","current-track"));
                    DesktopLink.keep(act,at,found[0].isEmpty()?at:found[0],typed);
                    act.main.post(()->{if(!act.alive)return;shown.dismiss();leaveDesktop();FavoriteLink.changed(act);act.toast(R.string.desktop_paired);showDeviceKeys();act.showRows();if(act.foreground)awaitDesktop();});
                }catch(Exception e){act.main.post(()->{if(!act.alive)return;v.setEnabled(true);act.toast(desktopTrouble(e));});}
            });
        });
    }
    /** Where the music plays, as the computer's device button offers it: this phone or the paired computer, each
     *  with what it plays and ticked while it sounds. Picking the other one moves the song there from where it is;
     *  the player itself shows and steers the computer while it plays. Casting and the link's own actions follow. */
    void deviceMenu(View anchor){
        if(!DesktopLink.paired(act)){pairDesktop();return;}
        LinearLayout list=act.vertical();android.widget.PopupWindow window=act.menuWindow(list);window.setWidth(act.dp(272));
        TextView heading=act.text(act.getString(R.string.playback_device),12,act.MUTED);heading.setPadding(act.dp(10),act.dp(6),act.dp(10),act.dp(4));list.addView(heading);
        Track here=PlaybackService.current;boolean sounding=here!=null&&(PlaybackService.playing||PlaybackService.loading);
        boolean[] computerSounds={false};
        list.addView(deviceRow(R.drawable.up_smartphone,act.getString(R.string.desktop_take),here==null?act.getString(R.string.device_idle):here.title+(here.artist.isEmpty()?"":" · "+here.artist),sounding,
            ()->{window.dismiss();if(sounding)return;if(computerSounds[0]||here==null)takeFromDesktop();else PlaybackService.command(act,"toggle");}));
        LinearLayout computer=deviceRow(R.drawable.up_monitor,act.getString(R.string.desktop_send),act.getString(R.string.desktop_asking),false,
            ()->{window.dismiss();if(!computerSounds[0]&&here!=null)sendToDesktop();});
        // With several computers paired each has a row under its own name, the one in use first. Picking another
        // one makes it the one in use, and the song goes there unless that computer already plays.
        String using=DesktopLink.host(act);List<String[]> paired=DesktopLink.all(act);
        if(paired.size()>1)((TextView)((LinearLayout)computer.getChildAt(1)).getChildAt(0)).setText(DesktopLink.name(act).isEmpty()?using:DesktopLink.name(act));
        list.addView(computer);
        if(paired.size()>1)for(String[] other:paired)if(!other[0].equals(using)){
            boolean[] sounds={false},answered={false};
            LinearLayout row=deviceRow(R.drawable.up_monitor,other[1].isEmpty()?other[0]:other[1],act.getString(R.string.desktop_asking),false,
                ()->{window.dismiss();useDesktop(other[0]);if(answered[0]&&!sounds[0]&&PlaybackService.current!=null)sendToDesktop();});
            list.addView(row);
            act.io.execute(()->{
                JSONObject now=null;Exception trouble=null;try{now=DesktopLink.currentAt(act,other[0]);}catch(Exception e){trouble=e;}
                JSONObject current=now;Exception failed=trouble;
                act.main.post(()->{
                    if(!act.alive||!window.isShowing())return;
                    TextView detail=(TextView)row.getTag();
                    if(failed!=null){detail.setText(desktopTrouble(failed));return;}
                    Track song=current==null?null:DesktopLink.shown(current);String state=current==null?"":current.optString("state");
                    sounds[0]=song!=null&&(state.equals("playing")||state.equals("loading"));answered[0]=true;
                    detail.setText(song==null?act.getString(R.string.device_idle):song.title+(song.artist.isEmpty()?"":" · "+song.artist)+(sounds[0]?"":" · "+act.getString(R.string.remote_paused)));
                });
            });
        }
        // A Spotify song can also start on Soloist, the Spotify player desktop Sonora runs, through the Web API.
        LinearLayout soloist=here!=null&&here.source.equals("spotify")&&SpotifyWeb.ready(act)?deviceRow(R.drawable.up_spotify,act.getString(R.string.soloist_play),act.getString(R.string.soloist_asking),false,()->{window.dismiss();playOnSoloist(null);}):null;
        if(soloist!=null)list.addView(soloist);
        // The other phones that have Sonora open and are paired with the computer in use follow once it has named
        // them: picking one hands it the song.
        LinearLayout phones=act.vertical();list.addView(phones);
        act.io.execute(()->{
            Map<String,String> others;try{others=DesktopLink.phones(act);}catch(Exception e){return;}
            act.main.post(()->{
                if(!act.alive||!window.isShowing())return;
                for(Map.Entry<String,String> each:others.entrySet())phones.addView(deviceRow(R.drawable.up_smartphone,each.getValue(),act.getString(R.string.phone_open),false,()->{window.dismiss();handToPhone(each.getKey(),each.getValue());}));
            });
        });
        list.addView(act.menuRule());
        if(here!=null&&Casting.can(act,here))list.addView(act.menuRow(R.drawable.up_external,act.MUTED,act.getString(R.string.cast_to),false,()->{window.dismiss();act.cast(here);}));
        list.addView(act.menuRow(R.drawable.up_settings,act.MUTED,act.getString(R.string.desktop_link),false,()->{window.dismiss();desktopActions();}));
        act.dropMenu(window,anchor);
        // The computer is asked once what it plays; the row says so as soon as it answers.
        act.io.execute(()->{
            JSONObject now=null;Exception trouble=null;try{now=DesktopLink.current(act);}catch(Exception e){trouble=e;}
            JSONObject current=now;Exception failed=trouble;
            act.main.post(()->{
                if(!act.alive||!window.isShowing())return;
                TextView detail=(TextView)computer.getTag();
                if(failed!=null){detail.setText(desktopTrouble(failed));return;}
                Track song=current==null?null:DesktopLink.shown(current);
                String state=current==null?"":current.optString("state");
                computerSounds[0]=song!=null&&(state.equals("playing")||state.equals("loading"));
                detail.setText(song==null?act.getString(R.string.device_idle):song.title+(song.artist.isEmpty()?"":" · "+song.artist)+(computerSounds[0]?"":" · "+act.getString(R.string.remote_paused)));
                if(computerSounds[0])act.chosen(computer);
            });
        });
        // Spotify is asked whether it lists Soloist, and whether it plays there.
        if(soloist!=null)act.io.execute(()->{
            JSONObject found=null;boolean failed=false;try{found=SpotifyWeb.soloist(SpotifyWeb.devices(act));}catch(Exception e){failed=true;android.util.Log.w("Sonora","spotify devices "+MainActivity.why(e));}
            JSONObject device=found;boolean trouble=failed;
            act.main.post(()->{
                if(!act.alive||!window.isShowing())return;
                boolean active=device!=null&&device.optBoolean("is_active");
                ((TextView)soloist.getTag()).setText(trouble?act.getString(R.string.soloist_unreachable):device==null?act.getString(R.string.soloist_missing):act.getString(active?R.string.in_use:R.string.device_idle));
                if(active)act.chosen(soloist);
            });
        });
    }
    /** A device in the playback device menu: its mark, its name, and under the name what it plays. */
    private LinearLayout deviceRow(int mark,String label,String detail,boolean chosen,Runnable action){
        LinearLayout row=act.horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(act.dp(10),act.dp(8),act.dp(10),act.dp(8));row.setMinimumHeight(act.dp(52));
        ImageView icon=new ImageView(act);icon.setImageDrawable(act.tinted(mark,act.TEXT,19));row.addView(icon,new LinearLayout.LayoutParams(act.dp(19),act.dp(19)));
        LinearLayout words=act.vertical();words.setPadding(act.dp(12),0,act.dp(8),0);
        TextView name=act.text(label,14,act.TEXT);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);words.addView(name);
        TextView under=act.text(detail,12,act.MUTED);under.setMaxLines(2);under.setEllipsize(TextUtils.TruncateAt.END);under.setPadding(0,act.dp(2),0,0);words.addView(under);
        row.addView(words,new LinearLayout.LayoutParams(0,-2,1));row.setTag(under);
        row.setClipToOutline(true);row.setOutlineProvider(new android.view.ViewOutlineProvider(){@Override public void getOutline(View v,android.graphics.Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),act.dp(8));}});
        row.setClickable(true);row.setFocusable(true);row.setContentDescription(label);row.setOnClickListener(v->action.run());
        row.setBackground(act.selectable());if(chosen)act.chosen(row);
        return row;
    }
    /** How many songs go to another phone with the one that plays: those before it, and those after it. */
    private static final int HAND_BEFORE=10,HAND_AFTER=40;
    /** Has another phone go on with the song this phone plays, from where it is here, with the songs of its service
     *  lined up around it, and pauses this phone. The computer in use carries it; this phone plays on when the
     *  other one is gone. */
    private void handToPhone(String id,String name){
        Track song=PlaybackService.current;if(song==null){act.toast(R.string.desktop_nothing);return;}
        if(DesktopLink.link(song)==null){act.toast(R.string.phone_cannot_hand);return;}
        long at=PlaybackService.position;boolean sounding=PlaybackService.playing||PlaybackService.loading;
        List<Track> queue=PlaybackService.queue();int stands=PlaybackService.index();
        act.io.execute(()->{
            boolean stopped=false;
            try{
                JSONArray tracks=new JSONArray();int index=0;
                if(stands<0||stands>=queue.size())tracks.put(song.json());
                else for(int i=Math.max(0,stands-HAND_BEFORE);i<queue.size()&&i<=stands+HAND_AFTER;i++){
                    Track each=queue.get(i);
                    if(i==stands){index=tracks.length();tracks.put(each.json());}else if(each.source.equals(song.source))tracks.put(each.json());
                }
                JSONObject said=new JSONObject().put("from",DesktopLink.phoneName(act)).put("tracks",tracks).put("index",index).put("at",at);
                // A queue too long for one line goes without: the song still does.
                if(said.toString().length()>36000)said.put("tracks",new JSONArray().put(song.json())).put("index",0);
                // This phone stops first: on Spotify both are one account's players, and the other is to be the one left playing.
                if(sounding){act.startService(new Intent(act,PlaybackService.class).setAction("widget_pause"));stopped=true;if(song.source.equals("spotify"))Thread.sleep(700);}
                boolean handed=DesktopLink.hand(act,id,said.toString());boolean resume=stopped&&!handed;
                act.main.post(()->{
                    if(!act.alive)return;
                    if(resume)PlaybackService.command(act,"toggle");
                    Toast.makeText(act,act.getString(handed?R.string.phone_handed:R.string.phone_absent,name),Toast.LENGTH_SHORT).show();
                });
            }catch(Exception e){
                boolean resume=stopped;
                act.main.post(()->{if(!act.alive)return;if(resume)PlaybackService.command(act,"toggle");act.toast(desktopTrouble(e));});
            }
        });
    }
    /** Goes on here with what another phone handed this one: its song from where it was there, in its queue. */
    private void takeHanded(String handed){
        try{
            JSONObject said=new JSONObject(new String(android.util.Base64.decode(handed,android.util.Base64.DEFAULT),java.nio.charset.StandardCharsets.UTF_8));
            JSONArray tracks=said.getJSONArray("tracks");int index=said.optInt("index");long at=Math.max(0,said.optLong("at"));String from=said.optString("from");
            if(index<0||index>=tracks.length()||tracks.length()>HAND_BEFORE+HAND_AFTER+1)return;
            Track song=Track.from(tracks.getJSONObject(index));
            for(int i=0;i<tracks.length();i++)if(!Track.from(tracks.getJSONObject(i)).source.equals(song.source))return;
            if(DesktopLink.link(song)==null||!act.signedIn(song.source)){act.toast(R.string.desktop_cannot_take);return;}
            android.util.Log.i("Sonora","takes a song another phone handed over, with "+index+" before it and "+(tracks.length()-index-1)+" to come");
            // The other phone paused before it handed the song over; on Spotify its pause is given time to land.
            act.main.postDelayed(()->{
                if(!act.alive)return;
                act.startForegroundService(new Intent(act,PlaybackService.class).setAction("widget_recent").putExtra("tracks",tracks.toString()).putExtra("index",index).putExtra("at",at));
                Toast.makeText(act,act.getString(R.string.phone_took,from.isEmpty()?act.getString(R.string.phone_other):from),Toast.LENGTH_SHORT).show();
            },song.source.equals("spotify")?700:0);
        }catch(Exception e){android.util.Log.w("Sonora","a handed song was not read: "+MainActivity.why(e));}
    }
    /** Goes on here with the song the computer plays, from where it is there, in the queue it stands in there, and
     *  pauses the computer. */
    private void takeFromDesktop(){
        act.io.execute(()->{
            try{
                JSONObject now=DesktopLink.current(act);
                if(now==null){act.later(R.string.desktop_idle);return;}
                Track song=DesktopLink.track(now);long at=now.optLong("position")*1000;
                // Its queue comes with the song: what played before it and what is to come. Without it the song is still taken.
                List<Track> before=new ArrayList<>(),after=new ArrayList<>();
                if(song!=null&&act.signedIn(song.source))try{after=DesktopLink.queued(act,song.source,before);}catch(Exception e){android.util.Log.w("Sonora","desktop queue not read: "+desktopWhy(e));}
                JSONArray lined=new JSONArray();for(Track t:before)lined.put(t.json());if(song!=null)lined.put(song.json());for(Track t:after)lined.put(t.json());
                int stands=before.size();
                android.util.Log.i("Sonora","takes the computer's song with "+before.size()+" before it and "+after.size()+" to come");
                act.main.post(()->{
                    if(!act.alive)return;
                    if(song==null||!act.signedIn(song.source)){act.toast(R.string.desktop_cannot_take);return;}
                    // The computer is paused first and the song started here only once it has answered: on Spotify
                    // both are one account's players, and a pause that lands late would stop this phone instead.
                    act.io.execute(()->{
                        try{DesktopLink.playback(act,"pause");}catch(Exception ignored){}
                        act.main.postDelayed(()->{
                            if(!act.alive)return;
                            act.startForegroundService(new Intent(act,PlaybackService.class).setAction("widget_recent").putExtra("tracks",lined.toString()).putExtra("index",stands).putExtra("at",at));
                            act.toast(R.string.desktop_taken);
                        },song.source.equals("spotify")?700:0);
                    });
                });
            }catch(Exception e){act.later(desktopTrouble(e));}
        });
    }
    /** Has the computer go on with the song this phone plays, from where it is here, with what the phone had lined
     *  up after it, and pauses the phone. */
    private void sendToDesktop(){
        Track song=PlaybackService.current;if(song==null){act.toast(R.string.desktop_nothing);return;}
        String link=DesktopLink.link(song);if(link==null){act.toast(R.string.desktop_cannot_send);return;}
        long at=PlaybackService.position/1000;boolean sounding=PlaybackService.playing||PlaybackService.loading;
        List<Track> queue=PlaybackService.queue();int stands=PlaybackService.index();
        // The phone stops first: on Spotify both are one account's players, and the computer is to be the one
        // left playing. It starts again here if the computer does not take the song.
        act.io.execute(()->{
            boolean stopped=false;
            try{
                DesktopLink.onService(act,song.source);
                if(sounding){act.startService(new Intent(act,PlaybackService.class).setAction("widget_pause"));stopped=true;}
                if(song.source.equals("spotify")){if(sounding)Thread.sleep(700);PlaybackService.yielded=true;}
                boolean taken=DesktopLink.play(act,link,at);
                // The song is already there: a queue that does not follow it is no reason to bring the song back.
                if(!taken&&stands>=0)try{
                    // The computer keeps the songs it only suggested when its queue is cleared, and plays them after
                    // whatever it is sent. The queue here ends with those same songs when it was taken from the
                    // computer: that end is left to the computer and not sent as well, or it would play there
                    // twice, and what the phone has played of it is taken out there.
                    List<String[]> theirs=DesktopLink.suggestions(act,song.source);
                    java.util.Set<String> suggested=new java.util.HashSet<>();for(String[] row:theirs)suggested.add(row[0]);
                    int end=queue.size();while(end>0&&queue.size()-end<theirs.size()&&suggested.contains(queue.get(end-1).key()))end--;
                    for(int i=end;i<=stands&&i<queue.size();i++){
                        String key=queue.get(i).key();
                        for(java.util.Iterator<String[]> rows=theirs.iterator();rows.hasNext();){String[] row=rows.next();if(row[0].equals(key)){DesktopLink.unline(act,row[1]);rows.remove();break;}}
                    }
                    List<String> next=new ArrayList<>();int more=0;
                    for(int i=stands+1;i<queue.size();i++){
                        Track t=queue.get(i);String l=t.source.equals(song.source)?DesktopLink.link(t):null;if(l==null)continue;
                        more++;if(i<end&&next.size()<DesktopLink.QUEUE_LIMIT)next.add(l);
                    }
                    if(more>0){int went=DesktopLink.line(act,next);android.util.Log.i("Sonora","the computer lined up "+went+" of "+next.size()+" songs after it, "+Math.max(0,queue.size()-Math.max(end,stands+1))+" left to its own suggestions");}
                }catch(Exception e){android.util.Log.w("Sonora","desktop queue not sent: "+desktopWhy(e));}
                act.later(R.string.desktop_sent);
            }catch(Exception e){
                boolean resume=stopped;PlaybackService.yielded=false;
                act.main.post(()->{if(!act.alive)return;if(resume)PlaybackService.command(act,"toggle");act.toast(desktopTrouble(e));});
            }
        });
    }
    /** Has Soloist, the Spotify player desktop Sonora runs on the computer, play the Spotify song this phone plays,
     *  from where it is here, with the Spotify songs lined up after it, and pauses the phone, which then only steers
     *  it. `device` is Soloist's id when it is known, or null to look it up. The phone plays on if Soloist does not. */
    private void playOnSoloist(String device){playOnSoloist(device,R.string.soloist_started);}
    void playOnSoloist(String device,int started){
        Track song=PlaybackService.current;String first=SpotifyWeb.uri(song);if(first==null){act.toast(R.string.desktop_nothing);return;}
        long at=PlaybackService.position;boolean sounding=PlaybackService.playing||PlaybackService.loading;
        List<Track> queue=PlaybackService.queue();int stands=PlaybackService.index();
        List<String> uris=new ArrayList<>();uris.add(first);
        for(int i=stands+1;stands>=0&&i<queue.size()&&uris.size()<SpotifyWeb.PLAY_LIMIT;i++){String uri=SpotifyWeb.uri(queue.get(i));if(uri!=null)uris.add(uri);}
        // The phone stops first: both are one account's players, and Soloist is to be the one left playing.
        act.io.execute(()->{
            boolean stopped=false;
            try{
                String id=device;
                if(id==null){JSONObject found=SpotifyWeb.soloist(SpotifyWeb.devices(act));if(found==null){act.later(R.string.soloist_missing);return;}id=found.optString("id");}
                if(sounding){act.startService(new Intent(act,PlaybackService.class).setAction("widget_pause"));stopped=true;Thread.sleep(700);}
                PlaybackService.yielded=true;
                SpotifyWeb.play(act,id,uris,0,at);
                android.util.Log.i("Sonora","soloist plays "+uris.size()+" songs from the phone's queue");
                act.later(started);
            }catch(Exception e){
                int code=SpotifyWeb.status(e);android.util.Log.w("Sonora","soloist play failed: "+(code>0?"HTTP "+code:MainActivity.why(e)));
                boolean resume=stopped;PlaybackService.yielded=false;
                act.main.post(()->{
                    // The phone goes on with the song, Sonora's window open or not.
                    if(resume)PlaybackService.command(act.getApplicationContext(),"toggle");
                    if(act.alive)act.toast(code==401||code==403?R.string.soloist_refused:code==404?R.string.soloist_missing:R.string.soloist_failed);
                });
            }
        });
    }
}
