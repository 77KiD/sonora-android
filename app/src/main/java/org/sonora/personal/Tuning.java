package org.sonora.personal;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.audiofx.DynamicsProcessing;
import android.os.Build;

/**
 * The equalizer: the desktop's ten bands, one an octave, and its presets, played by Android's own effect on the
 * audio session every player of Sonora's shares. It shapes what Sonora itself plays: files, servers, YouTube's
 * sound, Tidal, Apple Music and Deezer. A YouTube video drawn by the page, and Spotify, which its own app plays,
 * are not Sonora's sound to shape.
 *
 * A curve that raises a band is played under a preamp that lowers the whole by as much, as the desktop does, so
 * a raised band never clips.
 */
final class Tuning {
    static final float[] BANDS={31.25f,62.5f,125,250,500,1000,2000,4000,8000,16000};
    static final float RANGE=12;
    static final String[] PRESETS={"flat","bass-boost","bass-reducer","treble-boost","vocal","rock","pop","jazz","classical","electronic","acoustic","loudness"};
    private static final float[][] CURVES={
        {0,0,0,0,0,0,0,0,0,0},
        {6,5,4,2.5f,1,0,0,0,0,0},
        {-6,-5,-4,-2.5f,-1,0,0,0,0,0},
        {0,0,0,0,0,1,2.5f,4,5,6},
        {-2,-3,-3,1,4,4,3,1.5f,0,-1.5f},
        {5,4,3,1,-0.5f,-1,0.5f,2.5f,3.5f,4.5f},
        {-1.5f,-1,0,2,4,4,2,0,-1,-1.5f},
        {4,3,1.5f,2,-1.5f,-1.5f,0,1.5f,3,4},
        {4.5f,3.5f,3,2.5f,-1.5f,-1.5f,0,2.5f,3.5f,4},
        {4.5f,4,1,0,-2,2,1,1.5f,4,5},
        {5,4.5f,3.5f,1,2,1.5f,3.5f,4,3.5f,2},
        {6,4,0,0,-2,0,-1,-5,5,1}};
    private static int session;
    private static DynamicsProcessing effect;

    /** Whether this phone has the effect the equalizer is made of. */
    static boolean available(){return Build.VERSION.SDK_INT>=28;}
    /** The audio session every player of Sonora's plays in, which is what the effect is attached to. */
    static synchronized int session(Context context){
        if(session==0)session=((AudioManager)context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE)).generateAudioSessionId();
        return session;
    }
    private static SharedPreferences prefs(Context context){return context.getApplicationContext().getSharedPreferences("view",0);}
    static boolean on(Context context){return prefs(context).getBoolean("eq_on",false);}
    static float[] gains(Context context){
        float[] out=new float[BANDS.length];String[] kept=prefs(context).getString("eq_gains","").split(",");
        if(kept.length==out.length)try{for(int i=0;i<out.length;i++)out[i]=Math.max(-RANGE,Math.min(RANGE,Float.parseFloat(kept[i])));}catch(NumberFormatException e){return new float[BANDS.length];}
        return out;
    }
    static float[] preset(int which){return CURVES[which].clone();}
    /** The preset a curve spells, or -1 for one shaped by hand. */
    static int presetOf(float[] gains){
        for(int p=0;p<CURVES.length;p++){boolean same=true;for(int i=0;i<gains.length&&same;i++)same=Math.abs(CURVES[p][i]-gains[i])<0.1f;if(same)return p;}
        return -1;
    }
    static void set(Context context,boolean on,float[] gains){
        StringBuilder kept=new StringBuilder();for(float gain:gains){if(kept.length()>0)kept.append(',');kept.append(gain);}
        prefs(context).edit().putBoolean("eq_on",on).putString("eq_gains",kept.toString()).apply();
        apply(context);
    }
    /** Makes what plays follow the setting: the effect is made when the equalizer is on and let go when it is off. */
    static synchronized void apply(Context context){
        if(!available())return;
        try{
            if(!on(context)){release();return;}
            float[] gains=gains(context);
            if(effect==null){
                DynamicsProcessing.Config shape=new DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,2,true,BANDS.length,false,0,false,0,false).build();
                effect=new DynamicsProcessing(0,session(context),shape);
            }
            DynamicsProcessing.Eq curve=new DynamicsProcessing.Eq(true,true,BANDS.length);float most=0;
            for(int i=0;i<BANDS.length;i++){
                // A band is named by where it ends: half an octave above its centre, and the last one at the top of hearing.
                DynamicsProcessing.EqBand band=curve.getBand(i);band.setEnabled(true);
                band.setCutoffFrequency(i==BANDS.length-1?20000:(float)(BANDS[i]*Math.sqrt(2)));band.setGain(gains[i]);
                most=Math.max(most,gains[i]);
            }
            effect.setPreEqAllChannelsTo(curve);effect.setInputGainAllChannelsTo(-most);effect.setEnabled(true);
        }catch(Throwable e){android.util.Log.w("Sonora","equalizer: "+e.getClass().getSimpleName());release();}
    }
    static synchronized void release(){
        if(effect!=null){try{effect.setEnabled(false);effect.release();}catch(Throwable ignored){}effect=null;}
    }
    private Tuning(){}
}
