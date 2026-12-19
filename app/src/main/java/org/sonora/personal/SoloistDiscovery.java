package org.sonora.personal;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Helps Spotify apps find this phone's Soloist. Soloist announces itself on the network with its own mDNS, which may not
 * get through on Android, so the same service is also announced through Android's own service discovery. What each
 * path sees is written into Soloist's log, because being found is the one way to sign Soloist in.
 */
final class SoloistDiscovery{
    private static final String TYPE="_spotify-connect._tcp";
    private static final String SERVICE=TYPE+".local";
    private static final Object LOCK=new Object();
    private static NsdManager manager;
    private static NsdManager.RegistrationListener announced;
    private static int run;

    private SoloistDiscovery(){}

    /** Called once Soloist says where its sign-in endpoint listens. */
    static void start(Context context,int port,String path){
        Context app=context.getApplicationContext();
        int mine;
        synchronized(LOCK){mine=++run;}
        Thread worker=new Thread(()->{
            endpoint(port,path);
            for(NetworkInterface network:networks())question(network);
            announce(app,port,path,mine);
            browse(app,mine);
        },"soloist-discovery");
        worker.setDaemon(true);worker.start();
    }

    static void stop(){
        NsdManager nsd;NsdManager.RegistrationListener listener;
        synchronized(LOCK){run++;nsd=manager;listener=announced;announced=null;}
        if(nsd!=null&&listener!=null)try{nsd.unregisterService(listener);}catch(RuntimeException ignored){}
    }

    private static boolean current(int mine){synchronized(LOCK){return run==mine;}}

    /** Asks Soloist's sign-in endpoint what it is, the first thing a Spotify app does after finding it. */
    private static void endpoint(int port,String path){
        HttpURLConnection connection=null;
        try{
            connection=(HttpURLConnection)new URL("http://127.0.0.1:"+port+path+"?action=getInfo").openConnection();
            connection.setConnectTimeout(3000);connection.setReadTimeout(3000);
            int code=connection.getResponseCode();
            ByteArrayOutputStream body=new ByteArrayOutputStream();
            try(InputStream in=code<400?connection.getInputStream():connection.getErrorStream()){
                byte[] buffer=new byte[4096];int n;
                while(in!=null&&(n=in.read(buffer))>0&&body.size()<65536)body.write(buffer,0,n);
            }
            JSONObject info=new JSONObject(body.toString("UTF-8"));
            Soloist.note("discovery: sign-in endpoint on port "+port+" answers HTTP "+code+", status "+info.optInt("status")+" "+info.optString("statusString")
                +", name \""+info.optString("remoteName")+"\", type "+info.optString("deviceType")+", signed in: "+(info.optString("activeUser").isEmpty()?"no":"yes"));
        }catch(Exception e){
            Soloist.note("discovery: sign-in endpoint on port "+port+" does not answer: "+e);
        }finally{if(connection!=null)connection.disconnect();}
    }

    /** The interfaces a Spotify app on this network, or on this phone, would look on. */
    private static List<NetworkInterface> networks(){
        List<NetworkInterface> out=new ArrayList<>();
        try{
            for(NetworkInterface network:Collections.list(NetworkInterface.getNetworkInterfaces())){
                if(!network.isUp()||network.isLoopback()||!network.supportsMulticast()||address(network)==null)continue;
                out.add(network);
            }
        }catch(Exception e){Soloist.note("discovery: cannot list the network interfaces: "+e);}
        if(out.isEmpty())Soloist.note("discovery: no network interface that carries multicast is up; is the Wi-Fi on?");
        return out;
    }

    private static InetAddress address(NetworkInterface network){
        for(InetAddress a:Collections.list(network.getInetAddresses()))if(a instanceof Inet4Address)return a;
        return null;
    }

    /** Asks for Spotify Connect devices the way another app on this phone would, and notes who answers. */
    private static void question(NetworkInterface network){
        String where=network.getName()+" ("+address(network).getHostAddress()+")";
        try(MulticastSocket socket=new MulticastSocket(null)){
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(Mdns.PORT));
            socket.setNetworkInterface(network);
            socket.setTimeToLive(255);
            InetSocketAddress group=new InetSocketAddress(InetAddress.getByName(Mdns.GROUP),Mdns.PORT);
            socket.joinGroup(group,network);
            byte[] question=Mdns.question(SERVICE);
            socket.send(new DatagramPacket(question,question.length,group));
            boolean heardOwn=false;
            List<String> answers=new ArrayList<>();
            long until=System.currentTimeMillis()+2500;
            byte[] buffer=new byte[9000];
            while(true){
                long left=until-System.currentTimeMillis();
                if(left<=0)break;
                socket.setSoTimeout((int)left);
                DatagramPacket packet=new DatagramPacket(buffer,buffer.length);
                try{socket.receive(packet);}catch(SocketTimeoutException e){break;}
                if(Mdns.isQuestion(buffer,packet.getLength())){heardOwn=true;continue;}
                List<String> names=Mdns.instances(buffer,packet.getLength(),SERVICE);
                if(names==null||names.isEmpty())continue;
                String answer=packet.getAddress().getHostAddress()+" for "+String.join(", ",names);
                if(!answers.contains(answer))answers.add(answer);
            }
            Soloist.note("discovery: mDNS question on "+where+": own question heard back: "+(heardOwn?"yes":"no")+"; "
                +(answers.isEmpty()?"no answer":"answered by "+String.join("; ",answers)));
        }catch(Exception e){
            Soloist.note("discovery: mDNS question on "+where+" failed: "+e);
        }
    }

    /** Announces Soloist's sign-in endpoint through Android, with the description Soloist gives it itself. */
    private static void announce(Context app,int port,String path,int mine){
        NsdManager nsd=app.getSystemService(NsdManager.class);
        if(nsd==null){Soloist.note("discovery: this phone has no service discovery");return;}
        NsdServiceInfo info=new NsdServiceInfo();
        info.setServiceName(Soloist.DEVICE);info.setServiceType(TYPE);info.setPort(port);
        info.setAttribute("CPath",path);info.setAttribute("VERSION","1.0");info.setAttribute("Stack","SP");
        NsdManager.RegistrationListener listener=new NsdManager.RegistrationListener(){
            @Override public void onServiceRegistered(NsdServiceInfo registered){Soloist.note("discovery: Android announces Soloist as \""+registered.getServiceName()+"\" on port "+port);}
            @Override public void onRegistrationFailed(NsdServiceInfo failed,int error){Soloist.note("discovery: Android would not announce Soloist: error "+error);}
            @Override public void onServiceUnregistered(NsdServiceInfo gone){}
            @Override public void onUnregistrationFailed(NsdServiceInfo failed,int error){}
        };
        synchronized(LOCK){
            if(run!=mine)return;
            manager=nsd;announced=listener;
        }
        try{nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,listener);}
        catch(RuntimeException e){
            synchronized(LOCK){if(announced==listener)announced=null;}
            Soloist.note("discovery: Android would not announce Soloist: "+e);
        }
    }

    /** Lists the Connect devices Android itself finds for a few seconds: Soloist should be among them. */
    private static void browse(Context app,int mine){
        NsdManager nsd=app.getSystemService(NsdManager.class);
        if(nsd==null||!current(mine))return;
        List<String> found=Collections.synchronizedList(new ArrayList<>());
        NsdManager.DiscoveryListener listener=new NsdManager.DiscoveryListener(){
            @Override public void onStartDiscoveryFailed(String type,int error){Soloist.note("discovery: Android cannot look for Connect devices: error "+error);}
            @Override public void onStopDiscoveryFailed(String type,int error){}
            @Override public void onDiscoveryStarted(String type){}
            @Override public void onDiscoveryStopped(String type){}
            @Override public void onServiceFound(NsdServiceInfo service){if(!found.contains(service.getServiceName()))found.add(service.getServiceName());}
            @Override public void onServiceLost(NsdServiceInfo service){}
        };
        try{
            nsd.discoverServices(TYPE,NsdManager.PROTOCOL_DNS_SD,listener);
            try{Thread.sleep(6000);}catch(InterruptedException ignored){}
            try{nsd.stopServiceDiscovery(listener);}catch(RuntimeException ignored){}
            List<String> names;
            synchronized(found){names=new ArrayList<>(found);}
            Soloist.note("discovery: Connect devices Android finds on the network: "+(names.isEmpty()?"none":String.join(", ",names)));
        }catch(RuntimeException e){
            Soloist.note("discovery: Android cannot look for Connect devices: "+e);
        }
    }
}
