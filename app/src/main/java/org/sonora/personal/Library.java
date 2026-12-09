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
    Library(Context context) { this.context=context.getApplicationContext(); }
    synchronized List<Track> read() {
        ArrayList<Track> tracks=new ArrayList<>();
        try { JSONArray a=new JSONArray(context.getSharedPreferences("library",0).getString("tracks","[]"));
            for(int i=0;i<a.length();i++) tracks.add(Track.from(a.getJSONObject(i)));
        } catch(Exception ignored) { }
        return tracks;
    }
    synchronized void save(List<Track> tracks) {
        JSONArray a=new JSONArray(); for(Track t:tracks) a.put(t.json());
        context.getSharedPreferences("library",0).edit().putString("tracks",a.toString()).commit();
    }
    synchronized void add(List<Track> added) {
        LinkedHashMap<String,Track> all=new LinkedHashMap<>();
        for(Track t:read()) all.put(t.id,t); for(Track t:added) all.put(t.id,t);
        save(new ArrayList<>(all.values()));
    }
    /** Local documents, synced provider songs and kept songs in one library. */
    synchronized List<Track> all(){
        LinkedHashMap<String,Track> tracks=new LinkedHashMap<>();
        for(Track t:read())tracks.put(t.key(),t);
        for(String provider:new String[]{"spotify","youtube","tidal","jellyfin","plex","subsonic"})for(Track t:synced(provider))tracks.put(t.key(),t);
        for(Track t:favorites("all"))tracks.putIfAbsent(t.key(),t);
        return new ArrayList<>(tracks.values());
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
    synchronized boolean synced(String provider,List<Track> tracks){
        JSONArray a=new JSONArray();for(Track t:tracks)if(t.source.equals(provider))a.put(t.json());
        return context.getSharedPreferences("synced_library",0).edit().putString(provider,a.toString()).commit();
    }
    private List<Track> synced(String provider){
        List<Track> tracks=new ArrayList<>();
        try{JSONArray a=new JSONArray(context.getSharedPreferences("synced_library",0).getString(provider,"[]"));for(int i=0;i<a.length();i++)tracks.add(Track.from(a.getJSONObject(i)));}catch(Exception ignored){}
        return tracks;
    }
    Track document(Uri uri) throws Exception {
        String name=context.getString(R.string.unknown_title),artist=context.getString(R.string.unknown_artist),album="";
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
        if(prefs.contains(key)) prefs.edit().remove(key).commit(); else prefs.edit().putString(key,track.json().toString()).commit();
        SonoraWidget.refresh(context);
    }
    List<Track> favorites(String source) {
        List<Track> tracks=new ArrayList<>();
        for(Object value:context.getSharedPreferences("favorites",0).getAll().values()) try {
            Track t=Track.from(new org.json.JSONObject(value.toString())); if(source.equals("all")||t.source.equals(source)) tracks.add(t);
        } catch(Exception ignored) { }
        tracks.sort((a,b)->a.title.compareToIgnoreCase(b.title)); return tracks;
    }
    synchronized void record(Track track){
        List<Track> tracks=history("all");tracks.removeIf(t->t.key().equals(track.key()));tracks.add(0,track);
        JSONArray a=new JSONArray();for(Track t:tracks.subList(0,Math.min(100,tracks.size())))a.put(t.json());
        context.getSharedPreferences("history",0).edit().putString("all",a.toString()).apply();
    }
    List<Track> history(String source){
        List<Track> tracks=new ArrayList<>();
        var prefs=context.getSharedPreferences("history",0);
        try{
            if(prefs.contains("all")){JSONArray a=new JSONArray(prefs.getString("all","[]"));for(int i=0;i<a.length();i++){Track t=Track.from(a.getJSONObject(i));if(source.equals("all")||source.equals(t.source))tracks.add(t);}}
            else for(String provider:new String[]{"local","spotify","youtube"})if(source.equals("all")||source.equals(provider)){
                JSONArray a=new JSONArray(prefs.getString(provider,"[]"));for(int i=0;i<a.length();i++)tracks.add(Track.from(a.getJSONObject(i)));
            }
        }catch(Exception ignored){}
        return tracks;
    }
}
