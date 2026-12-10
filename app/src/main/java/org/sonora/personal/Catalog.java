package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * The album a song is on and the artist who made it, as the song's own service lists them: the whole album
 * rather than the part of it in the library, and an artist's best known songs and albums. Each service answers
 * in its own words; here they are brought to one shape.
 */
final class Catalog {
    /** Where a song belongs. `album` is the id a playlist of that service opens by; an empty one is not known. */
    static final class Ref{String album="",albumTitle="",albumArt="",artist="",artistName="";}
    /** An artist's page: songs to play and albums to open, each album a card like a playlist's. */
    static final class Page{String name="",artwork="";final List<Track> songs=new ArrayList<>();final JSONArray albums=new JSONArray();}

    static boolean has(Context context,String source){
        switch(source){
            case "spotify":return SpotifyWeb.ready(context);
            case "tidal":case "jellyfin":case "subsonic":case "plex":case "deezer":case "applemusic":return MediaServer.ready(context,source);
            default:return false;
        }
    }
    static Ref about(Context context,Track track)throws Exception{
        return track.source.equals("spotify")?SpotifyWeb.about(context,track):WebAccount.is(track.source)?WebMusic.about(context,track):MediaServer.about(context,track);
    }
    static Page artist(Context context,String source,Ref ref)throws Exception{
        return source.equals("spotify")?SpotifyWeb.artist(context,ref.artist,ref.artistName):WebAccount.is(source)?WebMusic.artist(context,source,ref.artist,ref.artistName):MediaServer.artist(context,source,ref.artist,ref.artistName);
    }
    /** An album as a card that opens the way a playlist does. */
    static JSONObject card(String source,String id,String title,String owner,String artwork)throws Exception{
        return new JSONObject().put("id",id).put("title",title).put("source",source).put("owner",owner).put("artwork",artwork).put("album",true);
    }
    static boolean album(JSONObject card){String id=card.optString("id");return card.optBoolean("album")||id.startsWith("album:")||id.startsWith("spotify:album:");}
    static String year(String date){return date!=null&&date.length()>=4&&date.substring(0,4).matches("\\d{4}")?date.substring(0,4):"";}
    private Catalog(){}
}
