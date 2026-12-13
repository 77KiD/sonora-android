package org.sonora.personal;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.io.IOException;
import org.junit.Test;

/** The two protobuf messages of Soloist's sign-in, checked against bytes worked out by hand from their definition. */
public class SoloistPairingTest{
    private static byte[] bytes(int... values){byte[] b=new byte[values.length];for(int i=0;i<b.length;i++)b[i]=(byte)values[i];return b;}

    @Test public void writesTheAnswer(){
        // {1: "ab", 10: {1: "cd"}}
        assertArrayEquals(bytes(0x0a,2,'a','b',0x52,4,0x0a,2,'c','d'),SoloistPairing.answer("ab","cd"));
    }
    @Test public void readsWhatSoloistAsksFor()throws IOException{
        // {1: "id", 2: "cl", 3: {1: {1: "jk", 2: "ch"}}}
        SoloistPairing.Asked asked=SoloistPairing.asked(bytes(0x0a,2,'i','d',0x12,2,'c','l',0x1a,10,0x0a,8,0x0a,2,'j','k',0x12,2,'c','h'));
        assertEquals("id",asked.id);assertEquals("cl",asked.client);assertEquals("jk",asked.jkt);assertEquals("ch",asked.challenge);
    }
    @Test public void passesOverFieldsItDoesNotKnow()throws IOException{
        // A number (field 4), a fixed 32-bit (field 5) and a fixed 64-bit (field 6) before the id.
        SoloistPairing.Asked asked=SoloistPairing.asked(bytes(0x20,0x96,0x01,0x2d,1,2,3,4,0x31,1,2,3,4,5,6,7,8,0x0a,1,'x'));
        assertEquals("x",asked.id);assertEquals("",asked.jkt);
    }
    @Test public void aLongCodeKeepsItsLength(){
        String code="c".repeat(300);
        byte[] made=SoloistPairing.answer("i",code);
        // {1: "i"} is 3 bytes; field 10 holds 303 bytes (key, 2-byte length, 300), itself under a 2-byte length.
        assertEquals(3+1+2+303,made.length);
        assertEquals(0xaf,made[4]&0xff);assertEquals(0x02,made[5]&0xff);
    }
    @Test public void refusesAMessageCutShort(){
        try{SoloistPairing.asked(bytes(0x0a,5,'a'));fail("read past the end");}catch(IOException expected){}
    }
}
