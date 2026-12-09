package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The desktop's self-hosted sources: a Jellyfin, a Plex or a Subsonic server (Navidrome and the like). Each
 * keeps one sign in, encrypted on the phone; a password is used once to get the server's token and is never
 * kept. Songs play straight from the server. Addresses, tokens and answers are never logged.
 */
final class MediaServer {
    static final String[] KINDS={"jellyfin","plex","subsonic"};
    private static final int PAGE=500,MOST=30000;
    private static final Map<String,JSONObject> SIGNED=new HashMap<>();

    static boolean is(String source){for(String kind:KINDS)if(kind.equals(source))return true;return false;}
    static int label(String kind){return switch(kind){case "jellyfin"->R.string.jellyfin;case "plex"->R.string.plex;default->R.string.subsonic;};}

    /** The sign in for a server, or null when there is none. */
    static synchronized JSONObject config(Context context,String kind){
        if(SIGNED.containsKey(kind))return SIGNED.get(kind);
        JSONObject found=null;
        try{String text=new SecureStore(context,"server_"+kind).read();if(text!=null)found=new JSONObject(text);}catch(Exception ignored){}
        SIGNED.put(kind,found);return found;
    }
    static boolean ready(Context context,String kind){return config(context,kind)!=null;}
    static String name(Context context,String kind){JSONObject c=config(context,kind);return c==null?"":c.optString("user")+(c.optString("user").isEmpty()?"":" · ")+URI.create(c.optString("url")).getHost();}
    static synchronized void forget(Context context,String kind){new SecureStore(context,"server_"+kind).clear();SIGNED.put(kind,null);}
    private static synchronized void keep(Context context,String kind,JSONObject config)throws Exception{new SecureStore(context,"server_"+kind).save(config.toString());SIGNED.put(kind,config);}
    private static JSONObject need(Context context,String kind)throws Exception{JSONObject c=config(context,kind);if(c==null)throw new java.io.IOException("signed_out");return c;}

    private static String enc(String text)throws Exception{return URLEncoder.encode(text,"UTF-8");}
    /** The address as typed, made whole: a home server is most often plain http on the local network. */
    private static String address(String typed){
        String url=typed.trim();while(url.endsWith("/"))url=url.substring(0,url.length()-1);
        if(!url.startsWith("http://")&&!url.startsWith("https://"))url="http://"+url;
        URI uri=URI.create(url);if(uri.getHost()==null)throw new IllegalArgumentException("address");
        return url;
    }
    private static String request(String url,String body,String type,Map<String,String> headers)throws Exception{
        URI uri=URI.create(url);String scheme=uri.getScheme();
        if(!"https".equals(scheme)&&!"http".equals(scheme))throw new IllegalArgumentException("address");
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);
        connection.setRequestProperty("Accept","application/json");connection.setRequestProperty("User-Agent","Sonora/0.4.1 (Android)");
        for(var header:headers.entrySet())connection.setRequestProperty(header.getKey(),header.getValue());
        try{
            if(body!=null){
                connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Content-Type",type);
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            int code=connection.getResponseCode();
            if(code==401||code==403)throw new java.io.IOException("rejected");
            if(code>=400)throw new java.io.IOException("HTTP "+code);
            try(InputStream stream=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384];int n;
                while((n=stream.read(buffer))!=-1){if(bytes.size()+n>48*1024*1024)throw new java.io.IOException("response too large");bytes.write(buffer,0,n);}
                return bytes.toString("UTF-8");
            }
        }finally{connection.disconnect();}
    }
    private static String md5(String text)throws Exception{
        StringBuilder out=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("MD5").digest(text.getBytes(StandardCharsets.UTF_8)))out.append(String.format("%02x",b));return out.toString();
    }
    private static String random(){return java.util.UUID.randomUUID().toString().replace("-","");}

    // ---- Sign in -----------------------------------------------------------------------------------
    /** Signs in and keeps the server's token. For Plex, a name signs in at plex.tv; with no name, the password
     *  field holds the server's own token. */
    static void connect(Context context,String kind,String typed,String user,String password)throws Exception{
        String url=address(typed);JSONObject config=new JSONObject().put("url",url).put("user",user.trim());
        if(kind.equals("jellyfin")){
            String device=random();
            JSONObject answer=new JSONObject(request(url+"/Users/AuthenticateByName",new JSONObject().put("Username",user.trim()).put("Pw",password).toString(),"application/json",Map.of("Authorization",jellyfinMark(device,null))));
            String token=answer.optString("AccessToken"),id=answer.optJSONObject("User")==null?"":answer.optJSONObject("User").optString("Id");
            if(token.isEmpty()||id.isEmpty())throw new java.io.IOException("rejected");
            config.put("token",token).put("user_id",id).put("device",device);
        }else if(kind.equals("subsonic")){
            String salt=random().substring(0,12);
            config.put("salt",salt).put("token",md5(password+salt));
            subsonic(config,"ping","");
        }else{
            String client=random(),token=password.trim();
            if(!user.trim().isEmpty()){
                JSONObject answer=new JSONObject(request("https://plex.tv/api/v2/users/signin","login="+enc(user.trim())+"&password="+enc(password),"application/x-www-form-urlencoded",Map.of("X-Plex-Client-Identifier",client,"X-Plex-Product","Sonora")));
                token=answer.optString("authToken");
            }
            if(token.isEmpty())throw new java.io.IOException("rejected");
            config.put("token",token).put("client",client);
            plex(config,"/library/sections","");
        }
        keep(context,kind,config);
    }
    private static String jellyfinMark(String device,String token){
        return "MediaBrowser Client=\"Sonora\", Device=\"Android\", DeviceId=\""+device+"\", Version=\"0.4.1\""+(token==null?"":", Token=\""+token+"\"");
    }
    private static JSONObject jellyfin(JSONObject c,String path)throws Exception{
        return new JSONObject(request(c.getString("url")+path,null,null,Map.of("Authorization",jellyfinMark(c.optString("device"),c.getString("token")))));
    }
    private static String subsonicAuth(JSONObject c)throws Exception{return "u="+enc(c.optString("user"))+"&t="+c.getString("token")+"&s="+c.getString("salt")+"&v=1.16.1&c=Sonora&f=json";}
    private static JSONObject subsonic(JSONObject c,String call,String more)throws Exception{
        JSONObject answer=new JSONObject(request(c.getString("url")+"/rest/"+call+".view?"+subsonicAuth(c)+more,null,null,Map.of())).optJSONObject("subsonic-response");
        if(answer==null)throw new java.io.IOException("not_subsonic");
        if(!"ok".equals(answer.optString("status"))){JSONObject error=answer.optJSONObject("error");int code=error==null?0:error.optInt("code");throw new java.io.IOException(code==40||code==41?"rejected":"subsonic "+code);}
        return answer;
    }
    private static JSONObject plex(JSONObject c,String path,String more)throws Exception{
        JSONObject answer=new JSONObject(request(c.getString("url")+path+(path.contains("?")?"&":"?")+"X-Plex-Token="+enc(c.getString("token"))+more,null,null,Map.of("X-Plex-Client-Identifier",c.optString("client"),"X-Plex-Product","Sonora"))).optJSONObject("MediaContainer");
        if(answer==null)throw new java.io.IOException("not_plex");
        return answer;
    }

    // ---- Library -----------------------------------------------------------------------------------
    private static long date(String text){try{return java.time.OffsetDateTime.parse(text.length()>19&&!text.endsWith("Z")&&!text.matches(".*[+-]\\d\\d:\\d\\d$")?text+"Z":text).toInstant().toEpochMilli();}catch(Exception e){return 0;}}
    private static Track jellyfinSong(JSONObject o){
        if(!o.optString("Type","Audio").equals("Audio"))return null;
        JSONArray names=o.optJSONArray("Artists");StringBuilder artist=new StringBuilder();
        if(names!=null)for(int i=0;i<names.length();i++){if(i>0)artist.append(", ");artist.append(names.optString(i));}
        if(artist.length()==0)artist.append(o.optString("AlbumArtist"));
        String cover=!o.optString("AlbumId").isEmpty()&&!o.optString("AlbumPrimaryImageTag").isEmpty()?o.optString("AlbumId"):o.optJSONObject("ImageTags")!=null&&o.optJSONObject("ImageTags").has("Primary")?o.optString("Id"):"";
        Track t=new Track(o.optString("Id"),o.optString("Name"),artist.toString(),o.optString("Album"),"jellyfin",o.optLong("RunTimeTicks")/10000,cover);
        t.added=date(o.optString("DateCreated"));return t.id.isEmpty()?null:t;
    }
    private static Track subsonicSong(JSONObject o){
        Track t=new Track(o.optString("id"),o.optString("title"),o.optString("artist"),o.optString("album"),"subsonic",o.optLong("duration")*1000,o.optString("coverArt"));
        t.added=date(o.optString("created"));return t.id.isEmpty()||o.optBoolean("isDir")?null:t;
    }
    private static Track plexSong(JSONObject o){
        if(!o.optString("type","track").equals("track"))return null;
        JSONArray media=o.optJSONArray("Media");JSONArray parts=media==null||media.length()==0?null:media.optJSONObject(0).optJSONArray("Part");
        String part=parts==null||parts.length()==0?"":parts.optJSONObject(0).optString("key");
        if(part.isEmpty()||o.optString("ratingKey").isEmpty())return null;
        String artist=o.optString("originalTitle");if(artist.isEmpty())artist=o.optString("grandparentTitle");
        String cover=o.optString("thumb");if(cover.isEmpty())cover=o.optString("parentThumb");if(cover.isEmpty())cover=o.optString("grandparentThumb");
        // The id carries the file's own path on the server, so playing a song asks the server nothing first.
        Track t=new Track(o.optString("ratingKey")+"|"+part,o.optString("title"),artist,o.optString("parentTitle"),"plex",o.optLong("duration"),cover);
        t.added=o.optLong("addedAt")*1000;return t;
    }
    private static void gather(JSONArray items,String kind,Map<String,Track> into){
        if(items==null)return;
        for(int i=0;i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null)continue;
            Track t=kind.equals("jellyfin")?jellyfinSong(o):kind.equals("plex")?plexSong(o):subsonicSong(o);if(t!=null)into.putIfAbsent(t.id,t);}
    }
    /** Every song on the server, a page at a time. */
    static List<Track> songs(Context context,String kind)throws Exception{
        JSONObject c=need(context,kind);LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        if(kind.equals("jellyfin")){
            for(int start=0;start<MOST;start+=PAGE){
                JSONArray items=jellyfin(c,"/Users/"+c.getString("user_id")+"/Items?IncludeItemTypes=Audio&Recursive=true&SortBy=SortName&Fields=DateCreated&EnableUserData=false&StartIndex="+start+"&Limit="+PAGE).optJSONArray("Items");
                gather(items,kind,found);if(items==null||items.length()<PAGE)break;
            }
        }else if(kind.equals("subsonic")){
            for(int start=0;start<MOST;start+=PAGE){
                JSONObject result=subsonic(c,"search3","&query=%22%22&artistCount=0&albumCount=0&songCount="+PAGE+"&songOffset="+start).optJSONObject("searchResult3");
                JSONArray items=result==null?null:result.optJSONArray("song");
                gather(items,kind,found);if(items==null||items.length()<PAGE)break;
            }
        }else{
            JSONArray sections=plex(c,"/library/sections","").optJSONArray("Directory");
            for(int s=0;sections!=null&&s<sections.length();s++){
                JSONObject section=sections.optJSONObject(s);if(section==null||!section.optString("type").equals("artist"))continue;
                for(int start=0;start<MOST;start+=PAGE){
                    JSONArray items=plex(c,"/library/sections/"+section.optString("key")+"/all?type=10","&X-Plex-Container-Start="+start+"&X-Plex-Container-Size="+PAGE).optJSONArray("Metadata");
                    gather(items,kind,found);if(items==null||items.length()<PAGE)break;
                }
            }
        }
        return new ArrayList<>(found.values());
    }
    /** The server's playlists, in the shape the other services' playlists are kept in. */
    static JSONArray playlists(Context context,String kind)throws Exception{
        JSONObject c=need(context,kind);JSONArray out=new JSONArray();
        if(kind.equals("jellyfin")){
            JSONArray items=jellyfin(c,"/Users/"+c.getString("user_id")+"/Items?IncludeItemTypes=Playlist&Recursive=true&SortBy=SortName").optJSONArray("Items");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null||o.optString("MediaType","Audio").equals("Video"))continue;
                boolean cover=o.optJSONObject("ImageTags")!=null&&o.optJSONObject("ImageTags").has("Primary");
                out.put(new JSONObject().put("id",o.optString("Id")).put("title",o.optString("Name")).put("source",kind).put("owner","").put("artwork",cover?"server:"+kind+":"+o.optString("Id"):""));}
        }else if(kind.equals("subsonic")){
            JSONObject lists=subsonic(c,"getPlaylists","").optJSONObject("playlists");JSONArray items=lists==null?null:lists.optJSONArray("playlist");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null)continue;
                out.put(new JSONObject().put("id",o.optString("id")).put("title",o.optString("name")).put("source",kind).put("owner",o.optString("owner")).put("artwork",o.optString("coverArt").isEmpty()?"":"server:"+kind+":"+o.optString("coverArt")));}
        }else{
            JSONArray items=plex(c,"/playlists?playlistType=audio","").optJSONArray("Metadata");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null)continue;
                String cover=o.optString("composite");if(cover.isEmpty())cover=o.optString("thumb");
                out.put(new JSONObject().put("id",o.optString("ratingKey")).put("title",o.optString("title")).put("source",kind).put("owner","").put("artwork",cover.isEmpty()?"":"server:"+kind+":"+cover));}
        }
        return out;
    }
    static List<Track> playlist(Context context,String kind,String id)throws Exception{
        JSONObject c=need(context,kind);LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        if(kind.equals("jellyfin"))gather(jellyfin(c,"/Playlists/"+enc(id)+"/Items?UserId="+c.getString("user_id")+"&Fields=DateCreated").optJSONArray("Items"),kind,found);
        else if(kind.equals("subsonic")){JSONObject list=subsonic(c,"getPlaylist","&id="+enc(id)).optJSONObject("playlist");gather(list==null?null:list.optJSONArray("entry"),kind,found);}
        else gather(plex(c,"/playlists/"+enc(id)+"/items","").optJSONArray("Metadata"),kind,found);
        return new ArrayList<>(found.values());
    }

    // ---- Playing and pictures ----------------------------------------------------------------------
    /** Where a song plays from. Jellyfin sends the file as it is when the phone can play it, else as MP3. */
    static String stream(Context context,Track track)throws Exception{
        JSONObject c=need(context,track.source);String url=c.getString("url");
        if(track.source.equals("jellyfin"))return url+"/Audio/"+enc(track.id)+"/universal?UserId="+c.getString("user_id")+"&DeviceId="+c.optString("device")
            +"&MaxStreamingBitrate=320000&Container=mp3,aac,m4a%7Caac,m4a%7Calac,flac,ogg,opus,wav&TranscodingContainer=mp3&TranscodingProtocol=http&AudioCodec=mp3&api_key="+enc(c.getString("token"));
        if(track.source.equals("subsonic"))return url+"/rest/stream.view?id="+enc(track.id)+"&"+subsonicAuth(c);
        int bar=track.id.indexOf('|');if(bar<0)throw new java.io.IOException("no_part");
        return url+track.id.substring(bar+1)+"?X-Plex-Token="+enc(c.getString("token"));
    }
    /** A picture kept as "server:kind:reference" becomes its address on that server, or null. */
    static String picture(Context context,String kept,int size){
        try{
            String[] parts=kept.split(":",3);if(parts.length<3||parts[2].isEmpty())return null;
            JSONObject c=config(context,parts[1]);if(c==null)return null;String url=c.getString("url"),ref=parts[2];
            if(parts[1].equals("jellyfin"))return url+"/Items/"+enc(ref)+"/Images/Primary?maxWidth="+size+"&quality=85";
            if(parts[1].equals("subsonic"))return url+"/rest/getCoverArt.view?id="+enc(ref)+"&size="+size+"&"+subsonicAuth(c);
            return url+"/photo/:/transcode?width="+size+"&height="+size+"&minSize=1&upscale=1&url="+enc(ref)+"&X-Plex-Token="+enc(c.getString("token"));
        }catch(Exception e){return null;}
    }
}
