package org.sonora.personal;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.LocaleList;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.SparseArray;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The languages Sonora does not carry itself. The app is written in six languages; every other one is a pack,
 * written in the repository's languages/ folder and listed in the index published with them, which a listener
 * downloads from GitHub only when they pick it. A pack is a file of the app's strings by name, so the app stays the
 * size of six languages.
 *
 * An installed pack whose language is the one the app runs in stands in for the English strings: every screen and
 * service hands out {@link PackResources} in place of its own, and a string the pack leaves out stays English.
 */
final class Languages {
    private Languages(){}

    /**
     * Where the packs are published: a repository of their own that anyone can read, as GitHub serves it. The app's
     * repository is private, and GitHub hands a private repository's files to nobody who is not signed in to it, so
     * the packs in languages/ are copied there with `scripts/language-packs.py publish`, which writes their index too.
     */
    static final String SOURCE="https://raw.githubusercontent.com/77KiD/sonora-android-languages/main/";
    /** The languages the app carries itself, which no pack replaces. */
    private static final String[] BUILT_IN={"en","zh","ja","ko","es"};
    /** A pack bigger than this is refused. */
    private static final int LARGEST=2*1024*1024;

    /** One pack as the index lists it. */
    static final class Pack {
        final String tag,name,file,sha256;final int size;
        Pack(String tag,String name,String file,String sha256,int size){this.tag=tag;this.name=name;this.file=file;this.sha256=sha256;this.size=size;}
    }

    /** Bumped whenever a pack is installed or removed, so every screen picks the change up. */
    private static volatile int generation;
    private static final Map<String,Map<String,String>> loaded=new HashMap<>();

    private static File dir(Context context){File dir=new File(context.getFilesDir(),"languages");dir.mkdirs();return dir;}
    private static File file(Context context,String tag){return new File(dir(context),tag.replaceAll("[^A-Za-z0-9-]","")+".json");}

    // ---- What is installed -------------------------------------------------------------------------

    /** The installed packs as tag and name, in the order of their names. */
    static List<String[]> installed(Context context){
        List<String[]> found=new ArrayList<>();
        File[] files=dir(context).listFiles((d,name)->name.endsWith(".json"));
        if(files!=null)for(File f:files){
            String tag=f.getName().substring(0,f.getName().length()-5);
            String name=context.getSharedPreferences("languages",0).getString("name_"+tag,tag);
            found.add(new String[]{tag,name});
        }
        found.sort((a,b)->a[1].compareToIgnoreCase(b[1]));
        return found;
    }
    static boolean isInstalled(Context context,String tag){return file(context,tag).isFile();}
    /** The checksum of the installed copy of a pack, to tell an update from it. */
    static String installedSha(Context context,String tag){return context.getSharedPreferences("languages",0).getString("sha_"+tag,"");}
    /** The name of an installed pack, or null. */
    static String name(Context context,String tag){
        for(String[] pack:installed(context))if(pack[0].equalsIgnoreCase(tag))return pack[1];
        return null;
    }

    // ---- GitHub ------------------------------------------------------------------------------------

    /** The packs published on GitHub. Not for the main thread. */
    static List<Pack> available()throws Exception{
        JSONObject index=new JSONObject(new String(fetch(SOURCE+"index.json"),StandardCharsets.UTF_8));
        JSONArray packs=index.getJSONArray("packs");List<Pack> found=new ArrayList<>();
        for(int i=0;i<packs.length();i++){
            JSONObject p=packs.getJSONObject(i);
            String file=p.getString("file");
            if(!file.matches("[A-Za-z0-9-]+\\.json"))continue;
            found.add(new Pack(p.getString("tag"),p.getString("name"),file,p.getString("sha256"),p.optInt("size")));
        }
        found.sort((a,b)->a.name.compareToIgnoreCase(b.name));
        return found;
    }

    /** Downloads a pack, checks it is the file the index names, and puts it in place. Not for the main thread. */
    static void install(Context context,Pack pack)throws Exception{
        byte[] data=fetch(SOURCE+pack.file);
        if(!hex(MessageDigest.getInstance("SHA-256").digest(data)).equalsIgnoreCase(pack.sha256))throw new IOException("checksum");
        JSONObject parsed=new JSONObject(new String(data,StandardCharsets.UTF_8));
        if(!pack.tag.equals(parsed.optString("tag"))||parsed.optJSONObject("strings")==null)throw new IOException("not_a_pack");
        File target=file(context,pack.tag),part=new File(target.getPath()+".part");
        try(FileOutputStream out=new FileOutputStream(part)){out.write(data);}
        if(!part.renameTo(target)){part.delete();throw new IOException("rename");}
        context.getSharedPreferences("languages",0).edit().putString("name_"+pack.tag,pack.name).putString("sha_"+pack.tag,pack.sha256).apply();
        synchronized(loaded){loaded.remove(pack.tag);}
        generation++;
        Log.i("Sonora","language pack "+pack.tag+" installed, "+data.length+" bytes");
    }

    static void remove(Context context,String tag){
        file(context,tag).delete();
        context.getSharedPreferences("languages",0).edit().remove("name_"+tag).remove("sha_"+tag).apply();
        synchronized(loaded){loaded.remove(tag);}
        generation++;
    }

    private static byte[] fetch(String url)throws IOException{
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection();
        connection.setConnectTimeout(15000);connection.setReadTimeout(20000);
        try{
            int code=connection.getResponseCode();
            if(code!=200)throw new IOException("HTTP "+code);
            try(InputStream in=connection.getInputStream();ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(bytes.size()+n>LARGEST)throw new IOException("too_large");bytes.write(buffer,0,n);}
                return bytes.toByteArray();
            }
        }finally{connection.disconnect();}
    }
    private static String hex(byte[] bytes){StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b));return out.toString();}

    // ---- Using a pack ------------------------------------------------------------------------------

    /**
     * The languages the listener asked for, in their order. A screen's own configuration cannot say: where it lists
     * more than one, Android moves the first one the app carries resources for to the front, so a pack's language,
     * which the app carries nothing for, falls behind the phone's next language and its pack would never be used.
     */
    static LocaleList wanted(Context context,Configuration now){
        try{
            if(android.os.Build.VERSION.SDK_INT>=33){
                android.app.LocaleManager manager=context.getSystemService(android.app.LocaleManager.class);
                if(manager!=null){LocaleList chosen=manager.getApplicationLocales();return chosen.isEmpty()?manager.getSystemLocales():chosen;}
            }else{
                String tag=context.getSharedPreferences("view",0).getString("language","");
                if(!tag.isEmpty())return LocaleList.forLanguageTags(tag);
            }
        }catch(Exception e){Log.w("Sonora","languages asked for unknown: "+e);}
        return now.getLocales();
    }
    /** The installed pack for the first of `locales` Sonora can show, or null when that is one of its own languages. */
    static String tagFor(Context context,LocaleList locales){
        List<String[]> installed=installed(context);
        for(int i=0;i<locales.size();i++){
            Locale locale=locales.get(i);String language=language(locale);
            for(String own:BUILT_IN)if(own.equals(language))return null;
            String match=null;
            for(String[] pack:installed){
                Locale packed=Locale.forLanguageTag(pack[0]);
                if(!language(packed).equals(language))continue;
                // Portuguese is Brazil's for Brazil and a phone that names no country, as the phone picks its own words, and Portugal's elsewhere;
                // the other one stands in when only it is installed.
                boolean brazil="BR".equals(locale.getCountry())||locale.getCountry().isEmpty();
                if(match==null||(language.equals("pt")&&brazil==packed.getCountry().equals("BR")))match=pack[0];
            }
            if(match!=null)return match;
        }
        return null;
    }
    /** Indonesian, Hebrew and Yiddish are named by their old codes on some phones. */
    private static String language(Locale locale){
        String language=locale.getLanguage();
        return switch(language){case "in"->"id";case "iw"->"he";case "ji"->"yi";default->language;};
    }

    private static Map<String,String> load(Context context,String tag){
        synchronized(loaded){
            Map<String,String> words=loaded.get(tag);if(words!=null)return words;
            words=new HashMap<>();
            try{
                JSONObject strings=new JSONObject(new String(java.nio.file.Files.readAllBytes(file(context,tag).toPath()),StandardCharsets.UTF_8)).getJSONObject("strings");
                for(Iterator<String> keys=strings.keys();keys.hasNext();){String key=keys.next();words.put(key,strings.getString(key));}
            }catch(Exception e){Log.w("Sonora","language pack "+tag+" unreadable: "+e);}
            loaded.put(tag,words);
            return words;
        }
    }

    /** A screen's or service's resources with the pack of its language over them, kept until the language, the configuration or the packs change. */
    static final class Holder {
        private Resources source,made;private Configuration seen;private int madeAt=-1;
        synchronized Resources get(Context context,Resources base){
            Configuration now=base.getConfiguration();
            if(made!=null&&source==base&&madeAt==generation&&now.equals(seen))return made;
            source=base;seen=new Configuration(now);madeAt=generation;made=base;
            try{
                String tag=tagFor(context,wanted(context,now));
                if(tag!=null){Map<String,String> words=load(context,tag);if(!words.isEmpty())made=new PackResources(base,words);}
            }catch(Exception e){Log.w("Sonora","language pack not applied: "+e);}
            return made;
        }
    }
    private static final Holder APP=new Holder();

    /** A string in the language Sonora is shown in, for code that holds a context that is not one of its screens or services. */
    static String string(Context context,int id,Object... args){
        Resources resources=context.getResources();
        if(!(resources instanceof PackResources))resources=APP.get(context.getApplicationContext(),resources);
        return args.length==0?resources.getString(id):resources.getString(id,args);
    }

    /** Resources whose strings come from a pack where it has them. Everything else is the screen's own resources, asked directly, so a
     *  configuration change it takes in place, as a turn of the phone, holds here too. */
    static final class PackResources extends Resources {
        private final Resources base;private final Map<String,String> words;
        private final SparseArray<String> found=new SparseArray<>();private final SparseArray<Boolean> absent=new SparseArray<>();
        @SuppressWarnings("deprecation")
        PackResources(Resources base,Map<String,String> words){
            super(base.getAssets(),base.getDisplayMetrics(),base.getConfiguration());
            this.base=base;this.words=words;
        }
        private String word(int id){
            synchronized(found){
                String known=found.get(id);if(known!=null)return known;
                if(absent.get(id)!=null)return null;
            }
            String word=null;
            try{if("string".equals(base.getResourceTypeName(id)))word=words.get(base.getResourceEntryName(id));}catch(NotFoundException ignored){}
            synchronized(found){if(word!=null)found.put(id,word);else absent.put(id,Boolean.TRUE);}
            return word;
        }
        @Override public CharSequence getText(int id){String w=word(id);return w!=null?w:base.getText(id);}
        @Override public CharSequence getText(int id,CharSequence def){String w=word(id);return w!=null?w:base.getText(id,def);}
        @Override public String getString(int id){String w=word(id);return w!=null?w:base.getString(id);}
        @Override public String getString(int id,Object... args){String w=word(id);return w!=null?String.format(base.getConfiguration().getLocales().get(0),w,args):base.getString(id,args);}
        @Override public Configuration getConfiguration(){return base.getConfiguration();}
        @Override public DisplayMetrics getDisplayMetrics(){return base.getDisplayMetrics();}
        @Override public int getColor(int id,Theme theme){return base.getColor(id,theme);}
        @Override public Drawable getDrawable(int id,Theme theme){return base.getDrawable(id,theme);}
        @Override public Typeface getFont(int id){return base.getFont(id);}
        @Override public float getDimension(int id){return base.getDimension(id);}
        @Override public int getDimensionPixelSize(int id){return base.getDimensionPixelSize(id);}
        @Override public int getDimensionPixelOffset(int id){return base.getDimensionPixelOffset(id);}
        @Override public int getInteger(int id){return base.getInteger(id);}
        @Override public boolean getBoolean(int id){return base.getBoolean(id);}
        @Override public int getIdentifier(String name,String type,String pkg){return base.getIdentifier(name,type,pkg);}
    }
}
