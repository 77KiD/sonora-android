package org.sonora.personal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** What the window of what Soloist plays shows, from the messages a phone's Soloist 2.0.0.24 sent (copied from its log). */
public class SoloistNowTest{
    static final String AUTH_OUT="{\"type\":\"auth_state\",\"logged_in\":false,\"is_active\":false,\"device_name\":\"Sonora Phone Soloist\"}";
    static final String ERROR="{\"type\":\"error\",\"message\":\"command requires authentication\"}";
    static final String AUTH_IN="{\"type\":\"auth_state\",\"logged_in\":true,\"is_active\":false,\"device_name\":\"Sonora Phone Soloist\"}";
    static final String TRACK="{\"type\":\"track_changed\",\"item\":{\"uri\":\"spotify:track:1YFaeu1cVCQsBNbAlNyxo6\",\"entity_type\":\"track\",\"decorations\":{\"identity\":{\"name\":\"Hot N Cold - Hardstyle\"},\"visual_identity\":{\"cover\":[{\"url\":\"https://i.scdn.co/image/ab67616d000048517130b681113cb8dc708629f3\",\"size\":\"small\"},{\"url\":\"https://i.scdn.co/image/ab67616d00001e027130b681113cb8dc708629f3\",\"size\":\"default\"},{\"url\":\"https://i.scdn.co/image/ab67616d0000b2737130b681113cb8dc708629f3\",\"size\":\"large\"},{\"url\":\"https://i.scdn.co/image/ab67616d0000b2737130b681113cb8dc708629f3\",\"size\":\"xlarge\"}]},\"parent\":{\"entity\":{\"uri\":\"spotify:album:08j4nw6KR2XEPAnA2pSpmG\",\"entity_type\":\"album\",\"decorations\":{\"identity\":{\"name\":\"Hot N Cold - Hardstyle\"}}}},\"creators\":[{\"entity\":{\"uri\":\"spotify:artist:6B6L5NF8BSmY76RUdtZmu2\",\"entity_type\":\"artist\",\"decorations\":{\"identity\":{\"name\":\"Asentrix\"}}}}],\"playback\":{\"duration_ms\":152075,\"content_ratings\":[]}}}}";
    static final String PAUSED="{\"type\":\"playback_changed\",\"status\":\"paused\"}";
    static final String CONTEXT="{\"type\":\"context_changed\",\"context\":{\"uri\":\"spotify:webapi:4fH2RIw53mn52NT6d60KRm\",\"entity_type\":\"unknown\",\"decorations\":{}}}";
    static final String OPTIONS="{\"type\":\"options_changed\",\"options\":{\"shuffle\":false,\"repeat\":\"off\",\"playback_speed\":1,\"modes\":{\"context_enhancement\":\"NONE\"}}}";
    static final String QUEUE_EMPTY="{\"type\":\"queue_changed\",\"previous\":[],\"upcoming\":[]}";
    static final String STATE="{\"type\":\"playback_state\",\"status\":\"paused\",\"item\":{\"uri\":\"spotify:track:1YFaeu1cVCQsBNbAlNyxo6\",\"entity_type\":\"track\",\"decorations\":{\"identity\":{\"name\":\"Hot N Cold - Hardstyle\"},\"visual_identity\":{\"cover\":[{\"url\":\"https://i.scdn.co/image/ab67616d000048517130b681113cb8dc708629f3\",\"size\":\"small\"},{\"url\":\"https://i.scdn.co/image/ab67616d00001e027130b681113cb8dc708629f3\",\"size\":\"default\"},{\"url\":\"https://i.scdn.co/image/ab67616d0000b2737130b681113cb8dc708629f3\",\"size\":\"large\"},{\"url\":\"https://i.scdn.co/image/ab67616d0000b2737130b681113cb8dc708629f3\",\"size\":\"xlarge\"}]},\"parent\":{\"entity\":{\"uri\":\"spotify:album:08j4nw6KR2XEPAnA2pSpmG\",\"entity_type\":\"album\",\"decorations\":{\"identity\":{\"name\":\"Hot N Cold - Hardstyle\"}}}},\"creators\":[{\"entity\":{\"uri\":\"spotify:artist:6B6L5NF8BSmY76RUdtZmu2\",\"entity_type\":\"artist\",\"decorations\":{\"identity\":{\"name\":\"Asentrix\"}}}}],\"playback\":{\"duration_ms\":152075,\"content_ratings\":[]}}},\"context\":{\"uri\":\"spotify:webapi:4fH2RIw53mn52NT6d60KRm\",\"entity_type\":\"unknown\",\"decorations\":{}},\"position\":{\"position_ms\":0,\"timestamp_ms\":1797178158131,\"speed\":0},\"volume\":100,\"is_active\":false,\"options\":{\"shuffle\":false,\"repeat\":\"off\",\"playback_speed\":1,\"modes\":{\"context_enhancement\":\"NONE\"}},\"available_actions\":{\"add_to_queue\":{},\"play\":{},\"seek\":{},\"seek_backward\":{\"step_ms\":15000},\"seek_forward\":{\"step_ms\":15000},\"set_repeat\":{},\"shuffle\":{},\"skip_next\":{}}}";
    static final String POSITION="{\"type\":\"position_sync\",\"position\":{\"position_ms\":0,\"timestamp_ms\":1797178158131,\"speed\":0}}";
    /** What Soloist sent between its start and the moment it sat ready with a paused song, in that order. */
    static final String[] STARTUP={AUTH_OUT,ERROR,AUTH_IN,TRACK,PAUSED,CONTEXT,OPTIONS,QUEUE_EMPTY,STATE,POSITION};
    // In the wording of the messages above; the log at hand holds none of these.
    static final String PLAYING="{\"type\":\"playback_changed\",\"status\":\"playing\"}";
    static final String QUEUE_TWO="{\"type\":\"queue_changed\",\"previous\":[],\"upcoming\":["
        +"{\"uid\":\"q1\",\"source\":\"context\",\"item\":{\"uri\":\"spotify:track:next\",\"entity_type\":\"track\",\"decorations\":{\"identity\":{\"name\":\"Next song\"},\"creators\":[{\"entity\":{\"decorations\":{\"identity\":{\"name\":\"Someone\"}}}},{\"entity\":{\"decorations\":{\"identity\":{\"name\":\"Else\"}}}}],\"playback\":{\"duration_ms\":1000}}}},"
        +"{\"uid\":\"q2\",\"source\":\"queue\",\"item\":{\"uri\":\"\",\"entity_type\":\"\"}}]}";
    static String position(long at,long stamp,int speed){return "{\"type\":\"position_sync\",\"position\":{\"position_ms\":"+at+",\"timestamp_ms\":"+stamp+",\"speed\":"+speed+"}}";}

    private static SoloistNow.Seen after(SoloistNow.Seen was,long now,String... messages)throws Exception{
        for(String message:messages)was=SoloistNow.after(was,new JSONObject(message),now);
        return was;
    }

    @Test public void showsTheSongOfAStartedSoloist()throws Exception{
        SoloistNow.Seen s=after(SoloistNow.NONE,1000,STARTUP);
        assertTrue(s.signedIn);assertFalse(s.active);
        assertEquals("Sonora Phone Soloist",s.device);
        assertEquals("spotify:track:1YFaeu1cVCQsBNbAlNyxo6",s.song.uri);
        assertEquals("Hot N Cold - Hardstyle",s.song.title);
        assertEquals("Asentrix",s.song.artist);
        assertEquals("Hot N Cold - Hardstyle",s.song.album);
        assertEquals("https://i.scdn.co/image/ab67616d0000b2737130b681113cb8dc708629f3",s.song.cover);
        assertEquals("https://i.scdn.co/image/ab67616d000048517130b681113cb8dc708629f3",s.song.thumb);
        assertEquals(152075,s.song.duration);
        assertEquals("paused",s.status);assertFalse(s.playing());
        assertFalse(s.shuffle);assertEquals("off",s.repeat);
        assertTrue(s.next.isEmpty());
    }
    @Test public void aPausedSongStaysWhereItIs()throws Exception{
        SoloistNow.Seen s=after(SoloistNow.NONE,1000,STARTUP);
        assertEquals(0,s.place(1797178158131L+60000));
    }
    @Test public void aPlayingSongMovesOnBetweenTheTimesItsPlaceIsTold()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),5000,PLAYING,position(60000,5000,1));
        assertTrue(s.playing());
        assertEquals(60000,s.place(5000));
        assertEquals(65000,s.place(10000));
        // Never past the song's end.
        assertEquals(152075,s.place(5000+200000));
    }
    @Test public void aSongThatStartsMovesFromWhereItWasEvenBeforeItsPlaceIsTold()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),5000,position(30000,5000,0),PLAYING);
        assertEquals(32000,s.place(7000));
    }
    @Test public void aSongThatStopsKeepsThePlaceItReached()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),5000,PLAYING,position(60000,5000,1));
        s=after(s,9000,PAUSED);
        assertEquals(64000,s.place(9000));
        assertEquals(64000,s.place(90000));
    }
    @Test public void anotherSongStartsFromItsBeginning()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),5000,PLAYING,position(60000,5000,1));
        String other=TRACK.replace("1YFaeu1cVCQsBNbAlNyxo6","0000000000000000000000");
        s=after(s,20000,other);
        assertEquals("spotify:track:0000000000000000000000",s.song.uri);
        assertEquals(0,s.place(20000));
        assertEquals(3000,s.place(23000));
    }
    @Test public void listsWhatComesNextAndLeavesOutEmptyPlaces()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),2000,QUEUE_TWO);
        assertEquals(1,s.next.size());
        assertEquals("Next song",s.next.get(0).title);
        assertEquals("Someone, Else",s.next.get(0).artist);
        assertEquals("",s.next.get(0).cover);
    }
    @Test public void followsTheOptionsAndTheDevice()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),2000,
            OPTIONS.replace("\"shuffle\":false","\"shuffle\":true").replace("\"repeat\":\"off\"","\"repeat\":\"track\""),
            "{\"type\":\"device_changed\",\"is_active\":true,\"device_name\":\"Sonora Phone Soloist\"}");
        assertTrue(s.shuffle);assertEquals("track",s.repeat);assertTrue(s.active);
    }
    @Test public void aSignedOutSoloistShowsNoSong()throws Exception{
        SoloistNow.Seen s=after(after(SoloistNow.NONE,1000,STARTUP),2000,AUTH_OUT);
        assertFalse(s.signedIn);assertNull(s.song);assertFalse(s.playing());
    }
    @Test public void aMessageThatShowsNothingChangesNothing()throws Exception{
        SoloistNow.Seen s=after(SoloistNow.NONE,1000,STARTUP);
        assertSame(s,after(s,2000,ERROR,CONTEXT,"{\"type\":\"command_result\",\"ok\":true}","{\"type\":\"volume_changed\",\"volume\":40}"));
    }
    @Test public void repeatGoesFromNoneToTheListToTheSongAndBack(){
        assertEquals("context",SoloistNow.repeatAfter("off"));
        assertEquals("track",SoloistNow.repeatAfter("context"));
        assertEquals("off",SoloistNow.repeatAfter("track"));
    }
    @Test public void theButtonsGoToSonorasPlayerOnlyForItsOwnSpotifySong(){
        String song="spotify:track:1YFaeu1cVCQsBNbAlNyxo6";
        // Sonora plays a Spotify song: its player steers, also while Soloist still shows the song before.
        assertTrue(SoloistNow.sonoras("spotify",song,true,song));
        assertTrue(SoloistNow.sonoras("spotify",song,true,"spotify:track:other"));
        // Sonora holds the same song paused.
        assertTrue(SoloistNow.sonoras("spotify",song,false,song));
        // A song picked in a Spotify app, with Sonora's player empty, paused on another song, or playing another service.
        assertFalse(SoloistNow.sonoras(null,null,false,song));
        assertFalse(SoloistNow.sonoras("spotify","spotify:track:other",false,song));
        assertFalse(SoloistNow.sonoras("youtube",null,true,song));
    }
    @Test public void writesThePlaceAsAClock(){
        assertEquals("0:00",SoloistNow.clock(0));
        assertEquals("2:32",SoloistNow.clock(152075));
        assertEquals("1:02:05",SoloistNow.clock(3725000));
    }
}
