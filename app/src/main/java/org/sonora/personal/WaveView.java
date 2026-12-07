package org.sonora.personal;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/**
 * The desktop's wave along the bottom of the full screen player: two soft lines over a faint fill, with a glow, that
 * move while a song plays and sink away when it stops. Sonora never holds the sound itself (Spotify's app and
 * YouTube's page play it), so by default the levels follow the music's pace rather than measure it; with the live
 * setting on they come from what the phone plays, read through Android's visualizer.
 */
final class WaveView extends View {
    private static final int BANDS=32;
    /** The quieter channel behind, the louder in front, as on the desktop. */
    private static final float[] WEIGHTS={0.62f,1f};
    private static final float OPACITY=0.32f,GLOW_OPACITY=0.9f,FILL=0.22f,FILL_BASE=0.05f;
    private static final float[] GLOW_WIDTHS={12,7,4},GLOW_ALPHAS={0.08f,0.14f,0.22f};
    private static final long FRAME=33;
    private final float[][] levels=new float[2][BANDS];
    private final Paint line=new Paint(Paint.ANTI_ALIAS_FLAG),glow=new Paint(Paint.ANTI_ALIAS_FLAG),fill=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path(),area=new Path();
    private final float[] xs=new float[BANDS+2],ys=new float[BANDS+2];
    private final float density;
    private int color=Color.WHITE,shaded=0,shadedHeight=0;
    private boolean playing;
    /** How far the wave has risen into view, from 0 to 1. */
    private float presence;
    private long last;
    // Live levels: the phone's output, split into bands. `heard` holds the latest, `heardAt` when sound last came.
    private boolean live;
    private android.media.audiofx.Visualizer visualizer;
    private final float[] heard=new float[BANDS];
    private long heardAt;
    private Runnable onFailure;

    WaveView(Context context){
        super(context);density=context.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);line.setStrokeWidth(2*density);line.setStrokeCap(Paint.Cap.ROUND);line.setStrokeJoin(Paint.Join.ROUND);
        glow.setStyle(Paint.Style.STROKE);glow.setStrokeCap(Paint.Cap.ROUND);glow.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void setColor(int value){if(value!=color){color=value;shaded=0;invalidate();}}
    /** The wave rises while this is on and sinks when it goes off; it draws nothing once it has sunk. */
    void setPlaying(boolean value){if(value==playing)return;playing=value;last=0;listen();postInvalidateOnAnimation();}
    /** Whether the wave follows the sound the phone plays; it needs the record audio permission. */
    void setLive(boolean value){if(value==live)return;live=value;listen();}
    /** Runs when the phone will not share its sound, after which the wave keeps its own motion. */
    void setOnFailure(Runnable action){onFailure=action;}
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();listen();}
    @Override protected void onDetachedFromWindow(){super.onDetachedFromWindow();stopListening();}
    /** Listens only while it is wanted, a song plays and the wave is on screen, so it costs nothing otherwise. */
    private void listen(){
        boolean want=live&&playing&&isAttachedToWindow();
        if(!want){stopListening();return;}
        if(visualizer!=null)return;
        try{
            // Session 0 is everything the phone plays: Spotify's app and the YouTube page alike.
            visualizer=new android.media.audiofx.Visualizer(0);visualizer.setEnabled(false);
            int[] range=android.media.audiofx.Visualizer.getCaptureSizeRange();
            visualizer.setCaptureSize(Math.max(range[0],Math.min(range[1],1024)));
            visualizer.setScalingMode(android.media.audiofx.Visualizer.SCALING_MODE_NORMALIZED);
            int rate=visualizer.getSamplingRate();
            visualizer.setDataCaptureListener(new android.media.audiofx.Visualizer.OnDataCaptureListener(){
                @Override public void onWaveFormDataCapture(android.media.audiofx.Visualizer v,byte[] wave,int samplingRate){}
                @Override public void onFftDataCapture(android.media.audiofx.Visualizer v,byte[] fft,int samplingRate){heardBands(fft,rate);}
            },Math.min(android.media.audiofx.Visualizer.getMaxCaptureRate(),30000),false,true);
            if(visualizer.setEnabled(true)!=android.media.audiofx.Visualizer.SUCCESS)throw new IllegalStateException("visualizer");
        }catch(Throwable e){
            android.util.Log.w("Sonora","visualizer failed: "+e);stopListening();live=false;if(onFailure!=null)onFailure.run();
        }
    }
    private void stopListening(){if(visualizer!=null){try{visualizer.setEnabled(false);visualizer.release();}catch(Throwable ignored){}visualizer=null;}}
    /** Splits one capture into the wave's bands, spaced evenly in pitch from 40 Hz to 14 kHz, in decibels. */
    private void heardBands(byte[] fft,int rateMilliHz){
        int bins=fft.length/2;float rate=rateMilliHz/1000f,binWidth=rate/fft.length;boolean any=false;
        for(int b=0;b<BANDS;b++){
            double low=40*Math.pow(14000/40.0,b/(double)BANDS),high=40*Math.pow(14000/40.0,(b+1)/(double)BANDS);
            int from=Math.max(1,(int)Math.floor(low/binWidth)),to=Math.min(bins-1,Math.max(from,(int)Math.ceil(high/binWidth)));
            float peak=0;
            for(int k=from;k<=to;k++){float re=fft[2*k],im=fft[2*k+1];peak=Math.max(peak,(float)Math.hypot(re,im));}
            if(peak>0)any=true;
            // Higher bands carry less energy; a gentle tilt keeps them in sight, as the desktop's does.
            float db=20*(float)Math.log10(1+peak)+6f*b/(BANDS-1);
            heard[b]=Math.max(0,Math.min(1,(db-6)/34f));
        }
        if(any)heardAt=SystemClock.uptimeMillis();
    }

    @Override protected void onDraw(Canvas canvas){
        long now=SystemClock.uptimeMillis();float dt=last==0?0.016f:Math.min(0.25f,(now-last)/1000f);last=now;
        float target=playing?1:0;
        presence+=(target-presence)*(1-(float)Math.exp(-dt/(playing?0.5f:0.3f)));
        if(Math.abs(target-presence)<1e-3f)presence=target;
        float t=now/1000f,ease=1-(float)Math.exp(-dt/0.12f);
        // Live levels rise fast and fall slowly; with no sound for a while (or none shared) the own motion returns.
        boolean hearing=visualizer!=null&&now-heardAt<1500;
        float rise=1-(float)Math.exp(-dt/0.05f),fall=1-(float)Math.exp(-dt/0.2f);
        for(int c=0;c<2;c++)for(int i=0;i<BANDS;i++){
            float goal;
            if(hearing){float a=heard[Math.max(0,i-1)],b=heard[i],d=heard[Math.min(BANDS-1,i+1)];goal=c==0?(a+b+d)/3f*0.9f:b;}
            else goal=shape(i,c,t);
            float k=hearing?(goal>levels[c][i]?rise:fall):ease;levels[c][i]+=(goal-levels[c][i])*k;
        }
        if(presence>0){
            int width=getWidth(),height=getHeight();float inset=line.getStrokeWidth(),span=height-inset*2;
            if(shaded!=color||shadedHeight!=height){shaded=color;shadedHeight=height;
                fill.setShader(new LinearGradient(0,0,0,height,withAlpha(color,FILL),withAlpha(color,FILL_BASE),Shader.TileMode.CLAMP));}
            float step=width/(float)BANDS;
            for(int c=0;c<2;c++){
                float[] bands=levels[c];
                xs[0]=0;ys[0]=crest(bands[0],height,inset,span);
                for(int i=0;i<BANDS;i++){xs[i+1]=step*(i+0.5f);ys[i+1]=crest(bands[i],height,inset,span);}
                xs[BANDS+1]=width;ys[BANDS+1]=crest(bands[BANDS-1],height,inset,span);
                trace();
                area.set(path);area.lineTo(width,height);area.lineTo(0,height);area.close();
                fill.setAlpha(Math.round(255*WEIGHTS[c]*presence));canvas.drawPath(area,fill);
                // The glow is a few wide faint strokes rather than a blur, which would redraw the wave in software each frame.
                float strength=OPACITY*2*WEIGHTS[c]*GLOW_OPACITY*presence;
                for(int g=0;g<GLOW_WIDTHS.length;g++){glow.setStrokeWidth(GLOW_WIDTHS[g]*density);glow.setColor(withAlpha(color,strength*GLOW_ALPHAS[g]));canvas.drawPath(path,glow);}
                line.setColor(withAlpha(color,OPACITY*2*WEIGHTS[c]*presence));canvas.drawPath(path,line);
            }
        }
        // Thirty frames a second keep the wave smooth for a fraction of the power a full rate would take.
        if(playing||presence>0)postInvalidateDelayed(FRAME);
    }
    private float crest(float level,int height,float inset,float span){return height-inset-span*Math.max(0,Math.min(1,level))*presence;}
    /** A Catmull-Rom spline through the points, so each crest lands on its band, as on the desktop. */
    private void trace(){
        path.reset();path.moveTo(xs[0],ys[0]);int n=xs.length;
        for(int i=0;i<n-1;i++){int b=Math.max(0,i-1),a=Math.min(n-1,i+2);
            path.cubicTo(xs[i]+(xs[i+1]-xs[b])/6,ys[i]+(ys[i+1]-ys[b])/6,xs[i+1]-(xs[a]-xs[i])/6,ys[i+1]-(ys[a]-ys[i])/6,xs[i+1],ys[i+1]);}
    }
    /** Where band i of a channel heads at time t: a few slow travelling waves, louder in the low bands, with a pulse. */
    private static float shape(int i,int channel,float t){
        float x=i/(float)(BANDS-1);
        float body=0.5f+0.22f*(float)Math.sin(x*11-t*1.6f+channel)+0.16f*(float)Math.sin(x*23+t*2.3f+channel*2)+0.12f*(float)Math.sin(x*41-t*3.7f);
        float pulse=(float)Math.pow(0.5+0.5*Math.sin(t*2*Math.PI*1.9),4);
        return (0.25f+0.5f*(1-x))*body+0.22f*pulse*(1-x)*(1-x);
    }
    private static int withAlpha(int color,float alpha){return (Math.round(255*Math.max(0,Math.min(1,alpha)))<<24)|(color&0xFFFFFF);}
}
