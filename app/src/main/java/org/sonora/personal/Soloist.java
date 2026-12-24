package org.sonora.personal;

import android.content.Context;
import android.os.Build;
import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Spotify's Soloist player, run on the phone itself. Experimental.
 *
 * Soloist is a Linux program built against glibc. The app ships glibc's loader and libraries, a stand-in for
 * PulseAudio and a preload for the network (scripts/soloist-runtime.py, native/soloist), and downloads Soloist from
 * Spotify only when the listener asks. Android lets an app run programs only from its own native library folder, so
 * Soloist is started through glibc's loader from there, which then reads Soloist from the app's files.
 *
 * Soloist then shows up as a Spotify Connect device named {@link #DEVICE}: the listener signs it in once by picking it
 * in the Spotify app, and from then on Sonora starts songs on it through the Web API as it does for the computer's.
 */
final class Soloist {
    static final String DEVICE="Sonora Phone Soloist";
    static final String DASHBOARD="https://developer.spotify.com/dashboard/soloist";
    static final String TERMS="https://www.spotify.com/legal/end-user-agreement/";
    private static final String ARCHIVE="https://soloist-builds.spotifycdn.com/soloist_release_arm64.tar.gz";
    private static final long ARCHIVE_LIMIT=64L*1024*1024,PROGRAM_LIMIT=128L*1024*1024;
    /** Spotify stops a Soloist build 90 days after it was built (its exit code 10). */
    private static final int LIFE_DAYS=90,EXPIRED=10;
    /** The name glibc looks for, and the name the app ships it under (scripts/soloist-runtime.py keeps the same list). */
    private static final String[][] LIBRARIES={
        {"ld-linux-aarch64.so.1","libsoloist_ld.so"},{"libc.so.6","libsoloist_c.so"},{"libm.so.6","libsoloist_m.so"},
        {"libpthread.so.0","libsoloist_pthread.so"},{"libdl.so.2","libsoloist_dl.so"},{"librt.so.1","libsoloist_rt.so"},
        {"libatomic.so.1","libsoloist_atomic.so"},{"libgcc_s.so.1","libsoloist_gcc_s.so"},{"libpulse.so.0","libsoloist_pulse.so"}};

    enum State{STOPPED,STARTING,WAITING_LOGIN,RUNNING}
    interface Listener{void changed();}

    private static final Object LOCK=new Object();
    private static final ArrayDeque<String> LOG=new ArrayDeque<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS=new CopyOnWriteArrayList<>();
    private static Process process;
    private static volatile State state=State.STOPPED;
    private static volatile int exitCode=Integer.MIN_VALUE;
    private static volatile String version;
    /** Soloist said the API key did not let it sign in. */
    private static volatile boolean keyRefused;

    private Soloist(){}

    static File home(Context c){return new File(c.getFilesDir(),"soloist");}
    private static File program(Context c){return new File(home(c),"soloist");}
    private static File libraries(Context c){return new File(home(c),"lib");}
    private static File data(Context c){return new File(home(c),"data");}
    private static File certificates(Context c){return new File(home(c),"cacert.pem");}
    private static File cache(Context c){return new File(c.getCacheDir(),"soloist");}
    private static String nativeDir(Context c){return c.getApplicationInfo().nativeLibraryDir;}

    /** Whether this phone and this build of the app can run Soloist at all. */
    static boolean supported(Context c){
        boolean arm64=false;for(String abi:Build.SUPPORTED_64_BIT_ABIS)if(abi.equals("arm64-v8a"))arm64=true;
        return arm64&&new File(nativeDir(c),"libsoloist_ld.so").isFile()&&new File(nativeDir(c),"libsoloist_pulse.so").isFile();
    }
    static boolean installed(Context c){return program(c).isFile();}
    /** Whether Soloist is set up and only needs starting. */
    static boolean startable(Context c){return !running()&&supported(c)&&installed(c)&&!key(c).isEmpty();}
    private static volatile long startedAt;
    /** How long ago Soloist was started, in milliseconds: its stored sign-in takes a few seconds to come back. */
    static long age(){return android.os.SystemClock.elapsedRealtime()-startedAt;}
    /** What Soloist's control API says of its sign-in, which is surer than the wording of its log. */
    static void signedIn(boolean in){
        if(in)keepSignIn(true);
        State next=in?State.RUNNING:State.WAITING_LOGIN;
        synchronized(LOCK){if(process==null||!process.isAlive()||state==next||state==State.STOPPED)return;state=next;}
        note(in?"api: Soloist is signed in":"api: Soloist is not signed in");
        changed();
    }
    static State state(){return state;}
    /** Whether this phone's Soloist was signed in when it last said. It keeps its sign-in, so it is again once it is
     *  started: Spotify songs already on the phone can then be played with no sign-in of Sonora's own. */
    static boolean keptSignIn(Context c){return archive(c).getBoolean("signed_in",false);}
    private static void keepSignIn(boolean in){
        Context c=context;if(c==null||keptSignIn(c)==in)return;
        archive(c).edit().putBoolean("signed_in",in).apply();changed();
    }
    static int exitCode(){return exitCode;}
    static boolean expired(){return exitCode==EXPIRED;}
    static boolean keyRefused(){return keyRefused;}
    static void listen(Listener l){LISTENERS.addIfAbsent(l);}
    static void unlisten(Listener l){LISTENERS.remove(l);}
    static void changed(){for(Listener l:LISTENERS)l.changed();}

    static String log(){synchronized(LOG){return String.join("\n",LOG);}}
    static void note(String line){
        android.util.Log.i("SonoraSoloist",line);
        synchronized(LOG){LOG.addLast(line);while(LOG.size()>600)LOG.removeFirst();}
    }
    /**
     * Lines Soloist writes by the dozen for every song, about what it reports to Spotify and how long things took.
     * None has helped to explain a fault, and they pushed the lines that do out of the log before it was copied.
     */
    private static final String[] CHATTER={" timeline_reporter: "," StreamReporter: ","TimeMeasurement for "," ConcurrentCollector ","list_transform::resolvePlaybackRequestForItem","Anchor observer","remove anchor observers"," updateCurrentClipSlice"," Update! reason: periodic"};
    private static boolean chatter(String line){for(String part:CHATTER)if(line.contains(part))return true;return false;}

    // ---- API key ---------------------------------------------------------------------------------------------------

    static String key(Context c){try{String k=new SecureStore(c,"soloist").read();return k==null?"":k.trim();}catch(Exception e){return "";}}
    static void saveKey(Context c,String key)throws Exception{
        key=key.trim();if(key.isEmpty())new SecureStore(c,"soloist").clear();else new SecureStore(c,"soloist").save(key);
    }

    // ---- Install ---------------------------------------------------------------------------------------------------

    interface Progress{void at(long done,long total);}

    /** Downloads Spotify's arm64 Linux build and keeps the program out of it. */
    static void download(Context c,Progress progress,AtomicBoolean cancelled)throws Exception{
        HttpURLConnection connection=open(ARCHIVE);
        try{
            String offered=tag(connection);
            long total=connection.getContentLengthLong();if(total>ARCHIVE_LIMIT)throw new IOException("archive too large");
            File partial=new File(home(c),"soloist.part");home(c).mkdirs();
            boolean found=false;
            try(InputStream raw=new Counting(connection.getInputStream(),total,progress,cancelled);
                GZIPInputStream archive=new GZIPInputStream(raw,65536)){
                byte[] header=new byte[512];
                while(readFully(archive,header)){
                    if(isZero(header))break;
                    String name=text(header,0,100),prefix=text(header,345,155);if(!prefix.isEmpty())name=prefix+"/"+name;
                    long size=Long.parseLong(text(header,124,12).trim().isEmpty()?"0":text(header,124,12).trim(),8);
                    char type=(char)header[156];
                    String base=name.substring(name.lastIndexOf('/')+1);
                    if((type=='0'||type==0)&&base.equals("soloist")){
                        if(size>PROGRAM_LIMIT)throw new IOException("program too large");
                        try(OutputStream out=new FileOutputStream(partial)){copy(archive,out,size);}
                        skip(archive,(512-size%512)%512);found=true;break;
                    }
                    skip(archive,size+(512-size%512)%512);
                }
            }
            if(!found){partial.delete();throw new IOException("no soloist in the archive");}
            stop();
            if(!partial.renameTo(program(c)))throw new IOException("cannot install");
            version=null;exitCode=Integer.MIN_VALUE;
            // What was known of the old build's last day is not true of this one: version() reads the new one's.
            SoloistReminder.forget(c);
            archive(c).edit().putString(HAVE,offered).putString(OFFERED,offered).putLong(ASKED,System.currentTimeMillis()).apply();
            note("downloaded Soloist, "+program(c).length()+" bytes");
        }finally{connection.disconnect();}
        changed();
    }

    /** Follows redirects only to Spotify's own hosts, as the desktop app does. */
    private static HttpURLConnection open(String address)throws IOException{return open(address,"GET");}
    private static HttpURLConnection open(String address,String method)throws IOException{
        for(int hop=0;hop<5;hop++){
            URL url=new URL(address);String host=url.getHost().toLowerCase(Locale.ROOT);
            if(!url.getProtocol().equals("https")||!(host.equals("spotifycdn.com")||host.endsWith(".spotifycdn.com")||host.equals("spotify.com")||host.endsWith(".spotify.com")))
                throw new IOException("unexpected host "+host);
            HttpURLConnection connection=(HttpURLConnection)url.openConnection();
            connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(15000);connection.setReadTimeout(60000);
            connection.setRequestMethod(method);
            int code=connection.getResponseCode();
            if(code/100==3){String next=connection.getHeaderField("Location");connection.disconnect();if(next==null)throw new IOException("redirect");address=new URL(url,next).toString();continue;}
            if(code!=200){connection.disconnect();throw new IOException("HTTP "+code);}
            return connection;
        }
        throw new IOException("too many redirects");
    }

    private static final class Counting extends java.io.FilterInputStream{
        final long total;final Progress progress;final AtomicBoolean cancelled;long done,shown;
        Counting(InputStream in,long total,Progress progress,AtomicBoolean cancelled){super(in);this.total=total;this.progress=progress;this.cancelled=cancelled;}
        @Override public int read()throws IOException{byte[] one=new byte[1];int n=read(one,0,1);return n<0?-1:one[0]&0xff;}
        @Override public int read(byte[] b,int off,int len)throws IOException{
            if(cancelled!=null&&cancelled.get())throw new IOException("cancelled");
            int n=super.read(b,off,len);
            if(n>0){done+=n;if(done>ARCHIVE_LIMIT)throw new IOException("archive too large");if(progress!=null&&done-shown>=256*1024){shown=done;progress.at(done,total);}}
            return n;
        }
    }
    private static boolean readFully(InputStream in,byte[] b)throws IOException{int at=0;while(at<b.length){int n=in.read(b,at,b.length-at);if(n<0)return false;at+=n;}return true;}
    private static boolean isZero(byte[] b){for(byte x:b)if(x!=0)return false;return true;}
    private static String text(byte[] b,int at,int length){int end=at;while(end<at+length&&b[end]!=0)end++;return new String(b,at,end-at,StandardCharsets.US_ASCII);}
    private static void copy(InputStream in,OutputStream out,long size)throws IOException{byte[] buffer=new byte[65536];while(size>0){int n=in.read(buffer,0,(int)Math.min(buffer.length,size));if(n<0)throw new IOException("archive ended early");out.write(buffer,0,n);size-=n;}}
    private static void skip(InputStream in,long size)throws IOException{byte[] buffer=new byte[65536];while(size>0){int n=in.read(buffer,0,(int)Math.min(buffer.length,size));if(n<0)return;size-=n;}}

    // ---- Running ---------------------------------------------------------------------------------------------------

    /** Links the names glibc looks for to the libraries the app ships, and gathers Android's certificates for Soloist. */
    private static void prepare(Context c)throws Exception{
        File lib=libraries(c);lib.mkdirs();data(c).mkdirs();cache(c).mkdirs();
        for(String[] pair:LIBRARIES){
            File link=new File(lib,pair[0]);String target=new File(nativeDir(c),pair[1]).getAbsolutePath();
            try{if(Os.readlink(link.getAbsolutePath()).equals(target))continue;}catch(Exception ignored){}
            link.delete();Os.symlink(target,link.getAbsolutePath());
        }
        // Android 14 moved its certificates into the Conscrypt module; older versions keep them in /system.
        File store=new File("/apex/com.android.conscrypt/cacerts");if(!store.isDirectory())store=new File("/system/etc/security/cacerts");
        File[] certs=store.listFiles();
        if(certs!=null&&certs.length>0){
            File partial=new File(home(c),"cacert.part");
            try(OutputStream out=new FileOutputStream(partial)){
                for(File cert:certs){
                    // Each file is one certificate in PEM, sometimes followed by a readable dump of it.
                    String pem=new String(java.nio.file.Files.readAllBytes(cert.toPath()),StandardCharsets.US_ASCII);
                    int from=pem.indexOf("-----BEGIN CERTIFICATE-----"),to=pem.indexOf("-----END CERTIFICATE-----");
                    if(from>=0&&to>from)out.write((pem.substring(from,to+25)+"\n").getBytes(StandardCharsets.US_ASCII));
                }
            }
            partial.renameTo(certificates(c));
        }
    }

    private static List<String> command(Context c,String... arguments){
        List<String> command=new ArrayList<>();
        command.add(new File(nativeDir(c),"libsoloist_ld.so").getAbsolutePath());
        command.add("--library-path");command.add(libraries(c).getAbsolutePath());
        command.add("--preload");command.add(new File(nativeDir(c),"libsoloist_preload.so").getAbsolutePath());
        command.add(program(c).getAbsolutePath());
        for(String a:arguments)command.add(a);
        return command;
    }

    private static void environment(Context c,Map<String,String> env){
        env.clear();
        env.put("HOME",data(c).getAbsolutePath());
        env.put("XDG_DATA_HOME",data(c).getAbsolutePath());
        env.put("XDG_CACHE_HOME",cache(c).getAbsolutePath());
        env.put("TMPDIR",c.getCacheDir().getAbsolutePath());
        env.put("SSL_CERT_FILE",certificates(c).getAbsolutePath());
        env.put("SONORA_SOLOIST_BRIDGE",SoloistBridge.name());
        // No PipeWire here, so Soloist goes straight to the PulseAudio stand-in.
        env.put("PIPEWIRE_REMOTE","sonora-none");
        // The stand-in for PulseAudio tells in the log what Soloist asks of its stream.
        env.put("SONORA_SOLOIST_TRACE","1");
        env.put("LANG","C.UTF-8");
        // glibc's restartable sequences need a system call Android may not allow; it works without them.
        env.put("GLIBC_TUNABLES","glibc.pthread.rseq=0");
        env.put("TZ",java.util.TimeZone.getDefault().getID());
    }

    // ---- Another build ---------------------------------------------------------------------------------------------

    private static final String HAVE="archive_have",OFFERED="archive_offered",ASKED="archive_asked";
    private static android.content.SharedPreferences archive(Context c){return c.getSharedPreferences("soloist",Context.MODE_PRIVATE);}
    /** What Spotify's server calls the archive it hands out: another build is another name. */
    private static String tag(HttpURLConnection connection){
        String tag=connection.getHeaderField("ETag");if(tag==null||tag.trim().isEmpty())tag=connection.getHeaderField("Last-Modified");
        return tag==null?"":tag.trim();
    }
    /** Whether Spotify hands out another build than the one downloaded, as far as {@link #lookForNewer} last heard. */
    static boolean newer(Context c){
        String have=archive(c).getString(HAVE,""),offered=archive(c).getString(OFFERED,"");
        return installed(c)&&!have.isEmpty()&&!offered.isEmpty()&&!have.equals(offered);
    }
    /** Asks Spotify's server which build it hands out, once a day at most and only where one is downloaded. Nothing
     *  but the answer's headers is read, and nothing is downloaded. Blocks. */
    static void lookForNewer(Context c){
        if(!supported(c)||!installed(c))return;
        android.content.SharedPreferences p=archive(c);long now=System.currentTimeMillis(),asked=p.getLong(ASKED,0);
        if(now>=asked&&now-asked<86400000L)return;
        try{
            HttpURLConnection connection=open(ARCHIVE,"HEAD");String offered;
            try{offered=tag(connection);}finally{connection.disconnect();}
            if(offered.isEmpty())return;
            android.content.SharedPreferences.Editor kept=p.edit().putLong(ASKED,now).putString(OFFERED,offered);
            // A build downloaded before its name was kept is taken for the one handed out now: only a later one shows.
            if(p.getString(HAVE,"").isEmpty())kept.putString(HAVE,offered);
            kept.apply();
            if(newer(c)){note("Spotify hands out another build than the one downloaded");changed();}
        }catch(Exception e){note("could not ask which build Spotify hands out: "+e.getClass().getSimpleName());}
    }

    /** The installed build's version and the days left before Spotify stops it, or null. Blocks. */
    static String version(Context c){
        if(version!=null||!installed(c)||!supported(c))return version;
        // One at a time: the settings, the service and the reminder may all ask as Sonora opens.
        synchronized(VERSION_LOCK){return version!=null?version:readVersion(c);}
    }
    private static final Object VERSION_LOCK=new Object();
    private static String readVersion(Context c){
        try{
            prepare(c);
            ProcessBuilder builder=new ProcessBuilder(command(c,"--version")).redirectErrorStream(true);environment(c,builder.environment());
            Process p=builder.start();String out;
            try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){StringBuilder all=new StringBuilder();String line;while((line=r.readLine())!=null)all.append(line).append('\n');out=all.toString().trim();}
            if(!p.waitFor(20,TimeUnit.SECONDS))p.destroyForcibly();
            note("--version: "+out);
            int left=daysLeft(out);if(left>=0)note("Spotify stops this build in "+left+" days");
            version=out.isEmpty()?null:out;
            // The reminders of its last days are set from this, and come whether or not Sonora is open then.
            if(version!=null)SoloistReminder.learned(c,expiresAt(version),shortVersion(version));
        }catch(Exception e){note("--version failed: "+e);}
        return version;
    }

    /** When Spotify stops the build `version` names, from its build date, in milliseconds: or -1. */
    static long expiresAt(String version){
        if(version==null)return -1;
        Matcher m=Pattern.compile("\\((20\\d{2})(\\d{2})(\\d{2})\\)").matcher(version);if(!m.find())return -1;
        Calendar built=Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));built.clear();
        built.set(Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2))-1,Integer.parseInt(m.group(3)));
        return built.getTimeInMillis()+LIFE_DAYS*86400000L;
    }
    /** Days left of the build `version` names, or -1. */
    static int daysLeft(String version){
        long at=expiresAt(version);
        return at<0?-1:(int)Math.max(0,(at-System.currentTimeMillis())/86400000L);
    }
    static String shortVersion(String version){
        if(version==null)return "?";Matcher m=Pattern.compile("soloist (\\S+)").matcher(version);return m.find()?m.group(1):version;
    }

    private static volatile Context context;
    /** The app, once Soloist was started in it. */
    static Context context(){return context;}

    /** A line for the log with the time as Soloist writes it, so it can be set against Soloist's own lines. */
    static void timed(String text){
        java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss.SSS",java.util.Locale.ROOT);
        clock.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        note(clock.format(new java.util.Date())+" "+text);
    }

    /** Which Sonora this is, for the log: a report then says which build it came from. */
    private static String build(Context c){
        try{
            android.content.pm.PackageInfo info=c.getPackageManager().getPackageInfo(c.getPackageName(),0);
            return " (Sonora "+info.versionName+", installed "+java.time.Instant.ofEpochMilli(info.lastUpdateTime).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)+")";
        }catch(Exception e){return "";}
    }

    /** Starts Soloist as the Connect device {@link #DEVICE}. It waits to be picked in a Spotify app until signed in. */
    static void start(Context c)throws Exception{
        synchronized(LOCK){
            if(process!=null&&process.isAlive())return;
            if(!supported(c))throw new IOException("unsupported");
            if(!installed(c))throw new IOException("not downloaded");
            String key=key(c);if(key.isEmpty())throw new IOException("no API key");
            prepare(c);
            SoloistBridge.start(c);
            List<String> command=command(c,"--device-name",DEVICE,"--data-dir",data(c).getAbsolutePath(),
                "--cache-dir",cache(c).getAbsolutePath(),"--cache-size","500","--initial-volume","100","--ws","127.0.0.1:0","--api-key",key,"--verbose");
            ProcessBuilder builder=new ProcessBuilder(command).redirectErrorStream(true).directory(home(c));
            environment(c,builder.environment());
            exitCode=Integer.MIN_VALUE;asked=false;keyRefused=false;state=State.STARTING;apiPort=0;startedAt=android.os.SystemClock.elapsedRealtime();
            note("starting Soloist"+build(c));
            Process started=builder.start();process=started;
            Context app=c.getApplicationContext();context=app;
            Thread reader=new Thread(()->read(app,started,key),"soloist-log");reader.setDaemon(true);reader.start();
        }
        changed();
    }

    /** Where a Soloist that waits to be signed in takes a sign-in, while it runs. */
    private static volatile int[] signIn;private static volatile String signInPath="";
    /** Tries once more to sign Soloist in as the account Sonora uses: after Sonora was signed in to Spotify anew. */
    static void signInAgain(Context c){int[] at=signIn;if(at!=null&&running()&&state==State.WAITING_LOGIN)SoloistPairing.begin(c,at[0],signInPath);}
    /** What a Soloist that waits to be signed in tells the listener to do. */
    static int loginText(Context c){
        if(SoloistPairing.busy())return R.string.soloist_phone_state_signing;
        if(SoloistPairing.needsSignIn(c))return R.string.soloist_phone_state_relogin;
        return R.string.soloist_phone_state_login;
    }
    private static final Pattern COLOR=Pattern.compile("\u001b\\[[0-9;]*m");
    /** Where Soloist's control API listens on the loopback address, which SoloistRemote speaks; 0 while it does not. */
    private static volatile int apiPort;
    static int apiPort(){return apiPort;}
    private static final Pattern API=Pattern.compile("websocket server listening on 127\\.0\\.0\\.1:(\\d+)");
    private static final Pattern ENDPOINT=Pattern.compile("Started ZeroConf service on port (\\d+) path (/\\S*)");
    private static void read(Context app,Process p,String key){
        try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
            String line;
            while((line=r.readLine())!=null){
                line=COLOR.matcher(line).replaceAll("").replaceAll("\\[f:\\d+\\s*\\] ","");
                if(!key.isEmpty())line=line.replace(key,"<key>");
                if(!chatter(line))note(line);
                State next=null;
                // Soloist's own wording, as its 2.0 build logs it.
                if(line.contains("waiting for login")||line.contains("pairing mode")||line.endsWith("logged out"))next=State.WAITING_LOGIN;
                else if(line.contains("logged in as ")||line.contains("Session restored from store"))next=State.RUNNING;
                // Only what says so for sure ends the sign-in kept: Soloist waits for a moment each time it starts.
                if(next==State.RUNNING)keepSignIn(true);else if(line.endsWith("logged out")||line.contains("No session to restore")||line.contains("login failed"))keepSignIn(false);
                if(line.contains("login failed")){keyRefused=true;changed();}
                // Spotify apps sign Soloist in through this endpoint, once they have found it on the network.
                Matcher api=API.matcher(line);
                if(api.find())try{apiPort=Integer.parseInt(api.group(1));SoloistRemote.connect(null);}catch(NumberFormatException ignored){}
                Matcher endpoint=ENDPOINT.matcher(line);
                if(endpoint.find())try{
                    int port=Integer.parseInt(endpoint.group(1));
                    SoloistDiscovery.start(app,port,endpoint.group(2));
                    // Sonora signs it in itself where it can, as on a computer; a Spotify app still can.
                    signIn=new int[]{port};signInPath=endpoint.group(2);SoloistPairing.begin(app,port,endpoint.group(2));
                }catch(RuntimeException e){note("discovery: "+e);}
                if(next!=null&&next!=state){state=next;changed();}
            }
        }catch(IOException ignored){}
        int code;try{code=p.waitFor();}catch(InterruptedException e){code=-1;}
        synchronized(LOCK){if(process==p)process=null;}
        SoloistDiscovery.stop();signIn=null;
        apiPort=0;SoloistRemote.disconnect();
        // Stopped because Sonora asked is not a failure to show a code for.
        exitCode=asked?Integer.MIN_VALUE:code;asked=false;state=State.STOPPED;note("Soloist stopped with code "+code);
        changed();
    }

    static void stop(){
        Process p;synchronized(LOCK){p=process;}
        if(p==null)return;
        asked=true;
        p.destroy();
        try{if(!p.waitFor(4,TimeUnit.SECONDS))p.destroyForcibly();}catch(InterruptedException e){p.destroyForcibly();}
    }

    /** Sonora is stopping Soloist itself. */
    private static volatile boolean asked;

    static boolean running(){Process p;synchronized(LOCK){p=process;}return p!=null&&p.isAlive();}

    /** Whether a Spotify Connect device is this phone's Soloist. */
    static boolean device(org.json.JSONObject device){return device!=null&&device.optString("name").trim().equalsIgnoreCase(DEVICE);}
}
