package org.sonora.personal;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** How long a Spotify song waits for this phone's Soloist before the Spotify app is asked instead. */
public class SoloistWaitTest{
    @Test public void aSoloistNotStartedIsGivenUpSoon(){
        assertFalse(PlaybackService.soloistOver(3000,false,false,false,false));
        assertTrue(PlaybackService.soloistOver(3001,false,false,false,false));
    }
    @Test public void aSoloistStartedForTheSongIsGivenTimeToRun(){
        assertFalse(PlaybackService.soloistOver(10000,false,true,false,false));
        assertTrue(PlaybackService.soloistOver(15001,false,true,false,false));
    }
    @Test public void aLongSignInGivesUpOnThePhone(){
        assertTrue(PlaybackService.soloistOver(5000,true,true,true,false));
    }
    @Test public void aLongSignInIsWaitedForInTheCar(){
        assertFalse(PlaybackService.soloistOver(30000,true,true,true,true));
        assertTrue(PlaybackService.soloistOver(45001,true,true,true,true));
    }
    @Test public void runningButNotReadyGivesUpAfterTwentySecondsOnThePhone(){
        assertFalse(PlaybackService.soloistOver(20000,true,true,false,false));
        assertTrue(PlaybackService.soloistOver(20001,true,true,false,false));
    }
}
