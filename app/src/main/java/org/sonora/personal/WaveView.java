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
                if(meshed){mesh(canvas,WEIGHTS[c],width,height);continue;}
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
    // On a phone that draws triangles on its graphics chip the wave is handed over as strips of them. Curved lines
    // this wide are otherwise drawn in software and uploaded again for every frame, which costs a quarter of a
    // processor for as long as the cover shows.
    private static final int SUB=4,POINTS=(BANDS+1)*SUB+1;
    private final boolean meshed=android.os.Build.VERSION.SDK_INT>=29;
    private final float[] px=new float[POINTS],py=new float[POINTS],nx=new float[POINTS],ny=new float[POINTS],corners=new float[POINTS*4];
    private final int[] tints=new int[POINTS*4];
    private final Paint plain=new Paint();
    /** One channel: the fill under the line, the glow as a band that fades to both sides, and the line itself. */
    private void mesh(Canvas canvas,float weight,int width,int height){
        int n=xs.length,k=0;
        for(int i=0;i<n-1;i++){int b=Math.max(0,i-1),a=Math.min(n-1,i+2);
            float x0=xs[i],y0=ys[i],x1=x0+(xs[i+1]-xs[b])/6,y1=y0+(ys[i+1]-ys[b])/6,x3=xs[i+1],y3=ys[i+1],x2=x3-(xs[a]-xs[i])/6,y2=y3-(ys[a]-ys[i])/6;
            for(int j=0;j<SUB;j++,k++){float u=j/(float)SUB,v=1-u,c0=v*v*v,c1=3*v*v*u,c2=3*v*u*u,c3=u*u*u;px[k]=c0*x0+c1*x1+c2*x2+c3*x3;py[k]=c0*y0+c1*y1+c2*y2+c3*y3;}}
        px[k]=xs[n-1];py[k]=ys[n-1];
        for(int j=0;j<POINTS;j++){int b=Math.max(0,j-1),a=Math.min(POINTS-1,j+1);
            float dx=px[a]-px[b],dy=py[a]-py[b],length=(float)Math.hypot(dx,dy);if(length<1e-4f){nx[j]=0;ny[j]=-1;}else{nx[j]=dy/length;ny[j]=-dx/length;}}
        float shown=weight*presence;
        for(int j=0;j<POINTS;j++){
            corners[4*j]=px[j];corners[4*j+1]=py[j];corners[4*j+2]=px[j];corners[4*j+3]=height;
            tints[2*j]=withAlpha(color,(FILL+(FILL_BASE-FILL)*py[j]/height)*shown);tints[2*j+1]=withAlpha(color,FILL_BASE*shown);}
        canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP,POINTS*4,corners,0,null,0,tints,0,null,0,0,plain);
        // The three wide faint strokes of the glow add up to this much at the line and to nothing six points away.
        float reach=GLOW_WIDTHS[0]*density/2,glowing=OPACITY*2*weight*GLOW_OPACITY*presence*0.38f,half=line.getStrokeWidth()/2,edge=Math.max(1,density/2),solid=OPACITY*2*shown;
        band(canvas,-reach,0,0,glowing);band(canvas,0,glowing,reach,0);
        band(canvas,-half-edge,0,-half,solid);band(canvas,-half,solid,half,solid);band(canvas,half,solid,half+edge,0);
    }
    /** A band along the line between two distances from it, shaded from one strength to the other. */
    private void band(Canvas canvas,float from,float fromAlpha,float to,float toAlpha){
        int first=withAlpha(color,fromAlpha),second=withAlpha(color,toAlpha);
        for(int j=0;j<POINTS;j++){
            corners[4*j]=px[j]+nx[j]*from;corners[4*j+1]=py[j]+ny[j]*from;corners[4*j+2]=px[j]+nx[j]*to;corners[4*j+3]=py[j]+ny[j]*to;
            tints[2*j]=first;tints[2*j+1]=second;}
        canvas.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP,POINTS*4,corners,0,null,0,tints,0,null,0,0,plain);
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
