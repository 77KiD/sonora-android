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
    static String name(){return NAME;}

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
        boolean corked=true,closed;long received,base;long headBase;int underruns;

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
            Soloist.note("sound: "+parts[1]+" "+rate+" Hz, "+channels+" channels, buffer "+size);
        }

        void run()throws IOException{
            Thread writer=new Thread(this::write,"soloist-sound");writer.setDaemon(true);writer.start();
            Thread reporter=new Thread(this::report,"soloist-played");reporter.setDaemon(true);reporter.start();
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
                            case 'C':corked=size>0&&payload[0]!=0;if(corked)track.pause();else track.play();break;
                            case 'F':
                                queue.clear();
                                boolean playing=!corked;track.pause();track.flush();
                                base=received;headBase=head();if(playing)track.play();break;
                            case 'V':if(size==4){float v=Math.min(1f,(ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).getInt()&0xffffffffL)/65536f);track.setVolume(v);}break;
                            default:break;
                        }
                    }
                }
            }finally{
                synchronized(this){closed=true;queue.clear();notifyAll();}
                try{track.pause();track.flush();track.stop();}catch(Exception ignored){}
                track.release();
                Soloist.note("sound: stream closed after "+received+" bytes");
            }
        }

        private long head(){return track.getPlaybackHeadPosition()&0xffffffffL;}

        private void write(){
            while(true){
                byte[] piece;
                synchronized(this){
                    while(queue.isEmpty()&&!closed)try{wait();}catch(InterruptedException e){return;}
                    if(closed)return;
                    piece=queue.removeFirst();
                }
                try{track.write(ByteBuffer.wrap(piece),piece.length,AudioTrack.WRITE_BLOCKING);}catch(Exception e){return;}
            }
        }

        /** Every 50 ms: the bytes heard so far, and any underrun since the last report. */
        private void report(){
            byte[] message=new byte[13];
            while(true){
                try{Thread.sleep(50);}catch(InterruptedException e){return;}
                long played;int under;
                synchronized(this){
                    if(closed)return;
                    played=Math.min(received,base+(head()-headBase)*frame);
                    under=track.getUnderrunCount();
                }
                try{
                    ByteBuffer b=ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN);b.put((byte)'P');b.putInt(8);b.putLong(played);
                    synchronized(out){out.write(message);if(under>underruns&&!corked){out.write(new byte[]{'U',0,0,0,0});}out.flush();}
                    underruns=under;
                }catch(IOException e){return;}
            }
        }
    }
}
