package org.sonora.personal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Who is heard when this phone's Soloist starts to sound: SoloistFocus.step(blocked, lately, player, held, hushed, rested). */
public class SoloistFocusTest{
    private static final SoloistFocus.Step NOTHING=SoloistFocus.Step.NOTHING,PAUSE=SoloistFocus.Step.PAUSE,TAKE=SoloistFocus.Step.TAKE;

    @Test public void aSongPickedInASpotifyAppTakesTheFocus(){
        // Nothing of Sonora's plays, no one holds the focus for Soloist yet.
        assertEquals(TAKE,SoloistFocus.step(false,false,false,false,false,true));
    }
    @Test public void aSongOfSonorasOwnIsLeftToItsPlayer(){
        assertEquals(NOTHING,SoloistFocus.step(false,false,true,false,false,true));
        assertEquals(NOTHING,SoloistFocus.step(false,false,true,false,false,false));
    }
    @Test public void theFocusIsNotAskedForTwice(){
        // A seek, a skip and the next song stop and start the sound while the focus is still held.
        assertEquals(NOTHING,SoloistFocus.step(false,false,false,true,false,false));
        assertEquals(NOTHING,SoloistFocus.step(false,false,false,true,false,true));
    }
    @Test public void playedAgainAfterAnotherAppTookTheFocus(){
        // The pause arrived, and it is played again: it is heard again.
        assertEquals(TAKE,SoloistFocus.step(false,false,false,false,true,true));
        // The same while a sound that would soon be over has the focus: asking decides, and a call refuses.
        assertEquals(TAKE,SoloistFocus.step(false,false,false,true,true,true));
    }
    @Test public void oneThatWasNeverPausedStaysSilentWhateverItDoes(){
        // The pause did not reach it: its next song, a skip or a seek do not give it back its voice.
        assertEquals(NOTHING,SoloistFocus.step(false,false,false,false,true,false));
        assertEquals(NOTHING,SoloistFocus.step(false,false,false,true,true,false));
    }
    @Test public void underAnotherServicesSongItIsPausedUnlessItWasAskedFor(){
        // It went on by itself under Sonora's YouTube Music song.
        assertEquals(PAUSE,SoloistFocus.step(true,false,false,false,false,false));
        assertEquals(PAUSE,SoloistFocus.step(true,false,true,false,true,false));
        // A play of Sonora's own that lands after Sonora left Spotify for the other song.
        assertEquals(PAUSE,SoloistFocus.step(true,true,true,false,false,true));
        // Played from a Spotify app or the car while Sonora's other song sounds: the last one asked for is heard.
        assertEquals(TAKE,SoloistFocus.step(true,false,true,false,false,true));
        assertEquals(TAKE,SoloistFocus.step(true,false,false,false,true,true));
    }
    @Test public void aFirstSoundWithoutAPauseBeforeStillTakesTheFocus(){
        assertEquals(TAKE,SoloistFocus.step(false,false,false,false,false,false));
    }
    @Test public void whatCountsAsAPause(){
        assertTrue(SoloistFocus.pause("paused"));
        assertTrue(SoloistFocus.pause("idle"));
        // Soloist says "buffering" between two songs and after a seek.
        assertFalse(SoloistFocus.pause("buffering"));
        assertFalse(SoloistFocus.pause("playing"));
    }
}
