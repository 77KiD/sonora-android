package org.sonora.personal;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** When the reminders of a Soloist build's last days come, and what they say. */
public class SoloistReminderTest {
    private static final long DAY=86400000L,HOUR=3600000L;
    /** A build of 1 October 2026. */
    private static final long EXPIRES=Soloist.expiresAt("soloist 1.4.2 (20261001) arm64");
    private static final String[] ZONES={"Asia/Taipei","UTC","America/Los_Angeles","Europe/Berlin","Asia/Kolkata","Pacific/Kiritimati","Pacific/Pago_Pago","Australia/Lord_Howe","America/St_Johns"};

    @Test public void aBuildStopsNinetyDaysAfterItWasBuilt(){
        Calendar day=Calendar.getInstance(TimeZone.getTimeZone("UTC"));day.clear();day.set(2026,Calendar.DECEMBER,30);
        assertEquals(day.getTimeInMillis(),EXPIRES);
    }
    @Test public void aVersionWithoutADateHasNoLastDay(){
        assertEquals(-1,Soloist.expiresAt("soloist 1.4.2"));assertEquals(-1,Soloist.expiresAt(null));assertEquals(-1,Soloist.daysLeft(null));
    }
    @Test public void inTaipeiTheyComeAtTenOnTheDaysTheSettingsSayFiveThreeAndOne(){
        TimeZone taipei=TimeZone.getTimeZone("Asia/Taipei");
        SimpleDateFormat clock=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.ROOT);clock.setTimeZone(taipei);
        assertEquals("2026-12-24 10:00",clock.format(new Date(SoloistReminder.due(EXPIRES,5,taipei))));
        assertEquals("2026-12-26 10:00",clock.format(new Date(SoloistReminder.due(EXPIRES,3,taipei))));
        assertEquals("2026-12-28 10:00",clock.format(new Date(SoloistReminder.due(EXPIRES,1,taipei))));
    }
    /** Every build date of two years, so the clocks' changes in spring and autumn fall on reminders too. */
    @Test public void everywhereTheyComeAtTenInOrderEachOnceAndOnTime(){
        for(String name:ZONES){
            TimeZone zone=TimeZone.getTimeZone(name);Calendar local=Calendar.getInstance(zone);
            for(int day=0;day<730;day++){
                long expires=EXPIRES+day*DAY,before=0;
                for(int days:SoloistReminder.DAYS){
                    long at=SoloistReminder.due(expires,days,zone);local.setTimeInMillis(at);
                    assertEquals(name,10,local.get(Calendar.HOUR_OF_DAY));assertEquals(name,0,local.get(Calendar.MINUTE));
                    assertTrue(name+": never later than the days it names",at<=expires-days*DAY);
                    assertTrue(name+": within a day of them",at>expires-days*DAY-DAY-HOUR);
                    assertTrue(name+": in order",at>before);before=at;
                    // On time, and an hour late as the alarm may be, it names its own number of days.
                    assertEquals(name,days,SoloistReminder.shown(days,expires-at));
                    assertEquals(name,days,SoloistReminder.shown(days,expires-at-HOUR));
                }
                List<Integer> told=new ArrayList<>();int last=0;
                for(long now=expires-10*DAY;now<expires;now+=HOUR){
                    int stage=SoloistReminder.stage(expires,now,zone);
                    if(stage!=0&&(last==0||stage<last)){
                        told.add(stage);last=stage;
                        long due=SoloistReminder.due(expires,stage,zone);assertTrue(name,due<=now&&now-due<HOUR);
                    }
                    long next=SoloistReminder.next(expires,now,zone);
                    assertTrue(name,next==0?stage==1:next>now);
                }
                assertEquals(name,Arrays.asList(5,3,1),told);
            }
        }
    }
    @Test public void aReminderMissedWithThePhoneOffSaysTheDaysTrulyLeft(){
        TimeZone utc=TimeZone.getTimeZone("UTC");
        assertEquals(0,SoloistReminder.stage(EXPIRES,EXPIRES-6*DAY,utc));
        assertEquals(5,SoloistReminder.stage(EXPIRES,EXPIRES-4*DAY,utc));assertEquals(4,SoloistReminder.shown(5,4*DAY));
        assertEquals(3,SoloistReminder.stage(EXPIRES,EXPIRES-2*DAY,utc));assertEquals(2,SoloistReminder.shown(3,2*DAY));
        assertEquals(1,SoloistReminder.stage(EXPIRES,EXPIRES-HOUR,utc));assertEquals(1,SoloistReminder.shown(1,HOUR));
        assertEquals(0,SoloistReminder.next(EXPIRES,EXPIRES-HOUR,utc));
    }
}
