package org.sonora.personal;

import android.content.Context;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Spotify through its published Web API, as the app the user registered themselves: they give that app's Client ID,
 * sign in on Spotify's site with PKCE (no client secret exists on the phone), and the library is read with the
 * token that comes back. While a Client ID is set nothing of Spotify's is reached any other way. The Client ID is
 * not a secret; tokens are kept encrypted and are never logged.
 */
final class SpotifyWeb {
    static final String REDIRECT="sonora://spotify-callback";
    private static final String AUTHORIZE="https://accounts.spotify.com/authorize",TOKEN="https://accounts.spotify.com/api/token",API="https://api.spotify.com/v1";
    private static final String SCOPES="user-library-read user-library-modify playlist-read-private playlist-read-collaborative playlist-modify-private playlist-modify-public user-read-recently-played user-top-read user-read-playback-state user-modify-playback-state streaming";
    // Kept apart from the encrypted sign in, which clears its own file whole when it is dropped.
    private static final String PREFS="spotify_client",CLIENT="client_id";
    private static final Object RENEWING=new Object();
    private static JSONObject grant;private static boolean read;
    private static String verifier="",state="";

    static String clientId(Context context){return context.getSharedPreferences(PREFS,0).getString(CLIENT,"");}
    /** Whether Spotify is used as the user's own registered app. */
    static boolean enabled(Context context){return !clientId(context).isEmpty();}
    static boolean valid(String id){return id.matches("[0-9a-f]{32}");}
    /** Sets or clears the Client ID; a sign in made as another app is of no use to this one, so it is dropped. */
    static void use(Context context,String id){
        context.getSharedPreferences(PREFS,0).edit().putString(CLIENT,id).apply();forget(context);
    }
    private static synchronized JSONObject grant(Context context){
        if(!read){read=true;try{String text=new SecureStore(context,"spotify_web").read();grant=text==null?null:new JSONObject(text);}catch(Exception e){grant=null;}}
        return grant;
    }
    private static synchronized void keep(Context context,JSONObject value)throws Exception{new SecureStore(context,"spotify_web").save(value.toString());grant=value;read=true;}
    static synchronized void forget(Context context){new SecureStore(context,"spotify_web").clear();grant=null;read=true;}
    static boolean ready(Context context){return enabled(context)&&grant(context)!=null;}
    static String name(Context context){JSONObject g=grant(context);return g==null?"":g.optString("name");}
    /** Whether the sign-in was given with the "streaming" scope, which signing this phone's Soloist in needs: one
     *  from before Sonora asked for it was not. */
    static boolean streams(Context context){JSONObject g=grant(context);return g!=null&&(" "+g.optString("scope")+" ").contains(" streaming ");}
    /** The account's id, which is the name a Connect device is signed in under. */
    static String userId(Context context)throws Exception{
        String id=get(context,"/me").optString("id");
        if(id.isEmpty())throw new java.io.IOException("Spotify did not say whose account this is");
        return id;
    }
    /**
     * Trades the account's sign-in for a code, good once, that signs the Connect device behind `audience` in as this
     * account. Spotify binds the code to the device's own challenge and key, so only that device can use it.
     */
    static String pairingCode(Context context,String audience,String challenge,String jkt)throws Exception{
        String form="grant_type="+enc("urn:ietf:params:oauth:grant-type:token-exchange")+"&subject_token="+enc(token(context,null))
            +"&subject_token_type="+enc("urn:ietf:params:oauth:token-type:access_token")+"&requested_token_type="+enc("urn:spotify:params:oauth:authorization_code")
            +"&client_id="+enc(clientId(context))+"&resource="+enc("urn:spotify:resources:connect")+"&scope=streaming&audience="+enc(audience)
            +"&code_challenge="+enc(challenge)+"&code_challenge_method=S256&dpop_jkt="+enc(jkt);
        Object[] answer=exchange(TOKEN,form,null);JSONObject got=json(answer);
        String code=got.optString("access_token");
        if((int)answer[0]>=400||code.isEmpty()){
            String said=got.optString("error")+(got.optString("error_description").isEmpty()?"":": "+got.optString("error_description"));
            throw new java.io.IOException("Spotify issued no code (HTTP "+answer[0]+(said.isEmpty()?"":", "+said)+")");
        }
        return code;
    }

    private static String enc(String text)throws Exception{return URLEncoder.encode(text,"UTF-8");}
    private static String random(int bytes){byte[] b=new byte[bytes];new java.security.SecureRandom().nextBytes(b);return android.util.Base64.encodeToString(b,android.util.Base64.URL_SAFE|android.util.Base64.NO_PADDING|android.util.Base64.NO_WRAP);}
    /** The page on Spotify's site where the user signs in and allows the app to read their library. */
    static synchronized String authorizeUrl(Context context)throws Exception{
        verifier=random(48);state=random(16);
        String challenge=android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)),android.util.Base64.URL_SAFE|android.util.Base64.NO_PADDING|android.util.Base64.NO_WRAP);
        return AUTHORIZE+"?response_type=code&client_id="+enc(clientId(context))+"&redirect_uri="+enc(REDIRECT)+"&scope="+enc(SCOPES)+"&code_challenge_method=S256&code_challenge="+challenge+"&state="+state;
    }
    static boolean isRedirect(Uri uri){return "sonora".equals(uri.getScheme())&&"spotify-callback".equals(uri.getHost());}
    /** Trades the code Spotify sent back for the tokens. Throws "cancelled" when the user refused, "rejected" when Spotify did. */
    static void finish(Context context,Uri redirect)throws Exception{
        String expected,proof;synchronized(SpotifyWeb.class){expected=state;proof=verifier;state="";verifier="";}
        if(redirect.getQueryParameter("error")!=null)throw new java.io.IOException("cancelled");
        String code=redirect.getQueryParameter("code");
        if(code==null||expected.isEmpty()||!expected.equals(redirect.getQueryParameter("state")))throw new java.io.IOException("rejected");
        Object[] answer=exchange(TOKEN,"grant_type=authorization_code&code="+enc(code)+"&redirect_uri="+enc(REDIRECT)+"&client_id="+enc(clientId(context))+"&code_verifier="+enc(proof),null);
        JSONObject token=json(answer);
        if((int)answer[0]>=400||token.optString("access_token").isEmpty()||token.optString("refresh_token").isEmpty())throw new java.io.IOException((int)answer[0]>=500?"HTTP "+answer[0]:"rejected");
        keep(context,new JSONObject().put("access",token.getString("access_token")).put("refresh",token.getString("refresh_token")).put("expires",System.currentTimeMillis()+token.optLong("expires_in",3600)*1000).put("name","").put("scope",token.optString("scope")));
        try{JSONObject me=get(context,"/me");String shown=me.isNull("display_name")?"":me.optString("display_name");if(shown.isEmpty())shown=me.optString("id");
            keep(context,new JSONObject(grant(context).toString()).put("name",shown));}catch(Exception unnamed){}
    }
    private static String token(Context context,String refused)throws Exception{
        synchronized(RENEWING){
            JSONObject g=grant(context);if(g==null)throw new java.io.IOException("signed_out");
            if(System.currentTimeMillis()+60000<g.optLong("expires")&&!g.optString("access").equals(refused))return g.getString("access");
            Object[] answer=exchange(TOKEN,"grant_type=refresh_token&refresh_token="+enc(g.getString("refresh"))+"&client_id="+enc(clientId(context)),null);
            JSONObject token=json(answer);
            if((int)answer[0]>=400||token.optString("access_token").isEmpty()){
                // Spotify no longer honours the sign in: it is dropped, so the app asks for a new one.
                if("invalid_grant".equals(token.optString("error"))||"invalid_client".equals(token.optString("error"))){forget(context);throw new java.io.IOException("signed_out");}
                throw new java.io.IOException("HTTP "+answer[0]);
            }
            String refresh=token.optString("refresh_token");
            JSONObject renewed=new JSONObject(g.toString()).put("access",token.getString("access_token")).put("refresh",refresh.isEmpty()?g.getString("refresh"):refresh).put("expires",System.currentTimeMillis()+token.optLong("expires_in",3600)*1000);
            keep(context,renewed);return renewed.getString("access");
        }
    }
    private static Object[] exchange(String url,String form,String bearer)throws Exception{
        HttpURLConnection connection=(HttpURLConnection)URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);connection.setRequestProperty("Accept","application/json");
        if(bearer!=null)connection.setRequestProperty("Authorization","Bearer "+bearer);
        try{
            if(form!=null){
                connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                byte[] bytes=form.getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            int code=connection.getResponseCode();ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream stream=code>=400?connection.getErrorStream():connection.getInputStream()){
                byte[] buffer=new byte[16384];int n;
                while(stream!=null&&(n=stream.read(buffer))!=-1){if(bytes.size()+n>32*1024*1024)throw new java.io.IOException("response too large");bytes.write(buffer,0,n);}
            }
            String wait=connection.getHeaderField("Retry-After");
            return new Object[]{code,bytes.toString("UTF-8"),wait==null?"":wait};
        }finally{connection.disconnect();}
    }
    private static JSONObject json(Object[] answer){try{return new JSONObject((String)answer[1]);}catch(Exception e){return new JSONObject();}}
    /** One read of the Web API. A refused token is renewed once, and a call asked to slow down waits once. */
    /**
     * One call that changes something on the account. A sign in from before Sonora asked for the right to change
     * it is refused, which the caller hears as "rejected": signing in to Spotify again grants it.
     */
    private static JSONObject send(Context context,String method,String path,JSONObject body)throws Exception{
        String refused=null;
        while(true){
            String token=token(context,refused);
            HttpURLConnection connection=(HttpURLConnection)URI.create(API+path).toURL().openConnection();
            try{
                connection.setConnectTimeout(12000);connection.setReadTimeout(30000);connection.setRequestMethod(method);
                connection.setRequestProperty("Authorization","Bearer "+token);connection.setRequestProperty("Accept","application/json");
                if(body!=null||!method.equals("DELETE")){
                    byte[] bytes=(body==null?"":body.toString()).getBytes(StandardCharsets.UTF_8);
                    connection.setDoOutput(true);if(body!=null)connection.setRequestProperty("Content-Type","application/json");
                    connection.setFixedLengthStreamingMode(bytes.length);try(var out=connection.getOutputStream()){out.write(bytes);}
                }
                int code=connection.getResponseCode();
                if(code==401&&refused==null){refused=token;continue;}
                // What was asked and how it was answered, without the ids in it, so a change that did not take can be told from one that did.
                int mark=path.indexOf('?');android.util.Log.i("Sonora","spotify "+method+" "+(mark<0?path:path.substring(0,mark)).replaceAll("[A-Za-z0-9]{22}","*")+" "+code);
                if(code>=400)throw new Refused(code==401||code==403?"rejected":"HTTP "+code,code);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                try(InputStream stream=connection.getInputStream()){byte[] buffer=new byte[8192];int n;while(stream!=null&&(n=stream.read(buffer))!=-1&&bytes.size()<1<<20)bytes.write(buffer,0,n);}
                String text=bytes.toString("UTF-8").trim();
                try{return text.isEmpty()?new JSONObject():new JSONObject(text);}catch(org.json.JSONException notJson){return new JSONObject();}
            }finally{connection.disconnect();}
        }
    }
    /** A change Spotify answered with an error, with the HTTP status it gave, for a caller that tells them apart. */
    static final class Refused extends java.io.IOException{final int code;Refused(String message,int code){super(message);this.code=code;}}
    /** The HTTP status Spotify refused a change with, or 0 when it was not answered at all. */
    static int status(Exception e){return e instanceof Refused?((Refused)e).code:0;}
    /** Saves a song to the account's Liked Songs, or takes it out. */
    static void saved(Context context,String uri,boolean on)throws Exception{
        String id=uri.startsWith("spotify:track:")?uri.substring(14):uri;if(!id.matches("[A-Za-z0-9]{22}"))return;
        send(context,on?"PUT":"DELETE","/me/library?uris="+enc("spotify:track:"+id),null);
    }
    private static String bare(String playlist)throws Exception{
        String id=playlist.startsWith("spotify:playlist:")?playlist.substring(17):playlist;
        if(!id.matches("[A-Za-z0-9]{1,64}"))throw new java.io.IOException("playlist_id");
        return id;
    }
    static JSONObject createPlaylist(Context context,String name)throws Exception{
        JSONObject made=send(context,"POST","/me/playlists",new JSONObject().put("name",name).put("public",false));
        if(made.optString("id").isEmpty())throw new java.io.IOException("not_made");
        JSONObject owner=made.optJSONObject("owner");
        return new JSONObject().put("id","spotify:playlist:"+made.optString("id")).put("title",made.optString("name",name)).put("source","spotify")
            .put("owner",owner==null||owner.isNull("display_name")?"":owner.optString("display_name")).put("artwork","");
    }
    static void playlistAdd(Context context,String playlist,String uri)throws Exception{
        send(context,"POST","/playlists/"+bare(playlist)+"/items",new JSONObject().put("uris",new JSONArray().put(uri)));
    }
    /** Takes a song out of a playlist: every place it holds in it, which is how Spotify removes by name. */
    static void playlistRemove(Context context,String playlist,String uri)throws Exception{
        send(context,"DELETE","/playlists/"+bare(playlist)+"/items",new JSONObject().put("items",new JSONArray().put(new JSONObject().put("uri",uri))));
    }
    static void playlistRename(Context context,String playlist,String name)throws Exception{send(context,"PUT","/playlists/"+bare(playlist),new JSONObject().put("name",name));}
    static void playlistDelete(Context context,String playlist)throws Exception{send(context,"DELETE","/me/library?uris="+enc("spotify:playlist:"+bare(playlist)),null);}

    // ---- Albums and artists ------------------------------------------------------------------------
    private static String image(JSONObject o){JSONArray images=o==null?null:o.optJSONArray("images");JSONObject first=images==null?null:images.optJSONObject(0);return first==null?"":first.optString("url");}
    /** The album a song is on and its first artist, which a song kept in the library does not carry the ids of. */
    static Catalog.Ref about(Context context,Track track)throws Exception{
        String id=track.id.startsWith("spotify:track:")?track.id.substring(14):track.id;if(!id.matches("[A-Za-z0-9]{22}"))throw new java.io.IOException("track_id");
        JSONObject o=get(context,"/tracks/"+id),album=o.optJSONObject("album");JSONArray artists=o.optJSONArray("artists");JSONObject artist=artists==null?null:artists.optJSONObject(0);
        Catalog.Ref ref=new Catalog.Ref();
        if(album!=null&&!album.optString("id").isEmpty()){ref.album="spotify:album:"+album.optString("id");ref.albumTitle=album.optString("name");ref.albumArt=image(album);}
        if(artist!=null&&!artist.optString("id").isEmpty()){ref.artist=artist.optString("id");ref.artistName=artist.optString("name");}
        return ref;
    }
    private static boolean by(JSONObject song,String artist){
        JSONArray names=song==null?null:song.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){JSONObject one=names.optJSONObject(i);if(one!=null&&artist.equals(one.optString("id")))return true;}
        return false;
    }
    static Catalog.Page artist(Context context,String id,String name)throws Exception{
        if(!id.matches("[A-Za-z0-9]{22}"))throw new java.io.IOException("artist_id");
        Catalog.Page page=new Catalog.Page();JSONObject o=get(context,"/artists/"+id);page.name=o.optString("name",name);page.artwork=image(o);
        for(int offset=0;offset<30;offset+=10){
            JSONObject list=get(context,"/artists/"+id+"/albums?include_groups=album,single&limit=10&offset="+offset);JSONArray items=list.optJSONArray("items");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject a=items.optJSONObject(i);if(a==null||a.optString("id").isEmpty())continue;
                page.albums.put(Catalog.card("spotify","spotify:album:"+a.optString("id"),a.optString("name"),Catalog.year(a.optString("release_date")),image(a)));}
            if(items==null||items.length()<10||list.isNull("next"))break;
        }
        // Spotify no longer names an artist's most played songs to an app like this one: a search for songs
        // by the artist's name stands in for them, kept to the songs that are in fact this artist's.
        java.util.HashSet<String> seen=new java.util.HashSet<>();
        for(int offset=0;offset<20;offset+=10){
            JSONObject tracks=get(context,"/search?type=track&limit=10&offset="+offset+"&q="+enc("artist:\""+page.name.replace("\"","")+"\"")).optJSONObject("tracks");
            JSONArray items=tracks==null?null:tracks.optJSONArray("items");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject row=items.optJSONObject(i);if(!by(row,id))continue;Track t=song(row,"");if(t!=null&&seen.add(t.id))page.songs.add(t);}
            if(items==null||items.length()<10)break;
        }
        return page;
    }

    /** The places the account can play on just now: phones, computers and speakers Spotify knows to be awake. */
    static JSONArray devices(Context context)throws Exception{
        JSONArray found=get(context,"/me/player/devices").optJSONArray("devices");return found==null?new JSONArray():found;
    }
    /** Moves what is playing to another device, which goes on playing it. Spotify does this for Premium accounts. */
    static void transfer(Context context,String device)throws Exception{
        send(context,"PUT","/me/player",new JSONObject().put("device_ids",new JSONArray().put(device)).put("play",true));
    }
    /** The name desktop Sonora gives the Soloist player it runs on the computer, as Spotify lists it. */
    static final String SOLOIST="Sonora Soloist";
    /** How many songs are sent with one start, so the call stays within the list Spotify takes at once. */
    static final int PLAY_LIMIT=50;
    /** Whether a device Spotify lists is the Soloist player of desktop Sonora. */
    static boolean soloist(JSONObject device){return device!=null&&device.optString("name").trim().toLowerCase(java.util.Locale.ROOT).startsWith(SOLOIST.toLowerCase(java.util.Locale.ROOT));}
    /** The Soloist player among these devices, or null: Spotify leaves out a player whose session dropped. */
    static JSONObject soloist(JSONArray devices){
        for(int i=0;devices!=null&&i<devices.length();i++){JSONObject device=devices.optJSONObject(i);if(soloist(device)&&!device.optString("id").isEmpty())return device;}
        return null;
    }
    /** A Spotify song's uri as the Web API takes it, or null for a song of another service. */
    static String uri(Track track){
        if(track==null||!track.source.equals("spotify"))return null;
        String id=track.id.startsWith("spotify:track:")?track.id.substring(14):track.id;return id.matches("[A-Za-z0-9]{22}")?"spotify:track:"+id:null;
    }
    /**
     * Starts these songs on a device, the one at `offset` first and `positionMs` into it, in place of what the account
     * played. Unlike transfer it needs nothing playing anywhere, so it can wake a device that sits idle, as long as
     * Spotify lists it. Only the first PLAY_LIMIT songs are sent.
     */
    static void play(Context context,String device,List<String> uris,int offset,long positionMs)throws Exception{
        JSONArray songs=new JSONArray();for(String uri:uris){if(songs.length()>=PLAY_LIMIT)break;songs.put(uri);}
        JSONObject body=new JSONObject().put("uris",songs).put("offset",new JSONObject().put("position",Math.max(0,Math.min(offset,songs.length()-1)))).put("position_ms",Math.max(0,positionMs));
        send(context,"PUT","/me/player/play?device_id="+enc(device),body);
    }
    // What a Spotify app's own buttons do to a device the account plays on.
    static void pause(Context context,String device)throws Exception{send(context,"PUT","/me/player/pause?device_id="+enc(device),null);}
    static void resume(Context context,String device)throws Exception{send(context,"PUT","/me/player/play?device_id="+enc(device),null);}
    static void seek(Context context,String device,long positionMs)throws Exception{send(context,"PUT","/me/player/seek?position_ms="+Math.max(0,positionMs)+"&device_id="+enc(device),null);}
    /** Puts a song after the one playing on a device. */
    static void queue(Context context,String device,String uri)throws Exception{send(context,"POST","/me/player/queue?uri="+enc(uri)+"&device_id="+enc(device),null);}
    static void next(Context context,String device)throws Exception{send(context,"POST","/me/player/next?device_id="+enc(device),null);}
    static void previous(Context context,String device)throws Exception{send(context,"POST","/me/player/previous?device_id="+enc(device),null);}
    static void shuffle(Context context,String device,boolean on)throws Exception{send(context,"PUT","/me/player/shuffle?state="+on+"&device_id="+enc(device),null);}
    /** "off", "context" for the whole list, or "track" for the one song. */
    static void repeat(Context context,String device,String mode)throws Exception{send(context,"PUT","/me/player/repeat?state="+enc(mode)+"&device_id="+enc(device),null);}
    static void volume(Context context,String device,int percent)throws Exception{
        send(context,"PUT","/me/player/volume?volume_percent="+Math.max(0,Math.min(100,percent))+"&device_id="+enc(device),null);
    }
    private static JSONObject get(Context context,String path)throws Exception{
        String refused=null;boolean slowed=false;
        while(true){
            String token=token(context,refused);
            Object[] answer=exchange(path.startsWith("https://api.spotify.com/")?path:API+path,null,token);int code=(int)answer[0];
            if(code<400)return json(answer);
            if(code==401&&refused==null){refused=token;continue;}
            if(code==429&&!slowed){slowed=true;long wait=2;try{wait=Long.parseLong((String)answer[2]);}catch(Exception e){}if(wait<=15){Thread.sleep(Math.max(1,wait)*1000);continue;}}
            throw new java.io.IOException("HTTP "+code);
        }
    }
    private static long date(String text){try{return java.time.Instant.parse(text).toEpochMilli();}catch(Exception e){return 0;}}
    /** A song as the library keeps it, or null for an episode, a file of the user's own or a row Spotify left empty. */
    private static Track song(JSONObject o,String added){
        if(o==null||!o.optString("type","track").equals("track")||o.optBoolean("is_local")||!o.optString("uri").startsWith("spotify:track:"))return null;
        StringBuilder artist=new StringBuilder();JSONArray names=o.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){JSONObject one=names.optJSONObject(i);if(one==null||one.optString("name").isEmpty())continue;if(artist.length()>0)artist.append(", ");artist.append(one.optString("name"));}
        JSONObject album=o.optJSONObject("album");JSONArray images=album==null?null:album.optJSONArray("images");
        String cover=images==null||images.length()==0?"":images.optJSONObject(0).optString("url");
        Track t=new Track(o.optString("uri"),o.optString("name"),artist.toString(),album==null?"":album.optString("name"),"spotify",o.optLong("duration_ms"),cover);
        t.added=date(added);return t;
    }
    /** A row of a listing holds its song under "item", which older answers called "track". */
    private static Track row(JSONObject row){
        if(row==null)return null;JSONObject o=row.optJSONObject("item");if(o==null)o=row.optJSONObject("track");
        return song(o,row.optString("added_at"));
    }
    static List<Track> liked(Context context)throws Exception{
        LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        for(int offset=0;offset<50000;offset+=50){
            JSONObject page=get(context,"/me/tracks?limit=50&offset="+offset);JSONArray items=page.optJSONArray("items");
            for(int i=0;items!=null&&i<items.length();i++){Track t=row(items.optJSONObject(i));if(t!=null)found.putIfAbsent(t.key(),t);}
            if(items==null||items.length()<50||page.isNull("next"))break;
        }
        return new ArrayList<>(found.values());
    }
    /** The user's playlists, in the shape the other services' playlists are kept in. */
    static JSONArray playlists(Context context)throws Exception{
        JSONArray out=new JSONArray();
        for(int offset=0;offset<5000;offset+=50){
            JSONObject page=get(context,"/me/playlists?limit=50&offset="+offset);JSONArray items=page.optJSONArray("items");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null||o.optString("id").isEmpty())continue;
                JSONArray images=o.optJSONArray("images");JSONObject owner=o.optJSONObject("owner");
                out.put(new JSONObject().put("id","spotify:playlist:"+o.optString("id")).put("title",o.optString("name")).put("source","spotify")
                    .put("owner",owner==null||owner.isNull("display_name")?"":owner.optString("display_name")).put("artwork",images==null||images.length()==0?"":images.optJSONObject(0).optString("url")));}
            if(items==null||items.length()<50||page.isNull("next"))break;
        }
        return out;
    }
    /** A playlist's songs, in its order and with its repeats. Spotify hands these out only for the user's own
     *  playlists; one they merely follow answers with nothing to read, which is an empty list here. */
    static List<Track> playlist(Context context,String id)throws Exception{
        if(id.startsWith("spotify:album:"))return album(context,id.substring("spotify:album:".length()));
        String bare=id.startsWith("spotify:playlist:")?id.substring("spotify:playlist:".length()):id;List<Track> found=new ArrayList<>();
        for(int offset=0;offset<20000;offset+=100){
            JSONObject page;
            try{page=get(context,"/playlists/"+enc(bare)+"/items?limit=100&offset="+offset);}
            catch(java.io.IOException refused){if(offset==0&&("HTTP 403".equals(refused.getMessage())||"HTTP 404".equals(refused.getMessage())))return found;throw refused;}
            JSONArray items=page.optJSONArray("items");
            for(int i=0;items!=null&&i<items.length();i++){Track t=row(items.optJSONObject(i));if(t!=null)found.add(t);}
            if(items==null||items.length()<100||page.isNull("next"))break;
        }
        return found;
    }
    /** An album's songs, in its order. Its songs come without the album they are on, which is put back here. */
    private static List<Track> album(Context context,String bare)throws Exception{
        JSONObject album=get(context,"/albums/"+enc(bare));List<Track> found=new ArrayList<>();
        JSONObject tracks=album.optJSONObject("tracks");JSONArray items=tracks==null?null:tracks.optJSONArray("items");
        JSONObject about=new JSONObject().put("name",album.optString("name")).put("images",album.optJSONArray("images"));
        for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o==null)continue;Track t=song(o.put("album",about),"");if(t!=null)found.add(t);}
        return found;
    }
    private static JSONObject shelf(String title,JSONArray items)throws Exception{return new JSONObject().put("title",title).put("items",items);}
    private static JSONObject card(Track t)throws Exception{return new JSONObject().put("kind","track").put("track",t.json());}
    /**
     * A home page for Spotify, put together from what the Web API tells of the account: its playlists as the
     * shortcuts, what was played lately, the songs played most, and the albums kept. Spotify's own home page, with
     * its mixes made for the account, is not handed to an app. A part Spotify refuses (the account signed in
     * before Sonora asked for it) is left out.
     */
    static JSONObject home(Context context)throws Exception{
        JSONArray sections=new JSONArray(),quick=new JSONArray();int refused=0;
        JSONArray lists=new JSONArray();
        try{JSONArray all=playlists(context);for(int i=0;i<all.length();i++)lists.put(new JSONObject(all.getJSONObject(i).toString()).put("kind","playlist"));}catch(java.io.IOException e){refused++;}
        if(lists.length()>0)sections.put(shelf("",lists));
        try{
            JSONArray items=get(context,"/me/player/recently-played?limit=50").optJSONArray("items"),cards=new JSONArray();java.util.Set<String> seen=new java.util.HashSet<>();
            for(int i=0;items!=null&&i<items.length()&&cards.length()<20;i++){Track t=row(items.optJSONObject(i));if(t!=null&&seen.add(t.key()))cards.put(card(t));}
            if(cards.length()>0)sections.put(shelf(Languages.string(context,R.string.spotify_home_recent),cards));
        }catch(java.io.IOException e){refused++;}
        try{
            JSONArray items=get(context,"/me/top/tracks?limit=30&time_range=short_term").optJSONArray("items"),cards=new JSONArray();
            for(int i=0;items!=null&&i<items.length();i++){Track t=song(items.optJSONObject(i),"");if(t==null)continue;if(quick.length()<20)quick.put(t.json());cards.put(card(t));}
            if(cards.length()>0)sections.put(shelf(Languages.string(context,R.string.spotify_home_top),cards));
        }catch(java.io.IOException e){refused++;}
        try{
            JSONArray items=get(context,"/me/albums?limit=20").optJSONArray("items"),cards=new JSONArray();
            for(int i=0;items!=null&&i<items.length();i++){JSONObject row=items.optJSONObject(i),o=row==null?null:row.optJSONObject("album");if(o==null||o.optString("id").isEmpty())continue;
                JSONArray images=o.optJSONArray("images"),artists=o.optJSONArray("artists");JSONObject first=artists==null?null:artists.optJSONObject(0);
                cards.put(new JSONObject().put("kind","album").put("id","spotify:album:"+o.optString("id")).put("title",o.optString("name")).put("source","spotify")
                    .put("owner",first==null?"":first.optString("name")).put("artwork",images==null||images.length()==0?"":images.optJSONObject(0).optString("url")));}
            if(cards.length()>0)sections.put(shelf(Languages.string(context,R.string.spotify_home_albums),cards));
        }catch(java.io.IOException e){refused++;}
        if(lists.length()>0)sections.put(shelf(Languages.string(context,R.string.your_playlists),lists));
        if(sections.length()==0&&refused>0)throw new java.io.IOException("home_refused");
        return new JSONObject().put("quick_picks",quick).put("sections",sections);
    }
    /** Songs by name; Spotify answers an app of this kind with ten at most. */
    static List<Track> search(Context context,String query)throws Exception{
        List<Track> found=new ArrayList<>();JSONObject tracks=get(context,"/search?type=track&limit=10&q="+enc(query)).optJSONObject("tracks");
        JSONArray items=tracks==null?null:tracks.optJSONArray("items");
        for(int i=0;items!=null&&i<items.length();i++){Track t=song(items.optJSONObject(i),"");if(t!=null)found.add(t);}
        return found;
    }
    @SuppressWarnings("deprecation") @android.annotation.SuppressLint("PackageManagerGetSignatures")
    private static android.content.pm.Signature[] legacySigners(Context context)throws Exception{return context.getPackageManager().getPackageInfo(context.getPackageName(),android.content.pm.PackageManager.GET_SIGNATURES).signatures;}
    /** The fingerprint of the certificate this copy of the app is signed with, as Spotify's dashboard asks for it. */
    static String fingerprint(Context context){
        try{
            android.content.pm.Signature[] signers;
            if(android.os.Build.VERSION.SDK_INT>=28)signers=context.getPackageManager().getPackageInfo(context.getPackageName(),android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo.getApkContentsSigners();
            else signers=legacySigners(context);
            StringBuilder out=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("SHA-1").digest(signers[0].toByteArray())){if(out.length()>0)out.append(':');out.append(String.format("%02X",b));}
            return out.toString();
        }catch(Exception e){return "";}
    }
}
