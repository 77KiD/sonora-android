package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Making and changing playlists where the service lets its own apps do so: Spotify, and the listener's own
 * Jellyfin, Plex or Subsonic server. A change is made on the service first; only when it took is the list of
 * playlists Sonora keeps changed to match, so the two never disagree because a call failed.
 */
final class Playlists {
    static boolean editable(Context context,String source){
        return source.equals("spotify")?SpotifyWeb.ready(context):MediaServer.own(source)&&MediaServer.ready(context,source);
    }
    private static JSONArray kept(Context context,String source){
        try{return new JSONArray(context.getSharedPreferences(source+"_library",0).getString("playlists","[]"));}catch(Exception e){return new JSONArray();}
    }
    private static void keep(Context context,String source,JSONArray lists){context.getSharedPreferences(source+"_library",0).edit().putString("playlists",lists.toString()).apply();}
    /** The playlists of one service, as Sonora last read them. */
    static List<JSONObject> of(Context context,String source){
        List<JSONObject> out=new ArrayList<>();JSONArray all=kept(context,source);
        for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&!p.optString("id").isEmpty())out.add(p);}
        return out;
    }
    /** A new playlist holding `first`. Plex makes a playlist only around a song, so one is always given. */
    static JSONObject create(Context context,String source,String name,Track first)throws Exception{
        JSONObject made;
        if(source.equals("spotify")){made=SpotifyWeb.createPlaylist(context,name);if(first!=null)SpotifyWeb.playlistAdd(context,made.getString("id"),first.id);}
        else made=MediaServer.createPlaylist(context,source,name,first);
        JSONArray all=kept(context,source),next=new JSONArray();next.put(made);for(int i=0;i<all.length();i++)next.put(all.opt(i));
        keep(context,source,next);return made;
    }
    static void add(Context context,JSONObject playlist,Track track)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("spotify"))SpotifyWeb.playlistAdd(context,id,track.id);else MediaServer.playlistAdd(context,source,id,track);
    }
    static void remove(Context context,JSONObject playlist,Track track)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("spotify"))SpotifyWeb.playlistRemove(context,id,track.id);else MediaServer.playlistRemove(context,source,id,track);
    }
    static void rename(Context context,JSONObject playlist,String name)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("spotify"))SpotifyWeb.playlistRename(context,id,name);else MediaServer.playlistRename(context,source,id,name);
        JSONArray all=kept(context,source);
        for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&p.optString("id").equals(id))p.put("title",name);}
        keep(context,source,all);
    }
    /** Deletes a playlist. On Spotify that is taking it out of the account's library, which is all Spotify offers. */
    static void delete(Context context,JSONObject playlist)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("spotify"))SpotifyWeb.playlistDelete(context,id);else MediaServer.playlistDelete(context,source,id);
        JSONArray all=kept(context,source),next=new JSONArray();
        for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&!p.optString("id").equals(id))next.put(p);}
        keep(context,source,next);
    }
    private Playlists(){}
}
