package org.sonora.personal;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/** Imports document references with persisted access; audio is not copied or deleted. */
final class Library {
    private final Context context;
    Library(Context context) { this.context=context.getApplicationContext(); watch(this.context); }
    /**
     * What was last read of the stores, kept until one of them changes: the window asks for the whole library
     * many times while it draws a page, and reading it meant parsing every song again each time. A caller gets a
     * list of its own, so it may sort or cut it; the songs in it are shared and are not changed after they are read.
     */
    private static volatile List<Track> keptLocal,keptAll,keptHistory,keptFavorites;
    /** The synced songs of each service as last read. */
    private static final Map<String,List<Track>> keptSynced=new java.util.concurrent.ConcurrentHashMap<>();
    /** One listener a store, held here because the stores themselves only hold them weakly. */
    private static android.content.SharedPreferences.OnSharedPreferenceChangeListener[] watchers;
    // Each store forgets only what was read of it, and the whole library, which is put together again from what
    // is still kept of the others. A song that starts changes the history alone, and must not cost a parse of
    // every service's library the next time a page is drawn.
    private static void forgetLocal(){keptLocal=null;keptAll=null;}
    private static void forgetSynced(){keptSynced.clear();keptAll=null;}
    private static void forgetFavorites(){keptFavorites=null;keptAll=null;}
    private static void forgetHistory(){keptHistory=null;}
    private static synchronized void watch(Context context){
        if(watchers!=null)return;
        watchers=new android.content.SharedPreferences.OnSharedPreferenceChangeListener[]{(prefs,key)->forgetLocal(),(prefs,key)->forgetSynced(),(prefs,key)->forgetFavorites(),(prefs,key)->forgetHistory()};
        String[] names={"library","synced_library","favorites","history"};
        for(int i=0;i<names.length;i++)context.getSharedPreferences(names[i],0).registerOnSharedPreferenceChangeListener(watchers[i]);
    }
    synchronized List<Track> read() {
        List<Track> kept=keptLocal;if(kept!=null)return new ArrayList<>(kept);
        ArrayList<Track> tracks=new ArrayList<>();
        try { JSONArray a=new JSONArray(context.getSharedPreferences("library",0).getString("tracks","[]"));
            for(int i=0;i<a.length();i++) tracks.add(Track.from(a.getJSONObject(i)));
        } catch(Exception ignored) { }
        keptLocal=tracks;return new ArrayList<>(tracks);
    }
    synchronized void save(List<Track> tracks) {
        // A song taken out of the library leaves the recently played list, the favorites and the queue with it.
        java.util.Set<String> gone=new java.util.HashSet<>();for(Track t:read())gone.add(t.id);for(Track t:tracks)gone.remove(t.id);
        JSONArray a=new JSONArray(); for(Track t:tracks) a.put(t.json());
        forgetLocal();context.getSharedPreferences("library",0).edit().putString("tracks",a.toString()).apply();
        dropGone(gone);
    }
    /** Takes the phone's own songs named by `gone` out of the recently played list, the favorites and the queue, so
     *  they are not played again, and says whether the lists held any. */
    private synchronized boolean dropGone(java.util.Set<String> gone){
        if(gone.isEmpty())return false;
        boolean changed=false;
        List<Track> tracks=history("all");
        if(tracks.removeIf(t->t.source.equals("local")&&gone.contains(t.id))){
            JSONArray a=new JSONArray();for(Track t:tracks)a.put(t.json());
            forgetHistory();context.getSharedPreferences("history",0).edit().putString("all",a.toString()).apply();changed=true;
        }
        var favorites=context.getSharedPreferences("favorites",0);var edit=favorites.edit();boolean kept=false;
        for(String id:gone)if(favorites.contains("local:"+id)){edit.remove("local:"+id);kept=true;}
        if(kept){forgetFavorites();edit.apply();changed=true;}
        if(changed)SonoraWidget.refresh(context);
        PlaybackService.forget(gone);
        return changed;
    }
    /**
     * Takes out of the recently played list, the favorites and the queue the phone's own songs whose files are no
     * longer there, deleted outside Sonora, and says whether any were. It opens each file, so it is for a background thread.
     */
    boolean clearMissing(){
        java.util.Set<String> gone=new java.util.HashSet<>();
        java.util.Set<String> asked=new java.util.HashSet<>();
        List<Track> held=history("all");held.addAll(favorites("local"));
        try{held.addAll(PlaybackService.queue());}catch(RuntimeException ignored){} // The queue changed while it was read: next time.
        for(Track t:held)if(t.source.equals("local")&&asked.add(t.id)&&missing(t.id))gone.add(t.id);
        return dropGone(gone);
    }
    /** Whether the file is known to be gone. One that cannot be asked about, for want of a permission, counts as there. */
    private boolean missing(String id){
        if(id.startsWith("content://media/")&&context.checkSelfPermission(android.os.Build.VERSION.SDK_INT>=33?android.Manifest.permission.READ_MEDIA_AUDIO:android.Manifest.permission.READ_EXTERNAL_STORAGE)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return false;
        try(android.content.res.AssetFileDescriptor file=context.getContentResolver().openAssetFileDescriptor(Uri.parse(id),"r")){return false;}
        catch(java.io.FileNotFoundException e){return true;}
        catch(Exception e){return false;}
    }
    synchronized void add(List<Track> added) {
        LinkedHashMap<String,Track> all=new LinkedHashMap<>();
        for(Track t:read()) all.put(t.id,t);
        // A song whose title the listener set, in a file that could not be written, keeps it when the phone is read again.
        var own=context.getSharedPreferences("local_tags",0);
        for(Track t:added){
            Track put=t;String set=own.getString(t.id,null);
            if(set!=null)try{Track o=Track.from(new org.json.JSONObject(set));put=new Track(t.id,o.title,o.artist,o.album,t.source,t.duration,t.artwork);put.added=t.added;}catch(Exception ignored){}
            all.put(put.id,put);
        }
        save(new ArrayList<>(all.values()));
    }
    /**
     * Gives a song of the phone's own a new title, artist and album. `filed` says its file now says the same; when
     * it does not, the words are kept here and put back whenever the phone's music is read again.
     */
    synchronized Track retag(Track old,String title,String artist,String album,boolean filed){
        Track next=new Track(old.id,title,artist,album,old.source,old.duration,old.artwork);next.added=old.added;
        var own=context.getSharedPreferences("local_tags",0).edit();
        if(filed)own.remove(old.id);else own.putString(old.id,next.json().toString());
        own.apply();
        List<Track> all=read();for(int i=0;i<all.size();i++)if(all.get(i).id.equals(old.id))all.set(i,next);
        save(all);
        var favorites=context.getSharedPreferences("favorites",0);String key=old.source+":"+old.id;
        if(favorites.contains(key)){forgetFavorites();favorites.edit().putString(key,next.json().toString()).apply();}
        return next;
    }
    /** Local documents, synced provider songs and kept songs in one library. */
    /** What play starts with nothing loaded: the library's songs in an order drawn anew each time, or with an empty
     *  library the songs played lately. */
    static List<Track> anySongs(Context context){
        Library library=new Library(context);List<Track> songs=library.all();
        if(songs.isEmpty())return library.history("all");
        java.util.Collections.shuffle(songs);return songs;
    }
    synchronized List<Track> all(){
        List<Track> kept=keptAll;if(kept!=null)return new ArrayList<>(kept);
        LinkedHashMap<String,Track> tracks=new LinkedHashMap<>();
        for(Track t:read())tracks.put(t.key(),t);
        for(String provider:new String[]{"spotify","youtube","applemusic","tidal","deezer","jellyfin","plex","subsonic"})for(Track t:synced(provider))tracks.put(t.key(),t);
        for(Track t:favorites("all"))tracks.putIfAbsent(t.key(),t);
        List<Track> made=new ArrayList<>(tracks.values());keptAll=made;return new ArrayList<>(made);
    }
    /**
     * When each song joined the library. Spotify says so itself. Other songs take the time Sonora
     * first saw them; songs that were already there before Sonora kept these times have no date
     * and count as oldest, in their list's order (newest first for synced libraries, oldest first
     * for imported files).
     */
    synchronized Map<String,Long> addedTimes(List<Track> tracks){
        var prefs=context.getSharedPreferences("first_seen",0);boolean baseline=prefs.getAll().isEmpty();
        if(baseline)context.deleteSharedPreferences("added_times"); // An earlier build's times, which dated every old song as new.
        Map<String,Long> times=new HashMap<>(),fresh=new HashMap<>();long now=System.currentTimeMillis();int n=tracks.size();
        for(int i=0;i<n;i++){
            Track t=tracks.get(i);String key=t.key();
            long seen=prefs.getLong(key,0);
            if(seen==0){seen=baseline?(t.source.equals("local")?i+1:n-i):now-i;fresh.put(key,seen);}
            times.put(key,t.added>0?t.added:seen);
        }
        if(!fresh.isEmpty()){var edit=prefs.edit();for(var e:fresh.entrySet())edit.putLong(e.getKey(),e.getValue());edit.apply();}
        return times;
    }
    /** Whether the sync saved last brought anything new. */
    volatile boolean syncChanged;
    synchronized boolean synced(String provider,List<Track> tracks){
        JSONArray a=new JSONArray();for(Track t:tracks)if(t.source.equals(provider))a.put(t.json());
        // A sync that brought the same songs changes nothing: the library kept in memory stays, and nothing is written.
        String now=a.toString();syncChanged=!now.equals(context.getSharedPreferences("synced_library",0).getString(provider,"[]"));
        if(!syncChanged)return true;
        forgetSynced();return context.getSharedPreferences("synced_library",0).edit().putString(provider,now).commit();
    }
    private List<Track> synced(String provider){
        List<Track> kept=keptSynced.get(provider);if(kept!=null)return kept;
        List<Track> tracks=new ArrayList<>();
        try{JSONArray a=new JSONArray(context.getSharedPreferences("synced_library",0).getString(provider,"[]"));for(int i=0;i<a.length();i++)tracks.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        keptSynced.put(provider,tracks);return tracks;
    }
    Track document(Uri uri) throws Exception {
        String name=Languages.string(context,R.string.unknown_title),artist=Languages.string(context,R.string.unknown_artist),album="";
        long duration=0;
        try(Cursor c=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null&&c.moveToFirst()) name=c.getString(0);
        }
        try(MediaMetadataRetriever m=new MediaMetadataRetriever()) {
            m.setDataSource(context,uri);
            String title=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            if(title!=null&&!title.trim().isEmpty()) name=title;
            String a=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST); if(a!=null) artist=a;
            String b=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM); if(b!=null) album=b;
            String d=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION); if(d!=null) duration=Long.parseLong(d);
        }
        return new Track(uri.toString(),name,artist,album,"local",duration);
    }
    List<Track> scan() {
        List<Track> tracks=new ArrayList<>();
        Uri collection=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] columns={MediaStore.Audio.Media._ID,MediaStore.Audio.Media.TITLE,MediaStore.Audio.Media.ARTIST,MediaStore.Audio.Media.ALBUM,MediaStore.Audio.Media.DURATION};
        try(Cursor c=context.getContentResolver().query(collection,columns,MediaStore.Audio.Media.IS_MUSIC+" != 0",null,MediaStore.Audio.Media.TITLE+" COLLATE NOCASE ASC")) {
            while(c!=null&&c.moveToNext()) tracks.add(new Track(ContentUris.withAppendedId(collection,c.getLong(0)).toString(),c.getString(1),c.getString(2),c.getString(3),"local",c.getLong(4)));
        }
        return tracks;
    }
    boolean favorite(Track track) { return context.getSharedPreferences("favorites",0).contains(track.source+":"+track.id); }
    void toggleFavorite(Track track) {
        var prefs=context.getSharedPreferences("favorites",0); String key=track.source+":"+track.id;
        boolean was=prefs.contains(key);
        forgetFavorites();if(was) prefs.edit().remove(key).apply(); else prefs.edit().putString(key,track.json().toString()).apply();
        WriteBack.favorite(context,track,!was);
        FavoriteLink.told(context,track,!was);
        SonoraWidget.refresh(context);
    }
    /** Makes every one of `tracks` a favorite that is not one yet, and says how many were new. */
    synchronized int addFavorites(List<Track> tracks){
        var prefs=context.getSharedPreferences("favorites",0);var edit=prefs.edit();int added=0;
        for(Track track:tracks){String key=track.source+":"+track.id;if(prefs.contains(key))continue;edit.putString(key,track.json().toString());added++;}
        if(added>0){forgetFavorites();edit.apply();SonoraWidget.refresh(context);}
        return added;
    }
    /** Takes the favorites with these keys out without telling their service, and says how many there were. */
    synchronized int dropFavorites(java.util.Collection<String> keys){
        var prefs=context.getSharedPreferences("favorites",0);var edit=prefs.edit();int dropped=0;
        for(String key:keys)if(prefs.contains(key)){edit.remove(key);dropped++;}
        if(dropped>0){forgetFavorites();edit.apply();SonoraWidget.refresh(context);}
        return dropped;
    }
    /** Puts plays from elsewhere after this phone's own, which stay on top, and says how many were new. */
    synchronized int addHistory(List<Track> elsewhere){
        List<Track> tracks=history("all");java.util.Set<String> held=new java.util.HashSet<>();for(Track t:tracks)held.add(t.key());
        int added=0;for(Track t:elsewhere){if(tracks.size()>=100)break;if(held.add(t.key())){tracks.add(t);added++;}}
        if(added>0){JSONArray a=new JSONArray();for(Track t:tracks)a.put(t.json());forgetHistory();context.getSharedPreferences("history",0).edit().putString("all",a.toString()).apply();}
        return added;
    }
    List<Track> favorites(String source) {
        List<Track> every=keptFavorites;
        if(every==null){
            every=new ArrayList<>();
            for(Object value:context.getSharedPreferences("favorites",0).getAll().values()) try { every.add(Track.from(new org.json.JSONObject(value.toString()))); } catch(Exception ignored) { }
            every.sort((a,b)->a.title.compareToIgnoreCase(b.title));keptFavorites=every;
        }
        if(source.equals("all"))return new ArrayList<>(every);
        List<Track> tracks=new ArrayList<>();for(Track t:every)if(t.source.equals(source))tracks.add(t);
        return tracks;
    }
    synchronized void record(Track track){
        List<Track> tracks=history("all");tracks.removeIf(t->t.key().equals(track.key()));tracks.add(0,track);
        JSONArray a=new JSONArray();for(Track t:tracks.subList(0,Math.min(100,tracks.size())))a.put(t.json());
        forgetHistory();context.getSharedPreferences("history",0).edit().putString("all",a.toString()).apply();
    }
    List<Track> history(String source){
        boolean whole=source.equals("all");
        if(whole){List<Track> kept=keptHistory;if(kept!=null)return new ArrayList<>(kept);}
        List<Track> tracks=new ArrayList<>();
        var prefs=context.getSharedPreferences("history",0);
        try{
            if(prefs.contains("all")){JSONArray a=new JSONArray(prefs.getString("all","[]"));for(int i=0;i<a.length();i++){Track t=Track.from(a.getJSONObject(i));if(source.equals("all")||source.equals(t.source))tracks.add(t);}}
            else for(String provider:new String[]{"local","spotify","youtube"})if(source.equals("all")||source.equals(provider)){
                JSONArray a=new JSONArray(prefs.getString(provider,"[]"));for(int i=0;i<a.length();i++)tracks.add(Track.from(a.getJSONObject(i)));
            }
        }catch(Exception ignored){}
        if(whole){keptHistory=tracks;return new ArrayList<>(tracks);}
        return tracks;
    }
}
