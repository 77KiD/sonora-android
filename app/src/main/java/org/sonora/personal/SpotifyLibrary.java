package org.sonora.personal;

import org.json.*;
import java.util.*;

/** Read-only native spclient paging; incomplete reads never replace the saved library. */
final class SpotifyLibrary {
    static List<Track> liked(android.content.Context context)throws Exception{
        if(SpotifyWeb.enabled(context))return SpotifyWeb.liked(context);
        LinkedHashMap<String,Track> tracks=new LinkedHashMap<>();String token="";Set<String> seen=new HashSet<>();
        for(int page=0;page<1000;page++){
            JSONObject response=call(context,"collection_page",new JSONObject().put("token",token));
            append(tracks,response.getJSONArray("tracks"));token=response.optString("next");if(token.isEmpty())return new ArrayList<>(tracks.values());
            if(!seen.add(token))throw new java.io.IOException("Repeated collection page");
        }throw new java.io.IOException("Collection page limit");
    }
    static JSONArray playlists(android.content.Context context)throws Exception{
        if(SpotifyWeb.enabled(context))return SpotifyWeb.playlists(context);
        JSONArray lists=new JSONArray();Set<String> seen=new HashSet<>();int offset=0;
        for(int page=0;page<1000;page++){
            JSONObject response=call(context,"playlists_page",new JSONObject().put("from",offset));
            JSONArray batch=response.getJSONArray("playlists");for(int i=0;i<batch.length();i++){JSONObject row=batch.getJSONObject(i);if(seen.add(row.getString("id")))lists.put(row);}
            int next=response.getInt("next");if(next<0)return lists;if(next<=offset)throw new java.io.IOException("Repeated playlist page");offset=next;
        }throw new java.io.IOException("Playlist page limit");
    }
    static List<Track> playlist(android.content.Context context,String id)throws Exception{
        if(SpotifyWeb.enabled(context))return SpotifyWeb.playlist(context,id);
        // Keep duplicates and order: a playlist can deliberately repeat a track.
        List<Track> tracks=new ArrayList<>();int offset=0;
        for(int page=0;page<1000;page++){
            JSONObject response=call(context,"playlist_page",new JSONObject().put("id",id).put("from",offset));
            JSONArray batch=response.getJSONArray("tracks");for(int i=0;i<batch.length();i++)tracks.add(Track.from(batch.getJSONObject(i)));
            int next=response.getInt("next");if(next<0)return tracks;if(next<=offset)throw new java.io.IOException("Repeated track page");offset=next;
        }throw new java.io.IOException("Track page limit");
    }
    /** Spotify's own home page: its shelves, in its order. */
    static JSONObject home(android.content.Context context)throws Exception{if(SpotifyWeb.enabled(context))throw new java.io.IOException("no_home");return call(context,"spotify_home",new JSONObject().put("timezone",java.util.TimeZone.getDefault().getID()));}
    private static JSONObject call(android.content.Context context,String command,JSONObject data)throws Exception{
        data.put("directory",new java.io.File(context.getNoBackupFilesDir(),"spotify").getAbsolutePath());
        JSONObject response=NativeBridge.INSTANCE.call(command,data);int omitted=response.optInt("omitted");if(omitted>0)SyncDiagnostics.record(context,"spotify","metadata","unavailable_items",omitted);return response;
    }
    private static void append(Map<String,Track> tracks,JSONArray rows)throws Exception{for(int i=0;i<rows.length();i++){Track track=Track.from(rows.getJSONObject(i));tracks.put(track.key(),track);}}
}
