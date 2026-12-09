package org.sonora.personal;

import org.json.*;
import java.util.*;

/** Read-only native spclient paging; incomplete reads never replace the saved library. */
final class SpotifyLibrary {
    static List<Track> liked(android.content.Context context)throws Exception{return SpotifyWeb.liked(context);}
    static JSONArray playlists(android.content.Context context)throws Exception{return SpotifyWeb.playlists(context);}
    static List<Track> playlist(android.content.Context context,String id)throws Exception{return SpotifyWeb.playlist(context,id);}
    /** A home page made of what the Web API tells of the account. */
    static JSONObject home(android.content.Context context)throws Exception{return SpotifyWeb.home(context);}
}
