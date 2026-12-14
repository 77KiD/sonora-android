package org.sonora.personal;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.net.LocalServerSocket;
import android.net.LocalSocket;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;

/**
 * The app's end of native/soloist: Soloist's sound, name lookups and network interfaces come here over one abstract
 * Unix socket, since its glibc cannot reach Android's own. Each connection starts with one line saying what it is for;
 * native/soloist/pulse.c and preload.c describe the messages.
 */
final class SoloistBridge {
    private static LocalServerSocket server;
    private static final String NAME="org.sonora.soloist."+android.os.Process.myPid();

    private SoloistBridge(){}

    /** The streams that play now, how loud the app lets them be over what Soloist asks, and until when they are held silent. */
    private static final java.util.concurrent.CopyOnWriteArrayList<Sound> SOUNDS=new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile float level=1f;
    private static volatile long silentUntil;
    /** Whether Sonora plays a song of another service now, so that nothing of Soloist's may be heard over it. */
    private static volatile boolean blocked;
    /** Holds Soloist silent while Sonora plays a song of another service, whatever Soloist does: a pause it was sent
     *  may come late or not at all, and Spotify goes on by itself with songs it picks at the end of a list. */
    static boolean blocked(){return blocked;}
    /** Whether Soloist is held silent because another app has the audio focus: a pause sent to it may not arrive. */
    private static volatile boolean hushed;
    static boolean hushed(){return hushed;}
    static void hush(boolean now){
        if(now==hushed)return;
        hushed=now;for(Sound s:SOUNDS)s.apply();
        Soloist.timed(now?"sound: held silent, another app has the audio focus":"sound: no longer held silent for another app");
    }
    static void block(boolean now){
        if(now==blocked)return;
        blocked=now;for(Sound s:SOUNDS)s.apply();
        Soloist.timed(now?"sound: held silent, Sonora plays another service's song":"sound: no longer held silent for another service's song");
    }
    /** Turns Soloist's sound down for another app's short sound, and up again: 1 is as loud as Soloist asks. */
    static void level(float now){
        if(now==level)return;
        level=now;for(Sound s:SOUNDS)s.apply();
        if(!SOUNDS.isEmpty())Soloist.timed("sound: let through at "+Math.round(now*100)+"%");
    }
    /** Holds Soloist's sound silent for at most this long, for a song it plays that Sonora is about to replace. */
    static void silence(long millis){
        long until=System.nanoTime()+millis*1_000_000L;silentUntil=until;
        for(Sound s:SOUNDS)s.apply();
        Soloist.timed("sound: held silent for up to "+millis+" ms");
        Thread back=new Thread(()->{
            try{Thread.sleep(millis+30);}catch(InterruptedException e){return;}
            if(silentUntil==until){silentUntil=0;for(Sound s:SOUNDS)s.apply();Soloist.timed("sound: no longer held silent, the time is up");}
        },"soloist-silence");
        back.setDaemon(true);back.start();
    }
    static void sound(){
        if(silentUntil==0)return;
        silentUntil=0;for(Sound s:SOUNDS)s.apply();Soloist.timed("sound: no longer held silent");
    }
    static String name(){return NAME;}
    /** Whether Soloist sounds now: it has a stream that is not paused. */
    static boolean sounding(){for(Sound s:SOUNDS)if(!s.corked)return true;return false;}

    static synchronized void start(Context context)throws IOException{
        if(server!=null)return;
        server=new LocalServerSocket(NAME);
        LocalServerSocket listening=server;
        Thread accept=new Thread(()->{
            while(true){
                LocalSocket socket;try{socket=listening.accept();}catch(IOException e){return;}
                // Only this app's own processes may talk to it: Soloist runs as the app.
                try{if(socket.getPeerCredentials().getUid()!=android.os.Process.myUid()){socket.close();continue;}}catch(IOException e){continue;}
                Thread serve=new Thread(()->serve(context.getApplicationContext(),socket),"soloist-bridge");serve.setDaemon(true);serve.start();
            }
        },"soloist-accept");
        accept.setDaemon(true);accept.start();
    }

    private static void serve(Context context,LocalSocket socket){
        try(LocalSocket s=socket){
            InputStream in=s.getInputStream();OutputStream out=s.getOutputStream();
            String first=line(in);if(first==null)return;
            if(first.startsWith("R ")){out.write(resolve(first.substring(2).trim()).getBytes(StandardCharsets.UTF_8));out.flush();}
            else if(first.equals("I")){out.write(interfaces().getBytes(StandardCharsets.UTF_8));out.flush();}
            else if(first.startsWith("A ")){new Sound(first,in,out).run();}
        }catch(Exception e){Soloist.note("bridge: "+e);}
    }

    private static String line(InputStream in)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int c;(c=in.read())!=-1;){if(c=='\n')return b.toString("UTF-8");if(b.size()>512)return null;b.write(c);}
        return null;
    }

    private static String bare(InetAddress a){String t=a.getHostAddress();int at=t.indexOf('%');return at<0?t:t.substring(0,at);}

    private static String resolve(String host){
        StringBuilder answer=new StringBuilder();
        try{for(InetAddress a:InetAddress.getAllByName(host))answer.append(bare(a)).append('\n');}
        catch(Exception e){Soloist.note("cannot resolve "+host+": "+e.getClass().getSimpleName());}
        return answer.append('\n').toString();
    }

    /** As glibc's flags: up 0x1, broadcast 0x2, loopback 0x8, point-to-point 0x10, running 0x40, multicast 0x1000. */
    private static String interfaces(){
        StringBuilder answer=new StringBuilder();
        try{
            for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){
                if(!n.isUp())continue;
                int flags=0x1|0x40;if(n.isLoopback())flags|=0x8;if(n.isPointToPoint())flags|=0x10;if(n.supportsMulticast())flags|=0x1000;
                for(InterfaceAddress a:n.getInterfaceAddresses()){
                    InetAddress address=a.getAddress();if(address==null)continue;
                    int f=flags;if(!(address instanceof Inet6Address)&&a.getBroadcast()!=null)f|=0x2;
                    answer.append(n.getName()).append(' ').append(f).append(' ').append(bare(address)).append(' ').append(a.getNetworkPrefixLength()).append('\n');
                }
            }
        }catch(Exception e){Soloist.note("cannot list interfaces: "+e);}
        return answer.append('\n').toString();
    }

    /** One playback stream: samples into an AudioTrack, and how much has been heard back to Soloist. */
    private static final class Sound{
        final InputStream in;final OutputStream out;final AudioTrack track;final int frame;
        final ArrayDeque<byte[]> queue=new ArrayDeque<>();
        /** Held while sound goes into the track, so a flush never has older sound land after it. */
        final Object gate=new Object();
        volatile boolean corked=true;boolean closed;long received,base;long headBase;int underruns;
        /** Counts the flushes: sound taken from the queue before one is dropped. */
        volatile int flushes;
        /** How much went into the track, how often Soloist was told the sound ran dry, and what was last said of the volume. */
        long given;int dry,told;boolean silent;
        /** How loud Soloist asks the stream to be; the app's own level and silence go over it. */
        volatile float loud=1f;
        void apply(){try{track.setVolume(blocked||hushed||System.nanoTime()<silentUntil?0f:loud*level);}catch(Exception ignored){}}
        /** When the track was last set playing: it starts empty, and running dry in that moment is not Soloist's doing. */
        volatile long startedAt;

        Sound(String header,InputStream in,OutputStream out)throws IOException{
            this.in=in;this.out=out;
            String[] parts=header.split(" ");if(parts.length<4)throw new IOException("bad header");
            boolean floats=parts[1].equals("f32le");int rate=Integer.parseInt(parts[2]),channels=Integer.parseInt(parts[3]);
            if(channels<1||channels>2)throw new IOException("channels "+channels);
            int encoding=floats?AudioFormat.ENCODING_PCM_FLOAT:AudioFormat.ENCODING_PCM_16BIT;
            int mask=channels==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
            frame=channels*(floats?4:2);
            int minimum=AudioTrack.getMinBufferSize(rate,mask,encoding);
            int size=Math.max(minimum*2,rate*frame/5);
            track=new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(mask).build())
                .setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build();
            Soloist.timed("sound: "+parts[1]+" "+rate+" Hz, "+channels+" channels, buffer "+size);
        }

        /** Where the stream stands, for the log: what came from Soloist, what went to Android and what was heard. */
        private String counts(){return "received "+received+", given to Android "+given+", heard "+heard()+", waiting here "+waitingHere();}
        private long waitingHere(){long sum=0;for(byte[] piece:queue)sum+=piece.length;return sum;}
        private long heard(){return Math.min(received,base+(head()-headBase)*frame);}

        void run()throws IOException{
            Thread writer=new Thread(this::write,"soloist-sound");writer.setDaemon(true);writer.start();
            Thread reporter=new Thread(this::report,"soloist-played");reporter.setDaemon(true);reporter.start();
            SOUNDS.add(this);apply();
            DataInputStream data=new DataInputStream(in);
            try{
                while(true){
                    int type=data.read();if(type<0)break;
                    byte[] length=new byte[4];data.readFully(length);
                    int size=ByteBuffer.wrap(length).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    if(size<0||size>1<<20)throw new IOException("message size "+size);
                    byte[] payload=new byte[size];data.readFully(payload);
                    synchronized(this){
                        switch(type){
                            case 'D':queue.addLast(payload);received+=size;notifyAll();break;
                            case 'C':
                                corked=size>0&&payload[0]!=0;
                                if(corked)track.pause();else{startedAt=System.nanoTime();track.play();}
                                Soloist.timed("sound: "+(corked?"paused":"playing")+", "+counts());
                                // Wi-Fi is held awake while it sounds, and a long silence stops Soloist (SoloistService).
                                Soloist.changed();SoloistRemote.nudge();
                                // A song Sonora's player did not start has no one else to hold the audio focus for it.
                                if(corked)SoloistFocus.quiet();else SoloistFocus.sounds();
                                notifyAll();break;
                            case 'F':
                                Soloist.timed("sound: flushed, "+counts());
                                queue.clear();flushes++;
                                boolean playing=!corked;
                                // The pause lets go of a write that waits for room, and the gate keeps what it held out of the emptied track.
                                track.pause();
                                synchronized(gate){track.flush();base=received;headBase=head();}
                                if(playing){startedAt=System.nanoTime();track.play();}
                                notifyAll();break;
                            case 'V':
                                if(size==4){
                                    float v=Math.min(1f,(ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).getInt()&0xffffffffL)/65536f);loud=v;apply();
                                    // A volume that goes to nothing or comes back is told each time; steps in between a few times.
                                    boolean none=v<=0f;
                                    if(none!=silent||told<8){told++;silent=none;Soloist.timed("sound: volume "+Math.round(v*100)+"%");}
                                }
                                break;
                            default:break;
                        }
                    }
                }
            }finally{
                String end;
                SOUNDS.remove(this);Soloist.changed();
                synchronized(this){end=counts()+", ran dry "+dry+" times";closed=true;queue.clear();notifyAll();}
                try{track.pause();track.flush();track.stop();}catch(Exception ignored){}
                track.release();
                Soloist.timed("sound: stream closed, "+end);
            }
        }

        private long head(){return track.getPlaybackHeadPosition()&0xffffffffL;}

        /**
         * Hands the sound to Android in the order it came. A track that is paused takes only what fits and gives the
         * rest back at once, so sound waits here while Soloist holds the stream paused, and what a write left over is
         * written after it: dropping either would leave Soloist counting sound nobody heard as still waiting, with no
         * room to send more.
         */
        private void write(){
            boolean refused=false;
            while(true){
                byte[] piece;int mine;
                synchronized(this){
                    while((queue.isEmpty()||corked)&&!closed)try{wait();}catch(InterruptedException e){return;}
                    if(closed)return;
                    piece=queue.removeFirst();mine=flushes;
                }
                ByteBuffer rest=ByteBuffer.wrap(piece);
                while(rest.hasRemaining()){
                    synchronized(this){
                        while(corked&&!closed&&flushes==mine)try{wait();}catch(InterruptedException e){return;}
                        if(closed)return;
                    }
                    int wrote;
                    synchronized(gate){
                        if(flushes!=mine)break;
                        try{wrote=track.write(rest,rest.remaining(),AudioTrack.WRITE_BLOCKING);}catch(Exception e){Soloist.timed("sound: Android would not take the sound: "+e);return;}
                    }
                    if(wrote>0){synchronized(this){given+=wrote;}refused=false;continue;}
                    if(wrote<0&&!refused){refused=true;Soloist.timed("sound: Android would not take the sound: error "+wrote);}
                    // Nothing fitted, or the track has to be given a moment to come back.
                    try{Thread.sleep(wrote<0?100:10);}catch(InterruptedException e){return;}
                }
            }
        }

        /** Every 50 ms: the bytes heard so far, and any underrun since the last report. */
        private void report(){
            byte[] message=new byte[13];
            boolean toldPaused=false;int seen=flushes;
            while(true){
                try{Thread.sleep(50);}catch(InterruptedException e){return;}
                long played;int under;
                synchronized(this){
                    // A paused track hears nothing more: once Soloist has been told where it stopped, the reports
                    // wait for the sound to go on, instead of waking the phone twenty times a second.
                    // A flush while paused moves where the sound stands, which is told once more.
                    while(corked&&toldPaused&&flushes==seen&&!closed)try{wait();}catch(InterruptedException e){return;}
                    if(closed)return;
                    toldPaused=corked;seen=flushes;
                    played=heard();
                    under=track.getUnderrunCount();
                }
                try{
                    ByteBuffer b=ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN);b.put((byte)'P');b.putInt(8);b.putLong(played);
                    // A track set playing has nothing in it for a moment; telling Soloist of that makes it stop and start again.
                    boolean ran=under>underruns&&!corked&&System.nanoTime()-startedAt>300_000_000L;
                    synchronized(out){out.write(message);if(ran){out.write(new byte[]{'U',0,0,0,0});}out.flush();}
                    if(ran){int count;synchronized(this){count=++dry;}if(count<=5)Soloist.timed("sound: ran dry, Soloist is told");}
                    underruns=under;
                }catch(IOException e){return;}
            }
        }
    }
}
