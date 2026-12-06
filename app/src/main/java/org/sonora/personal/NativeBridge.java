package org.sonora.personal;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import org.json.JSONObject;

/** Process-wide bridge. Native audio callbacks outlive the Activity and are owned by the service. */
final class NativeBridge {
    static final NativeBridge INSTANCE=new NativeBridge();
    final boolean available;
    volatile boolean connected=false;
    private AudioTrack output;
    private final Object audioLock=new Object();
    private NativeBridge() {
        boolean loaded;
        try { System.loadLibrary("sonora_android"); nativeInit(); loaded=true; }
        catch(UnsatisfiedLinkError e) { loaded=false; }
        available=loaded;
    }
    private native void nativeInit();
    private native String nativeCall(String command,String payload);
    JSONObject call(String command,JSONObject payload) throws Exception {
        if(!available) throw new IllegalStateException("native core unavailable");
        JSONObject response=new JSONObject(nativeCall(command,payload.toString()));
        if(!response.optBoolean("ok")) throw new RequestException(response.optString("error","spotify_request_failed"),response.optString("stage","request"));
        if(command.equals("connect"))connected=true;
        if(command.equals("logout"))connected=false;
        return response.getJSONObject("data");
    }
    JSONObject call(String command) throws Exception { return call(command,new JSONObject()); }
    static final class RequestException extends Exception {
        final String code,stage;RequestException(String code){this(code,"android");}RequestException(String code,String stage){super(code);this.code=code;this.stage=stage;}
    }
    @SuppressWarnings("unused") public void pcmStart() {
        synchronized(audioLock) {
            if(output==null) {
                int size=Math.max(44100*4,AudioTrack.getMinBufferSize(44100,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT));
                output=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build();
            }
            output.play();
        }
    }
    @SuppressWarnings("unused") public void pcmStop() {
        synchronized(audioLock) { if(output!=null) { output.pause(); output.flush(); } }
    }
    @SuppressWarnings("unused") public void pcmWrite(short[] samples) {
        synchronized(audioLock) {
            if(output==null) return;
            int offset=0;
            while(offset<samples.length) {
                int written=output.write(samples,offset,samples.length-offset,AudioTrack.WRITE_BLOCKING);
                if(written<=0) throw new IllegalStateException("audio write failed");
                offset+=written;
            }
        }
    }
    void duck(boolean ducked) { synchronized(audioLock) { if(output!=null) output.setVolume(ducked?0.2f:1f); } }
    void releaseAudio() { synchronized(audioLock) { if(output!=null) { output.pause(); output.flush(); output.release(); output=null; } } }
}
