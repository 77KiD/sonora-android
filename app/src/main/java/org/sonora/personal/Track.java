package org.sonora.personal;

import org.json.JSONObject;

/** A playable item with a provider-qualified identity shared by the library and queue. */
final class Track {
    final String id, title, artist, album, source,artwork;
    final long duration;
    String key(){return source+":"+id;}
    Track(String id, String title, String artist, String album, String source, long duration) {
        this(id,title,artist,album,source,duration,"");
    }
    Track(String id, String title, String artist, String album, String source, long duration,String artwork) {
        this.id=id==null?"":id; this.title=title==null?"":title; this.artist=artist==null?"":artist; this.album=album==null?"":album; this.source=source; this.duration=duration;this.artwork=artwork==null?"":artwork;
    }
    static Track from(JSONObject o) {
        return new Track(o.optString("id"),o.optString("title"),o.optString("artist"),o.optString("album"),o.optString("source","local"),o.optLong("duration"),o.optString("artwork"));
    }
    JSONObject json() {
        JSONObject o=new JSONObject();
        try { o.put("id",id).put("title",title).put("artist",artist).put("album",album).put("source",source).put("duration",duration).put("artwork",artwork); }
        catch(org.json.JSONException ignored) { }
        return o;
    }
}
