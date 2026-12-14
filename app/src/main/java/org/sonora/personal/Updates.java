package org.sonora.personal;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Whether a newer Sonora has been published, and getting it. A release is published in the public repository
 * beside the language packs: the APK as a GitHub release there, and app/latest.json, which names its version,
 * where the APK is, its checksum and what is new in it (`scripts/publish-release.py` writes both). A version
 * handed out for testing before it is released is named the same way in app/preview.json, and only a listener
 * who asked for those is offered it.
 *
 * The APK is downloaded, checked against that checksum and handed to the system's installer, which asks the
 * listener before it installs anything. It is signed with the same key as this app, or the system refuses it.
 */
final class Updates {
    private Updates(){}

    /** The public repository releases are published in. */
    private static final String PUBLISHED="77KiD/sonora-android-languages";
    static final String SOURCE="https://raw.githubusercontent.com/"+PUBLISHED+"/main/app/latest.json";
    static final String PREVIEW="https://raw.githubusercontent.com/"+PUBLISHED+"/main/app/preview.json";
    /** An APK is only ever taken from that repository's own releases. */
    private static final String DOWNLOADS="https://github.com/"+PUBLISHED+"/releases/download/";
    private static final int LARGEST=300*1024*1024;

    /** A release as app/latest.json names it. `build` counts the commits it was built from, which tells two
     *  builds of one version apart, and is 0 where a release does not say; `notes` is what is new, a line each. */
    static final class Release {
        final String version,apk,sha256,notes;final long size;final int build;final boolean preview;
        Release(String version,String apk,String sha256,long size,int build,String notes,boolean preview){this.version=version;this.apk=apk;this.sha256=sha256;this.size=size;this.build=build;this.notes=notes;this.preview=preview;}
        /** The release as it is named to the listener: a test version by its build too, since several share a version. */
        String name(){return preview&&build>0?version+" ("+build+")":version;}
        /** What tells this release from every other, to remember one the listener put off. */
        String key(){return version+"+"+build+(preview?"p":"");}
    }
    /** What a download has come to; `total` is 0 when the size is not known. */
    interface Progress { void at(long done,long total); }

    /** This app's version as a release is named: 0.9.7, without the build's own ending. */
    static String installed(Context context){
        try{String name=context.getPackageManager().getPackageInfo(context.getPackageName(),0).versionName;int cut=name.indexOf('-');return cut<0?name:name.substring(0,cut);}
        catch(Exception e){return "";}
    }
    /** The commits this app was built from, as app/build.gradle counted them, or 0 for a build that does not say. */
    static int build(Context context){
        try{android.os.Bundle data=context.getPackageManager().getApplicationInfo(context.getPackageName(),android.content.pm.PackageManager.GET_META_DATA).metaData;return data==null?0:data.getInt("org.sonora.build",0);}
        catch(Exception e){return 0;}
    }
    /** This app as it is named beside a release: by its build too when the release is a test version. */
    static String installedName(Context context,Release beside){int build=build(context);return beside.preview&&build>0?installed(context)+" ("+build+")":installed(context);}
    /** Whether version `a` comes after `b`, figure by figure. */
    static boolean after(String a,String b){
        String[] x=a.split("\\."),y=b.split("\\.");
        for(int i=0;i<Math.max(x.length,y.length);i++){
            int p=figure(x,i),q=figure(y,i);
            if(p!=q)return p>q;
        }
        return false;
    }
    private static int figure(String[] parts,int at){
        if(at>=parts.length)return 0;
        try{return Integer.parseInt(parts[at].replaceAll("[^0-9].*$",""));}catch(NumberFormatException e){return 0;}
    }

    /** Whether a release of `version` and `build` is further on than one of `than` and `thanBuild`: a later version
     *  is, and so is a later build of the same version where both say what they were built from. */
    static boolean ahead(String version,int build,String than,int thanBuild){
        if(after(version,than))return true;
        return !after(than,version)&&build>0&&thanBuild>0&&build>thanBuild;
    }
    /** The release published when it is newer than this app, or null. With `previews` a test version is offered
     *  too, when it is further on than the release. Not for the main thread. */
    static Release newer(Context context,boolean previews)throws Exception{
        Release release=read(SOURCE,false);
        if(previews)try{
            Release test=read(PREVIEW,true);
            if(ahead(test.version,test.build,release.version,release.build))release=test;
        }catch(Exception e){Log.i("Sonora","update check: no test version is published ("+e+")");}
        return ahead(release.version,release.build,installed(context),build(context))?release:null;
    }
    private static Release read(String url,boolean preview)throws Exception{return parse(new String(fetch(url,64*1024),StandardCharsets.UTF_8),preview);}
    /** The release a published file names. One that names no version, or an APK from anywhere but that repository's
     *  own releases, or no checksum, is refused: nothing else decides where an update is downloaded from. */
    static Release parse(String text,boolean preview)throws Exception{
        JSONObject found=new JSONObject(text);
        Release release=new Release(found.getString("version"),found.getString("apk"),found.getString("sha256"),found.optLong("size"),Math.max(0,found.optInt("build")),notes(found),preview);
        if(!release.version.matches("[0-9]+(\\.[0-9]+){1,3}")||!release.apk.startsWith(DOWNLOADS)||!release.sha256.matches("[0-9a-fA-F]{64}"))throw new IOException("not_a_release");
        return release;
    }
    /** What a release says is new: a list of lines, or one text. Kept short, as it is shown in a small window. */
    private static String notes(JSONObject found){
        StringBuilder out=new StringBuilder();org.json.JSONArray lines=found.optJSONArray("notes");
        if(lines==null){String text=found.optString("notes").trim();return text.length()>1500?text.substring(0,1500)+"…":text;}
        for(int i=0;i<lines.length()&&i<20;i++){
            String line=lines.optString(i).trim();if(line.isEmpty())continue;
            out.append(out.length()>0?"\n":"").append("• ").append(line.length()>160?line.substring(0,160)+"…":line);
        }
        return out.toString();
    }

    /** Downloads a release's APK and checks it is the file app/latest.json names, telling `progress` how far it
     *  has come about four times a second. It stops with "cancelled" once `cancelled` is set. Not for the main thread. */
    static File download(Context context,Release release,Progress progress,java.util.concurrent.atomic.AtomicBoolean cancelled)throws Exception{
        File folder=new File(context.getCacheDir(),"update");folder.mkdirs();
        File[] old=folder.listFiles();if(old!=null)for(File f:old)f.delete();
        File apk=new File(folder,"sonora-"+release.version+".apk");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");long total=0;
        HttpURLConnection connection=(HttpURLConnection)new URL(release.apk).openConnection();
        connection.setConnectTimeout(15000);connection.setReadTimeout(30000);
        try{
            int code=connection.getResponseCode();
            if(code!=200)throw new IOException("HTTP "+code);
            long whole=release.size>0?release.size:Math.max(0,connection.getContentLengthLong()),told=0;
            try(InputStream in=connection.getInputStream();OutputStream out=new FileOutputStream(apk)){
                byte[] buffer=new byte[65536];int n;
                while((n=in.read(buffer))!=-1){
                    if(cancelled!=null&&cancelled.get())throw new IOException("cancelled");
                    total+=n;if(total>LARGEST)throw new IOException("too_large");digest.update(buffer,0,n);out.write(buffer,0,n);
                    long now=android.os.SystemClock.elapsedRealtime();
                    if(progress!=null&&now-told>=250){told=now;progress.at(total,whole);}
                }
            }
            if(progress!=null)progress.at(total,whole);
        }catch(Exception e){apk.delete();throw e;}
        finally{connection.disconnect();}
        if(!hex(digest.digest()).equalsIgnoreCase(release.sha256)||(release.size>0&&total!=release.size)){apk.delete();throw new IOException("checksum");}
        Log.i("Sonora","update "+release.version+" downloaded, "+total+" bytes, checksum as published");
        try{signed(context,apk);}catch(IOException e){apk.delete();throw e;}
        return apk;
    }

    /**
     * Refuses an APK that is not this app, is older than it, or is signed with another key. The checksum above comes
     * from the same place as the APK, so whoever could change one could change the other; the signing key is kept
     * elsewhere. The system's installer makes the same checks: this says so before the listener is asked anything,
     * and in the log. Where the phone does not let an APK's signers be read, the installer is left to decide.
     */
    static void signed(Context context,File apk)throws IOException{
        android.content.pm.PackageManager packages=context.getPackageManager();
        int flags=android.os.Build.VERSION.SDK_INT>=28?android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES:android.content.pm.PackageManager.GET_SIGNATURES;
        android.content.pm.PackageInfo theirs,ours;
        try{theirs=packages.getPackageArchiveInfo(apk.getPath(),flags);ours=packages.getPackageInfo(context.getPackageName(),flags);}
        catch(Exception e){Log.w("Sonora","update: the APK could not be read here, the installer decides: "+e);return;}
        if(theirs==null)throw new IOException("not_an_apk");
        if(!context.getPackageName().equals(theirs.packageName))throw new IOException("another_app");
        if(build(theirs)<build(ours))throw new IOException("older_build");
        java.util.Set<String> mine=signers(ours),its=signers(theirs);
        if(mine.isEmpty()||its.isEmpty()){Log.w("Sonora","update: the signers could not be read here, the installer decides");return;}
        if(!mine.equals(its)){Log.w("Sonora","update refused: signed by "+its+", this app by "+mine);throw new IOException("another_key");}
        Log.i("Sonora","update is signed with this app's key "+mine);
    }
    @SuppressWarnings("deprecation")
    private static long build(android.content.pm.PackageInfo info){return android.os.Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;}
    /** The SHA-256 of each certificate an app or an APK is signed with. */
    @SuppressWarnings("deprecation")
    private static java.util.Set<String> signers(android.content.pm.PackageInfo info){
        java.util.Set<String> found=new java.util.TreeSet<>();
        android.content.pm.Signature[] all=null;
        if(android.os.Build.VERSION.SDK_INT>=28&&info.signingInfo!=null)all=info.signingInfo.hasMultipleSigners()?info.signingInfo.getApkContentsSigners():info.signingInfo.getSigningCertificateHistory();
        if(all==null)all=info.signatures;
        if(all==null)return found;
        // A key that was rotated lists the earlier ones too: the newest is the one an update has to carry.
        if(android.os.Build.VERSION.SDK_INT>=28&&info.signingInfo!=null&&!info.signingInfo.hasMultipleSigners()&&all.length>1)all=new android.content.pm.Signature[]{all[all.length-1]};
        try{for(android.content.pm.Signature one:all)found.add(hex(MessageDigest.getInstance("SHA-256").digest(one.toByteArray())));}
        catch(Exception e){found.clear();}
        return found;
    }

    /** Hands an APK to the system's installer; what comes of it reaches {@link UpdateReceiver}. Not for the main thread. */
    static void install(Context context,File apk)throws Exception{
        PackageInstaller installer=context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params=new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());params.setSize(apk.length());
        int id=installer.createSession(params);
        try(PackageInstaller.Session session=installer.openSession(id)){
            try(OutputStream out=session.openWrite("sonora.apk",0,apk.length());InputStream in=new FileInputStream(apk)){
                byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
                session.fsync(out);
            }
            // The system fills in what came of it, so the intent it sends back has to be one it may change.
            PendingIntent back=PendingIntent.getBroadcast(context,id,new Intent(context,UpdateReceiver.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE);
            session.commit(back.getIntentSender());
        }catch(Exception e){try{installer.abandonSession(id);}catch(Exception ignored){}throw e;}
    }

    private static byte[] fetch(String url,int largest)throws IOException{
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection();
        connection.setConnectTimeout(15000);connection.setReadTimeout(20000);connection.setUseCaches(false);
        try{
            int code=connection.getResponseCode();
            if(code!=200)throw new IOException("HTTP "+code);
            try(InputStream in=connection.getInputStream();java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(bytes.size()+n>largest)throw new IOException("too_large");bytes.write(buffer,0,n);}
                return bytes.toByteArray();
            }
        }finally{connection.disconnect();}
    }
    private static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b));return out.toString();}
}
