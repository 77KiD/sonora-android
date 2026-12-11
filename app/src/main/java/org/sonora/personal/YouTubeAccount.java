package org.sonora.personal;

import android.content.Context;
import org.json.*;
import java.util.*;

/** Android storage/lifecycle adapter; all account and library calls run in upstream ytmusic-rs. */
final class YouTubeAccount {
    private final Context context;
    private final SecureStore store;
    private volatile long session;
    private volatile String profileName="YouTube Music";
    volatile boolean ready;
    YouTubeAccount(Context context){this.context=context.getApplicationContext();store=new SecureStore(context,"youtube_account");}
    void restore()throws Exception{
        String saved=store.read();if(saved==null)return;
        JSONObject data=new JSONObject(saved);publish(open(data,false));
    }
    void accept(String cookies,int index,String page,java.util.function.BooleanSupplier active)throws Exception{
        JSONObject data=new JSONObject().put("cookies",cookies).put("authuser",index).put("page_id",page);
        JSONObject result=open(data,true);
        if(!active.getAsBoolean()){close(result.optLong("session"));throw new java.io.IOException("Cancelled");}
        store.save(data.toString());kept=true;publish(result);
    }
    private JSONObject open(JSONObject data,boolean fresh)throws Exception{
        data.put("fresh",fresh).put("directory",new java.io.File(context.getNoBackupFilesDir(),"youtube").getAbsolutePath());
        return NativeBridge.INSTANCE.call("yt_open",data);
    }
    /** The signed-in session, for the player's station, so it follows the account's taste; 0 when signed out. */
    static volatile long live;
    private void publish(JSONObject result){long old=session;session=result.optLong("session");live=session;profileName=result.optString("name","YouTube Music");ready=session!=0;if(old!=0&&old!=session)close(old);}
    private void close(long id){if(id!=0)try{NativeBridge.INSTANCE.call("yt_close",new JSONObject().put("session",id));}catch(Exception ignored){}}
    /** Whether an account is kept on this phone, which holds before its session is opened too. */
    static boolean signedIn(Context context){
        if(live!=0)return true;Boolean known=kept;if(known!=null)return known;
        // Reading the store decrypts it, which is slow: the answer is kept until an account is taken or let go.
        boolean found;try{found=new SecureStore(context,"youtube_account").read()!=null;}catch(Exception unreadable){found=false;}
        kept=found;return found;
    }
    private static volatile Boolean kept;
    /** Likes a song on YouTube Music, or takes the like away. Before the account's session is open there is no one to tell yet. */
    static void rate(String id,boolean liked)throws Exception{
        long session=live;if(session==0)throw new java.io.IOException("unreachable");
        NativeBridge.INSTANCE.call("yt_rate",new JSONObject().put("session",session).put("id",id).put("liked",liked));
    }
    /** A change to one of the account's own playlists: "create", "rename", "delete", "add" or "remove". */
    static JSONObject playlistEdit(String what,JSONObject data)throws Exception{
        long session=live;if(session==0)throw new java.io.IOException("unreachable");
        return NativeBridge.INSTANCE.call("yt_playlist_edit",data.put("session",session).put("what",what));
    }
    void logout(){ready=false;live=0;close(session);session=0;store.clear();kept=false;}
    String name(){return profileName;}
    static String cookie(String header,String key){for(String part:header.split(";")){String[] pair=part.trim().split("=",2);if(pair.length==2&&pair[0].equals(key))return pair[1];}return "";}
    private JSONObject request(String command,JSONObject data)throws Exception{if(!ready)throw new java.io.IOException("Not signed in");return NativeBridge.INSTANCE.call(command,data.put("session",session));}
    List<Track> liked()throws Exception{return tracks(request("yt_liked",new JSONObject()).getJSONArray("tracks"));}
    /** YouTube Music's own home page: its shelves, the account's when signed in. */
    JSONObject home()throws Exception{JSONObject data=new JSONObject();if(ready)data.put("session",session);return NativeBridge.INSTANCE.call("yt_home",data);}
    List<Track> playlist(String id)throws Exception{return tracks(request("yt_playlist",new JSONObject().put("id",id)).getJSONArray("tracks"));}
    JSONArray playlists()throws Exception{
        JSONObject response=request("yt_playlists",new JSONObject());JSONArray lists=response.getJSONArray("playlists");
        SyncDiagnostics.record(context,"youtube","playlists_layout",response.optString("shape","unknown"),lists.length(),"shape");
        return lists;
    }
    JSONArray identities()throws Exception{return request("yt_identities",new JSONObject()).getJSONArray("accounts");}
    void selectPage(String page)throws Exception{
        JSONObject data=new JSONObject(store.read());String current=data.optString("page_id","");
        data.put("page_id",page).put("copy_from_page",current);JSONObject result=open(data,false);
        data.remove("copy_from_page");data.remove("fresh");data.remove("directory");store.save(data.toString());kept=true;publish(result);
    }
    List<Track> search(String query)throws Exception{JSONObject data=new JSONObject().put("query",query);if(ready)data.put("session",session);return tracks(NativeBridge.INSTANCE.call("yt_search",data).getJSONArray("tracks"));}
    /** The artists the account follows on YouTube Music: each with its channel, name, picture and a line about it. */
    JSONArray subscriptions()throws Exception{return request("yt_subscriptions",new JSONObject()).getJSONArray("artists");}
    private JSONObject asked(String command,JSONObject data)throws Exception{if(ready)data.put("session",session);return NativeBridge.INSTANCE.call(command,data);}
    /** An artist's page: best known songs and albums. */
    JSONObject artist(String id)throws Exception{return asked("yt_artist",new JSONObject().put("id",id));}
    /** The moods and genres YouTube Music lists, and the shelves of playlists under one of them. */
    JSONObject genres()throws Exception{return asked("yt_genres",new JSONObject());}
    JSONObject genre(String id,String params)throws Exception{return asked("yt_genre",new JSONObject().put("id",id).put("params",params));}
    /** What people wrote under a video, a page at a time, read as a guest. Nothing is ever written. */
    static JSONObject comments(String id,String from)throws Exception{JSONObject data=new JSONObject().put("id",id);if(from!=null)data.put("continuation",from);return NativeBridge.INSTANCE.call("yt_comments",data);}
    static List<Track> tracks(JSONArray array)throws Exception{List<Track> tracks=new ArrayList<>();for(int i=0;i<array.length();i++)tracks.add(Track.from(array.getJSONObject(i)));return tracks;}
}
