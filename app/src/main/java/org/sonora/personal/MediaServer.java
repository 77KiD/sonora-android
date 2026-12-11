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
 * Tidal, and the desktop's self-hosted sources: a Jellyfin, a Plex or a Subsonic server (Navidrome and the like). Each
 * keeps one sign in, encrypted on the phone; a password is used once to get the server's token and is never
 * kept. Songs play straight from the server. Addresses, tokens and answers are never logged.
 */
final class MediaServer {
    static final String[] KINDS={"applemusic","tidal","deezer","jellyfin","plex","subsonic"};
    private static final int PAGE=500,MOST=30000;
    private static final Map<String,JSONObject> SIGNED=new HashMap<>();

    static boolean is(String source){for(String kind:KINDS)if(kind.equals(source))return true;return false;}
    static int label(String kind){return switch(kind){case "applemusic"->R.string.applemusic;case "deezer"->R.string.deezer;case "tidal"->R.string.tidal;case "jellyfin"->R.string.jellyfin;case "plex"->R.string.plex;default->R.string.subsonic;};}

    /** The sign in for a server, or null when there is none. */
    static synchronized JSONObject config(Context context,String kind){
        if(SIGNED.containsKey(kind))return SIGNED.get(kind);
        JSONObject found=null;
        try{String text=new SecureStore(context,"server_"+kind).read();if(text!=null)found=new JSONObject(text);}catch(Exception ignored){}
        SIGNED.put(kind,found);return found;
    }
    // Deezer and Apple Music sign in on their own websites; WebAccount keeps that, and WebMusic reads them.
    static boolean ready(Context context,String kind){return WebAccount.is(kind)?WebAccount.signedIn(context,kind):config(context,kind)!=null;}
    static String name(Context context,String kind){if(WebAccount.is(kind))return "";JSONObject c=config(context,kind);if(kind.equals("tidal"))return c==null?"":c.optString("user");return c==null?"":c.optString("user")+(c.optString("user").isEmpty()?"":" · ")+URI.create(c.optString("url")).getHost();}
    static synchronized void forget(Context context,String kind){if(WebAccount.is(kind)){WebAccount.forget(context,kind);return;}new SecureStore(context,"server_"+kind).clear();SIGNED.put(kind,null);}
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

    // ---- Jellyfin remote control -------------------------------------------------------------------
    /** The other players signed in to the Jellyfin server that take commands: each with its id, a name, and what it plays. */
    static JSONArray players(Context context)throws Exception{
        JSONObject c=config(context,"jellyfin");if(c==null)throw new java.io.IOException("rejected");
        JSONArray all=new JSONArray(send("GET",c.getString("url")+"/Sessions?ControllableByUserId="+enc(c.getString("user_id")),null,jellyfinHeaders(c))),out=new JSONArray();
        for(int i=0;i<all.length();i++){
            JSONObject s=all.optJSONObject(i);if(s==null||!s.optBoolean("SupportsRemoteControl")||s.optString("DeviceId").equals(c.optString("device")))continue;
            JSONObject item=s.optJSONObject("NowPlayingItem"),state=s.optJSONObject("PlayState");
            JSONArray artists=item==null?null:item.optJSONArray("Artists");
            out.put(new JSONObject().put("id",s.optString("Id")).put("name",s.optString("DeviceName")).put("client",s.optString("Client"))
                .put("title",item==null?"":item.optString("Name")).put("artist",artists==null||artists.length()==0?"":artists.optString(0))
                .put("paused",state!=null&&state.optBoolean("IsPaused")).put("volume",state==null?-1:state.optInt("VolumeLevel",-1)));
        }
        return out;
    }
    /** Steers another player: "Playing/PlayPause", "Playing/NextTrack", "Playing/PreviousTrack", "Playing/Stop",
     *  "Command/VolumeUp" or "Command/VolumeDown". */
    static void remote(Context context,String player,String command)throws Exception{
        JSONObject c=config(context,"jellyfin");if(c==null)throw new java.io.IOException("rejected");
        send("POST",c.getString("url")+"/Sessions/"+enc(player)+"/"+command,null,jellyfinHeaders(c));
    }
    /** Has another player play these songs of the server, the first one now. */
    static void remotePlay(Context context,String player,List<Track> tracks)throws Exception{
        JSONObject c=config(context,"jellyfin");if(c==null)throw new java.io.IOException("rejected");
        StringBuilder ids=new StringBuilder();
        for(Track t:tracks)if(t.source.equals("jellyfin")){if(ids.length()>0)ids.append(',');ids.append(enc(t.id));}
        if(ids.length()==0)throw new java.io.IOException("nothing");
        send("POST",c.getString("url")+"/Sessions/"+enc(player)+"/Playing?playCommand=PlayNow&itemIds="+ids,null,jellyfinHeaders(c));
    }

    // ---- Tidal -------------------------------------------------------------------------------------
    // Signs in the way the desktop does: the device flow a TV app uses, then the session is renewed as Tidal's
    // own app, which is served FLAC. Only streams Tidal sends in the clear are played; a protected one is refused.
    private static final String TIDAL_DEVICE="https://auth.tidal.com/v1/oauth2/device_authorization",TIDAL_TOKEN="https://auth.tidal.com/v1/oauth2/token",TIDAL_API="https://api.tidal.com/v1";
    private static final String[] TIDAL_DEVICE_CLIENT={"fX2JxdmntZWK0ixT","1Nn9AfDAjxrgJFJbKNWLeAyKGVGmINuXPPLHVXAvxAg="},TIDAL_APP_CLIENT={"6BDSRdpK9hqEBTgU","xeuPmY7nbpZ9IIbLAcQ93shka1VNheUAqN6IcszjTG8="};
    private static final String TIDAL_SCOPE="r_usr w_usr w_sub",TIDAL_VERSION="2025.7.16";
    private static final List<String> TIDAL_REFUSALS=List.of("invalid_grant","invalid_client","unauthorized_client");
    private static final Object TIDAL_RENEWING=new Object();

    /** One call that answers with its status and body whatever the status is. */
    private static Object[] exchange(String url,String form,Map<String,String> headers)throws Exception{
        HttpURLConnection connection=(HttpURLConnection)URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);
        connection.setRequestProperty("Accept","application/json");
        for(var header:headers.entrySet())connection.setRequestProperty(header.getKey(),header.getValue());
        try{
            if(form!=null){
                connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                byte[] bytes=form.getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            int code=connection.getResponseCode();ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream stream=code>=400?connection.getErrorStream():connection.getInputStream()){
                byte[] buffer=new byte[16384];int n;
                while(stream!=null&&(n=stream.read(buffer))!=-1){if(bytes.size()+n>48*1024*1024)throw new java.io.IOException("response too large");bytes.write(buffer,0,n);}
            }
            return new Object[]{code,bytes.toString("UTF-8")};
        }finally{connection.disconnect();}
    }
    private static JSONObject json(Object[] answer){try{return new JSONObject((String)answer[1]);}catch(Exception e){return new JSONObject();}}
    /** Asks Tidal for a code to approve this phone with: the code, where to approve it, and how to wait. */
    static JSONObject tidalBegin()throws Exception{
        Object[] answer=exchange(TIDAL_DEVICE,"client_id="+TIDAL_DEVICE_CLIENT[0]+"&scope="+enc(TIDAL_SCOPE),Map.of());
        JSONObject device=json(answer);
        if((int)answer[0]>=400||device.optString("deviceCode").isEmpty()||device.optString("userCode").isEmpty())throw new java.io.IOException("HTTP "+answer[0]);
        return device;
    }
    /** Where the code is approved, with the code already filled in. */
    static String tidalLink(JSONObject device){
        String link=device.optString("verificationUriComplete");if(link.isEmpty())link="link.tidal.com/"+device.optString("userCode");
        return link.startsWith("http")?link:"https://"+link;
    }
    /** Waits until the code is approved, then keeps the session. Throws "cancelled", "expired" or "rejected". */
    static void tidalFinish(Context context,JSONObject device,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        long wait=Math.max(1,device.optLong("interval",5))*1000,deadline=System.currentTimeMillis()+device.optLong("expiresIn",300)*1000;
        String form="client_id="+TIDAL_DEVICE_CLIENT[0]+"&client_secret="+enc(TIDAL_DEVICE_CLIENT[1])+"&device_code="+enc(device.getString("deviceCode"))+"&grant_type="+enc("urn:ietf:params:oauth:grant-type:device_code")+"&scope="+enc(TIDAL_SCOPE);
        while(true){
            for(long slept=0;slept<wait;slept+=250){if(cancelled.get())throw new java.io.IOException("cancelled");Thread.sleep(250);}
            if(System.currentTimeMillis()>=deadline)throw new java.io.IOException("expired");
            Object[] answer;try{answer=exchange(TIDAL_TOKEN,form,Map.of());}catch(java.io.IOException offline){continue;}
            JSONObject token=json(answer);
            if((int)answer[0]<400){
                JSONObject signed=tidalSession(token,null);
                // Renewed as Tidal's own app the session is served FLAC; when that is not allowed it stays as it is.
                try{JSONObject better=tidalRenew(signed,TIDAL_APP_CLIENT);better.put("lane","app");signed=better;}
                catch(Exception refused){signed.put("lane","rejected".equals(refused.getMessage())?"refused":"device");}
                keep(context,"tidal",signed);
                try{JSONObject user=tidal(context,"/users/"+signed.getString("user_id"),"");
                    String shown=user.optString("username");if(shown.isEmpty()||shown.equals("null"))shown=(user.optString("firstName")+" "+user.optString("lastName")).replace("null","").trim();
                    keep(context,"tidal",new JSONObject(config(context,"tidal").toString()).put("user",shown));
                }catch(Exception unnamed){}
                return;
            }
            switch(token.optString("error")){
                case "authorization_pending"->{}
                case "","slow_down"->wait+=5000;
                case "expired_token"->throw new java.io.IOException("expired");
                case "access_denied"->throw new java.io.IOException("rejected");
                default->throw new java.io.IOException("HTTP "+answer[0]);
            }
        }
    }
    /** A session as it is kept, from a token answer; a renewal leaves out what does not change. */
    private static JSONObject tidalSession(JSONObject token,JSONObject before)throws Exception{
        JSONObject user=token.optJSONObject("user");
        String id=user!=null&&user.has("userId")?String.valueOf(user.optLong("userId")):token.has("user_id")?String.valueOf(token.optLong("user_id")):before==null?"":before.optString("user_id");
        String refresh=token.optString("refresh_token");if(refresh.isEmpty()&&before!=null)refresh=before.optString("refresh");
        String country=before!=null?before.optString("country"):user!=null&&!user.optString("countryCode").isEmpty()?user.optString("countryCode"):"US";
        if(id.isEmpty()||refresh.isEmpty()||token.optString("access_token").isEmpty())throw new java.io.IOException("rejected");
        return new JSONObject().put("access",token.getString("access_token")).put("refresh",refresh).put("expires",System.currentTimeMillis()+token.optLong("expires_in",3600)*1000)
            .put("user_id",id).put("country",country).put("lane",before==null?"device":before.optString("lane","device")).put("user",before==null?"":before.optString("user"));
    }
    private static JSONObject tidalRenew(JSONObject stale,String[] client)throws Exception{
        Object[] answer=exchange(TIDAL_TOKEN,"client_id="+client[0]+"&client_secret="+enc(client[1])+"&refresh_token="+enc(stale.getString("refresh"))+"&grant_type=refresh_token&scope="+enc(TIDAL_SCOPE),Map.of());
        JSONObject token=json(answer);
        if((int)answer[0]>=400)throw new java.io.IOException(TIDAL_REFUSALS.contains(token.optString("error"))?"rejected":"HTTP "+answer[0]);
        return tidalSession(token,stale);
    }
    /** The access token, renewed when it is about to run out or was just refused. */
    private static String tidalToken(Context context,String refusedToken)throws Exception{
        synchronized(TIDAL_RENEWING){
            JSONObject c=need(context,"tidal");
            boolean stale=System.currentTimeMillis()+300000>=c.optLong("expires")||c.optString("access").equals(refusedToken);
            if(!stale)return c.getString("access");
            JSONObject renewed;
            if(c.optString("lane").equals("refused"))renewed=tidalRenew(c,TIDAL_DEVICE_CLIENT);
            else try{renewed=tidalRenew(c,TIDAL_APP_CLIENT);renewed.put("lane","app");}
            catch(java.io.IOException refused){
                if(!"rejected".equals(refused.getMessage())&&!c.optString("lane").equals("device"))throw refused;
                renewed=tidalRenew(c,TIDAL_DEVICE_CLIENT);renewed.put("lane","rejected".equals(refused.getMessage())?"refused":"device");
            }
            keep(context,"tidal",renewed);return renewed.getString("access");
        }
    }
    private static JSONObject tidal(Context context,String path,String query)throws Exception{
        String refusedToken=null;
        while(true){
            String token=tidalToken(context,refusedToken);
            Object[] answer=exchange(TIDAL_API+path+"?countryCode="+enc(need(context,"tidal").optString("country","US"))+query,null,Map.of("Authorization","Bearer "+token,"x-tidal-client-version",TIDAL_VERSION));
            int code=(int)answer[0];JSONObject body=json(answer);
            if(code<400)return body;
            int sub=body.optInt("subStatus");
            // A 401 about the token renews it once; one about a single song is that song's own answer.
            if(code==401&&refusedToken==null&&(sub==0||sub==6004||sub==11001||sub==11002||sub==11003)){refusedToken=token;continue;}
            throw new java.io.IOException(code==401?"rejected":"HTTP "+code);
        }
    }
    /** Stars a song on Tidal, or takes the star away, as the desktop does: a form names the song to add, the address the one to remove. */
    private static void tidalFavorite(Context context,String id,boolean on)throws Exception{
        String refusedToken=null;
        while(true){
            JSONObject c=need(context,"tidal");String token=tidalToken(context,refusedToken);
            String at=TIDAL_API+"/users/"+enc(c.getString("user_id"))+"/favorites/tracks"+(on?"":"/"+enc(id))+"?countryCode="+enc(c.optString("country","US"));
            Map<String,String> headers=Map.of("Authorization","Bearer "+token,"x-tidal-client-version",TIDAL_VERSION);
            int code;
            if(on)code=(int)exchange(at,"trackIds="+enc(id),headers)[0];
            else try{send("DELETE",at,null,headers);code=204;}catch(java.io.IOException refused){if(!"rejected".equals(refused.getMessage()))throw refused;code=401;}
            if(code<400)return;
            // A refusal renews the token once, as a read does.
            if(code==401&&refusedToken==null){refusedToken=token;continue;}
            throw new java.io.IOException(code==401||code==403?"rejected":"HTTP "+code);
        }
    }
    private static String tidalImage(String uuid,String size){return "https://resources.tidal.com/images/"+uuid.replace('-','/')+"/"+size+".jpg";}
    private static Track tidalSong(JSONObject wrapper){
        JSONObject o=wrapper.optJSONObject("item");if(o==null)o=wrapper;
        if(wrapper.optString("type").equals("video")||o.optString("type").equals("Music Video")||!o.has("id"))return null;
        String title=o.optString("title"),version=o.isNull("version")?"":o.optString("version");
        if(!version.isEmpty()&&!title.contains(version))title=title+" ("+version+")";
        StringBuilder artist=new StringBuilder();JSONArray names=o.optJSONArray("artists");
        for(int i=0;names!=null&&i<names.length();i++){JSONObject one=names.optJSONObject(i);if(one==null||one.optString("name").isEmpty())continue;if(artist.length()>0)artist.append(", ");artist.append(one.optString("name"));}
        if(artist.length()==0&&o.optJSONObject("artist")!=null)artist.append(o.optJSONObject("artist").optString("name"));
        JSONObject album=o.optJSONObject("album");String cover=album==null||album.isNull("cover")?"":album.optString("cover");
        Track t=new Track(String.valueOf(o.optLong("id")),title,artist.toString(),album==null?"":album.optString("title"),"tidal",o.optLong("duration")*1000,cover.isEmpty()?"":tidalImage(cover,"640x640"));
        t.added=date(wrapper.optString("created"));return title.isEmpty()?null:t;
    }
    /** Whether the listener asked for the best a service has. Only Tidal has more than lossless; elsewhere it is lossless. */
    static boolean hiRes(Context context){return "hires".equals(context.getSharedPreferences("view",0).getString("stream_quality","lossless"));}
    /**
     * A Tidal song at its best, when that was asked for: the DASH manifest Tidal answers with, which names FLAC
     * segments of up to 24 bits at 192 kHz. Null when the listener did not ask, when Tidal answers with one file
     * instead, and when the stream is protected or a spatial mix, so the caller goes on to {@link #stream}.
     */
    static String tidalDash(Context context,Track track){
        if(!hiRes(context))return null;
        try{
            JSONObject answer=tidal(context,"/tracks/"+enc(track.id)+"/playbackinfopostpaywall","&audioquality=HI_RES_LOSSLESS&playbackmode=STREAM&assetpresentation=FULL");
            if(answer.optString("assetPresentation").equals("PREVIEW")||!answer.optString("manifestMimeType").equals("application/dash+xml"))return null;
            String manifest=new String(android.util.Base64.decode(answer.optString("manifest"),android.util.Base64.DEFAULT),StandardCharsets.UTF_8);
            if(manifest.length()>1<<20||manifest.contains("ContentProtection"))return null;
            java.util.regex.Matcher codecs=java.util.regex.Pattern.compile("codecs=\"([^\"]*)\"").matcher(manifest);
            while(codecs.find()){String codec=codecs.group(1).toLowerCase(java.util.Locale.ROOT);
                if(codec.startsWith("ec-3")||codec.startsWith("eac3")||codec.startsWith("ac-")||codec.startsWith("ac3")||codec.startsWith("ac4")||codec.startsWith("mh"))return null;}
            android.util.Log.i("Sonora","tidal answers "+answer.optString("audioQuality").replaceAll("[^A-Z_]","")+" at "+answer.optInt("bitDepth")+"-bit "+answer.optInt("sampleRate")+" Hz");
            return manifest;
        }catch(Exception e){android.util.Log.w("Sonora","tidal hi-res unavailable: "+e.getClass().getSimpleName());return null;}
    }
    /** Where a Tidal song plays from: one FLAC or AAC file. A protected, spatial or preview-only stream is refused. */
    private static String tidalStream(Context context,Track track)throws Exception{
        String asked=YouTubeAudio.quality(context);
        for(String quality:asked.equals("low")?new String[]{"LOW","HIGH"}:asked.equals("lossless")?new String[]{"LOSSLESS","HIGH","LOW"}:new String[]{"HIGH","LOW"}){
            JSONObject answer=tidal(context,"/tracks/"+enc(track.id)+"/playbackinfopostpaywall","&audioquality="+quality+"&playbackmode=STREAM&assetpresentation=FULL");
            if(answer.optString("assetPresentation").equals("PREVIEW"))throw new java.io.IOException("preview");
            if(!answer.optString("manifestMimeType").equals("application/vnd.tidal.bts"))continue;
            JSONObject manifest=new JSONObject(new String(android.util.Base64.decode(answer.optString("manifest"),android.util.Base64.DEFAULT),StandardCharsets.UTF_8));
            String protection=manifest.optString("encryptionType"),codec=manifest.optString("codecs").toLowerCase(java.util.Locale.ROOT);
            if(!protection.isEmpty()&&!protection.equals("NONE"))continue;
            if(codec.startsWith("ec-3")||codec.startsWith("eac3")||codec.startsWith("ac-")||codec.startsWith("ac3")||codec.startsWith("ac4")||codec.startsWith("mh"))continue;
            JSONArray urls=manifest.optJSONArray("urls");
            if(urls!=null&&urls.length()>0&&urls.optString(0).startsWith("https://"))return urls.optString(0);
        }
        throw new java.io.IOException("no_stream");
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
            Track t=kind.equals("tidal")?tidalSong(o):kind.equals("jellyfin")?jellyfinSong(o):kind.equals("plex")?plexSong(o):subsonicSong(o);if(t!=null)into.putIfAbsent(t.id,t);}
    }
    /** Every song on the server, a page at a time. */
    static List<Track> songs(Context context,String kind)throws Exception{
        if(WebAccount.is(kind))return WebMusic.songs(context,kind);
        JSONObject c=need(context,kind);LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        if(kind.equals("tidal")){
            for(int start=0;start<MOST;start+=1000){
                JSONArray items=tidal(context,"/users/"+c.getString("user_id")+"/favorites/tracks","&limit=1000&offset="+start+"&order=DATE&orderDirection=DESC").optJSONArray("items");
                gather(items,kind,found);if(items==null||items.length()<1000)break;
            }
            return new ArrayList<>(found.values());
        }
        // Only the libraries the listener chose are read; with none chosen, every one is.
        List<String> only=chosen(context,kind),parts=only.isEmpty()?List.of(""):only;
        if(kind.equals("jellyfin")){
            for(String part:parts)for(int start=0;start<MOST;start+=PAGE){
                JSONArray items=jellyfin(c,"/Users/"+c.getString("user_id")+"/Items?IncludeItemTypes=Audio&Recursive=true&SortBy=SortName&Fields=DateCreated&EnableUserData=false&StartIndex="+start+"&Limit="+PAGE+(part.isEmpty()?"":"&ParentId="+enc(part))).optJSONArray("Items");
                gather(items,kind,found);if(items==null||items.length()<PAGE)break;
            }
        }else if(kind.equals("subsonic")){
            for(String part:parts)for(int start=0;start<MOST;start+=PAGE){
                JSONObject result=subsonic(c,"search3","&query=%22%22&artistCount=0&albumCount=0&songCount="+PAGE+"&songOffset="+start+(part.isEmpty()?"":"&musicFolderId="+enc(part))).optJSONObject("searchResult3");
                JSONArray items=result==null?null:result.optJSONArray("song");
                gather(items,kind,found);if(items==null||items.length()<PAGE)break;
            }
        }else{
            JSONArray sections=plex(c,"/library/sections","").optJSONArray("Directory");
            for(int s=0;sections!=null&&s<sections.length();s++){
                JSONObject section=sections.optJSONObject(s);if(section==null||!section.optString("type").equals("artist"))continue;
                if(!only.isEmpty()&&!only.contains(section.optString("key")))continue;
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
        if(WebAccount.is(kind))return WebMusic.playlists(context,kind);
        JSONObject c=need(context,kind);JSONArray out=new JSONArray();
        if(kind.equals("tidal")){
            for(int start=0;start<5000;start+=50){
                JSONArray items=tidal(context,"/users/"+c.getString("user_id")+"/playlistsAndFavoritePlaylists","&limit=50&offset="+start+"&order=DATE&orderDirection=DESC").optJSONArray("items");
                for(int i=0;items!=null&&i<items.length();i++){JSONObject row=items.optJSONObject(i),o=row==null?null:row.optJSONObject("playlist");if(o==null||o.optString("uuid").isEmpty())continue;
                    String square=o.optString("squareImage"),wide=o.optString("image");
                    String cover=!square.isEmpty()&&!square.equals("null")?tidalImage(square,"640x640"):!wide.isEmpty()&&!wide.equals("null")?tidalImage(wide,"640x428"):"";
                    JSONObject creator=o.optJSONObject("creator");
                    out.put(new JSONObject().put("id",o.optString("uuid")).put("title",o.optString("title")).put("source",kind).put("owner",creator==null||creator.isNull("name")?"":creator.optString("name")).put("artwork",cover.isEmpty()?"":"server:"+kind+":"+cover));}
                if(items==null||items.length()<50)break;
            }
        }else if(kind.equals("jellyfin")){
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
        if(WebAccount.is(kind))return WebMusic.playlist(context,kind,id);
        // An album opens the way a playlist does, its id named with `album:` before it.
        if(id.startsWith("album:"))return albumSongs(context,kind,id.substring(6));
        JSONObject c=need(context,kind);LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        if(kind.equals("tidal")){
            for(int start=0;start<MOST;start+=100){
                JSONArray items=tidal(context,"/playlists/"+enc(id)+"/items","&limit=100&offset="+start).optJSONArray("items");
                gather(items,kind,found);if(items==null||items.length()<100)break;
            }
        }else if(kind.equals("jellyfin"))gather(jellyfin(c,"/Playlists/"+enc(id)+"/Items?UserId="+c.getString("user_id")+"&Fields=DateCreated").optJSONArray("Items"),kind,found);
        else if(kind.equals("subsonic")){JSONObject list=subsonic(c,"getPlaylist","&id="+enc(id)).optJSONObject("playlist");gather(list==null?null:list.optJSONArray("entry"),kind,found);}
        else gather(plex(c,"/playlists/"+enc(id)+"/items","").optJSONArray("Metadata"),kind,found);
        return new ArrayList<>(found.values());
    }

    // ---- Playing and pictures ----------------------------------------------------------------------
    /** Where a song plays from. Jellyfin sends the file as it is when the phone can play it, else as MP3. */
    static String stream(Context context,Track track)throws Exception{
        if(track.source.equals("tidal"))return tidalStream(context,track);
        if(WebAccount.is(track.source))return WebMusic.preview(context,track);
        JSONObject c=need(context,track.source);String url=c.getString("url");
        // The most kilobits a second a server is asked to send: one that can convert a song sends it smaller.
        String asked=YouTubeAudio.quality(context);int most=asked.equals("low")?96:asked.equals("normal")?192:asked.equals("high")?320:0;
        // The listener may name the format instead: the file as it is, or one the server converts every song to.
        String format=format(context);int rate=most>0?most:format.equals("opus")?160:format.equals("aac")?256:320;
        if(track.source.equals("jellyfin")&&format.equals("original"))return url+"/Audio/"+enc(track.id)+"/stream?static=true&api_key="+enc(c.getString("token"));
        if(track.source.equals("jellyfin")&&!format.equals("auto"))return url+"/Audio/"+enc(track.id)+"/stream."+(format.equals("opus")?"ogg":format)+"?audioCodec="+format+"&audioBitRate="+rate*1000+"&api_key="+enc(c.getString("token"));
        if(track.source.equals("subsonic")&&!format.equals("auto"))return url+"/rest/stream.view?id="+enc(track.id)+(format.equals("original")?"&format=raw":"&format="+format+"&maxBitRate="+rate)+"&"+subsonicAuth(c);
        if(track.source.equals("jellyfin"))return url+"/Audio/"+enc(track.id)+"/universal?UserId="+c.getString("user_id")+"&DeviceId="+c.optString("device")
            +"&MaxStreamingBitrate="+(most>0?most*1000:140000000)+"&Container=mp3,aac,m4a%7Caac,m4a%7Calac,flac,ogg,opus,wav&TranscodingContainer=mp3&TranscodingProtocol=http&AudioCodec=mp3&api_key="+enc(c.getString("token"));
        if(track.source.equals("subsonic"))return url+"/rest/stream.view?id="+enc(track.id)+(most>0?"&maxBitRate="+most:"")+"&"+subsonicAuth(c);
        int bar=track.id.indexOf('|');if(bar<0)throw new java.io.IOException("no_part");
        return url+track.id.substring(bar+1)+"?X-Plex-Token="+enc(c.getString("token"));
    }
    /** A picture kept as "server:kind:reference" becomes its address on that server, or null. */
    static String picture(Context context,String kept,int size){
        try{
            String[] parts=kept.split(":",3);if(parts.length<3||parts[2].isEmpty())return null;
            if(parts[1].equals("tidal"))return parts[2].startsWith("https://resources.tidal.com/")?parts[2]:null;
            if(WebAccount.is(parts[1]))return WebMusic.picture(parts[1],parts[2]);
            JSONObject c=config(context,parts[1]);if(c==null)return null;String url=c.getString("url"),ref=parts[2];
            if(parts[1].equals("jellyfin"))return url+"/Items/"+enc(ref)+"/Images/Primary?maxWidth="+size+"&quality=85";
            if(parts[1].equals("subsonic"))return url+"/rest/getCoverArt.view?id="+enc(ref)+"&size="+size+"&"+subsonicAuth(c);
            return url+"/photo/:/transcode?width="+size+"&height="+size+"&minSize=1&upscale=1&url="+enc(ref)+"&X-Plex-Token="+enc(c.getString("token"));
        }catch(Exception e){return null;}
    }

    // ---- Writing back, lyrics and mixes ----------------------------------------------------------------
    // What the listener does in Sonora is told to their own server, as its own apps tell it: a favorite, a song
    // begun and a song heard to its end. The server's lyrics and its mix for a song are read from it too.

    /** One call that changes something on a server, by whatever method the server names for it. */
    private static String send(String method,String url,String body,Map<String,String> headers)throws Exception{
        URI uri=URI.create(url);String scheme=uri.getScheme();
        if(!"https".equals(scheme)&&!"http".equals(scheme))throw new IllegalArgumentException("address");
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setConnectTimeout(12000);connection.setReadTimeout(30000);connection.setRequestMethod(method);
        connection.setRequestProperty("Accept","application/json");connection.setRequestProperty("User-Agent","Sonora (Android)");
        for(var header:headers.entrySet())connection.setRequestProperty(header.getKey(),header.getValue());
        try{
            // A POST or a PUT that says nothing still sends a body, an empty one, which is what servers expect of them.
            if(body!=null||method.equals("POST")||method.equals("PUT")){
                connection.setDoOutput(true);if(body!=null)connection.setRequestProperty("Content-Type","application/json");
                byte[] bytes=(body==null?"":body).getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()){out.write(bytes);}
            }
            int code=connection.getResponseCode();
            if(code==401||code==403)throw new java.io.IOException("rejected");
            if(code>=400)throw new java.io.IOException("HTTP "+code);
            try(InputStream stream=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[16384];int n;
                while(stream!=null&&(n=stream.read(buffer))!=-1){if(bytes.size()+n>4*1024*1024)throw new java.io.IOException("response too large");bytes.write(buffer,0,n);}
                return bytes.toString("UTF-8");
            }
        }finally{connection.disconnect();}
    }
    private static Map<String,String> jellyfinHeaders(JSONObject c)throws Exception{return Map.of("Authorization",jellyfinMark(c.optString("device"),c.getString("token")));}
    private static String plexKey(Track track){int bar=track.id.indexOf('|');return bar<0?track.id:track.id.substring(0,bar);}
    private static String plexUrl(JSONObject c,String path)throws Exception{return c.getString("url")+path+(path.contains("?")?"&":"?")+"X-Plex-Token="+enc(c.getString("token"));}
    private static Map<String,String> plexHeaders(JSONObject c){return Map.of("X-Plex-Client-Identifier",c.optString("client"),"X-Plex-Product","Sonora");}
    /** Whether a source is one of the listener's own servers, which are the ones written back to here. */
    static boolean own(String source){return source.equals("jellyfin")||source.equals("plex")||source.equals("subsonic");}

    /** Makes a song a favorite on its server, or no longer one: a star on Subsonic and Tidal, a favorite on Jellyfin, five stars on Plex. */
    static void favorite(Context context,Track track,boolean on)throws Exception{
        if(track.source.equals("tidal")){tidalFavorite(context,track.id,on);return;}
        JSONObject c=need(context,track.source);
        switch(track.source){
            case "subsonic":subsonic(c,on?"star":"unstar","&id="+enc(track.id));break;
            case "jellyfin":send(on?"POST":"DELETE",c.getString("url")+"/Users/"+c.getString("user_id")+"/FavoriteItems/"+enc(track.id),null,jellyfinHeaders(c));break;
            case "plex":send("PUT",plexUrl(c,"/:/rate?key="+enc(plexKey(track))+"&identifier=com.plexapp.plugins.library&rating="+(on?"10":"-1")),null,plexHeaders(c));break;
        }
    }
    /**
     * Tells a server a song has begun, or was heard to its end. The server counts the play and, where it is set
     * up to, passes it on to Last.fm or ListenBrainz itself: Sonora holds no scrobbling account of its own.
     */
    static void played(Context context,Track track,boolean finished,long length)throws Exception{
        JSONObject c=need(context,track.source);
        switch(track.source){
            case "subsonic":subsonic(c,"scrobble","&id="+enc(track.id)+"&submission="+finished+"&time="+System.currentTimeMillis());break;
            case "jellyfin":{
                JSONObject body=new JSONObject().put("ItemId",track.id).put("PlayMethod","DirectStream");
                if(finished)body.put("PositionTicks",Math.max(0,length)*10000);
                send("POST",c.getString("url")+(finished?"/Sessions/Playing/Stopped":"/Sessions/Playing"),body.toString(),jellyfinHeaders(c));break;
            }
            case "plex":if(finished)send("GET",plexUrl(c,"/:/scrobble?key="+enc(plexKey(track))+"&identifier=com.plexapp.plugins.library"),null,plexHeaders(c));break;
        }
    }

    private static final java.util.regex.Pattern LRC_TIME=java.util.regex.Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    /** Lyrics from text: timed lines when it is LRC, each `[mm:ss.xx]` a line's start, and plain lines otherwise. */
    static JSONObject lrc(String text)throws Exception{
        List<long[]> starts=new ArrayList<>();List<String> timed=new ArrayList<>();JSONArray plain=new JSONArray();
        for(String raw:text.replace("\r","").split("\n")){
            java.util.regex.Matcher at=LRC_TIME.matcher(raw);int end=0;List<Long> times=new ArrayList<>();
            while(at.find()&&at.start()==end){
                String part=at.group(3);long fraction=part==null?0:part.length()==1?Long.parseLong(part)*100:part.length()==2?Long.parseLong(part)*10:Long.parseLong(part);
                times.add(Long.parseLong(at.group(1))*60000+Long.parseLong(at.group(2))*1000+fraction);end=at.end();
            }
            String line=raw.substring(end).trim();
            for(long time:times){starts.add(new long[]{time,timed.size()});timed.add(line);}
            if(times.isEmpty()&&!raw.trim().isEmpty()&&!raw.trim().matches("\\[[a-zA-Z#]+:.*\\]"))plain.put(new JSONObject().put("start",0).put("text",raw.trim()));
        }
        JSONArray lines=new JSONArray();
        if(starts.size()>=2){
            starts.sort((a,b)->Long.compare(a[0],b[0]));
            for(long[] start:starts){String line=timed.get((int)start[1]);if(!line.isEmpty())lines.put(new JSONObject().put("start",start[0]).put("text",line));}
            return new JSONObject().put("synced",true).put("lines",lines);
        }
        return new JSONObject().put("synced",false).put("lines",plain);
    }
    /**
     * A song's lyrics as its server keeps them, timed where the server has them timed. Null when the server has
     * none, or is too old to be asked, so the caller looks elsewhere.
     */
    static JSONObject lyrics(Context context,Track track){
        try{
            JSONObject c=need(context,track.source);
            switch(track.source){
                case "jellyfin":{
                    JSONArray rows=new JSONObject(send("GET",c.getString("url")+"/Audio/"+enc(track.id)+"/Lyrics",null,jellyfinHeaders(c))).optJSONArray("Lyrics");
                    JSONArray lines=new JSONArray();boolean synced=false;
                    for(int i=0;rows!=null&&i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row==null||row.optString("Text").trim().isEmpty())continue;
                        if(row.has("Start"))synced=true;lines.put(new JSONObject().put("start",row.optLong("Start")/10000).put("text",row.optString("Text").trim()));}
                    return lines.length()==0?null:new JSONObject().put("synced",synced).put("lines",lines);
                }
                case "subsonic":{
                    // Navidrome and other newer servers keep timed lyrics; the older call answers the words alone.
                    try{
                        JSONObject list=subsonic(c,"getLyricsBySongId","&id="+enc(track.id)).optJSONObject("lyricsList");JSONArray all=list==null?null:list.optJSONArray("structuredLyrics");
                        JSONObject best=null;for(int i=0;all!=null&&i<all.length();i++){JSONObject one=all.optJSONObject(i);if(one!=null&&(best==null||(one.optBoolean("synced")&&!best.optBoolean("synced"))))best=one;}
                        JSONArray rows=best==null?null:best.optJSONArray("line"),lines=new JSONArray();
                        for(int i=0;rows!=null&&i<rows.length();i++){JSONObject row=rows.optJSONObject(i);if(row!=null&&!row.optString("value").trim().isEmpty())lines.put(new JSONObject().put("start",row.optLong("start")).put("text",row.optString("value").trim()));}
                        if(lines.length()>0)return new JSONObject().put("synced",best.optBoolean("synced")).put("lines",lines);
                    }catch(java.io.IOException older){}
                    JSONObject words=subsonic(c,"getLyrics","&artist="+enc(track.artist)+"&title="+enc(track.title)).optJSONObject("lyrics");
                    String text=words==null?"":words.optString("value");JSONObject read=text.trim().isEmpty()?null:lrc(text);
                    return read==null||read.getJSONArray("lines").length()==0?null:read;
                }
                case "plex":{
                    // Plex keeps lyrics as one more stream of the song's file, beside its sound.
                    JSONObject page=plex(c,"/library/metadata/"+enc(plexKey(track)),"");JSONArray songs=page.optJSONArray("Metadata");JSONObject song=songs==null?null:songs.optJSONObject(0);
                    JSONArray media=song==null?null:song.optJSONArray("Media");
                    for(int m=0;media!=null&&m<media.length();m++){JSONArray parts=media.optJSONObject(m).optJSONArray("Part");
                        for(int p=0;parts!=null&&p<parts.length();p++){JSONArray streams=parts.optJSONObject(p).optJSONArray("Stream");
                            for(int s=0;streams!=null&&s<streams.length();s++){JSONObject stream=streams.optJSONObject(s);String key=stream==null?"":stream.optString("key");
                                if(stream==null||stream.optInt("streamType")!=4||!key.startsWith("/"))continue;
                                JSONObject read=lrc(send("GET",plexUrl(c,key),null,Map.of("X-Plex-Client-Identifier",c.optString("client"),"X-Plex-Product","Sonora","Accept","text/plain")));
                                if(read.getJSONArray("lines").length()>0)return read;}}}
                    return null;
                }
            }
        }catch(Exception e){android.util.Log.w("Sonora","server lyrics "+e.getClass().getSimpleName());}
        return null;
    }
    /** More songs like one of a Jellyfin server's, as the server's own Instant Mix picks them. */
    static List<Track> mix(Context context,Track track)throws Exception{
        JSONObject c=need(context,"jellyfin");Map<String,Track> found=new LinkedHashMap<>();
        gather(jellyfin(c,"/Items/"+enc(track.id)+"/InstantMix?UserId="+c.getString("user_id")+"&Limit=30&Fields=DateCreated").optJSONArray("Items"),"jellyfin",found);
        found.remove(track.id);return new ArrayList<>(found.values());
    }

    // ---- Playlists, made and changed -------------------------------------------------------------------
    private static String plexItem(JSONObject c,Track track)throws Exception{
        String machine=plex(c,"/","").optString("machineIdentifier");if(machine.isEmpty())throw new java.io.IOException("no_machine");
        return "server://"+machine+"/com.plexapp.plugins.library/library/metadata/"+plexKey(track);
    }
    // ---- Tidal's playlists --------------------------------------------------------------------------
    /**
     * One call about a playlist on Tidal, answered with what it said and the ETag it named. A write carries the
     * ETag the playlist was last read with, which Tidal wants back before it changes anything; a playlist that
     * changed since answers 412, which is told apart here as "stale".
     */
    private static String[] tidalCall(Context context,String method,String url,String form,String document,String etag)throws Exception{
        String refusedToken=null;
        while(true){
            JSONObject c=need(context,"tidal");String token=tidalToken(context,refusedToken);
            HttpURLConnection connection=(HttpURLConnection)URI.create(url+(url.indexOf('?')<0?"?":"&")+"countryCode="+enc(c.optString("country","US"))).toURL().openConnection();
            connection.setConnectTimeout(12000);connection.setReadTimeout(30000);
            try{
                connection.setRequestMethod(method);
                connection.setRequestProperty("Authorization","Bearer "+token);connection.setRequestProperty("x-tidal-client-version",TIDAL_VERSION);
                if(document==null)connection.setRequestProperty("Accept","application/json");
                if(etag!=null)connection.setRequestProperty("If-None-Match",etag);
                String body=form!=null?form:document;
                if(body!=null||method.equals("POST")){
                    connection.setDoOutput(true);connection.setRequestProperty("Content-Type",document!=null?"application/vnd.api+json":"application/x-www-form-urlencoded");
                    byte[] bytes=(body==null?"":body).getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);
                    try(var out=connection.getOutputStream()){out.write(bytes);}
                }
                int code=connection.getResponseCode();String tag=connection.getHeaderField("ETag");ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                try(InputStream stream=code>=400?connection.getErrorStream():connection.getInputStream()){
                    byte[] buffer=new byte[16384];int n;
                    while(stream!=null&&(n=stream.read(buffer))!=-1){if(bytes.size()+n>8*1024*1024)throw new java.io.IOException("response too large");bytes.write(buffer,0,n);}
                }
                if(code<400)return new String[]{bytes.toString("UTF-8"),tag==null?"":tag};
                // A refusal renews the token once, as a read does.
                if(code==401&&refusedToken==null){refusedToken=token;continue;}
                if(code==412)throw new java.io.IOException("stale");
                throw new java.io.IOException(code==401||code==403?"rejected":"HTTP "+code);
            }finally{connection.disconnect();}
        }
    }
    private interface TidalWrite{void run()throws Exception;}
    /**
     * Runs one write to a playlist, again after a growing wait while Tidal finds the playlist stale: changed in
     * between, made a moment ago, or written to a moment ago, since for a little while after a change Tidal's
     * reads all answer from before it. Each run reads the playlist afresh. The last run's failure is the edit's.
     */
    private static void tidalEdit(TidalWrite write)throws Exception{
        for(int attempt=1;;attempt++){
            try{write.run();return;}
            catch(java.io.IOException e){if(attempt>=3||!"stale".equals(e.getMessage()))throw e;Thread.sleep(1000L*attempt);}
        }
    }
    /** The playlist as it stands, with the ETag every write to it has to carry. A playlist made a moment ago can be missing for a moment, so a failed read counts as stale; only a refused sign-in is told as it is. */
    private static String[] tidalPlaylist(Context context,String id)throws Exception{
        String[] answer;
        try{answer=tidalCall(context,"GET",TIDAL_API+"/playlists/"+enc(id),null,null,null);}
        catch(java.io.IOException e){if("rejected".equals(e.getMessage()))throw e;throw new java.io.IOException("stale");}
        if(answer[1].isEmpty())throw new java.io.IOException("no_etag");
        return answer;
    }
    private static String tidalCreate(Context context,String name)throws Exception{
        String id=new JSONObject(tidalCall(context,"POST",TIDAL_API+"/users/"+enc(need(context,"tidal").getString("user_id"))+"/playlists","title="+enc(name)+"&description=",null,null)[0]).optString("uuid");
        if(id.isEmpty())throw new java.io.IOException("not_made");
        return id;
    }
    /** Puts a song in a playlist. One it already holds is left as it is, as on the other services. */
    private static void tidalAdd(Context context,String id,String song)throws Exception{
        String form="trackIds="+enc(song)+"&onDupes=SKIP&onArtifactNotFound=SKIP";
        tidalEdit(()->tidalCall(context,"POST",TIDAL_API+"/playlists/"+enc(id)+"/items",form,null,tidalPlaylist(context,id)[1]));
    }
    /**
     * Takes every copy of a song out of a playlist, naming each by the id of its row rather than its place, as the
     * desktop does: Tidal applies a change a moment after answering for it, so a place read just after an edit can
     * name whatever song has moved into it. A song the listing does not show is taken for a stale listing.
     */
    private static void tidalRemove(Context context,String id,String song)throws Exception{
        tidalEdit(()->{
            JSONArray data=new JSONArray();
            for(int start=0;start<MOST;start+=100){
                JSONArray items=tidal(context,"/playlists/"+enc(id)+"/items","&limit=100&offset="+start).optJSONArray("items");
                for(int i=0;items!=null&&i<items.length();i++){
                    JSONObject row=items.optJSONObject(i),o=row==null?null:row.optJSONObject("item");if(o==null)o=row;
                    if(o!=null&&song.equals(String.valueOf(o.optLong("id")))&&!o.optString("itemUuid").isEmpty())
                        data.put(new JSONObject().put("id",song).put("type","tracks").put("meta",new JSONObject().put("itemId",o.optString("itemUuid"))));
                }
                if(items==null||items.length()<100)break;
            }
            if(data.length()==0)throw new java.io.IOException("stale");
            tidalCall(context,"DELETE","https://openapi.tidal.com/v2/playlists/"+enc(id)+"/relationships/items",null,new JSONObject().put("data",data).toString(),null);
        });
    }
    /** Sends the playlist's description back beside the new title, since Tidal may clear a description an edit leaves out. */
    private static void tidalRename(Context context,String id,String name)throws Exception{
        tidalEdit(()->{
            String[] now=tidalPlaylist(context,id);JSONObject o=new JSONObject(now[0]);String about=o.isNull("description")?"":o.optString("description");
            tidalCall(context,"POST",TIDAL_API+"/playlists/"+enc(id),"title="+enc(name)+"&description="+enc(about),null,now[1]);
        });
    }
    private static void tidalDelete(Context context,String id)throws Exception{
        tidalEdit(()->tidalCall(context,"DELETE",TIDAL_API+"/playlists/"+enc(id),null,null,tidalPlaylist(context,id)[1]));
    }
    static JSONObject createPlaylist(Context context,String kind,String name,Track first)throws Exception{
        if(WebAccount.is(kind))return WebMusic.createPlaylist(context,kind,name,first);
        JSONObject c=need(context,kind);String id="";
        switch(kind){
            case "tidal":{id=tidalCreate(context,name);if(first!=null)tidalAdd(context,id,first.id);break;}
            case "subsonic":{
                JSONObject made=subsonic(c,"createPlaylist","&name="+enc(name)+(first==null?"":"&songId="+enc(first.id))).optJSONObject("playlist");id=made==null?"":made.optString("id");
                // An older server makes the playlist and says nothing of it: it is looked for by its name.
                if(id.isEmpty()){JSONObject lists=subsonic(c,"getPlaylists","").optJSONObject("playlists");JSONArray items=lists==null?null:lists.optJSONArray("playlist");
                    for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o!=null&&name.equals(o.optString("name")))id=o.optString("id");}}
                break;
            }
            case "jellyfin":{
                JSONArray ids=new JSONArray();if(first!=null)ids.put(first.id);
                id=new JSONObject(send("POST",c.getString("url")+"/Playlists",new JSONObject().put("Name",name).put("UserId",c.getString("user_id")).put("MediaType","Audio").put("Ids",ids).toString(),jellyfinHeaders(c))).optString("Id");
                break;
            }
            case "plex":{
                if(first==null)throw new java.io.IOException("needs_song");
                JSONObject page=new JSONObject(send("POST",plexUrl(c,"/playlists?type=audio&smart=0&title="+enc(name)+"&uri="+enc(plexItem(c,first))),null,plexHeaders(c))).optJSONObject("MediaContainer");
                JSONArray made=page==null?null:page.optJSONArray("Metadata");id=made==null||made.optJSONObject(0)==null?"":made.optJSONObject(0).optString("ratingKey");
                break;
            }
            default:throw new java.io.IOException("not_editable");
        }
        if(id.isEmpty())throw new java.io.IOException("not_made");
        return new JSONObject().put("id",id).put("title",name).put("source",kind).put("owner","").put("artwork","");
    }
    static void playlistAdd(Context context,String kind,String id,Track track)throws Exception{
        if(WebAccount.is(kind)){WebMusic.playlistAdd(context,kind,id,track);return;}
        JSONObject c=need(context,kind);
        switch(kind){
            case "tidal":tidalAdd(context,id,track.id);break;
            case "subsonic":subsonic(c,"updatePlaylist","&playlistId="+enc(id)+"&songIdToAdd="+enc(track.id));break;
            case "jellyfin":send("POST",c.getString("url")+"/Playlists/"+enc(id)+"/Items?Ids="+enc(track.id)+"&UserId="+c.getString("user_id"),null,jellyfinHeaders(c));break;
            case "plex":send("PUT",plexUrl(c,"/playlists/"+enc(id)+"/items?uri="+enc(plexItem(c,track))),null,plexHeaders(c));break;
            default:throw new java.io.IOException("not_editable");
        }
    }
    /** Takes a song out of a playlist: the first place it holds in it, found by reading the playlist as it stands now. */
    static void playlistRemove(Context context,String kind,String id,Track track)throws Exception{
        if(WebAccount.is(kind)){WebMusic.playlistRemove(context,kind,id,track);return;}
        JSONObject c=need(context,kind);
        switch(kind){
            case "tidal":tidalRemove(context,id,track.id);return;
            case "subsonic":{
                JSONObject list=subsonic(c,"getPlaylist","&id="+enc(id)).optJSONObject("playlist");JSONArray rows=list==null?null:list.optJSONArray("entry");
                for(int i=0;rows!=null&&i<rows.length();i++)if(track.id.equals(rows.optJSONObject(i).optString("id"))){subsonic(c,"updatePlaylist","&playlistId="+enc(id)+"&songIndexToRemove="+i);return;}
                break;
            }
            case "jellyfin":{
                JSONArray rows=jellyfin(c,"/Playlists/"+enc(id)+"/Items?UserId="+c.getString("user_id")).optJSONArray("Items");
                for(int i=0;rows!=null&&i<rows.length();i++){JSONObject row=rows.optJSONObject(i);
                    if(row!=null&&track.id.equals(row.optString("Id"))&&!row.optString("PlaylistItemId").isEmpty()){send("DELETE",c.getString("url")+"/Playlists/"+enc(id)+"/Items?EntryIds="+enc(row.optString("PlaylistItemId")),null,jellyfinHeaders(c));return;}}
                break;
            }
            case "plex":{
                JSONArray rows=plex(c,"/playlists/"+enc(id)+"/items","").optJSONArray("Metadata");String key=plexKey(track);
                for(int i=0;rows!=null&&i<rows.length();i++){JSONObject row=rows.optJSONObject(i);
                    if(row!=null&&key.equals(row.optString("ratingKey"))&&!row.optString("playlistItemID").isEmpty()){send("DELETE",plexUrl(c,"/playlists/"+enc(id)+"/items/"+enc(row.optString("playlistItemID"))),null,plexHeaders(c));return;}}
                break;
            }
            default:throw new java.io.IOException("not_editable");
        }
        throw new java.io.IOException("not_in_playlist");
    }
    static void playlistRename(Context context,String kind,String id,String name)throws Exception{
        if(WebAccount.is(kind)){WebMusic.playlistRename(context,kind,id,name);return;}
        JSONObject c=need(context,kind);
        switch(kind){
            case "tidal":tidalRename(context,id,name);break;
            case "subsonic":subsonic(c,"updatePlaylist","&playlistId="+enc(id)+"&name="+enc(name));break;
            // Jellyfin 10.9 and later; an older server answers that it knows no such call.
            case "jellyfin":send("POST",c.getString("url")+"/Playlists/"+enc(id),new JSONObject().put("Name",name).toString(),jellyfinHeaders(c));break;
            case "plex":send("PUT",plexUrl(c,"/playlists/"+enc(id)+"?title="+enc(name)),null,plexHeaders(c));break;
            default:throw new java.io.IOException("not_editable");
        }
    }
    static void playlistDelete(Context context,String kind,String id)throws Exception{
        if(WebAccount.is(kind)){WebMusic.playlistDelete(context,kind,id);return;}
        JSONObject c=need(context,kind);
        switch(kind){
            case "tidal":tidalDelete(context,id);break;
            case "subsonic":subsonic(c,"deletePlaylist","&id="+enc(id));break;
            case "jellyfin":send("DELETE",c.getString("url")+"/Items/"+enc(id),null,jellyfinHeaders(c));break;
            case "plex":send("DELETE",plexUrl(c,"/playlists/"+enc(id)),null,plexHeaders(c));break;
            default:throw new java.io.IOException("not_editable");
        }
    }

    // ---- Libraries, formats, stations and links -------------------------------------------------------
    /** The format a Jellyfin or Subsonic server is asked to send songs in: "auto", "original", "mp3", "aac" or "opus". */
    static String format(Context context){
        String asked=context.getSharedPreferences("view",0).getString("server_format","auto");
        return List.of("auto","original","mp3","aac","opus").contains(asked)?asked:"auto";
    }
    /** A server's music libraries, each with its `id` and `name`. */
    static JSONArray libraries(Context context,String kind)throws Exception{
        JSONObject c=need(context,kind);JSONArray out=new JSONArray();
        if(kind.equals("jellyfin")){
            JSONArray items=jellyfin(c,"/Users/"+c.getString("user_id")+"/Views").optJSONArray("Items");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o!=null&&o.optString("CollectionType").equals("music"))out.put(new JSONObject().put("id",o.optString("Id")).put("name",o.optString("Name")));}
        }else if(kind.equals("subsonic")){
            JSONObject folders=subsonic(c,"getMusicFolders","").optJSONObject("musicFolders");JSONArray items=folders==null?null:folders.optJSONArray("musicFolder");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o!=null&&!o.optString("id").isEmpty())out.put(new JSONObject().put("id",o.optString("id")).put("name",o.optString("name")));}
        }else{
            JSONArray items=plex(c,"/library/sections","").optJSONArray("Directory");
            for(int i=0;items!=null&&i<items.length();i++){JSONObject o=items.optJSONObject(i);if(o!=null&&o.optString("type").equals("artist"))out.put(new JSONObject().put("id",o.optString("key")).put("name",o.optString("title")));}
        }
        return out;
    }
    /** The libraries the listener chose to read from a server; none chosen means every one. */
    static List<String> chosen(Context context,String kind){
        List<String> out=new ArrayList<>();JSONObject c=config(context,kind);JSONArray ids=c==null?null:c.optJSONArray("libraries");
        for(int i=0;ids!=null&&i<ids.length();i++)if(!ids.optString(i).isEmpty())out.add(ids.optString(i));
        return out;
    }
    static synchronized void choose(Context context,String kind,List<String> ids)throws Exception{
        JSONObject c=need(context,kind);c.put("libraries",new JSONArray(ids));keep(context,kind,c);
    }
    /** The internet radio stations a Subsonic server lists, each a song that plays from its address. */
    static List<Track> stations(Context context)throws Exception{
        List<Track> out=new ArrayList<>();JSONObject c=config(context,"subsonic");if(c==null)return out;
        JSONObject all=subsonic(c,"getInternetRadioStations","").optJSONObject("internetRadioStations");JSONArray items=all==null?null:all.optJSONArray("internetRadioStation");
        for(int i=0;items!=null&&i<items.length();i++){
            JSONObject o=items.optJSONObject(i);String address=o==null?null:Radio.address(o.optString("streamUrl"));
            if(address!=null)out.add(Radio.station(o.optString("name"),address));
        }
        return out;
    }
    /** A link anyone can open to a song on a Subsonic server, made by the server when it lets songs be shared. */
    static String share(Context context,Track track)throws Exception{
        JSONObject c=need(context,"subsonic");JSONObject shares=subsonic(c,"createShare","&id="+enc(track.id)).optJSONObject("shares");
        JSONObject made=shares==null?null:shares.optJSONArray("share")==null?null:shares.optJSONArray("share").optJSONObject(0);
        String link=made==null?"":made.optString("url");if(link.isEmpty())throw new java.io.IOException("no_share");
        return link;
    }

    // ---- Plex, signed in at plex.tv ----------------------------------------------------------------
    private static Map<String,String> plexId(String client){return Map.of("X-Plex-Client-Identifier",client,"X-Plex-Product","Sonora");}
    /** Asks plex.tv for a code this phone is approved with in the browser; no password is typed in Sonora. */
    static JSONObject plexBegin()throws Exception{
        String client=random();JSONObject pin=new JSONObject(request("https://plex.tv/api/v2/pins?strong=true","","application/x-www-form-urlencoded",plexId(client)));
        if(pin.optString("code").isEmpty()||pin.optLong("id")<=0)throw new java.io.IOException("plex_pin");
        return new JSONObject().put("id",pin.optLong("id")).put("code",pin.optString("code")).put("client",client).put("expires",pin.optInt("expiresIn",900));
    }
    /** Where the code is approved, with the code already filled in. */
    static String plexLink(JSONObject pin)throws Exception{
        return "https://app.plex.tv/auth#?clientID="+enc(pin.optString("client"))+"&code="+enc(pin.optString("code"))+"&context%5Bdevice%5D%5Bproduct%5D=Sonora";
    }
    /**
     * Waits until the code is approved, then names the account's servers: each with its `name`, the `token` it
     * takes and the `uris` it may be reached at, those that go through Plex's relay last. Throws "cancelled" or
     * "expired".
     */
    static JSONArray plexFinish(JSONObject pin,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        long until=System.currentTimeMillis()+Math.min(1800,Math.max(60,pin.optInt("expires",900)))*1000L;String token="";
        while(token.isEmpty()){
            if(cancelled.get())throw new java.io.IOException("cancelled");
            if(System.currentTimeMillis()>until)throw new java.io.IOException("expired");
            Thread.sleep(2000);
            try{JSONObject now=new JSONObject(request("https://plex.tv/api/v2/pins/"+pin.optLong("id"),null,null,plexId(pin.optString("client"))));token=now.isNull("authToken")?"":now.optString("authToken");}
            catch(java.io.IOException e){if("HTTP 404".equals(e.getMessage()))throw new java.io.IOException("expired");}
        }
        Map<String,String> headers=new HashMap<>(plexId(pin.optString("client")));headers.put("X-Plex-Token",token);
        JSONArray found=new JSONArray(request("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1",null,null,headers)),servers=new JSONArray();
        for(int i=0;i<found.length();i++){
            JSONObject r=found.optJSONObject(i);if(r==null||!(","+r.optString("provides")+",").contains(",server,"))continue;
            JSONArray connections=r.optJSONArray("connections");List<String> direct=new ArrayList<>(),relayed=new ArrayList<>();
            for(int n=0;connections!=null&&n<connections.length();n++){JSONObject one=connections.optJSONObject(n);if(one==null||one.optString("uri").isEmpty())continue;(one.optBoolean("relay")?relayed:direct).add(one.optString("uri"));}
            direct.addAll(relayed);String own=r.optString("accessToken");
            servers.put(new JSONObject().put("name",r.optString("name")).put("token",own.isEmpty()?token:own).put("uris",new JSONArray(direct)).put("client",pin.optString("client")));
        }
        return servers;
    }
    /** Keeps the first of a found server's addresses that answers. Throws "unreachable" when none does. */
    static void plexUse(Context context,JSONObject server)throws Exception{
        JSONArray uris=server.optJSONArray("uris");
        for(int i=0;uris!=null&&i<uris.length();i++){
            JSONObject config=new JSONObject().put("url",uris.optString(i)).put("user",server.optString("name")).put("token",server.optString("token")).put("client",server.optString("client"));
            try{plex(config,"/library/sections","");keep(context,"plex",config);return;}catch(Exception next){}
        }
        throw new java.io.IOException("unreachable");
    }

    // ---- Albums and artists ------------------------------------------------------------------------
    private static JSONObject head(JSONArray rows){return rows==null?null:rows.optJSONObject(0);}
    /** The album a song is on and its first artist, asked of the server since a kept song holds neither id. */
    static Catalog.Ref about(Context context,Track track)throws Exception{
        String kind=track.source;JSONObject c=need(context,kind);Catalog.Ref ref=new Catalog.Ref();
        switch(kind){
            case "tidal":{
                JSONObject o=tidal(context,"/tracks/"+enc(track.id),""),album=o.optJSONObject("album"),artist=head(o.optJSONArray("artists"));if(artist==null)artist=o.optJSONObject("artist");
                if(album!=null&&album.optLong("id")>0){ref.album="album:"+album.optLong("id");ref.albumTitle=album.optString("title");String cover=album.isNull("cover")?"":album.optString("cover");ref.albumArt=cover.isEmpty()?"":"server:tidal:"+tidalImage(cover,"640x640");}
                if(artist!=null&&artist.optLong("id")>0){ref.artist=String.valueOf(artist.optLong("id"));ref.artistName=artist.optString("name");}
                break;
            }
            case "jellyfin":{
                JSONObject o=jellyfin(c,"/Users/"+c.getString("user_id")+"/Items/"+enc(track.id));
                if(!o.optString("AlbumId").isEmpty()){ref.album="album:"+o.optString("AlbumId");ref.albumTitle=o.optString("Album");ref.albumArt=o.optString("AlbumPrimaryImageTag").isEmpty()?"":"server:jellyfin:"+o.optString("AlbumId");}
                JSONObject artist=head(o.optJSONArray("ArtistItems"));if(artist==null)artist=head(o.optJSONArray("AlbumArtists"));
                if(artist!=null){ref.artist=artist.optString("Id");ref.artistName=artist.optString("Name");}
                break;
            }
            case "subsonic":{
                JSONObject o=subsonic(c,"getSong","&id="+enc(track.id)).optJSONObject("song");if(o==null)break;
                if(!o.optString("albumId").isEmpty()){ref.album="album:"+o.optString("albumId");ref.albumTitle=o.optString("album");ref.albumArt=o.optString("coverArt").isEmpty()?"":"server:subsonic:"+o.optString("coverArt");}
                ref.artist=o.optString("artistId");ref.artistName=o.optString("artist");
                break;
            }
            case "plex":{
                JSONObject o=head(plex(c,"/library/metadata/"+enc(plexKey(track)),"").optJSONArray("Metadata"));if(o==null)break;
                if(!o.optString("parentRatingKey").isEmpty()){ref.album="album:"+o.optString("parentRatingKey");ref.albumTitle=o.optString("parentTitle");ref.albumArt=o.optString("parentThumb").isEmpty()?"":"server:plex:"+o.optString("parentThumb");}
                ref.artist=o.optString("grandparentRatingKey");ref.artistName=o.optString("grandparentTitle");
                break;
            }
            default:throw new java.io.IOException("no_catalog");
        }
        return ref;
    }
    /** An album's songs in its own order. */
    private static List<Track> albumSongs(Context context,String kind,String id)throws Exception{
        JSONObject c=need(context,kind);LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        switch(kind){
            case "tidal":gather(tidal(context,"/albums/"+enc(id)+"/tracks","&limit=100").optJSONArray("items"),kind,found);break;
            case "jellyfin":gather(jellyfin(c,"/Users/"+c.getString("user_id")+"/Items?ParentId="+enc(id)+"&IncludeItemTypes=Audio&Recursive=true&SortBy=ParentIndexNumber,IndexNumber,SortName&Fields=DateCreated").optJSONArray("Items"),kind,found);break;
            case "subsonic":{JSONObject album=subsonic(c,"getAlbum","&id="+enc(id)).optJSONObject("album");gather(album==null?null:album.optJSONArray("song"),kind,found);break;}
            case "plex":gather(plex(c,"/library/metadata/"+enc(id)+"/children","").optJSONArray("Metadata"),kind,found);break;
            default:throw new java.io.IOException("no_catalog");
        }
        return new ArrayList<>(found.values());
    }
    /** An artist's page: the songs most played, where the server keeps count, and every album. */
    static Catalog.Page artist(Context context,String kind,String id,String name)throws Exception{
        JSONObject c=need(context,kind);Catalog.Page page=new Catalog.Page();page.name=name;LinkedHashMap<String,Track> found=new LinkedHashMap<>();
        if(id.isEmpty())throw new java.io.IOException("artist_id");
        switch(kind){
            case "tidal":{
                JSONObject o=tidal(context,"/artists/"+enc(id),"");if(!o.optString("name").isEmpty())page.name=o.optString("name");
                String picture=o.isNull("picture")?"":o.optString("picture");page.artwork=picture.isEmpty()?"":"server:tidal:"+tidalImage(picture,"750x750");
                gather(tidal(context,"/artists/"+enc(id)+"/toptracks","&limit=30").optJSONArray("items"),kind,found);
                JSONArray albums=tidal(context,"/artists/"+enc(id)+"/albums","&limit=50").optJSONArray("items");
                for(int i=0;albums!=null&&i<albums.length();i++){JSONObject a=albums.optJSONObject(i);if(a==null||a.optLong("id")<=0)continue;String cover=a.isNull("cover")?"":a.optString("cover");
                    page.albums.put(Catalog.card(kind,"album:"+a.optLong("id"),a.optString("title"),Catalog.year(a.optString("releaseDate")),cover.isEmpty()?"":"server:tidal:"+tidalImage(cover,"640x640")));}
                break;
            }
            case "jellyfin":{
                String user=c.getString("user_id");page.artwork="server:jellyfin:"+id;
                gather(jellyfin(c,"/Users/"+user+"/Items?ArtistIds="+enc(id)+"&IncludeItemTypes=Audio&Recursive=true&SortBy=PlayCount,SortName&SortOrder=Descending&Limit=50&Fields=DateCreated").optJSONArray("Items"),kind,found);
                JSONArray albums=jellyfin(c,"/Users/"+user+"/Items?AlbumArtistIds="+enc(id)+"&IncludeItemTypes=MusicAlbum&Recursive=true&SortBy=ProductionYear,SortName&SortOrder=Descending").optJSONArray("Items");
                for(int i=0;albums!=null&&i<albums.length();i++){JSONObject a=albums.optJSONObject(i);if(a==null||a.optString("Id").isEmpty())continue;
                    boolean cover=a.optJSONObject("ImageTags")!=null&&a.optJSONObject("ImageTags").has("Primary");
                    page.albums.put(Catalog.card(kind,"album:"+a.optString("Id"),a.optString("Name"),a.optInt("ProductionYear")>0?String.valueOf(a.optInt("ProductionYear")):"",cover?"server:jellyfin:"+a.optString("Id"):""));}
                break;
            }
            case "subsonic":{
                JSONObject o=subsonic(c,"getArtist","&id="+enc(id)).optJSONObject("artist");JSONArray albums=o==null?null:o.optJSONArray("album");
                if(o!=null){if(!o.optString("name").isEmpty())page.name=o.optString("name");page.artwork=o.optString("coverArt").isEmpty()?"":"server:subsonic:"+o.optString("coverArt");}
                for(int i=0;albums!=null&&i<albums.length();i++){JSONObject a=albums.optJSONObject(i);if(a==null||a.optString("id").isEmpty())continue;
                    page.albums.put(Catalog.card(kind,"album:"+a.optString("id"),a.optString("name"),a.optInt("year")>0?String.valueOf(a.optInt("year")):"",a.optString("coverArt").isEmpty()?"":"server:subsonic:"+a.optString("coverArt")));}
                try{JSONObject top=subsonic(c,"getTopSongs","&artist="+enc(page.name)+"&count=30").optJSONObject("topSongs");gather(top==null?null:top.optJSONArray("song"),kind,found);}catch(Exception unranked){}
                // A server with no chart to go by answers nothing: the first albums' songs are listed instead.
                boolean unranked=found.isEmpty();
                for(int i=0;unranked&&albums!=null&&i<albums.length()&&i<6&&found.size()<80;i++){JSONObject a=albums.optJSONObject(i);if(a==null||a.optString("id").isEmpty())continue;
                    JSONObject album=subsonic(c,"getAlbum","&id="+enc(a.optString("id"))).optJSONObject("album");gather(album==null?null:album.optJSONArray("song"),kind,found);}
                break;
            }
            case "plex":{
                JSONObject o=head(plex(c,"/library/metadata/"+enc(id),"").optJSONArray("Metadata"));
                if(o!=null){if(!o.optString("title").isEmpty())page.name=o.optString("title");page.artwork=o.optString("thumb").isEmpty()?"":"server:plex:"+o.optString("thumb");}
                JSONArray albums=plex(c,"/library/metadata/"+enc(id)+"/children","").optJSONArray("Metadata");
                for(int i=0;albums!=null&&i<albums.length();i++){JSONObject a=albums.optJSONObject(i);if(a==null||a.optString("ratingKey").isEmpty()||!a.optString("type","album").equals("album"))continue;
                    page.albums.put(Catalog.card(kind,"album:"+a.optString("ratingKey"),a.optString("title"),a.optInt("year")>0?String.valueOf(a.optInt("year")):"",a.optString("thumb").isEmpty()?"":"server:plex:"+a.optString("thumb")));}
                JSONArray leaves=plex(c,"/library/metadata/"+enc(id)+"/allLeaves","").optJSONArray("Metadata");List<JSONObject> rows=new ArrayList<>();
                for(int i=0;leaves!=null&&i<leaves.length();i++){JSONObject row=leaves.optJSONObject(i);if(row!=null)rows.add(row);}
                rows.sort(java.util.Comparator.comparingInt((JSONObject row)->-row.optInt("viewCount")));
                JSONArray most=new JSONArray();for(int i=0;i<rows.size()&&i<60;i++)most.put(rows.get(i));
                gather(most,kind,found);
                break;
            }
            default:throw new java.io.IOException("no_catalog");
        }
        page.songs.addAll(found.values());return page;
    }
}
