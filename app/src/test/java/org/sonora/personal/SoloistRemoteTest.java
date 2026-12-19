package org.sonora.personal;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SoloistRemoteTest{
    @Test public void asksOftenWhileSounding(){
        assertEquals(SoloistRemote.ASK_OFTEN,SoloistRemote.askEvery(true,Long.MAX_VALUE));
    }
    @Test public void asksOftenRightAfterACommand(){
        assertEquals(SoloistRemote.ASK_OFTEN,SoloistRemote.askEvery(false,0));
        assertEquals(SoloistRemote.ASK_OFTEN,SoloistRemote.askEvery(false,SoloistRemote.ASK_AFTER_COMMAND-1));
    }
    @Test public void asksSeldomWhileSilent(){
        assertEquals(SoloistRemote.ASK_SELDOM,SoloistRemote.askEvery(false,SoloistRemote.ASK_AFTER_COMMAND));
        assertEquals(SoloistRemote.ASK_SELDOM,SoloistRemote.askEvery(false,Long.MAX_VALUE));
    }
}
