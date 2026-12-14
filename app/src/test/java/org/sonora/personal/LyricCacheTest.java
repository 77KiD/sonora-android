package org.sonora.personal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import java.io.File;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** What {@link LyricCache} keeps, for how long, and that a song is asked about again when it should be. */
public class LyricCacheTest {
    @Rule public TemporaryFolder disk=new TemporaryFolder();
    private Context context;
    private File folder;
    private static final long DAY=24L*3600*1000;

    @Before public void open()throws Exception{
        File cache=disk.newFolder("cache");folder=new File(cache,"lyrics");
        context=new ContextWrapper(null){@Override public File getCacheDir(){return cache;}};
    }
    private static JSONObject found()throws Exception{return new JSONObject("{\"lines\":[{\"text\":\"歌詞\"}],\"synced\":true,\"source\":\"LRCLIB\"}");}
    private static JSONObject none(boolean unsure)throws Exception{return new JSONObject("{\"lines\":[],\"synced\":false}").put("unsure",unsure);}
    private void aged(long days){for(File file:folder.listFiles())assertTrue(file.setLastModified(System.currentTimeMillis()-days*DAY));}

    @Test public void lyricsThatWereFoundAreReadBack()throws Exception{
        assertNull(LyricCache.read(context,"a|words","lrclib "));
        LyricCache.write(context,"a|words","lrclib kugou ",found());
        assertEquals(found().toString(),LyricCache.read(context,"a|words","lrclib kugou ").toString());
        // Whatever services are on now: what was found stays found.
        assertNotNull(LyricCache.read(context,"a|words",""));
        assertNull(LyricCache.read(context,"a|lines","lrclib kugou "));
        assertNull(LyricCache.read(context,"b|words","lrclib kugou "));
    }

    @Test public void aSongWithoutLyricsIsAskedAgainOfOtherServices()throws Exception{
        LyricCache.write(context,"m|words","lrclib ",none(false));
        assertNotNull(LyricCache.read(context,"m|words","lrclib "));
        assertNull(LyricCache.read(context,"m|words","lrclib kugou "));
    }

    @Test public void anAnswerAServiceMayHaveFailedBehindIsNotKept()throws Exception{
        LyricCache.write(context,"u|words","lrclib ",none(true));
        assertNull(LyricCache.read(context,"u|words","lrclib "));
        LyricCache.write(context,"u|words","lrclib ",null);
        assertNull(LyricCache.read(context,"u|words","lrclib "));
    }

    @Test public void whatIsKeptGrowsOld()throws Exception{
        LyricCache.write(context,"old|words","x ",found());LyricCache.write(context,"none|words","x ",none(false));
        aged(2);
        assertNotNull(LyricCache.read(context,"none|words","x "));
        aged(4);
        assertNotNull("lyrics found four days ago are still read",LyricCache.read(context,"old|words","x "));
        assertNull("a song that had none four days ago is asked again",LyricCache.read(context,"none|words","x "));
        aged(91);
        assertNull("lyrics found 91 days ago are asked again",LyricCache.read(context,"old|words","x "));
        // A file from a time that has not come, as after the clock was set back, is not believed either.
        LyricCache.write(context,"ahead|words","x ",found());aged(-2);
        assertNull(LyricCache.read(context,"ahead|words","x "));
    }

    @Test public void pastFourHundredSongsTheOldestFiftyGo()throws Exception{
        for(int i=0;i<400;i++)LyricCache.write(context,"n"+i,"x ",found());
        assertEquals(400,folder.listFiles().length);
        // The first fifty were written longest ago.
        File[] all=folder.listFiles();long now=System.currentTimeMillis();
        for(int i=0;i<400;i++)assertTrue(new File(folder,name("n"+i)).setLastModified(now-(400-i)*1000L));
        LyricCache.write(context,"n400","x ",found());
        assertEquals(351,folder.listFiles((in,name)->name.endsWith(".json")).length);
        assertNull(LyricCache.read(context,"n0","x "));assertNull(LyricCache.read(context,"n49","x "));
        assertNotNull(LyricCache.read(context,"n50","x "));assertNotNull(LyricCache.read(context,"n400","x "));
        assertEquals(400,all.length);
    }

    @Test public void aFileNameTellsNothingOfTheSong()throws Exception{
        LyricCache.write(context,"spotify:4uLU6hMCjMI75M1A2tKUQC|words","x ",found());
        for(String name:folder.list())assertTrue(name,name.matches("[0-9a-f]{64}\\.json"));
    }

    /** The file a song is kept in, as {@link LyricCache} names it. */
    private static String name(String song)throws Exception{
        StringBuilder name=new StringBuilder();
        for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(song.getBytes(java.nio.charset.StandardCharsets.UTF_8)))name.append(String.format("%02x",b));
        return name+".json";
    }
}
