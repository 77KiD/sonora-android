package org.sonora.personal;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlayerCloseTest{
    private static final long T=PlaybackService.CLOSE_AFTER;
    @Test public void staysOpenWhileNotStill(){assertFalse(PlaybackService.closes(false,1,1+2*T));}
    @Test public void staysOpenWithoutAStart(){assertFalse(PlaybackService.closes(true,0,2*T));}
    @Test public void staysOpenJustBeforeTheTime(){assertFalse(PlaybackService.closes(true,1000,1000+T-1));}
    @Test public void closesOnTheTime(){assertTrue(PlaybackService.closes(true,1000,1000+T));}
    /** The elapsed clock runs while the phone sleeps: the first tick after a long sleep closes at once. */
    @Test public void closesAfterALongSleep(){assertTrue(PlaybackService.closes(true,1000,1000+10*T));}
}
