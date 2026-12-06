package org.sonora.personal;

import android.net.Uri;
import org.json.JSONObject;
import java.util.*;

/** Link recognition/oEmbed only; catalogue search is performed by the original Rust core. */
final class YouTubeSearch {
    static String videoId(String text){
        if(text.matches("[A-Za-z0-9_-]{11}"))return text;
        try{Uri uri=Uri.parse(text);String host=uri.getHost();if(host==null)return null;
            if(host.equals("youtu.be")){String id=uri.getLastPathSegment();return valid(id)?id:null;}
            if(host.equals("youtube.com")||host.endsWith(".youtube.com")){
                String id=uri.getQueryParameter("v");if(valid(id))return id;
                List<String> parts=uri.getPathSegments();if(parts.size()==2&&(parts.get(0).equals("shorts")||parts.get(0).equals("embed"))&&valid(parts.get(1)))return parts.get(1);
            }
        }catch(Exception ignored){}return null;
    }
    private static boolean valid(String id){return id!=null&&id.matches("[A-Za-z0-9_-]{11}");}
    static List<Track> search(String query)throws Exception{
        String id=videoId(query);if(id==null)return YouTubeAccount.tracks(NativeBridge.INSTANCE.call("yt_search",new JSONObject().put("query",query)).getJSONArray("tracks"));
        JSONObject meta=new JSONObject(Http.request("https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v="+id+"&format=json",null,null));
        return Collections.singletonList(new Track(id,meta.optString("title",id),meta.optString("author_name"),"","youtube",0));
    }
}
