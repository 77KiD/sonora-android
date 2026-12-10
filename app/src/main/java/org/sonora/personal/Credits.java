package org.sonora.personal;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who played on, wrote and produced a song, from MusicBrainz, the open music encyclopedia. A song is looked up
 * by its title and its first artist, since few services say more of it than that, so the sheet names the
 * recording it was matched to: a common title can match another artist's song of the same name.
 * MusicBrainz asks for no more than one call a second and to be told who is calling.
 */
final class Credits {
    private static final String API="https://musicbrainz.org/ws/2",AGENT="SonoraPersonal/0.8 (Android music player)";
    private static long last;
    private static synchronized JSONObject get(String path)throws Exception{
        // A busy MusicBrainz says so and asks to be tried again later, which it is, twice, each after a longer wait.
        for(int attempt=0;;attempt++){
            long wait=last+1100+attempt*2000L-System.currentTimeMillis();if(wait>0)Thread.sleep(wait);
            try{
                JSONObject answer=new JSONObject(Http.request(API+path,null,null,Map.of("User-Agent",AGENT,"Accept","application/json")));
                if(!answer.has("error"))return answer;
                if(attempt>=2)throw new java.io.IOException("refused");
            }catch(java.io.IOException|org.json.JSONException busy){if(attempt>=2)throw busy;}
            finally{last=System.currentTimeMillis();}
        }
    }
    /** A title without what a service adds to it: "(Remastered 2011)", "[Live]", " - Single Version". */
    private static String plain(String title){
        String t=title.replaceAll("\\s*[\\(\\[（【][^\\)\\]）】]*[\\)\\]）】]\\s*"," ").trim();
        int dash=t.indexOf(" - ");if(dash>0)t=t.substring(0,dash).trim();
        return t.isEmpty()?title.trim():t;
    }
    private static String quote(String text){return "\""+text.replace("\\","\\\\").replace("\"","\\\"")+"\"";}
    private static void add(JSONArray out,Set<String> seen,String type,JSONArray attributes,String name)throws Exception{
        if(name.isEmpty()||type.isEmpty())return;
        String section=switch(type){
            case "instrument","vocal","performer","conductor","performing orchestra","chorus master","concertmaster"->"performance";
            case "composer","lyricist","writer","librettist","arranger","orchestrator","instrument arranger","vocal arranger","translator"->"writing";
            case "producer","engineer","mix","recording","mastering","programming","audio","sound","editor","balance","mix-DJ","remixer"->"production";
            default->"other";
        };
        StringBuilder detail=new StringBuilder();
        for(int i=0;attributes!=null&&i<attributes.length();i++){String one=attributes.optString(i);if(one.isEmpty())continue;if(detail.length()>0)detail.append(", ");detail.append(one);}
        String role=detail.length()==0?type:type.equals("instrument")||type.equals("vocal")?detail.toString():type+" ("+detail+")";
        if(seen.add(section+"|"+name+"|"+role))out.put(new JSONObject().put("section",section).put("name",name).put("role",role));
    }
    private static JSONArray rows(JSONObject recording)throws Exception{
        JSONArray out=new JSONArray(),relations=recording.optJSONArray("relations");Set<String> seen=new LinkedHashSet<>();
        for(int i=0;relations!=null&&i<relations.length();i++){
            JSONObject r=relations.optJSONObject(i);if(r==null)continue;
            JSONObject artist=r.optJSONObject("artist"),work=r.optJSONObject("work");
            if(artist!=null)add(out,seen,r.optString("type"),r.optJSONArray("attributes"),artist.optString("name"));
            // Who wrote a song is kept with the work the recording is a performance of.
            JSONArray inner=work==null?null:work.optJSONArray("relations");
            for(int k=0;inner!=null&&k<inner.length();k++){JSONObject w=inner.optJSONObject(k),by=w==null?null:w.optJSONObject("artist");if(by!=null)add(out,seen,w.optString("type"),w.optJSONArray("attributes"),by.optString("name"));}
        }
        return out;
    }
    private static String label(JSONObject recording){
        StringBuilder names=new StringBuilder();JSONArray credit=recording.optJSONArray("artist-credit");
        for(int i=0;credit!=null&&i<credit.length();i++){JSONObject one=credit.optJSONObject(i);if(one!=null)names.append(one.optString("name")).append(one.optString("joinphrase"));}
        return recording.optString("title")+(names.length()==0?"":" — "+names);
    }
    /** `matched` names the recording found, or is empty when none was; `rows` are its credits, each a section, a name and a role. */
    static JSONObject find(Track track)throws Exception{
        String artist=track.artist.trim();int comma=artist.indexOf(", ");if(comma>0)artist=artist.substring(0,comma);
        if(artist.endsWith(" - Topic"))artist=artist.substring(0,artist.length()-8);
        String query="recording:"+quote(plain(track.title))+(artist.isEmpty()?"":" AND artist:"+quote(artist));
        JSONArray found=get("/recording?fmt=json&limit=8&query="+URLEncoder.encode(query,"UTF-8")).optJSONArray("recordings");
        List<JSONObject> candidates=new ArrayList<>();
        for(int i=0;found!=null&&i<found.length();i++){JSONObject one=found.optJSONObject(i);if(one!=null&&one.optInt("score")>=85&&one.optString("id").matches("[0-9a-f-]{36}"))candidates.add(one);}
        // Of several recordings of one song, the one as long as the song at hand is the likeliest to be it.
        if(track.duration>0)candidates.sort(java.util.Comparator.comparingLong(one->one.optLong("length")>0?Math.abs(one.optLong("length")-track.duration)/3000:Long.MAX_VALUE/2));
        JSONObject out=new JSONObject().put("matched","").put("rows",new JSONArray());
        for(int i=0;i<candidates.size()&&i<3;i++){
            JSONObject full=get("/recording/"+candidates.get(i).optString("id")+"?fmt=json&inc=artist-credits+artist-rels+work-rels+work-level-rels");
            JSONArray rows=rows(full);
            if(i==0||rows.length()>0)out.put("matched",label(full)).put("rows",rows);
            if(rows.length()>0)break;
        }
        return out;
    }
    private Credits(){}
}
