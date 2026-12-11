package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deezer and Apple Music as the desktop reads them: the account's songs and playlists, the catalog search, the
 * covers. Deezer plays whole as it does on the desktop: this class finds where the song is and its key, and
 * {@link DeezerAudio} reads it; the 30-second preview Deezer publishes plays when that cannot be had. Apple Music plays whole through the
 * phone's own Widevine, which {@link StreamPlayer} drives; what is here is where the song is and the license
 * exchange. Tokens and answers are never logged.
 */
final class WebMusic {
    private WebMusic(){}
    private static final int MOST=30000;
    static final String FIREFOX="Mozilla/5.0 (X11; Linux x86_64; rv:142.0) Gecko/20100101 Firefox/142.0";
    static final String SAFARI="Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15";

    private static final class Answer{int code;String text;Map<String,List<String>> headers;}
    private static String enc(String text)throws Exception{return URLEncoder.encode(text,"UTF-8");}
    /** One https call that answers with its status, body and headers whatever the status is. */
    private static Answer call(String url,String body,Map<String,String> headers)throws Exception{return call(body==null?"GET":"POST",url,body,headers);}
    /** One request by the method named. A POST that says nothing still sends a body, an empty one. */
    private static Answer call(String method,String url,String body,Map<String,String> headers)throws Exception{
        URI uri=URI.create(url);if(!"https".equals(uri.getScheme()))throw new IllegalArgumentException("address");
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);
        for(var header:headers.entrySet())connection.setRequestProperty(header.getKey(),header.getValue());
        try{
            connection.setRequestMethod(method);
            if(body!=null||method.equals("POST")){
                connection.setDoOutput(true);
                byte[] bytes=(body==null?"":body).getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            Answer answer=new Answer();answer.code=connection.getResponseCode();answer.headers=connection.getHeaderFields();
            try(InputStream stream=answer.code>=400?connection.getErrorStream():connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384];int n;
                while(stream!=null&&(n=stream.read(buffer))!=-1){if(bytes.size()+n>48*1024*1024)throw new IOException("response too large");bytes.write(buffer,0,n);}
                answer.text=bytes.toString("UTF-8");
            }
            return answer;
        }finally{connection.disconnect();}
    }
    private static String first(JSONObject o,String... keys){
        for(String key:keys){Object value=o.opt(key);if(value instanceof String||value instanceof Number)return String.valueOf(value);}
        return "";
    }
    /** Text to show: some catalog entries are stored with HTML references such as `J&#039;ai`. */
    private static String plain(String text){return text.indexOf('&')<0?text:android.text.Html.fromHtml(text,android.text.Html.FROM_HTML_MODE_LEGACY).toString();}
    private static boolean on(String host,String base){return host!=null&&(host.equals(base)||host.endsWith("."+base));}
    private static boolean from(String url,String... bases){
        try{URI uri=URI.create(url);if(!"https".equals(uri.getScheme()))return false;for(String base:bases)if(on(uri.getHost(),base))return true;}catch(Exception ignored){}
        return false;
    }
    /** Forgets what is held in memory for an account that was let go. */
    static void reset(String kind){
        if(kind.equals("deezer"))synchronized(DEEZER){arl=null;sid="";form="";user="";loved="";userName="";family=false;JAR.clear();}
        else synchronized(APPLE){member=null;storefront=null;}
    }

    // ---- Shared entry points -----------------------------------------------------------------------
    static List<Track> songs(Context context,String kind)throws Exception{return kind.equals("deezer")?deezerSongs(context):appleSongs(context);}
    static JSONArray playlists(Context context,String kind)throws Exception{return kind.equals("deezer")?deezerPlaylists(context):applePlaylists(context);}
    static List<Track> playlist(Context context,String kind,String id)throws Exception{return kind.equals("deezer")?deezerList(context,id):appleList(context,id);}
    static List<Track> search(Context context,String kind,String query)throws Exception{
        List<Track> found=new ArrayList<>();
        if(kind.equals("deezer")){
            // The public api answers nothing where Deezer is not sold, so the account's own gateway is asked then.
            try{deezerGather(deezerPublic("/search?q="+enc(query)+"&limit=50").optJSONArray("data"),found);}catch(IOException unavailable){}
            if(found.isEmpty())deezerGather(gateway(context,"search.music",new JSONObject().put("query",query).put("filter","ALL").put("output","TRACK").put("start",0).put("nb",50)).optJSONArray("data"),found);
            return found;
        }
        JSONObject results=apple(context,"/catalog/"+storefront(context)+"/search?term="+enc(query)+"&types=songs&limit=25").optJSONObject("results");
        JSONObject songs=results==null?null:results.optJSONObject("songs");appleGather(songs==null?null:songs.optJSONArray("data"),found);return found;
    }
    /** Where a song's preview plays from: the 30 seconds the service gives everyone, unprotected. */
    static String preview(Context context,Track track)throws Exception{
        String url=track.source.equals("deezer")?deezerPreview(context,track.id):applePreview(context,track.id);
        if(url==null||!(track.source.equals("deezer")?from(url,"dzcdn.net"):from(url,"apple.com","mzstatic.com")))throw new IOException("no_stream");
        return url;
    }
    /** A cover kept by its address is fetched only from the service's own picture hosts. */
    static String picture(String kind,String kept){return (kind.equals("deezer")?from(kept,"dzcdn.net"):from(kept,"mzstatic.com","apple.com"))?kept:null;}

    // ---- Deezer ------------------------------------------------------------------------------------
    // The web player's own gateway, carrying the sign-in cookie, as the desktop calls it.
    private static final String GATEWAY="https://www.deezer.com/ajax/gw-light.php",DEEZER_API="https://api.deezer.com";
    private static final Object DEEZER=new Object();
    private static final Map<String,String> JAR=new LinkedHashMap<>();
    private static String arl,sid="",form="",user="",loved="",userName="",license="";
    private static boolean family;

    /** One gateway round trip. The gateway answers 200 to almost everything, so its `error` field decides. */
    private static JSONObject gatewayOnce(Context context,String method,String token,JSONObject body)throws Exception{
        Object results=gatewayRaw(context,method,token,body);return results instanceof JSONObject?(JSONObject)results:new JSONObject();
    }
    /** The same round trip, for a call whose results may be a list. */
    private static Object gatewayRaw(Context context,String method,String token,JSONObject body)throws Exception{
        StringBuilder cookie=new StringBuilder("arl=").append(arl);if(!sid.isEmpty())cookie.append("; sid=").append(sid);
        for(var kept:JAR.entrySet())cookie.append("; ").append(kept.getKey()).append('=').append(kept.getValue());
        Map<String,String> headers=new HashMap<>();headers.put("Cookie",cookie.toString());headers.put("User-Agent",FIREFOX);
        if(body!=null)headers.put("Content-Type","text/plain;charset=UTF-8");
        Answer got=call(GATEWAY+"?method="+enc(method)+"&input=3&api_version=1.0&api_token="+enc(token)+(body==null?"":"&cid="+Math.floorMod(System.nanoTime(),1000000000L)),body==null?null:body.toString(),headers);
        adopt(context,got.headers);
        JSONObject answer=new JSONObject(got.text);Object error=answer.opt("error");
        if(error instanceof JSONObject&&((JSONObject)error).length()>0||error instanceof JSONArray&&((JSONArray)error).length()>0)throw new IOException("refused");
        return answer.opt("results");
    }
    /** Takes the cookies an answer sets, as a browser would. A renewed arl replaces the one kept. */
    private static void adopt(Context context,Map<String,List<String>> headers){
        if(headers==null)return;
        for(var header:headers.entrySet()){
            if(header.getKey()==null||!header.getKey().equalsIgnoreCase("Set-Cookie")||header.getValue()==null)continue;
            for(String cookie:header.getValue()){
                String[] parts=cookie.split(";");int equals=parts[0].indexOf('=');if(equals<=0)continue;
                String name=parts[0].substring(0,equals).trim(),value=parts[0].substring(equals+1).trim();
                boolean expired=value.isEmpty()||value.equals("deleted");
                for(int i=1;i<parts.length;i++){String attribute=parts[i].trim().toLowerCase(Locale.ROOT);if(attribute.startsWith("max-age=")){String age=attribute.substring(8).trim();if(age.startsWith("0")||age.startsWith("-"))expired=true;}}
                if(name.equals("arl")){
                    String fresh=WebAccount.token("deezer","arl="+value);
                    if(!fresh.isEmpty()&&!fresh.equals(arl)){arl=fresh;try{WebAccount.keep(context,"deezer",fresh);}catch(Exception ignored){}}
                }else if(name.equals("sid")){if(!expired)sid=value;}
                else if(expired)JAR.remove(name);else if(JAR.size()<32||JAR.containsKey(name))JAR.put(name,value);
            }
        }
    }
    /** A fresh form token, and who is signed in. A refused or expired arl answers user 0. */
    private static void refresh(Context context)throws Exception{
        JSONObject results=gatewayOnce(context,"deezer.getUserData","",new JSONObject()),who=results.optJSONObject("USER");
        String id=who==null?"":first(who,"USER_ID");
        if(id.isEmpty()||id.equals("0"))throw new IOException("rejected");
        String list=first(who,"LOVEDTRACKS_ID");
        user=id;form=results.optString("checkForm");loved=list.equals("0")?"":list;
        // A family plan has other profiles the session can go on as.
        JSONObject multi=who.optJSONObject("MULTI_ACCOUNT");family=multi!=null&&truthy(multi.opt("ENABLED"));userName=plain(first(who,"BLOG_NAME"));
        // The same answer carries the account's stream license, which Deezer asks for with every song's address.
        JSONObject options=who.optJSONObject("OPTIONS");license=options==null?"":options.optString("license_token");
    }
    /** Opens the session: the ping answers the session id the form token is bound to. */
    private static void open(Context context)throws Exception{
        if(arl==null){arl=WebAccount.kept(context,"deezer");sid="";form="";JAR.clear();if(arl==null)throw new IOException("signed_out");}
        // The family profile picked earlier: the gateway reads this cookie when it logs the session in from the
        // arl, which would otherwise answer as the account's owner.
        String profile=context.getSharedPreferences("deezer",0).getString("profile","");
        if(!profile.isEmpty())JAR.put(FAMILY_COOKIE,profile);
        if(sid.isEmpty())sid=gatewayOnce(context,"deezer.ping","",null).optString("SESSION");
        refresh(context);
        if(!profile.isEmpty()&&!profile.equals(user)){
            try{switchTo(context,profile);}
            catch(Exception e){
                // A profile that can no longer be switched to is let go, and the account goes on as itself.
                android.util.Log.w("Sonora","deezer profile "+e.getMessage());
                context.getSharedPreferences("deezer",0).edit().remove("profile").apply();JAR.remove(FAMILY_COOKIE);refresh(context);
            }
        }
    }
    private static final String FAMILY_COOKIE="familyUserId";
    private static boolean truthy(Object value){return value instanceof Boolean?(Boolean)value:value instanceof Number?((Number)value).doubleValue()!=0:value instanceof String&&(value.equals("1")||value.equals("true"));}
    /** Moves the session to a family profile the way the web player does, then reads who is signed in again. */
    private static void switchTo(Context context,String id)throws Exception{
        if(user.equals(id)){JAR.put(FAMILY_COOKIE,id);return;}
        JSONObject asked=new JSONObject().put("account_id",id.matches("\\d{1,18}")?(Object)Long.parseLong(id):id);
        try{gatewayOnce(context,"user.loginMulti",form,asked);}
        catch(IOException first){if(!"refused".equals(first.getMessage()))throw first;refresh(context);gatewayOnce(context,"user.loginMulti",form,asked);}
        JAR.put(FAMILY_COOKIE,id);
        try{gatewayOnce(context,"deezer.userAutolog",form,new JSONObject());}catch(Exception e){android.util.Log.d("Sonora","deezer autolog "+e.getMessage());}
        refresh(context);
        if(!user.equals(id))throw new IOException("profile");
    }
    /**
     * The family profiles this session can go on as, the one it is on among them, as {id, name, detail, current}.
     * Empty for an account with no family plan.
     */
    static JSONArray deezerProfiles(Context context)throws Exception{
        synchronized(DEEZER){
            if(form.isEmpty())open(context);
            JSONArray out=new JSONArray();if(!family)return out;
            Object results;
            try{results=gatewayRaw(context,"deezer.getChildAccounts",form,new JSONObject());}
            catch(IOException first){if(!"refused".equals(first.getMessage()))throw first;refresh(context);results=gatewayRaw(context,"deezer.getChildAccounts",form,new JSONObject());}
            JSONArray members=results instanceof JSONArray?(JSONArray)results:results instanceof JSONObject?((JSONObject)results).optJSONArray("data"):null;
            boolean listed=false;
            for(int i=0;members!=null&&i<members.length();i++){
                JSONObject member=members.optJSONObject(i),extra=member==null?null:member.optJSONObject("EXTRA_FAMILY");
                if(extra==null||!truthy(extra.opt("IS_LOGGABLE_AS")))continue;
                String id=first(member,"USER_ID");if(id.isEmpty()||id.equals("0"))continue;
                String name=plain(first(member,"BLOG_NAME"));if(id.equals(user))listed=true;
                out.put(new JSONObject().put("id",id).put("name",name.isEmpty()?"Deezer":name).put("detail",plain(first(extra,"CAPTION")).trim()).put("current",id.equals(user)));
            }
            if(listed)return out;
            JSONArray with=new JSONArray().put(new JSONObject().put("id",user).put("name",userName.isEmpty()?"Deezer":userName).put("detail","").put("current",true));
            for(int i=0;i<out.length();i++)with.put(out.get(i));
            return with;
        }
    }
    /** Goes on as another family profile, and keeps the choice for the next time the app opens. */
    static void deezerSwitch(Context context,String id)throws Exception{
        synchronized(DEEZER){
            if(form.isEmpty())open(context);
            switchTo(context,id);context.getSharedPreferences("deezer",0).edit().putString("profile",id).apply();
        }
    }
    /** A gateway call with the form token, asked once more with a new token when the first is refused. */
    private static JSONObject gateway(Context context,String method,JSONObject body)throws Exception{
        synchronized(DEEZER){
            if(form.isEmpty())open(context);
            try{return gatewayOnce(context,method,form,body);}
            catch(IOException first){if(!"refused".equals(first.getMessage()))throw first;refresh(context);return gatewayOnce(context,method,form,body);}
        }
    }
    private static String[] deezerWho(Context context)throws Exception{synchronized(DEEZER){if(form.isEmpty())open(context);return new String[]{user,loved};}}
    /** The public api, asked again after a wait when its quota is spent. */
    private static JSONObject deezerPublic(String path)throws Exception{
        for(int attempt=0;;attempt++){
            JSONObject answer=new JSONObject(call(DEEZER_API+path,null,Map.of("User-Agent",FIREFOX,"Accept","application/json")).text),error=answer.optJSONObject("error");
            if(error==null)return answer;
            if((error.optInt("code")!=4&&error.optInt("code")!=700)||attempt>=3)throw new IOException("refused");
            Thread.sleep(1000L<<attempt);
        }
    }
    private static String deezerImage(String kind,String hash){return hash.matches("[0-9a-fA-F]+(-[0-9a-fA-F]+)*")?"https://cdn-images.dzcdn.net/images/"+kind+"/"+hash+"/500x500-000000-80-0-0.jpg":"";}
    private static String deezerCover(JSONObject o){
        String built=deezerImage("cover",first(o,"md5_image","ALB_PICTURE","picture").trim());if(!built.isEmpty())return built;
        String link=first(o,"cover_big","picture_big");return from(link,"dzcdn.net")?link:"";
    }
    private static void names(JSONArray list,StringBuilder into,String... keys){
        for(int i=0;list!=null&&i<list.length();i++){
            Object one=list.opt(i);String name=one instanceof JSONObject?plain(first((JSONObject)one,keys)):one instanceof String?plain((String)one):"";
            if(name.isEmpty())continue;if(into.length()>0)into.append(", ");into.append(name);
        }
    }
    /** Every artist a song credits. The gateway lists them under ARTISTS, the public api under `contributors`. */
    private static String deezerArtists(JSONObject o){
        StringBuilder out=new StringBuilder();
        names(o.optJSONArray("ARTISTS")!=null?o.optJSONArray("ARTISTS"):o.optJSONArray("contributors"),out,"ART_NAME","name");if(out.length()>0)return out.toString();
        JSONObject credits=o.optJSONObject("SNG_CONTRIBUTORS");
        if(credits!=null)names(credits.optJSONArray("main_artist")!=null?credits.optJSONArray("main_artist"):credits.optJSONArray("mainartist"),out);
        if(out.length()>0)return out.toString();
        JSONObject artist=o.optJSONObject("artist");String name=artist==null?"":plain(first(artist,"name"));
        return name.isEmpty()?plain(first(o,"ART_NAME","artist_name")):name;
    }
    /** A unix time, or the gateway's `YYYY-MM-DD HH:MM:SS`, in milliseconds; 0 when there is neither. */
    private static long deezerWhen(String text){
        if(text.isEmpty())return 0;
        try{return Long.parseLong(text)*1000;}catch(NumberFormatException ignored){}
        try{return (text.length()>10?java.time.LocalDateTime.parse(text.replace(' ','T')):java.time.LocalDate.parse(text).atStartOfDay()).toEpochSecond(java.time.ZoneOffset.UTC)*1000;}catch(Exception e){return 0;}
    }
    /** One song from either api: the gateway names its fields in capitals, the public api in lower case. */
    private static Track deezerSong(JSONObject o){
        String id=first(o,"SNG_ID","id");if(id.isEmpty()||id.equals("0"))return null;
        String title=plain(first(o,"SNG_TITLE","title","TITLE")),version=plain(first(o,"VERSION","title_version")).trim();
        if(!version.isEmpty()&&!title.contains(version))title=title+" "+version;
        JSONObject album=o.optJSONObject("album");
        String name=album==null?"":plain(first(album,"title"));if(name.isEmpty())name=plain(first(o,"ALB_TITLE"));
        String cover=album==null?"":deezerCover(album);if(cover.isEmpty())cover=deezerCover(o);
        long seconds=0;try{seconds=Long.parseLong(first(o,"DURATION","duration"));}catch(NumberFormatException ignored){}
        Track t=new Track(id,title,deezerArtists(o),name,"deezer",seconds*1000,cover);
        t.added=deezerWhen(first(o,"ADDED_AT","time_add","DATE_ADD"));return title.isEmpty()?null:t;
    }
    private static int deezerGather(JSONArray rows,List<Track> into){
        for(int i=0;rows!=null&&i<rows.length();i++){JSONObject o=rows.optJSONObject(i);Track t=o==null?null:deezerSong(o);if(t!=null)into.add(t);}
        return rows==null?0:rows.length();
    }
    /** A playlist's songs, a page at a time; a playlist can run to thousands. */
    private static List<Track> deezerList(Context context,String id)throws Exception{
        List<Track> found=new ArrayList<>();
        // An album opens the way a playlist does, named with `album:` before its id. Its songs come without
        // the album they are on, which is put back here.
        if(id.startsWith("album:")){
            if(!id.substring(6).matches("\\d+"))throw new IOException("album_id");
            JSONObject album=deezerPublic("/album/"+id.substring(6)),tracks=album.optJSONObject("tracks");JSONArray rows=tracks==null?null:tracks.optJSONArray("data");
            JSONObject about=new JSONObject().put("title",album.optString("title")).put("md5_image",album.optString("md5_image")).put("cover_big",album.optString("cover_big"));
            for(int i=0;rows!=null&&i<rows.length();i++){JSONObject o=rows.optJSONObject(i);if(o==null)continue;if(o.optJSONObject("album")==null)o.put("album",about);Track t=deezerSong(o);if(t!=null)found.add(t);}
            // The public api lists nothing where Deezer is not sold, so the account's own gateway is asked then.
            if(found.isEmpty())deezerGather(gateway(context,"song.getListByAlbum",new JSONObject().put("alb_id",id.substring(6)).put("nb",500)).optJSONArray("data"),found);
            return found;
        }
        // A list Deezer makes for the listener, such as a daily mix, opens the same way under its own name.
        if(id.startsWith(DEEZER_SMART)){
            JSONObject songs=gateway(context,"deezer.pageSmartTracklist",new JSONObject().put("SMARTTRACKLIST_ID",id.substring(DEEZER_SMART.length())).put("start",0).put("nb",2000)).optJSONObject("SONGS");
            deezerGather(songs==null?null:songs.optJSONArray("data"),found);return found;
        }
        // A Flow is dealt a dozen songs at a time and never the same way twice: it is asked a few times and
        // the songs dealt more than once are kept once.
        if(id.startsWith(DEEZER_FLOW)){
            String config=id.substring(DEEZER_FLOW.length()),who=deezerWho(context)[0];Set<String> seen=new HashSet<>();IOException failed=null;
            for(int round=0;round<4;round++)try{
                List<Track> dealt=new ArrayList<>();deezerGather(gateway(context,"radio.getUserRadio",new JSONObject().put("user_id",who).put("config_id",config)).optJSONArray("data"),dealt);
                for(Track t:dealt)if(seen.add(t.id))found.add(t);
            }catch(IOException e){failed=e;}
            if(found.isEmpty()&&failed!=null)throw failed;
            return found;
        }
        for(int start=0;start<MOST;){
            JSONObject page=gateway(context,"playlist.getSongs",new JSONObject().put("playlist_id",id).put("start",start).put("nb",2000));
            int listed=deezerGather(page.optJSONArray("data"),found);start+=listed;
            if(listed==0||!page.has("total")||start>=page.optLong("total"))break;
        }
        return found;
    }
    /** The favorite songs, newest first: the loved tracks playlist, which names every artist of a song. */
    private static List<Track> deezerSongs(Context context)throws Exception{
        String[] who=deezerWho(context);if(!who[1].isEmpty())return deezerList(context,who[1]);
        List<Track> found=new ArrayList<>();
        for(int start=0;start<MOST;){
            JSONObject page=gateway(context,"favorite_song.getList",new JSONObject().put("user_id",who[0]).put("start",start).put("nb",2000));
            int listed=deezerGather(page.optJSONArray("data"),found);start+=listed;
            if(listed==0||!page.has("total")||start>=page.optLong("total"))break;
        }
        return found;
    }
    /** The account's playlists, the private ones included, which the public api hides. */
    private static JSONArray deezerPlaylists(Context context)throws Exception{
        JSONObject page=gateway(context,"deezer.pageProfile",new JSONObject().put("user_id",deezerWho(context)[0]).put("tab","playlists").put("nb",2000));
        JSONObject tabs=page.optJSONObject("TAB"),tab=tabs==null?null:tabs.optJSONObject("playlists");JSONArray rows=tab==null?null:tab.optJSONArray("data"),out=new JSONArray();
        for(int i=0;rows!=null&&i<rows.length();i++){
            JSONObject o=rows.optJSONObject(i);String id=o==null?"":first(o,"PLAYLIST_ID","id");if(id.isEmpty()||id.equals("0"))continue;
            // A playlist with no picture of its own answers with a collage, which PICTURE_TYPE files under `cover`.
            String kind=first(o,"PICTURE_TYPE"),cover=deezerImage(kind.matches("[a-z]+")?kind:"playlist",first(o,"PLAYLIST_PICTURE","picture").trim());
            out.put(new JSONObject().put("id",id).put("title",plain(first(o,"TITLE","title"))).put("source","deezer").put("owner",plain(first(o,"PARENT_USERNAME","CREATOR_NAME"))).put("artwork",cover.isEmpty()?"":"server:deezer:"+cover));
        }
        // The albums the account keeps come after its playlists, each opening as an album does.
        try{JSONArray albums=deezerTab(context,"albums");for(int i=0;albums!=null&&i<albums.length();i++){JSONObject card=deezerAlbum(albums.optJSONObject(i));if(card!=null){card.remove("kind");out.put(card.put("album",true));}}}
        catch(Exception e){android.util.Log.w("Sonora","deezer albums "+e.getMessage());}
        return out;
    }
    /** One tab of the account's own profile page: its playlists, its albums, its artists. */
    private static JSONArray deezerTab(Context context,String tab)throws Exception{
        JSONObject page=gateway(context,"deezer.pageProfile",new JSONObject().put("user_id",deezerWho(context)[0]).put("tab",tab).put("nb",2000));
        JSONObject tabs=page.optJSONObject("TAB"),held=tabs==null?null:tabs.optJSONObject(tab);return held==null?null:held.optJSONArray("data");
    }

    // ---- Deezer: the home page, the Flow and the stations, as crates/deezer/src/client.rs reads them ----
    /** Sets a list Deezer makes apart from a playlist: what follows is the list's own id, or a Flow's mood. */
    private static final String DEEZER_SMART="smarttracklist:",DEEZER_FLOW="flow:";
    /** The cards drawn here, and the layouts a page may answer them in; one left out never comes back. */
    private static final String[] DEEZER_CARDS={"album","artist","channel","flow","playlist","smarttracklist","track"};
    private static final String[] DEEZER_GRIDS={"grid","grid-preview-one","grid-preview-two","horizontal-grid","item-highlight","large-card","long-card-horizontal-grid","slideshow","small-horizontal-grid"};
    private static JSONObject deezerCard(String id,String title,String owner,String cover,boolean album)throws Exception{
        if(id.isEmpty()||title.isEmpty())return null;
        return new JSONObject().put("kind",album?"album":"playlist").put("id",id).put("title",title).put("source","deezer").put("owner",owner).put("artwork",cover.isEmpty()?"":"server:deezer:"+cover);
    }
    private static JSONObject deezerAlbum(JSONObject o)throws Exception{
        String id=o==null?"":first(o,"ALB_ID","id");if(!id.matches("[1-9][0-9]*"))return null;
        return deezerCard("album:"+id,plain(first(o,"ALB_TITLE","title")),deezerArtists(o),deezerCover(o),true);
    }
    /** The first picture a card lists, which is where a Flow and a made list keep theirs. */
    private static String deezerPicture(JSONObject item){
        JSONArray pictures=item.optJSONArray("pictures");JSONObject one=pictures==null?null:pictures.optJSONObject(0);if(one==null)return "";
        String kind=one.optString("type","cover");return deezerImage(kind.matches("[a-z]+")?kind:"cover",one.optString("md5").trim());
    }
    /** A made list's name without the date it ends in, ` - 31.10.2026`, by which the daily mixes are told apart. */
    private static String undated(String title){return title.replaceFirst("\\s*[-–]\\s*[0-9]{1,4}[./-][0-9]{1,2}[./-][0-9]{1,4}\\s*$","");}
    /** One card of a page: a song to play, or a playlist, an album, a made list or a Flow to open. */
    private static JSONObject deezerItem(JSONObject item)throws Exception{
        JSONObject data=item==null?null:item.optJSONObject("data");if(data==null)return null;
        switch(item.optString("type")){
            case "track":{Track t=deezerSong(data);return t==null?null:new JSONObject().put("kind","track").put("track",t.json());}
            case "album":return deezerAlbum(data);
            case "playlist":{
                String id=first(data,"PLAYLIST_ID","id"),kind=first(data,"PICTURE_TYPE");if(id.isEmpty()||id.equals("0"))return null;
                return deezerCard(id,plain(first(data,"TITLE","title")),plain(first(data,"PARENT_USERNAME","CREATOR_NAME")),deezerImage(kind.matches("[a-z]+")?kind:"playlist",first(data,"PLAYLIST_PICTURE","picture").trim()),false);}
            case "smarttracklist":{
                String id=first(data,"SMARTTRACKLIST_ID"),name=undated(first(data,"AUTO_GENERATED_TITLE"));if(name.isEmpty())name=first(data,"TITLE");
                JSONObject cover=data.optJSONObject("COVER");String kind=cover==null?"":cover.optString("TYPE","cover");
                return id.isEmpty()?null:deezerCard(DEEZER_SMART+id,plain(name.isEmpty()?id:name),"Deezer",cover==null?"":deezerImage(kind.matches("[a-z]+")?kind:"cover",cover.optString("MD5").trim()),false);}
            case "flow":{
                String config=first(item,"id");if(config.isEmpty())config=first(data,"id");String name=first(item,"title");if(name.isEmpty())name=first(data,"title");
                return config.matches("[A-Za-z0-9_-]+")?deezerCard(DEEZER_FLOW+config,plain(name.isEmpty()?"Flow":name),"Deezer",deezerPicture(item),false):null;}
            default:return null;
        }
    }
    /**
     * Deezer's home page for the account: the Flow and its moods, the lists made for the listener and the shelves
     * Deezer picks, each in the order Deezer lays them out. An artist or a channel card is left out.
     */
    private static JSONObject deezerHome(Context context)throws Exception{
        JSONObject support=new JSONObject();JSONArray cards=new JSONArray(DEEZER_CARDS);
        for(String layout:DEEZER_GRIDS)support.put(layout,cards);
        for(String layout:new String[]{"horizontal-list","list"})support.put(layout,new JSONArray().put("track"));
        support.put("filterable-grid",new JSONArray().put("flow"));
        JSONObject page=gateway(context,"page.get",new JSONObject().put("PAGE","home").put("VERSION","2.5").put("SUPPORT",support).put("LANG",Locale.getDefault().getLanguage().matches("[a-z]{2}")?Locale.getDefault().getLanguage():"en"));
        JSONArray listed=page.optJSONArray("sections"),sections=new JSONArray(),quick=new JSONArray();String fallback=plain(first(page,"title"));
        for(int s=0;listed!=null&&s<listed.length();s++){
            JSONObject section=listed.optJSONObject(s);JSONArray items=section==null?null:section.optJSONArray("items"),made=new JSONArray();
            for(int i=0;items!=null&&i<items.length()&&made.length()<30;i++){
                JSONObject card=deezerItem(items.optJSONObject(i));if(card==null)continue;made.put(card);
                if(card.optString("kind").equals("track")&&quick.length()<12)quick.put(card.getJSONObject("track"));
            }
            String title=plain(first(section==null?new JSONObject():section,"title"));if(title.isEmpty())title=fallback.isEmpty()?"Deezer":fallback;
            if(made.length()>0)sections.put(section(title,made));
        }
        if(sections.length()==0)throw new IOException("home");
        return new JSONObject().put("sections",sections).put("quick_picks",quick);
    }
    /** The artists the account follows, each with the id its own page opens by. */
    static JSONArray deezerFollowed(Context context)throws Exception{
        JSONArray rows=deezerTab(context,"artists"),out=new JSONArray();
        for(int i=0;rows!=null&&i<rows.length();i++){
            JSONObject o=rows.optJSONObject(i);String id=o==null?"":first(o,"ART_ID","id"),name=o==null?"":plain(first(o,"ART_NAME","name")).trim();if(!id.matches("[1-9][0-9]*")||name.isEmpty())continue;
            String picture=deezerImage("artist",first(o,"ART_PICTURE","picture").trim());
            out.put(new JSONObject().put("id",id).put("name",name).put("source","deezer").put("detail","").put("artwork",picture.isEmpty()?"":"server:deezer:"+picture));
        }
        return out;
    }
    /** A service's home page for its account. */
    static JSONObject home(Context context,String kind)throws Exception{return kind.equals("deezer")?deezerHome(context):home(context);}
    /** More songs like `id`, as Deezer's own mix for the song lists them. Empty for a song Deezer has no mix for. */
    static List<Track> deezerRadio(Context context,String id)throws Exception{
        List<Track> found=new ArrayList<>();if(!id.matches("\\d+"))return found;
        try{deezerGather(gateway(context,"song.getSearchTrackMix",new JSONObject().put("SNG_ID",id).put("start",0).put("nb",25)).optJSONArray("data"),found);}
        catch(IOException none){if(!"refused".equals(none.getMessage()))throw none;}
        found.removeIf(t->t.id.equals(id));return found;
    }
    // ---- Deezer: a whole song, as crates/deezer/src/client.rs and decrypt.rs open one -----------------
    /** Where a whole song is, the key its enciphered blocks are undone with, and what it is served as. */
    static final class DeezerStream{String url,format;byte[] key;double gain=Double.NaN;}
    private static final String DEEZER_MEDIA="https://media.deezer.com/v1/get_url";
    /** The formats Deezer serves, best first. The plan decides which of them the account's license covers. */
    private static final String[] DEEZER_FORMATS={"FLAC_24","FLAC","MP3_320","MP3_128"};
    /** The one format a song the listener uploaded is served as. */
    private static final String DEEZER_UPLOAD="MP3_MISC";
    /** A page of Deezer's web player; the script it names carries the secret every song's key is made from. */
    private static final String DEEZER_PLAYER="https://www.deezer.com/en/channels/explore/";
    /** What a rightly put together secret hashes to, and the last one that did, for when the script changes. */
    private static final String DEEZER_SECRET_MD5="7ebf40da848f4a0fb3cc56ddbe6c2d09";
    private static final byte[] DEEZER_SECRET_KNOWN="g4el58wc0zvf9na1".getBytes(StandardCharsets.US_ASCII);
    private static volatile byte[] deezerSecret;
    private static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b&0xff));return out.toString();}
    private static byte[] md5(byte[] bytes)throws Exception{return java.security.MessageDigest.getInstance("MD5").digest(bytes);}
    /** One half of the secret: eight bytes written `0xNN%2C…` from `first` to `last`, read back to front. */
    static byte[] deezerHalf(String source,int first,int last){
        String needle=String.format(Locale.ROOT,"0x%02x%%2C",first),end=String.format(Locale.ROOT,"0x%02x",last);
        for(int at=source.indexOf(needle);at>=0;at=source.indexOf(needle,at+needle.length())){
            int stop=source.indexOf(end,at);if(stop<0)return null;stop+=end.length();
            if(stop-at>8*7)continue;
            String[] parts=source.substring(at,stop).split("%2C");if(parts.length!=8)continue;
            byte[] half=new byte[8];boolean read=true;
            for(int i=0;i<8&&read;i++){if(!parts[i].matches("0x[0-9a-fA-F]{1,2}"))read=false;else half[7-i]=(byte)Integer.parseInt(parts[i].substring(2),16);}
            if(read)return half;
        }
        return null;
    }
    /** The secret, read once from the web player's script. A script it cannot be read from leaves the last known one. */
    private static byte[] deezerSecret(){
        byte[] known=deezerSecret;if(known!=null)return known;
        try{
            String page=call(DEEZER_PLAYER,null,Map.of("User-Agent",FIREFOX)).text,script=null;
            Matcher named=Pattern.compile("https://[^\"'\\s]*app-web[^\"'\\s]*\\.js").matcher(page);if(named.find())script=named.group();
            if(script==null||!from(script,"dzcdn.net","deezer.com"))throw new IOException("no script");
            String source=call(script,null,Map.of("User-Agent",FIREFOX)).text;
            byte[] one=deezerHalf(source,0x61,0x67),two=deezerHalf(source,0x31,0x34);if(one==null||two==null)throw new IOException("no halves");
            byte[] secret=new byte[16];for(int i=0;i<8;i++){secret[i*2]=one[i];secret[i*2+1]=two[i];}
            if(!hex(md5(secret)).equals(DEEZER_SECRET_MD5))throw new IOException("not the secret");
            return deezerSecret=secret;
        }catch(Exception e){android.util.Log.w("Sonora","deezer stream secret not read, the last known one is used");return deezerSecret=DEEZER_SECRET_KNOWN;}
    }
    /** One song's key: the two halves of its id's MD5 in hex, each against the other and against the secret. */
    static byte[] deezerKey(String id,byte[] secret)throws Exception{
        byte[] hash=hex(md5(id.getBytes(StandardCharsets.UTF_8))).getBytes(StandardCharsets.US_ASCII),key=new byte[16];
        for(int i=0;i<16;i++)key[i]=(byte)(hash[i]^hash[i+16]^secret[i]);
        return key;
    }
    /** One ask for the song's address in one format. Null when the account's license does not cover that format. */
    private static String deezerAddress(String token,String format)throws Exception{
        String held;synchronized(DEEZER){held=license;}
        JSONObject ask=new JSONObject().put("license_token",held)
            .put("media",new JSONArray().put(new JSONObject().put("type","FULL").put("formats",new JSONArray().put(new JSONObject().put("cipher","BF_CBC_STRIPE").put("format",format)))))
            .put("track_tokens",new JSONArray().put(token));
        Answer got=call(DEEZER_MEDIA,ask.toString(),Map.of("User-Agent",FIREFOX,"Content-Type","application/json","Accept","application/json"));
        JSONArray data=new JSONObject(got.text).optJSONArray("data");JSONObject entry=data==null?null:data.optJSONObject(0);if(entry==null)return null;
        JSONArray errors=entry.optJSONArray("errors");if(errors!=null&&errors.length()>0)return null;
        JSONArray media=entry.optJSONArray("media");JSONObject first=media==null?null:media.optJSONObject(0);
        JSONArray sources=first==null?null:first.optJSONArray("sources");JSONObject source=sources==null?null:sources.optJSONObject(0);
        String url=source==null?"":source.optString("url");
        return url.startsWith("https://")&&from(url,"dzcdn.net","deezer.com")?url:null;
    }
    /**
     * Where the whole song is, at the quality asked for or the best below it the account may have. Throws
     * "no_stream" when Deezer gives the account none, as for a plan or a country the song is not offered to.
     */
    static DeezerStream deezerStream(Context context,String id,String quality)throws Exception{
        if(!id.matches("-?\\d+"))throw new IOException("no_stream");
        JSONObject data=gateway(context,"song.getData",new JSONObject().put("SNG_ID",id));
        // A song this country may not hear comes with another release of it that it may, and that one plays.
        JSONObject other=data.optJSONObject("FALLBACK");if(other!=null&&other.length()>0)data=other;
        String effective=first(data,"SNG_ID"),token=data.optString("TRACK_TOKEN");
        if(effective.isEmpty()||token.isEmpty())throw new IOException("no_stream");
        synchronized(DEEZER){if(license.isEmpty())refresh(context);}
        int from=quality.equals("hires")?0:quality.equals("high")?2:quality.equals("normal")||quality.equals("low")?3:1;
        String[] formats=effective.startsWith("-")?new String[]{DEEZER_UPLOAD}:java.util.Arrays.copyOfRange(DEEZER_FORMATS,from,DEEZER_FORMATS.length);
        for(String format:formats){
            String url=deezerAddress(token,format);if(url==null)continue;
            DeezerStream found=new DeezerStream();found.url=url;found.format=format;found.key=deezerKey(effective,deezerSecret());
            try{found.gain=Double.parseDouble(first(data,"GAIN"));}catch(NumberFormatException unmeasured){}
            return found;
        }
        throw new IOException("no_stream");
    }
    /** The 30-second preview Deezer serves to everyone, which plays when the whole song cannot be had. */
    private static String deezerPreview(Context context,String id)throws Exception{
        // A song the listener uploaded has a negative id and no preview.
        if(!id.matches("\\d+"))return null;
        try{String url=deezerPublic("/track/"+id).optString("preview");if(!url.isEmpty())return url;}catch(IOException unavailable){}
        JSONArray media=gateway(context,"song.getData",new JSONObject().put("SNG_ID",id)).optJSONArray("MEDIA");
        for(int i=0;media!=null&&i<media.length();i++){JSONObject one=media.optJSONObject(i);if(one!=null&&one.optString("TYPE").equals("preview")&&!one.optString("HREF").isEmpty())return one.optString("HREF");}
        return null;
    }

    // ---- Deezer: what it says about a song ---------------------------------------------------------
    private static final Map<String,Boolean> DEEZER_AI=new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String,String> DEEZER_ALBUM=new java.util.concurrent.ConcurrentHashMap<>();
    /** A short-lived token for Deezer's newer hosts: the account's when it is signed in, a visitor's otherwise. */
    private static String deezerJwt(Context context)throws Exception{
        String kept;synchronized(DEEZER){kept=arl;}
        if(kept==null)try{kept=WebAccount.kept(context,"deezer");}catch(Exception ignored){}
        if(kept!=null)try{
            Answer got=call("https://auth.deezer.com/login/arl?jo=p&rto=c&i=c","",Map.of("Cookie","arl="+kept,"Accept","application/json","User-Agent",FIREFOX));
            String jwt=got.code<400?new JSONObject(got.text).optString("jwt"):"";if(!jwt.isEmpty())return jwt;
        }catch(Exception e){android.util.Log.d("Sonora","deezer token "+e.getMessage());}
        Answer got=call("https://auth.deezer.com/login/anonymous?jo=p&rto=c&i=c",null,Map.of("Accept","application/json","User-Agent",FIREFOX));
        if(got.code>=400)throw new IOException("HTTP "+got.code);
        String jwt=new JSONObject(got.text).optString("jwt");if(jwt.isEmpty())throw new IOException("no_token");
        return jwt;
    }
    /** Asks which albums Deezer marks "AI-generated content". Deezer marks albums rather than songs; an answer is kept for the session. */
    private static void deezerAskAlbums(Context context,Collection<String> albums)throws Exception{
        List<String> unknown=new ArrayList<>();
        for(String id:albums)if(id.matches("\\d+")&&!DEEZER_AI.containsKey(id)&&!unknown.contains(id))unknown.add(id);
        if(unknown.isEmpty())return;
        String jwt=deezerJwt(context);
        for(int from=0;from<unknown.size();from+=50){
            List<String> batch=unknown.subList(from,Math.min(unknown.size(),from+50));StringBuilder fields=new StringBuilder();
            for(int i=0;i<batch.size();i++)fields.append("a").append(i).append(": album(albumId: \"").append(batch.get(i)).append("\") { hasIdentifiedAIContent } ");
            Answer got=call("https://pipe.deezer.com/api",new JSONObject().put("query","query { "+fields+"}").put("variables",new JSONObject()).toString(),
                Map.of("Authorization","Bearer "+jwt,"Origin","https://www.deezer.com","Content-Type","application/json","User-Agent",FIREFOX));
            if(got.code>=400)throw new IOException("HTTP "+got.code);
            // An album Deezer does not know comes back as an error of its own, beside the answers for the rest.
            JSONObject data=new JSONObject(got.text).optJSONObject("data");
            for(int i=0;data!=null&&i<batch.size();i++){JSONObject one=data.optJSONObject("a"+i);if(one!=null&&one.opt("hasIdentifiedAIContent") instanceof Boolean)DEEZER_AI.put(batch.get(i),one.optBoolean("hasIdentifiedAIContent"));}
        }
    }
    /** The songs among these that are on an album Deezer marks as holding AI-generated content. */
    static Set<String> deezerMadeByAi(Context context,List<String> ids)throws Exception{
        List<String> lost=new ArrayList<>();for(String id:ids)if(id.matches("\\d+")&&!DEEZER_ALBUM.containsKey(id))lost.add(id);
        for(int from=0;from<lost.size();from+=200){
            List<String> batch=lost.subList(from,Math.min(lost.size(),from+200));
            JSONArray rows=gateway(context,"song.getListData",new JSONObject().put("sng_ids",new JSONArray(batch))).optJSONArray("data");
            for(int i=0;rows!=null&&i<rows.length();i++){JSONObject o=rows.optJSONObject(i);if(o!=null&&!first(o,"SNG_ID").isEmpty())DEEZER_ALBUM.put(first(o,"SNG_ID"),first(o,"ALB_ID"));}
            for(String id:batch)DEEZER_ALBUM.putIfAbsent(id,""); // A song the gateway does not answer for is not asked about again.
        }
        Set<String> albums=new LinkedHashSet<>();for(String id:ids){String album=DEEZER_ALBUM.get(id);if(album!=null&&!album.isEmpty())albums.add(album);}
        deezerAskAlbums(context,albums);
        Set<String> marked=new HashSet<>();for(String id:ids){String album=DEEZER_ALBUM.get(id);if(album!=null&&Boolean.TRUE.equals(DEEZER_AI.get(album)))marked.add(id);}
        return marked;
    }
    /**
     * What Deezer itself says about a song: its credits by role, as {section, name, role}, and the facts of its
     * release. The credits are empty when Deezer names nobody beyond the main artists.
     */
    static JSONObject deezerAbout(Context context,String id)throws Exception{
        JSONObject data=gateway(context,"song.getData",new JSONObject().put("SNG_ID",id)),contributors=data.optJSONObject("SNG_CONTRIBUTORS");
        String album=first(data,"ALB_ID");if(!album.isEmpty()&&!album.equals("0"))DEEZER_ALBUM.put(id,album);
        List<String> main=new ArrayList<>(),artists=new ArrayList<>();
        for(String key:new String[]{"main_artist","mainartist"}){JSONArray names=contributors==null?null:contributors.optJSONArray(key);for(int i=0;names!=null&&i<names.length();i++)if(!names.optString(i).trim().isEmpty())main.add(plain(names.optString(i).trim()));}
        JSONArray listed=data.optJSONArray("ARTISTS");
        for(int i=0;listed!=null&&i<listed.length();i++){JSONObject one=listed.optJSONObject(i);String name=one==null?"":plain(first(one,"ART_NAME")).trim();if(!name.isEmpty())artists.add(name);}
        if(artists.isEmpty()&&!plain(first(data,"ART_NAME")).trim().isEmpty())artists.add(plain(first(data,"ART_NAME")).trim());
        JSONArray others=new JSONArray();
        for(Iterator<String> keys=contributors==null?Collections.<String>emptyIterator():contributors.keys();keys.hasNext();){
            String key=keys.next();if(key.equals("main_artist")||key.equals("mainartist"))continue;
            // Deezer keys its roles by their DDEX codes, save for a few of its own.
            String named=Ddex.role(key);
            String role=key.equals("author")?"Lyricist":key.equals("artist")?"Performer":key.equals("featuring")||key.equals("featured_artist")?"Featured artist":named!=null?named:key.isEmpty()?key:Character.toUpperCase(key.charAt(0))+key.substring(1).replace('_',' ');
            String section=key.equals("author")?"writing":key.equals("artist")||key.startsWith("featur")?"performance":Ddex.section(key);
            JSONArray names=contributors.optJSONArray(key);
            for(int i=0;names!=null&&i<names.length();i++){
                String name=plain(names.optString(i).trim());if(name.isEmpty())continue;
                // Its plain artists repeat the song's own, once by name and once as the joined line.
                if(key.equals("artist")){boolean own=name.equalsIgnoreCase(String.join(", ",artists));for(String artist:artists)if(artist.equalsIgnoreCase(name))own=true;if(own)continue;}
                others.put(new JSONObject().put("section",section).put("name",name).put("role",role));
            }
        }
        JSONArray credits=new JSONArray();
        if(others.length()>0){
            // Only those Deezer lists as main artists are credited as one; the rest are guests.
            for(String artist:artists){boolean leads=main.isEmpty();for(String name:main)if(name.equalsIgnoreCase(artist))leads=true;
                credits.put(new JSONObject().put("section","performance").put("name",artist).put("role",leads?"Main artist":"Featured artist"));}
            for(int i=0;i<others.length();i++)credits.put(others.get(i));
        }
        String released=first(data,"PHYSICAL_RELEASE_DATE","DIGITAL_RELEASE_DATE");if(!released.matches("\\d{4}-\\d{2}-\\d{2}")||released.startsWith("0000"))released="";
        String track=first(data,"TRACK_NUMBER"),disc=first(data,"DISK_NUMBER"),gain=first(data,"GAIN"),isrc=first(data,"ISRC").trim();
        return new JSONObject().put("credits",credits).put("released",released).put("isrc",isrc.matches("[A-Za-z0-9-]{8,15}")?isrc:"")
            .put("track",track.matches("[1-9]\\d{0,3}")?track:"").put("disc",disc.matches("[1-9]\\d{0,2}")?disc:"")
            .put("loudness",gain.matches("-?\\d+(\\.\\d+)?")&&Double.parseDouble(gain)!=0?gain:"").put("explicit",truthy(data.opt("EXPLICIT_LYRICS")));
    }

    // ---- Apple Music -------------------------------------------------------------------------------
    // The web player's api. It takes two tokens: the account's own, kept from the sign-in, and the public one
    // the web player itself carries, read from its page as the desktop reads it.
    private static final String APPLE_API="https://amp-api.music.apple.com/v1",APPLE_PAGE="https://music.apple.com";
    private static final Object APPLE=new Object();
    private static final Pattern JWT=Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"),BUNDLE=Pattern.compile("/assets/index[^\"'/\\s<>]*\\.js");
    private static String bearer,member,storefront;

    private static String jwt(String body){Matcher found=JWT.matcher(body);while(found.find())if(found.group().length()>=100)return found.group();return null;}
    private static String readBearer()throws Exception{
        Map<String,String> headers=Map.of("User-Agent",SAFARI);
        Answer page=call(APPLE_PAGE+"/",null,headers);if(page.code>=400)throw new IOException("HTTP "+page.code);
        String token=jwt(page.text);if(token!=null)return token;
        Matcher bundle=BUNDLE.matcher(page.text);if(!bundle.find())throw new IOException("no_bundle");
        Answer script=call(APPLE_PAGE+bundle.group(),null,headers);if(script.code>=400)throw new IOException("HTTP "+script.code);
        token=jwt(script.text);if(token==null)throw new IOException("no_bearer");
        return token;
    }
    /** The web player's public token and the account's own, in that order. */
    private static String[] appleTokens(Context context)throws Exception{
        synchronized(APPLE){
            if(member==null)member=WebAccount.kept(context,"applemusic");
            if(member==null)throw new IOException("signed_out");
            if(bearer==null)bearer=readBearer();
            return new String[]{bearer,member};
        }
    }
    private static JSONObject apple(Context context,String path)throws Exception{
        for(int attempt=0;;attempt++){
            String[] tokens=appleTokens(context);String token=tokens[0],account=tokens[1];
            Map<String,String> headers=new HashMap<>();headers.put("Authorization","Bearer "+token);headers.put("Music-User-Token",account);
            headers.put("Origin",APPLE_PAGE);headers.put("Referer",APPLE_PAGE+"/");headers.put("User-Agent",SAFARI);headers.put("Accept","application/json");
            Answer got=call(APPLE_API+path,null,headers);
            // A public token Apple has stopped taking is read off the page again, once.
            if(got.code==401&&attempt==0){synchronized(APPLE){if(token.equals(bearer))bearer=null;}continue;}
            if(got.code==401||got.code==403)throw new IOException("rejected");
            if(got.code==404)throw new IOException("missing");
            if((got.code==429||got.code>=500)&&attempt<3){Thread.sleep(400L<<attempt);continue;}
            if(got.code>=400)throw new IOException("HTTP "+got.code);
            return new JSONObject(got.text);
        }
    }
    private static void appleWrite(Context context,String method,String path)throws Exception{appleWrite(context,method,path,null);}
    /** A change to the account, sent once: a write is never repeated on its own. Answers what Apple said, which for most changes is nothing. */
    private static String appleWrite(Context context,String method,String path,String body)throws Exception{
        for(int attempt=0;;attempt++){
            String[] tokens=appleTokens(context);String token=tokens[0],account=tokens[1];
            Map<String,String> headers=new HashMap<>();headers.put("Authorization","Bearer "+token);headers.put("Music-User-Token",account);
            headers.put("Origin",APPLE_PAGE);headers.put("Referer",APPLE_PAGE+"/");headers.put("User-Agent",SAFARI);headers.put("Accept","application/json");
            if(body!=null)headers.put("Content-Type","application/json");
            Answer got=call(method,APPLE_API+path,body,headers);
            // A public token Apple has stopped taking is read off the page again, once.
            if(got.code==401&&attempt==0){synchronized(APPLE){if(token.equals(bearer))bearer=null;}continue;}
            if(got.code==401||got.code==403)throw new IOException("rejected");
            if(got.code==404)throw new IOException("missing");
            if(got.code>=400)throw new IOException("HTTP "+got.code);
            return got.text==null?"":got.text;
        }
    }
    /**
     * Makes a song a favorite on its service, or no longer one, as the desktop does. Deezer keeps favorites in the
     * profile's loved songs. Apple Music stars the song, and a catalog song is added to the library first, as Apple
     * Music itself does when its Add Favorite Songs setting is on; taking the star away leaves the library alone.
     */
    static void favorite(Context context,Track track,boolean on)throws Exception{
        if(track.source.equals("deezer")){gateway(context,on?"favorite_song.add":"favorite_song.remove",new JSONObject().put("SNG_ID",track.id));return;}
        boolean own=mine(track.id);
        if(on&&!own)appleWrite(context,"POST","/me/library?"+enc("ids[songs]")+"="+enc(track.id));
        appleWrite(context,on?"POST":"DELETE","/me/favorites?"+enc(own?"ids[library-songs]":"ids[songs]")+"="+enc(track.id));
    }
    // ---- Playlists of the account, changed as the desktop changes them -------------------------------
    /** A Deezer call whose results may be a bare id rather than an object. */
    private static Object gatewayAny(Context context,String method,JSONObject body)throws Exception{
        synchronized(DEEZER){
            if(form.isEmpty())open(context);
            try{return gatewayRaw(context,method,form,body);}
            catch(IOException first){if(!"refused".equals(first.getMessage()))throw first;refresh(context);return gatewayRaw(context,method,form,body);}
        }
    }
    private static JSONArray deezerRows(Track track){return new JSONArray().put(new JSONArray().put(track.id).put(0));}
    private static JSONObject appleRef(Track track)throws Exception{return new JSONObject().put("id",track.id).put("type",mine(track.id)?"library-songs":"songs");}
    /** A new playlist holding `first`, made in one request so nothing has to be added to a playlist a moment old. */
    static JSONObject createPlaylist(Context context,String kind,String name,Track first)throws Exception{
        String id="";
        if(kind.equals("deezer")){
            Object made=gatewayAny(context,"playlist.create",new JSONObject().put("title",name).put("status",0).put("description","").put("songs",first==null?new JSONArray():deezerRows(first)));
            if(made instanceof JSONObject)id=first((JSONObject)made,"PLAYLIST_ID","id");else if(made instanceof String||made instanceof Number)id=String.valueOf(made);
        }else{
            JSONObject asked=new JSONObject().put("attributes",new JSONObject().put("name",name));
            if(first!=null)asked.put("relationships",new JSONObject().put("tracks",new JSONObject().put("data",new JSONArray().put(appleRef(first)))));
            Set<String> known=new HashSet<>();for(JSONObject before:Playlists.of(context,"applemusic"))known.add(before.optString("id"));
            JSONObject row=null;try{row=appleFirst(new JSONObject(appleWrite(context,"POST","/me/library/playlists",asked.toString())));}catch(org.json.JSONException unreadable){}
            if(row!=null)id=row.optString("id");
            // Apple can answer a new playlist without naming it: it is then the one of that name the list did not hold before.
            if(id.isEmpty()){
                JSONArray now=applePlaylists(context);int matches=0;String found="";
                for(int i=0;i<now.length();i++){JSONObject o=now.optJSONObject(i);if(o!=null&&name.equals(o.optString("title"))&&!known.contains(o.optString("id"))){found=o.optString("id");matches++;}}
                if(matches==1)id=found;
            }
        }
        if(id.isEmpty()||id.equals("0"))throw new IOException("not_made");
        return new JSONObject().put("id",id).put("title",name).put("source",kind).put("owner","").put("artwork","");
    }
    static void playlistAdd(Context context,String kind,String id,Track track)throws Exception{
        if(kind.equals("deezer")){gateway(context,"playlist.addSongs",new JSONObject().put("playlist_id",id).put("songs",deezerRows(track)));return;}
        appleWrite(context,"POST","/me/library/playlists/"+enc(id)+"/tracks",new JSONObject().put("data",new JSONArray().put(appleRef(track))).toString());
    }
    /**
     * Takes a song out of a playlist. Apple wants the playlist's own row id rather than the song's, so the playlist
     * is read first to find which row carries the song; a row matches on its reporting id too, which is the id a
     * song Apple delivered again is listed under.
     */
    static void playlistRemove(Context context,String kind,String id,Track track)throws Exception{
        if(kind.equals("deezer")){gateway(context,"playlist.deleteSongs",new JSONObject().put("playlist_id",id).put("songs",deezerRows(track)));return;}
        String row="";
        for(int start=0;start<5000&&row.isEmpty();start+=100){
            JSONObject page;
            try{page=apple(context,"/me/library/playlists/"+enc(id)+"/tracks?limit=100&offset="+start);}catch(IOException e){if("missing".equals(e.getMessage()))break;throw e;}
            JSONArray rows=page.optJSONArray("data");
            for(int i=0;rows!=null&&i<rows.length()&&row.isEmpty();i++){
                JSONObject o=rows.optJSONObject(i),a=o==null?null:o.optJSONObject("attributes"),params=a==null?null:a.optJSONObject("playParams");if(o==null)continue;
                if(track.id.equals(o.optString("id"))||params!=null&&(track.id.equals(params.optString("catalogId"))||track.id.equals(params.optString("reportingId"))||track.id.equals(params.optString("id"))))row=o.optString("id");
            }
            if(rows==null||rows.length()==0||!page.has("next"))break;
        }
        if(row.isEmpty())throw new IOException("not_in_playlist");
        appleWrite(context,"DELETE","/me/library/playlists/"+enc(id)+"/tracks?"+enc("ids[library-songs]")+"="+enc(row)+"&mode=all");
    }
    static void playlistRename(Context context,String kind,String id,String name)throws Exception{
        if(kind.equals("deezer")){gateway(context,"playlist.update",new JSONObject().put("playlist_id",id).put("title",name));return;}
        appleWrite(context,"PATCH","/me/library/playlists/"+enc(id),new JSONObject().put("attributes",new JSONObject().put("name",name)).toString());
    }
    static void playlistDelete(Context context,String kind,String id)throws Exception{
        if(kind.equals("deezer")){gateway(context,"playlist.delete",new JSONObject().put("playlist_id",id));return;}
        appleWrite(context,"DELETE","/me/library/playlists/"+enc(id));
    }
    private static JSONObject appleFirst(JSONObject answer){JSONArray data=answer.optJSONArray("data");return data==null?null:data.optJSONObject(0);}
    private static String storefront(Context context)throws Exception{
        synchronized(APPLE){if(storefront!=null)return storefront;}
        JSONObject row=appleFirst(apple(context,"/me/storefront"));String id=row==null?"":row.optString("id");
        if(!id.matches("[a-z]{2}"))throw new IOException("no_storefront");
        synchronized(APPLE){storefront=id;}
        return id;
    }
    /** A library id, as against a catalog one: Apple prefixes its library ids with a letter and a dot. */
    private static boolean mine(String id){return id.length()>2&&id.charAt(1)=='.'&&"ilrp".indexOf(id.charAt(0))>=0;}
    private static String appleCover(JSONObject attributes){
        JSONObject art=attributes.optJSONObject("artwork");String url=art==null?"":art.optString("url").replace("{w}","600").replace("{h}","600").replace("{f}","jpg").replace("{c}","");
        return from(url,"mzstatic.com","apple.com")?url:"";
    }
    /** One song, from the library or the catalog. A library song is kept by its catalog id when it has one. */
    private static Track appleSong(JSONObject o){
        String type=o.optString("type"),id=o.optString("id");JSONObject a=o.optJSONObject("attributes");
        if(a==null||id.isEmpty()||!(type.equals("songs")||type.equals("library-songs")))return null;
        JSONObject params=a.optJSONObject("playParams");String catalog=params==null?"":params.optString("catalogId");
        Track t=new Track(catalog.isEmpty()?id:catalog,a.optString("name"),a.optString("artistName"),a.optString("albumName"),"applemusic",a.optLong("durationInMillis"),appleCover(a));
        try{t.added=java.time.Instant.parse(a.optString("dateAdded")).toEpochMilli();}catch(Exception undated){}
        return t.title.isEmpty()?null:t;
    }
    private static int appleGather(JSONArray rows,List<Track> into){
        for(int i=0;rows!=null&&i<rows.length();i++){JSONObject o=rows.optJSONObject(i);Track t=o==null?null:appleSong(o);if(t!=null)into.add(t);}
        return rows==null?0:rows.length();
    }
    /** Walks a listing a hundred rows at a time until Apple names no next page. */
    private static List<Track> appleWalk(Context context,String path)throws Exception{
        List<Track> found=new ArrayList<>();
        for(int start=0;start<MOST;start+=100){
            JSONObject page=apple(context,path+(path.indexOf('?')<0?"?":"&")+"limit=100&offset="+start);
            if(appleGather(page.optJSONArray("data"),found)==0||!page.has("next"))break;
        }
        return found;
    }
    /** The library's songs, newest first. */
    private static List<Track> appleSongs(Context context)throws Exception{
        LinkedHashMap<String,Track> once=new LinkedHashMap<>();for(Track t:appleWalk(context,"/me/library/songs?sort=-dateAdded"))once.putIfAbsent(t.id,t);
        return new ArrayList<>(once.values());
    }
    private static JSONArray applePlaylists(Context context)throws Exception{
        JSONArray out=new JSONArray();
        for(int start=0;start<5000;start+=100){
            JSONObject page=apple(context,"/me/library/playlists?limit=100&offset="+start);JSONArray rows=page.optJSONArray("data");
            for(int i=0;rows!=null&&i<rows.length();i++){
                JSONObject o=rows.optJSONObject(i),a=o==null?null:o.optJSONObject("attributes");if(a==null||o.optString("id").isEmpty()||!o.optString("type").equals("library-playlists"))continue;
                String cover=appleCover(a);
                out.put(new JSONObject().put("id",o.optString("id")).put("title",a.optString("name")).put("source","applemusic").put("owner","").put("artwork",cover.isEmpty()?"":"server:applemusic:"+cover));
            }
            if(rows==null||rows.length()==0||!page.has("next"))break;
        }
        return out;
    }
    private static List<Track> appleList(Context context,String id)throws Exception{
        // An empty playlist has no tracks to list, which Apple answers as not found.
        // An album from the home page or a link is listed the same way, named with `album:` before its id.
        if(id.startsWith("album:")){String album=id.substring(6);return appleWalk(context,mine(album)?"/me/library/albums/"+enc(album)+"/tracks":"/catalog/"+storefront(context)+"/albums/"+enc(album)+"/tracks");}
        try{return appleWalk(context,mine(id)?"/me/library/playlists/"+enc(id)+"/tracks":"/catalog/"+storefront(context)+"/playlists/"+enc(id)+"/tracks");}
        catch(IOException e){if("missing".equals(e.getMessage()))return new ArrayList<>();throw e;}
    }
    private static String applePreview(Context context,String id)throws Exception{
        JSONObject song;
        try{
            if(mine(id)){
                JSONObject own=appleFirst(apple(context,"/me/library/songs/"+enc(id)+"?include=catalog")),links=own==null?null:own.optJSONObject("relationships"),catalog=links==null?null:links.optJSONObject("catalog");
                song=catalog==null?null:appleFirst(catalog);
            }else song=appleFirst(apple(context,"/catalog/"+storefront(context)+"/songs/"+enc(id)));
        }catch(IOException e){if("missing".equals(e.getMessage()))return null;throw e;}
        JSONObject a=song==null?null:song.optJSONObject("attributes");JSONArray previews=a==null?null:a.optJSONArray("previews");JSONObject one=previews==null?null:previews.optJSONObject(0);
        return one==null||one.optString("url").isEmpty()?null:one.optString("url");
    }

    // ---- Apple Music, a whole song -------------------------------------------------------------------
    // The web player's own playback lookup and license exchange, as the desktop makes them. The license goes to
    // the phone's Widevine through Android's DRM framework; this class only carries the two messages.
    private static final String PLAYBACK="https://play.music.apple.com/WebObjects/MZPlay.woa/wa/webPlayback";
    static final String LICENSE="https://play.itunes.apple.com/WebObjects/MZPlay.woa/wa/acquireWebPlaybackLicense";
    private static final String WIDEVINE="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed";
    /** Where a whole song plays from: `hls` is a protected song's playlist, made ready for the player; `plain` is an unprotected upload. */
    static final class Whole{String hls,plain,keyUri="",song="",member;boolean library;}

    private static JSONObject applePlay(Context context,String url,JSONObject body)throws Exception{
        for(int attempt=0;;attempt++){
            String[] tokens=appleTokens(context);
            Map<String,String> headers=new HashMap<>();headers.put("Authorization","Bearer "+tokens[0]);headers.put("x-apple-music-user-token",tokens[1]);
            headers.put("Origin",APPLE_PAGE);headers.put("Referer",APPLE_PAGE+"/");headers.put("User-Agent",SAFARI);headers.put("Content-Type","application/json");headers.put("Accept","application/json");
            Answer got=call(url,body.toString(),headers);
            if(got.code==401&&attempt==0){synchronized(APPLE){if(tokens[0].equals(bearer))bearer=null;}continue;}
            if(got.code==401||got.code==403)throw new IOException("rejected");
            if(got.code>=400)throw new IOException("HTTP "+got.code);
            return new JSONObject(got.text);
        }
    }
    /** The attributes of one playlist tag, in order: a value may be quoted and hold commas. */
    private static Map<String,String> attributes(String line){
        Map<String,String> found=new LinkedHashMap<>();String rest=line;
        while(!rest.isEmpty()){
            int equals=rest.indexOf('=');if(equals<0)break;
            String name=rest.substring(0,equals).trim(),tail=rest.substring(equals+1),value;
            if(tail.startsWith("\"")){int close=tail.indexOf('"',1);if(close<0){value=tail.substring(1);tail="";}else{value=tail.substring(1,close);tail=tail.substring(close+1);if(tail.startsWith(","))tail=tail.substring(1);}}
            else{int comma=tail.indexOf(',');if(comma<0){value=tail;tail="";}else{value=tail.substring(0,comma);tail=tail.substring(comma+1);}}
            found.put(name,value);rest=tail;
        }
        return found;
    }
    private static String absolute(String url,String base)throws IOException{
        String whole=url.startsWith("https://")||url.startsWith("http://")?url:base.substring(0,base.lastIndexOf('/')+1)+url;
        // The account's token goes out with every request for the song, so each address must be Apple's.
        if(!from(whole,"apple.com"))throw new IOException("asset_host");
        return whole;
    }
    /** The init data Widevine wants for a key id: a `pssh` box around the key's header, as the desktop builds it. */
    private static byte[] pssh(byte[] keyId){
        ByteArrayOutputStream header=new ByteArrayOutputStream();
        header.write(0x08);header.write(0x01);header.write(0x12);
        int length=keyId.length;while(length>=0x80){header.write(length&0x7f|0x80);length>>=7;}header.write(length);
        header.write(keyId,0,keyId.length);header.write(0x1a);header.write(0x00);header.write(0x32);header.write(0x00);
        byte[] payload=header.toByteArray(),system={(byte)0xed,(byte)0xef,(byte)0x8b,(byte)0xa9,0x79,(byte)0xd6,0x4a,(byte)0xce,(byte)0xa3,(byte)0xc8,0x27,(byte)0xdc,(byte)0xd5,0x1d,0x21,(byte)0xed};
        java.nio.ByteBuffer box=java.nio.ByteBuffer.allocate(32+payload.length);
        box.putInt(32+payload.length).put(new byte[]{'p','s','s','h'}).putInt(0).put(system).putInt(payload.length).put(payload);
        return box.array();
    }
    /**
     * A protected song's playlist as Android's player reads one. Apple names the key in its own spelling and
     * the song's file relative to the playlist; the player wants the standard spelling with the init data, and
     * whole addresses. Keys for other DRM systems are left out.
     */
    private static void readable(Whole into,String text,String base)throws Exception{
        StringBuilder out=new StringBuilder();
        for(String raw:text.split("\n")){
            String line=raw.trim();
            if(line.startsWith("#EXT-X-KEY:")){
                Map<String,String> key=attributes(line.substring(11));String uri=key.get("URI");
                if(uri==null||uri.startsWith("skd://")||uri.indexOf(',')<0||!(WIDEVINE.equals(key.get("KEYFORMAT"))||"ISO-23001-7".equals(key.get("METHOD"))))continue;
                byte[] box=pssh(android.util.Base64.decode(uri.substring(uri.lastIndexOf(',')+1),android.util.Base64.DEFAULT));
                into.keyUri=uri;
                out.append("#EXT-X-KEY:METHOD=SAMPLE-AES-CTR,KEYFORMAT=\"").append(WIDEVINE).append("\",KEYFORMATVERSIONS=\"1\",URI=\"data:text/plain;base64,").append(android.util.Base64.encodeToString(box,android.util.Base64.NO_WRAP)).append("\"\n");
                continue;
            }
            if(line.startsWith("#EXT-X-MAP:")){
                Map<String,String> map=attributes(line.substring(11));String uri=map.get("URI");if(uri==null)throw new IOException("no_map");
                StringBuilder tag=new StringBuilder("#EXT-X-MAP:URI=\"").append(absolute(uri,base)).append('"');
                if(map.containsKey("BYTERANGE"))tag.append(",BYTERANGE=\"").append(map.get("BYTERANGE")).append('"');
                line=tag.toString();
            }else if(!line.isEmpty()&&!line.startsWith("#"))line=absolute(line,base);
            out.append(line).append('\n');
        }
        if(into.keyUri.isEmpty())throw new IOException("no_widevine_key");
        into.hls=out.toString();
    }
    /**
     * Asks Apple where a whole song is, as its web player asks. Throws when the account may not stream it, so the
     * caller can fall back to the preview. `small` asks for the 64 kbps encode before the 256 kbps one.
     */
    static Whole appleWhole(Context context,String id,boolean small)throws Exception{
        JSONObject answer=applePlay(context,PLAYBACK,new JSONObject().put(mine(id)?"universalLibraryId":"salableAdamId",id));
        String failure=answer.isNull("failureType")?"":answer.optString("failureType");
        if(!failure.isEmpty())throw new IOException(failure.matches("[0-9A-Za-z_]{1,24}")?"refused_"+failure:"refused");
        JSONArray songs=answer.optJSONArray("songList");JSONObject song=songs==null?null:songs.optJSONObject(0);if(song==null)throw new IOException("no_song");
        if(!song.isNull("hls-playlist-url")&&!song.optString("hls-playlist-url").isEmpty())throw new IOException("hls_only");
        JSONArray assets=song.optJSONArray("assets");if(assets==null)throw new IOException("no_asset");
        Whole whole=new Whole();whole.member=appleTokens(context)[1];whole.library=mine(id);
        Object named=song.opt("songId");whole.song=named instanceof Number||(named instanceof String&&!((String)named).isEmpty())?String.valueOf(named):id;
        // The two encodes the phone's Widevine can open. Apple's other flavours are under its own key system.
        for(String flavor:small?new String[]{"32:ctrp64","28:ctrp256"}:new String[]{"28:ctrp256","32:ctrp64"})for(int i=0;i<assets.length();i++){
            JSONObject asset=assets.optJSONObject(i);if(asset==null||!flavor.equals(asset.optString("flavor"))||asset.optString("URL").isEmpty())continue;
            String url=absolute(asset.optString("URL"),"");
            Answer list=call(url,null,Map.of("User-Agent",SAFARI));if(list.code>=400)throw new IOException("HTTP "+list.code);
            if(list.text.length()>1<<20)throw new IOException("playlist_too_long");
            readable(whole,list.text,url);return whole;
        }
        // A song the listener uploaded has no protection and no playlist: one file, played as it is.
        for(int i=0;i<assets.length();i++){
            JSONObject asset=assets.optJSONObject(i);String flavor=asset==null||asset.isNull("flavor")?"":asset.optString("flavor"),url=asset==null?"":asset.optString("URL");
            if(url.isEmpty()||!(flavor.isEmpty()||flavor.equals("item:audio")))continue;
            int query=url.indexOf('?');if((query<0?url:url.substring(0,query)).endsWith(".m3u8"))continue;
            whole.plain=absolute(url,"");return whole;
        }
        throw new IOException("no_asset");
    }
    /** Carries the phone's license request to Apple and Apple's license back. Neither is kept or logged. */
    static byte[] appleLicense(Context context,byte[] challenge,Whole whole)throws Exception{
        JSONObject answer=applePlay(context,LICENSE,new JSONObject().put("challenge",android.util.Base64.encodeToString(challenge,android.util.Base64.NO_WRAP)).put("key-system","com.widevine.alpha")
            .put("uri",whole.keyUri).put("adamId",whole.song).put("isLibrary",whole.library).put("user-initiated",true));
        if(answer.optInt("errorCode")!=0)throw new IOException("license_"+answer.optInt("errorCode"));
        String license=answer.isNull("license")?"":answer.optString("license");if(license.isEmpty())throw new IOException("no_license");
        return android.util.Base64.decode(license,android.util.Base64.DEFAULT);
    }

    // ---- Apple Music, the rest of what the desktop reads ---------------------------------------------
    // The account's home page, stations, credits, links and the list of artists whose music is made by AI.
    // Every answer is read leniently: a row that is not what it should be is left out, never an error.

    /** One POST to the API, as the web player makes it. */
    private static JSONObject applePost(Context context,String path,JSONObject body)throws Exception{
        for(int attempt=0;;attempt++){
            String[] tokens=appleTokens(context);
            Map<String,String> headers=new HashMap<>();headers.put("Authorization","Bearer "+tokens[0]);headers.put("Music-User-Token",tokens[1]);
            headers.put("Origin",APPLE_PAGE);headers.put("Referer",APPLE_PAGE+"/");headers.put("User-Agent",SAFARI);headers.put("Accept","application/json");headers.put("Content-Type","application/json");
            Answer got=call(APPLE_API+path,body==null?"":body.toString(),headers);
            if(got.code==401&&attempt==0){synchronized(APPLE){if(tokens[0].equals(bearer))bearer=null;}continue;}
            if(got.code==401||got.code==403)throw new IOException("rejected");
            if(got.code==404)throw new IOException("missing");
            if((got.code==429||got.code>=500)&&attempt<3){Thread.sleep(400L<<attempt);continue;}
            if(got.code>=400)throw new IOException("HTTP "+got.code);
            return got.text.trim().isEmpty()?new JSONObject():new JSONObject(got.text);
        }
    }
    private static JSONArray rows(JSONObject holder,String relation){
        JSONObject links=holder==null?null:holder.optJSONObject("relationships"),one=links==null?null:links.optJSONObject(relation);
        return one==null?null:one.optJSONArray("data");
    }
    /** A song from any listing. A library song with no cover or no artist of its own takes them from the catalog song behind it. */
    private static Track appleRow(JSONObject o){
        Track t=o==null?null:appleSong(o);if(t==null)return null;
        if(!t.artwork.isEmpty()&&!t.artist.isEmpty())return t;
        JSONArray behind=rows(o,"catalog");JSONObject catalog=behind==null?null:behind.optJSONObject(0),a=catalog==null?null:catalog.optJSONObject("attributes");
        String artist=t.artist;
        if(artist.isEmpty()){
            JSONArray people=rows(o,"artists");StringBuilder names=new StringBuilder();
            for(int i=0;people!=null&&i<people.length();i++){JSONObject p=people.optJSONObject(i),pa=p==null?null:p.optJSONObject("attributes");String name=pa==null?"":pa.optString("name");if(!name.isEmpty())names.append(names.length()>0?", ":"").append(name);}
            artist=names.length()>0?names.toString():a==null?"":a.optString("artistName");
        }
        Track better=new Track(t.id,t.title,artist,t.album.isEmpty()&&a!=null?a.optString("albumName"):t.album,"applemusic",t.duration>0||a==null?t.duration:a.optLong("durationInMillis"),t.artwork.isEmpty()&&a!=null?appleCover(a):t.artwork);
        better.added=t.added;return better;
    }
    /** A playlist or an album as a card of the home page; an album opens as the list of its songs. */
    private static JSONObject appleCard(JSONObject o)throws Exception{
        String type=o==null?"":o.optString("type"),id=o==null?"":o.optString("id");JSONObject a=o==null?null:o.optJSONObject("attributes");
        if(a==null||id.isEmpty()||a.optString("name").isEmpty())return null;
        boolean album=type.equals("albums")||type.equals("library-albums");
        if(!album&&!type.equals("playlists")&&!type.equals("library-playlists"))return null;
        String cover=appleCover(a),owner=album?a.optString("artistName"):a.optString("curatorName");
        return new JSONObject().put("kind","playlist").put("id",album?"album:"+id:id).put("title",a.optString("name")).put("source","applemusic").put("owner",owner).put("artwork",cover.isEmpty()?"":"server:applemusic:"+cover);
    }
    private static JSONObject section(String title,JSONArray items)throws Exception{return new JSONObject().put("title",title).put("items",items);}
    /** The phone's offset from UTC as Apple's Listen Now page wants it, `+08:00`; Apple refuses the page without one. */
    private static String offset(){return java.time.OffsetDateTime.now().getOffset().getId().replace("Z","+00:00");}
    /**
     * The account's home page as the desktop reads it: what was played lately, then the shelves Apple picks for
     * the listener on its Listen Now page, and the storefront's charts when Apple picks nothing.
     */
    static JSONObject home(Context context)throws Exception{
        JSONArray sections=new JSONArray(),quick=new JSONArray();int refused=0;
        try{
            JSONArray data=apple(context,"/me/recent/played/tracks?limit=30&types=songs&include%5Bsongs%5D=artists,albums").optJSONArray("data"),cards=new JSONArray();Set<String> seen=new HashSet<>();
            for(int i=0;data!=null&&i<data.length();i++){Track t=appleRow(data.optJSONObject(i));if(t==null||!seen.add(t.id))continue;cards.put(new JSONObject().put("kind","track").put("track",t.json()));if(quick.length()<12)quick.put(t.json());}
            if(cards.length()>0)sections.put(section(Languages.string(context,R.string.apple_home_recent),cards));
        }catch(IOException e){if("rejected".equals(e.getMessage()))throw e;refused++;}
        try{
            JSONArray groups=apple(context,"/me/recommendations?name=listen-now&platform=web&timezone="+enc(offset())
                +"&types=albums,library-albums,library-playlists,playlists,songs,stations&with=library&extend=trackCount").optJSONArray("data");
            for(int g=0;groups!=null&&g<groups.length();g++){
                JSONObject group=groups.optJSONObject(g),ga=group==null?null:group.optJSONObject("attributes"),name=ga==null?null:ga.optJSONObject("title");
                String title=name==null?"":name.optString("stringForDisplay");JSONArray contents=rows(group,"contents"),cards=new JSONArray();
                for(int i=0;contents!=null&&i<contents.length()&&cards.length()<30;i++){
                    JSONObject row=contents.optJSONObject(i),card=appleCard(row);
                    if(card==null){Track t=appleRow(row);if(t!=null)card=new JSONObject().put("kind","track").put("track",t.json());}
                    if(card!=null)cards.put(card);
                }
                if(cards.length()>0)sections.put(section(title.isEmpty()?Languages.string(context,R.string.apple_home_for_you):title,cards));
            }
        }catch(IOException e){if("rejected".equals(e.getMessage()))throw e;refused++;}
        if(sections.length()<2)try{
            JSONObject results=apple(context,"/catalog/"+storefront(context)+"/charts?types=songs,playlists,albums&limit=30").optJSONObject("results");
            for(String kind:new String[]{"songs","playlists","albums"}){
                JSONArray charts=results==null?null:results.optJSONArray(kind);JSONObject chart=charts==null?null:charts.optJSONObject(0);JSONArray data=chart==null?null:chart.optJSONArray("data"),cards=new JSONArray();
                for(int i=0;data!=null&&i<data.length();i++){
                    JSONObject row=data.optJSONObject(i),card=appleCard(row);
                    if(card==null){Track t=appleRow(row);if(t!=null)card=new JSONObject().put("kind","track").put("track",t.json());}
                    if(card!=null)cards.put(card);
                }
                if(cards.length()>0)sections.put(section(chart.optString("name",Languages.string(context,R.string.apple_home_charts)),cards));
            }
        }catch(IOException e){refused++;}
        if(sections.length()==0&&refused>0)throw new IOException("home");
        return new JSONObject().put("sections",sections).put("quick_picks",quick);
    }

    /** The station being listened to: the radio it was made for and Apple's name for it. */
    private static String stationFor,stationId;
    /**
     * More songs like `seed`, as Apple's own station for it plays them. `radio` names the listening the songs
     * are for: the first ask of one makes the station, and each later ask takes the station's next stretch.
     */
    static List<Track> station(Context context,String seed,String radio)throws Exception{
        String running;synchronized(APPLE){running=radio.equals(stationFor)?stationId:null;}
        List<Track> found=new ArrayList<>();
        if(running!=null){
            appleGather2(applePost(context,"/me/stations/next-tracks/"+enc(running)+"?limit=10&include%5Bsongs%5D=artists,albums",null).optJSONArray("data"),found);
            return found;
        }
        String id=seed;
        if(mine(seed)){
            // A station is made from a catalog song: a library song is asked which one it plays as.
            JSONObject own=appleFirst(apple(context,"/me/library/songs/"+enc(seed)));JSONObject a=own==null?null:own.optJSONObject("attributes"),params=a==null?null:a.optJSONObject("playParams");
            id=params==null?"":params.optString("catalogId");if(id.isEmpty())return found;
        }
        JSONObject answer=applePost(context,"/me/stations/continuous?with=tracks&limit%5Bresults%3Atracks%5D=10&include%5Bsongs%5D=artists,albums",
            new JSONObject().put("data",new JSONArray().put(new JSONObject().put("id",id).put("type","songs"))));
        JSONObject results=answer.optJSONObject("results"),made=results==null?null:results.optJSONObject("station");
        String name=made==null?"":made.optString("id");
        if(!name.isEmpty())synchronized(APPLE){stationFor=radio;stationId=name;}
        JSONObject tracks=results==null?null:results.optJSONObject("tracks");
        appleGather2(tracks!=null?tracks.optJSONArray("data"):results==null?null:results.optJSONArray("tracks"),found);
        return found;
    }
    private static void appleGather2(JSONArray rows,List<Track> into){for(int i=0;rows!=null&&i<rows.length();i++){Track t=appleRow(rows.optJSONObject(i));if(t!=null)into.add(t);}}

    /** The catalog song a song plays as, or "" for an upload that is in no catalog. */
    private static String catalogId(Context context,String id)throws Exception{
        if(!mine(id))return id;
        JSONObject own=appleFirst(apple(context,"/me/library/songs/"+enc(id))),a=own==null?null:own.optJSONObject("attributes"),params=a==null?null:a.optJSONObject("playParams");
        return params==null?"":params.optString("catalogId");
    }
    /**
     * A song's credits sheet, as the web player shows it: one row for each person and role, `section` saying
     * whether they performed, wrote or produced. Empty for an upload and for a song Apple lists nobody for.
     */
    static JSONArray credits(Context context,String id)throws Exception{
        JSONArray out=new JSONArray();String catalog=catalogId(context,id);if(catalog.isEmpty())return out;
        JSONArray categories;
        try{categories=apple(context,"/catalog/"+storefront(context)+"/songs/"+enc(catalog)+"/credits").optJSONArray("data");}
        catch(IOException e){if("missing".equals(e.getMessage()))return out;throw e;}
        for(int c=0;categories!=null&&c<categories.length();c++){
            JSONObject category=categories.optJSONObject(c),ca=category==null?null:category.optJSONObject("attributes");
            String kind=ca==null?"":ca.optString("kind"),section=kind.equals("performer")?"performance":kind.equals("composer-and-lyrics")?"writing":kind.equals("production-and-engineering")?"production":"other";
            JSONArray people=rows(category,"credit-artists");
            for(int p=0;people!=null&&p<people.length();p++){
                JSONObject person=people.optJSONObject(p),pa=person==null?null:person.optJSONObject("attributes");String name=pa==null?"":pa.optString("name").trim();if(name.isEmpty())continue;
                JSONArray roles=pa.optJSONArray("roleNames");StringBuilder held=new StringBuilder();
                for(int r=0;roles!=null&&r<roles.length();r++)if(!roles.optString(r).isEmpty())held.append(held.length()>0?", ":"").append(roles.optString(r));
                out.put(new JSONObject().put("section",section).put("name",name).put("role",held.toString()));
            }
        }
        return out;
    }

    // Soul Over AI's list of artists whose music is made by AI (github.com/xoundbyte/soul-over-ai), at the
    // revision the desktop reads. Apple marks nothing itself, so a song is matched by the artists it credits.
    private static final String AI_LIST="https://raw.githubusercontent.com/xoundbyte/soul-over-ai/c9e2e0f036a04d4f9f62b2614912b96bcdc8c017/dist/artists.json";
    private static Set<String> aiArtists;
    private static Set<String> aiArtists()throws Exception{
        synchronized(AI_LIST){if(aiArtists!=null)return aiArtists;}
        Answer got=call(AI_LIST,null,Map.of("Accept","application/json"));if(got.code>=400)throw new IOException("HTTP "+got.code);
        JSONArray list=new JSONArray(got.text);Set<String> ids=new HashSet<>();
        for(int i=0;i<list.length();i++){
            JSONObject artist=list.optJSONObject(i);if(artist==null||artist.optBoolean("removed"))continue;
            // An entry that says AI only finished songs a person made is not counted, as on the desktop.
            JSONArray parts=artist.optJSONArray("disclosureTypes");boolean finishing=artist.optString("disclosure").equals("partial")&&parts!=null&&parts.length()>0;
            for(int p=0;finishing&&p<parts.length();p++){String part=parts.optString(p);finishing=part.equals("mastering")||part.equals("mixing")||part.equals("lyrics");}
            String id=artist.optString("apple");if(!finishing&&!id.isEmpty())ids.add(id);
        }
        synchronized(AI_LIST){aiArtists=ids;}
        return ids;
    }
    /** Whether a song is by an artist listed as making music with AI. Songs from before 2023, or with no date, are left alone. */
    static boolean madeByAi(Context context,String id)throws Exception{
        String catalog=catalogId(context,id);if(catalog.isEmpty())return false;
        JSONObject song=appleFirst(apple(context,"/catalog/"+storefront(context)+"/songs/"+enc(catalog)+"?include=artists")),a=song==null?null:song.optJSONObject("attributes");
        String date=a==null?"":a.optString("releaseDate");
        if(date.length()<4||!date.substring(0,4).matches("\\d{4}")||Integer.parseInt(date.substring(0,4))<2023)return false;
        JSONArray artists=rows(song,"artists");Set<String> listed=aiArtists();
        for(int i=0;artists!=null&&i<artists.length();i++){JSONObject artist=artists.optJSONObject(i);if(artist!=null&&listed.contains(artist.optString("id")))return true;}
        return false;
    }

    /**
     * What an Apple Music link points at, as {kind, id}: music.apple.com pages, with or without the name before
     * the id. A song shared from its album page is the album's address with the song in `?i=`. Null for any other text.
     */
    static String[] link(String text){
        try{
            URI uri=URI.create(text.trim());String scheme=uri.getScheme(),host=uri.getHost();
            if(scheme==null||host==null||!List.of("https","http","music","itms","itmss").contains(scheme)||!List.of("music.apple.com","geo.music.apple.com","itunes.apple.com").contains(host))return null;
            String[] parts=uri.getPath()==null?new String[0]:uri.getPath().split("/");
            for(int i=0;i<parts.length-1;i++){
                String kind=parts[i];if(!List.of("album","song","artist","playlist").contains(kind))continue;
                String id=parts[parts.length-1];if(!id.matches("[A-Za-z0-9._-]{1,80}"))return null;
                if(kind.equals("album")&&uri.getQuery()!=null)for(String pair:uri.getQuery().split("&"))if(pair.startsWith("i=")&&pair.substring(2).matches("\\d{1,20}"))return new String[]{"song",pair.substring(2)};
                return new String[]{kind,id};
            }
        }catch(Exception notALink){}
        return null;
    }
    /** The songs a link opens: the song itself, an album's or a playlist's songs, or an artist's best known ones. */
    // ---- Albums and artists ------------------------------------------------------------------------
    /** The album a song is on and its first artist. An upload that is in no catalog has neither. */
    static Catalog.Ref about(Context context,Track track)throws Exception{
        Catalog.Ref ref=new Catalog.Ref();
        if(track.source.equals("deezer")){
            if(!track.id.matches("\\d+"))throw new IOException("missing");
            JSONObject o=null;try{o=deezerPublic("/track/"+track.id);}catch(IOException unavailable){}
            JSONObject album=o==null?null:o.optJSONObject("album"),artist=o==null?null:o.optJSONObject("artist");
            if(album!=null&&album.optLong("id")>0){ref.album="album:"+album.optLong("id");ref.albumTitle=plain(first(album,"title"));String cover=deezerCover(album);ref.albumArt=cover.isEmpty()?"":"server:deezer:"+cover;}
            if(artist!=null&&artist.optLong("id")>0){ref.artist=String.valueOf(artist.optLong("id"));ref.artistName=plain(first(artist,"name"));}
            if(ref.album.isEmpty()&&ref.artist.isEmpty()){
                // The public api says nothing of a song where Deezer is not sold: the account's own gateway does.
                JSONObject own=gateway(context,"song.getData",new JSONObject().put("sng_id",track.id));
                String albumId=first(own,"ALB_ID"),artistId=first(own,"ART_ID");
                if(albumId.matches("[1-9][0-9]*")){ref.album="album:"+albumId;ref.albumTitle=plain(first(own,"ALB_TITLE"));String cover=deezerCover(own);ref.albumArt=cover.isEmpty()?"":"server:deezer:"+cover;}
                if(artistId.matches("[1-9][0-9]*")){ref.artist=artistId;ref.artistName=plain(first(own,"ART_NAME"));}
            }
            return ref;
        }
        String id=catalogId(context,track.id);if(id.isEmpty())throw new IOException("missing");
        JSONObject song=appleFirst(apple(context,"/catalog/"+storefront(context)+"/songs/"+enc(id)+"?include=artists,albums"));
        JSONArray albums=rows(song,"albums"),artists=rows(song,"artists");
        JSONObject album=albums==null?null:albums.optJSONObject(0),artist=artists==null?null:artists.optJSONObject(0);
        JSONObject aa=album==null?null:album.optJSONObject("attributes"),pa=artist==null?null:artist.optJSONObject("attributes");
        if(album!=null&&!album.optString("id").isEmpty()){ref.album="album:"+album.optString("id");ref.albumTitle=aa==null?"":aa.optString("name");String cover=aa==null?"":appleCover(aa);ref.albumArt=cover.isEmpty()?"":"server:applemusic:"+cover;}
        if(artist!=null&&!artist.optString("id").isEmpty()){ref.artist=artist.optString("id");ref.artistName=pa==null?"":pa.optString("name");}
        return ref;
    }
    /** An artist's page: the songs the service ranks first, and the albums. */
    static Catalog.Page artist(Context context,String kind,String id,String name)throws Exception{
        Catalog.Page page=new Catalog.Page();page.name=name;
        if(!id.matches("[0-9]+"))throw new IOException("artist_id");
        if(kind.equals("deezer")){
            try{JSONObject o=deezerPublic("/artist/"+id);if(!plain(first(o,"name")).isEmpty())page.name=plain(first(o,"name"));
                String picture=first(o,"picture_big");page.artwork=from(picture,"dzcdn.net")?"server:deezer:"+picture:"";}catch(IOException unavailable){}
            try{deezerGather(deezerPublic("/artist/"+id+"/top?limit=30").optJSONArray("data"),page.songs);}catch(IOException unavailable){}
            // The public api lists nothing where Deezer is not sold, so the account's own gateway is asked then.
            if(page.songs.isEmpty())deezerGather(gateway(context,"artist.getTopTrack",new JSONObject().put("art_id",id).put("nb",30)).optJSONArray("data"),page.songs);
            JSONArray albums=null;try{albums=deezerPublic("/artist/"+id+"/albums?limit=50").optJSONArray("data");}catch(IOException unavailable){}
            if(albums==null||albums.length()==0)albums=gateway(context,"album.getDiscography",new JSONObject().put("art_id",id).put("discography_mode","all").put("nb",50).put("nb_songs",0).put("start",0)).optJSONArray("data");
            for(int i=0;albums!=null&&i<albums.length();i++){JSONObject a=albums.optJSONObject(i);String album=a==null?"":first(a,"id","ALB_ID");if(!album.matches("[1-9][0-9]*"))continue;String cover=deezerCover(a);
                page.albums.put(Catalog.card("deezer","album:"+album,plain(first(a,"title","ALB_TITLE")),Catalog.year(first(a,"release_date","DIGITAL_RELEASE_DATE","PHYSICAL_RELEASE_DATE")),cover.isEmpty()?"":"server:deezer:"+cover));}
            return page;
        }
        String catalog="/catalog/"+storefront(context)+"/artists/"+id;
        JSONObject o=appleFirst(apple(context,catalog)),a=o==null?null:o.optJSONObject("attributes");
        if(a!=null){if(!a.optString("name").isEmpty())page.name=a.optString("name");String cover=appleCover(a);page.artwork=cover.isEmpty()?"":"server:applemusic:"+cover;}
        appleGather2(apple(context,catalog+"/view/top-songs?limit=30").optJSONArray("data"),page.songs);
        JSONArray albums=apple(context,catalog+"/albums?limit=50").optJSONArray("data");
        for(int i=0;albums!=null&&i<albums.length();i++){
            JSONObject row=albums.optJSONObject(i),card=appleCard(row);if(card==null)continue;
            JSONObject ra=row.optJSONObject("attributes");card.remove("kind");card.put("album",true).put("owner",ra==null?"":Catalog.year(ra.optString("releaseDate")));page.albums.put(card);
        }
        return page;
    }

    static List<Track> linked(Context context,String[] link)throws Exception{
        String kind=link[0],id=link[1],catalog="/catalog/"+storefront(context);List<Track> found=new ArrayList<>();
        switch(kind){
            case "song":appleGather2(apple(context,(mine(id)?"/me/library/songs/"+enc(id)+"?include=catalog":catalog+"/songs/"+enc(id)+"?include%5Bsongs%5D=artists,albums")).optJSONArray("data"),found);break;
            case "album":return appleList(context,"album:"+id);
            case "playlist":return appleList(context,id);
            default:appleGather2(apple(context,catalog+"/artists/"+enc(id)+"/view/top-songs?limit=30").optJSONArray("data"),found);
        }
        return found;
    }

    // A song's whereabouts are good for a while after Apple names them: a song played again, taken up where it
    // was left, or started anew after the connection broke, is not asked for twice.
    private static final long WHOLE_FOR=4*60*1000;
    private static final Map<String,Object[]> wholes=java.util.Collections.synchronizedMap(new LinkedHashMap<String,Object[]>(8,0.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,Object[]> eldest){return size()>8;}});
    static Whole whole(Context context,String id,boolean small)throws Exception{
        String key=id+(small?"|small":"");Object[] kept=wholes.get(key);
        if(kept!=null&&android.os.SystemClock.elapsedRealtime()-(Long)kept[0]<WHOLE_FOR)return (Whole)kept[1];
        Whole asked=appleWhole(context,id,small);wholes.put(key,new Object[]{android.os.SystemClock.elapsedRealtime(),asked});
        return asked;
    }
    /** Forgets where a song was, when playing it from there failed. */
    static void forgetWhole(String id){wholes.remove(id);wholes.remove(id+"|small");}
}
