package org.sonora.personal;

import android.net.Uri;
import java.util.Set;

/** Requests of YouTube's ad system that the embedded player does not load. */
final class YouTubeAds {
    private static final Set<String> HOSTS=Set.of("doubleclick.net","googleadservices.com","googlesyndication.com",
        "imasdk.googleapis.com","pagead2.googlesyndication.com","static.doubleclick.net","ad.doubleclick.net");
    private static final String[] PATHS={"/pagead/","/api/stats/ads","/ptracking","/get_midroll_info","/youtubei/v1/log_event?alt=json&key=","/generate_204?ad"};
    static boolean blocked(Uri uri){
        String host=uri.getHost();if(host==null)return false;
        for(String blocked:HOSTS)if(host.equals(blocked)||host.endsWith("."+blocked))return true;
        if(!host.endsWith("youtube.com")&&!host.endsWith("youtube-nocookie.com"))return false;
        String path=uri.getEncodedPath()==null?"":uri.getEncodedPath();
        String rest=uri.getEncodedQuery()==null?path:path+"?"+uri.getEncodedQuery();
        for(String blocked:PATHS)if(rest.startsWith(blocked)||path.startsWith(blocked))return true;
        return false;
    }
    private YouTubeAds(){}
}
