package org.sonora.personal;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The SponsorBlock lookup, as the desktop does it: the sections the community marked in a YouTube video as a
 * sponsor, self-promotion or not music, which playback skips. Only the first four hex digits of the video id's
 * SHA-256 leave the phone; the video itself is picked out of the answer here.
 */
final class SponsorBlock {
    private static final String ENDPOINT="https://sponsor.ajay.app/api/skipSegments/";
    private static final String[] CATEGORIES={"music_offtopic","sponsor","selfpromo"};
    /** Allows for rounding in the song's length and in what the community sent in. */
    static final long TOLERANCE=2000;
    /** A skipped section starting this close to zero still opens the song. */
    static final long OPENING=1000;
    private static final int KEPT=32;
    private static final long KEPT_FOR=15*60*1000L;
    private static final ExecutorService io=Executors.newSingleThreadExecutor();

    /** One section: where it starts and ends, and how long the recording it was marked on is, in milliseconds. */
    static final class Section {
        final long start,end,recording;
        Section(long start,long end,long recording){this.start=start;this.end=end;this.recording=recording;}
        /** Whether the section was marked on a recording of this length. An unknown or different length never causes a skip. */
        boolean fits(long duration){return duration>0&&Math.abs(recording-duration)<=TOLERANCE;}
    }
    interface Found { void sections(String video,List<Section> sections); }

    static boolean on(Context context){return context.getSharedPreferences("view",0).getBoolean("sponsorblock",false);}

    private static final class Kept { final List<Section> sections;final long at;Kept(List<Section> sections){this.sections=sections;at=android.os.SystemClock.elapsedRealtime();} }
    private static final Map<String,Kept> cache=new LinkedHashMap<>(KEPT,0.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,Kept> eldest){return size()>KEPT;}
    };
    private static List<Section> kept(String video){
        synchronized(cache){Kept k=cache.get(video);if(k==null)return null;if(android.os.SystemClock.elapsedRealtime()-k.at>KEPT_FOR){cache.remove(video);return null;}return k.sections;}
    }

    /** The sections of a video, sorted by start, told on the worker thread. A lookup that fails tells none and is asked again next time. */
    static void find(String video,Found found){
        List<Section> known=kept(video);if(known!=null){found.sections(video,known);return;}
        io.execute(()->{
            List<Section> sections=new ArrayList<>();
            try{sections=read(video);synchronized(cache){cache.put(video,new Kept(sections));}}
            catch(Exception e){android.util.Log.w("Sonora","sponsorblock lookup failed ("+e.getClass().getSimpleName()+")");}
            found.sections(video,sections);
        });
    }
    private static List<Section> read(String video)throws Exception{
        byte[] hash=MessageDigest.getInstance("SHA-256").digest(video.getBytes("UTF-8"));
        String prefix=String.format("%02x%02x",hash[0],hash[1]);
        JSONArray categories=new JSONArray();for(String c:CATEGORIES)categories.put(c);
        String answer;
        try{answer=Http.request(ENDPOINT+prefix+"?categories="+java.net.URLEncoder.encode(categories.toString(),"UTF-8")+"&actionTypes="+java.net.URLEncoder.encode("[\"skip\"]","UTF-8"),null,null);}
        // No video under this prefix has a section.
        catch(java.io.IOException e){if("HTTP 404".equals(e.getMessage()))return new ArrayList<>();throw e;}
        JSONArray videos=new JSONArray(answer);List<Section> out=new ArrayList<>();
        for(int i=0;i<videos.length();i++){
            JSONObject one=videos.optJSONObject(i);if(one==null||!video.equals(one.optString("videoID")))continue;
            JSONArray found=one.optJSONArray("segments");
            for(int j=0;found!=null&&j<found.length();j++){
                JSONObject s=found.optJSONObject(j);JSONArray range=s==null?null:s.optJSONArray("segment");
                if(range==null||range.length()<2||!"skip".equals(s.optString("actionType"))||!java.util.Arrays.asList(CATEGORIES).contains(s.optString("category")))continue;
                double from=range.optDouble(0,Double.NaN),to=range.optDouble(1,Double.NaN),length=s.optDouble("videoDuration",0);
                if(Double.isNaN(from)||Double.isNaN(to)||from<0||!(to>from)||!(length>0))continue;
                long start=Math.round(from*1000),end=Math.round(to*1000),recording=Math.round(length*1000);
                if(end<=recording+TOLERANCE)out.add(new Section(start,end,recording));
            }
            break;
        }
        out.sort((a,b)->Long.compare(a.start,b.start));
        return out;
    }
    private SponsorBlock(){}
}
