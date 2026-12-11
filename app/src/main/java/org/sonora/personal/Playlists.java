package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Making and changing playlists where the service lets its own apps do so: Spotify, YouTube Music, Tidal,
 * Deezer, Apple Music, and the listener's own Jellyfin, Plex or Subsonic server. A change is made on the service
 * first; only when it took is the list of playlists Sonora keeps changed to match, so the two never disagree
 * because a call failed. A playlist someone else made is refused by its service, which is then what is said.
 *
 * Playlists of the phone's own songs belong to no service: Sonora keeps them, each with the songs put in it.
 */
final class Playlists {
    static boolean editable(Context context,String source){
        if(source.equals("local"))return true;
        if(source.equals("spotify"))return SpotifyWeb.ready(context);
        if(source.equals("youtube"))return YouTubeAccount.signedIn(context);
        return MediaServer.is(source)&&MediaServer.ready(context,source);
    }
    /** The songs of one of the phone's own playlists, in the order they were put in it. */
    static List<Track> local(Context context,String id){
        List<Track> out=new ArrayList<>();
        try{JSONArray a=new JSONArray(context.getSharedPreferences("local_library",0).getString("list:"+id,"[]"));for(int i=0;i<a.length();i++)out.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        return out;
    }
    private static void localKeep(Context context,String id,List<Track> tracks){
        JSONArray a=new JSONArray();for(Track t:tracks)a.put(t.json());
        context.getSharedPreferences("local_library",0).edit().putString("list:"+id,a.toString()).apply();
    }
    /** A new playlist of the phone's own songs. */
    static JSONObject createLocal(Context context,String name,List<Track> tracks)throws Exception{
        String id="local-"+System.currentTimeMillis();localKeep(context,id,tracks);
        JSONObject made=new JSONObject().put("id",id).put("title",name).put("source","local").put("owner","").put("artwork","");
        JSONArray all=kept(context,"local"),next=new JSONArray();next.put(made);for(int i=0;i<all.length();i++)next.put(all.opt(i));
        keep(context,"local",next);return made;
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
        if(source.equals("local")){List<Track> tracks=new ArrayList<>();if(first!=null)tracks.add(first);return createLocal(context,name,tracks);}
        if(source.equals("spotify")){made=SpotifyWeb.createPlaylist(context,name);if(first!=null)SpotifyWeb.playlistAdd(context,made.getString("id"),first.id);}
        else if(source.equals("youtube")){
            String id=YouTubeAccount.playlistEdit("create",new JSONObject().put("title",name)).optString("id");if(id.isEmpty())throw new java.io.IOException("not_made");
            made=new JSONObject().put("id",id).put("title",name).put("source","youtube").put("owner","").put("artwork","");
            if(first!=null)YouTubeAccount.playlistEdit("add",new JSONObject().put("id",id).put("video",first.id));
        }else made=MediaServer.createPlaylist(context,source,name,first);
        JSONArray all=kept(context,source),next=new JSONArray();next.put(made);for(int i=0;i<all.length();i++)next.put(all.opt(i));
        keep(context,source,next);return made;
    }
    static void add(Context context,JSONObject playlist,Track track)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("local")){List<Track> tracks=local(context,id);for(Track t:tracks)if(t.id.equals(track.id))return;tracks.add(track);localKeep(context,id,tracks);return;}
        if(source.equals("spotify"))SpotifyWeb.playlistAdd(context,id,track.id);
        else if(source.equals("youtube"))YouTubeAccount.playlistEdit("add",new JSONObject().put("id",id).put("video",track.id));
        else MediaServer.playlistAdd(context,source,id,track);
    }
    static void remove(Context context,JSONObject playlist,Track track)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("local")){List<Track> tracks=local(context,id);tracks.removeIf(t->t.id.equals(track.id));localKeep(context,id,tracks);return;}
        if(source.equals("spotify"))SpotifyWeb.playlistRemove(context,id,track.id);
        else if(source.equals("youtube"))YouTubeAccount.playlistEdit("remove",new JSONObject().put("id",id).put("video",track.id));
        else MediaServer.playlistRemove(context,source,id,track);
    }
    static void rename(Context context,JSONObject playlist,String name)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("local")){}else if(source.equals("spotify"))SpotifyWeb.playlistRename(context,id,name);
        else if(source.equals("youtube"))YouTubeAccount.playlistEdit("rename",new JSONObject().put("id",id).put("title",name));
        else MediaServer.playlistRename(context,source,id,name);
        JSONArray all=kept(context,source);
        for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&p.optString("id").equals(id))p.put("title",name);}
        keep(context,source,all);
    }
    /** Deletes a playlist. On Spotify that is taking it out of the account's library, which is all Spotify offers. */
    static void delete(Context context,JSONObject playlist)throws Exception{
        String source=playlist.optString("source"),id=playlist.optString("id");
        if(source.equals("local"))context.getSharedPreferences("local_library",0).edit().remove("list:"+id).apply();
        else if(source.equals("spotify"))SpotifyWeb.playlistDelete(context,id);
        else if(source.equals("youtube"))YouTubeAccount.playlistEdit("delete",new JSONObject().put("id",id));
        else MediaServer.playlistDelete(context,source,id);
        JSONArray all=kept(context,source),next=new JSONArray();
        for(int i=0;i<all.length();i++){JSONObject p=all.optJSONObject(i);if(p!=null&&!p.optString("id").equals(id))next.put(p);}
        keep(context,source,next);
    }
    private Playlists(){}
}
