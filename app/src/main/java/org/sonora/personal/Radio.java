package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Internet radio: stations the listener added by their stream's address, and the ones a Subsonic server lists.
 * A station is a song whose id is its address and which has no length; it plays until it is stopped.
 */
final class Radio {
    static final String SOURCE="radio";
    private static JSONArray kept(Context context){
        try{return new JSONArray(context.getSharedPreferences("radio",0).getString("stations","[]"));}catch(Exception e){return new JSONArray();}
    }
    static Track station(String name,String address){return new Track(address,name,"","",SOURCE,0);}
    /** The stations the listener added, in the order added. */
    static List<Track> own(Context context){
        List<Track> out=new ArrayList<>();JSONArray all=kept(context);
        for(int i=0;i<all.length();i++){JSONObject o=all.optJSONObject(i);if(o!=null&&!o.optString("url").isEmpty())out.add(station(o.optString("name"),o.optString("url")));}
        return out;
    }
    static boolean mine(Context context,Track track){for(Track t:own(context))if(t.id.equals(track.id))return true;return false;}
    /** The address as typed, made whole, or null when it is not one a station can play from. */
    static String address(String typed){
        String url=typed.trim();if(url.isEmpty()||url.contains(" "))return null;
        if(!url.startsWith("http://")&&!url.startsWith("https://"))url="http://"+url;
        try{URI uri=URI.create(url);return uri.getHost()==null||uri.getHost().isEmpty()?null:url;}catch(Exception e){return null;}
    }
    static void add(Context context,String name,String address)throws Exception{
        JSONArray all=kept(context);
        for(int i=0;i<all.length();i++){JSONObject o=all.optJSONObject(i);if(o!=null&&o.optString("url").equals(address)){o.put("name",name);context.getSharedPreferences("radio",0).edit().putString("stations",all.toString()).apply();return;}}
        all.put(new JSONObject().put("name",name).put("url",address));
        context.getSharedPreferences("radio",0).edit().putString("stations",all.toString()).apply();
    }
    static void remove(Context context,Track track){
        JSONArray all=kept(context),next=new JSONArray();
        for(int i=0;i<all.length();i++){JSONObject o=all.optJSONObject(i);if(o!=null&&!o.optString("url").equals(track.id))next.put(o);}
        context.getSharedPreferences("radio",0).edit().putString("stations",next.toString()).apply();
    }
    /**
     * Where a station's sound comes from. Many stations publish a small playlist file that names the stream;
     * an .m3u or .pls is read for the first address in it. Any other address is the stream itself.
     */
    static String resolve(String address){
        String path;try{path=String.valueOf(URI.create(address).getPath()).toLowerCase(Locale.ROOT);}catch(Exception e){return address;}
        if(!path.endsWith(".m3u")&&!path.endsWith(".pls"))return address;
        HttpURLConnection connection=null;
        try{
            connection=(HttpURLConnection)URI.create(address).toURL().openConnection();
            connection.setConnectTimeout(10000);connection.setReadTimeout(10000);connection.setRequestProperty("User-Agent","Sonora (Android)");
            if(connection.getResponseCode()>=400)return address;
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=connection.getInputStream()){byte[] buffer=new byte[4096];int n;while((n=in.read(buffer))!=-1&&bytes.size()<65536)bytes.write(buffer,0,n);}
            for(String raw:new String(bytes.toByteArray(),StandardCharsets.UTF_8).replace("\r","").split("\n")){
                String line=raw.trim();
                // A .pls names its streams as File1=..., an .m3u gives one address a line.
                if(line.toLowerCase(Locale.ROOT).matches("file\\d+=.*"))line=line.substring(line.indexOf('=')+1).trim();
                if(line.startsWith("http://")||line.startsWith("https://"))return line;
            }
        }catch(Exception e){android.util.Log.w("Sonora","radio playlist "+e.getClass().getSimpleName());}
        finally{if(connection!=null)connection.disconnect();}
        return address;
    }
    private Radio(){}
}
