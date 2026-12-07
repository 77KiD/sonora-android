package org.sonora.personal;

import android.content.Context;
import android.content.res.Configuration;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The desktop's theme files. A theme file names its colours over the dark palette; the app bundles some, and the
 * user adds more from sonorahq.org/themes, whose install buttons are `sonora://theme/` links carrying the whole
 * file. A folder is a family and each file in it a variant, while a loose file is a family of one. Every file is
 * checked as strictly as the desktop checks it, and an install writes a clean copy rebuilt from what was read.
 */
final class Themes {
    static final String SYSTEM="system",DARK="dark",LIGHT="light";
    static final String[] KEYS={"background","foreground","border","muted","overlay","overlay_foreground","muted_foreground","secondary","secondary_hover",
        "secondary_active","primary","primary_foreground","primary_hover","danger","danger_foreground","danger_hover","popover","popover_foreground","progress_bar",
        "selection","sidebar","sidebar_accent","sidebar_border","title_bar_border","table_head","table_head_foreground","table_row_border","table_hover","table_active","table_active_border"};
    private static final Set<String> COLORS=new HashSet<>(Arrays.asList(KEYS));
    private static final String LINK="sonora://theme/";
    private static final int LINK_LIMIT=16*1024,VARIANT_LIMIT=8,LABEL_LIMIT=64,SLUG_LIMIT=40;
    /** The bundled themes in the order the Appearance page lists them, as on the desktop. */
    private static final List<String> ORDER=Arrays.asList("catppuccin/latte","catppuccin/frappe","catppuccin/macchiato","catppuccin/mocha","rose-pine/main","rose-pine/moon",
        "rose-pine/dawn","gruvbox/dark","gruvbox/dark-hard","gruvbox/light","gruvbox/light-hard","solarized/dark","solarized/light","nord","dracula");

    /** One theme file; its id is its path under the themes folder without the extension, such as `catppuccin/mocha`. */
    static final class Variant {
        String id,family,name,title,author;boolean bundled;
        final Map<String,Integer> colors=new HashMap<>();
        JSONObject file;
        /** Whether its background is light, which is how a family picks the variant that matches the system. */
        boolean light(Context context){return Themes.light(palette(context,this).get("background"));}
    }
    /** A theme as the Appearance page offers it: a name over one or more variants. */
    static final class Family {
        String id,name;boolean bundled;final List<Variant> variants=new ArrayList<>();
        Variant variant(String id){for(Variant v:variants)if(v.id.equals(id))return v;return null;}
    }
    /** A theme a link offered, checked and waiting for the user to install it or turn it down. */
    static final class Offer {final Family family;final List<String> names;Offer(Family family,List<String> names){this.family=family;this.names=names;}}

    // ---- Palettes ----------------------------------------------------------------------------------
    /** The colours of the built-in dark or light theme, as the app's own resources hold them. */
    static Map<String,Integer> base(Context context,boolean dark){
        Configuration config=new Configuration(context.getResources().getConfiguration());
        config.uiMode=(config.uiMode&~Configuration.UI_MODE_NIGHT_MASK)|(dark?Configuration.UI_MODE_NIGHT_YES:Configuration.UI_MODE_NIGHT_NO);
        Context themed=context.createConfigurationContext(config);Map<String,Integer> out=new HashMap<>();
        for(String key:KEYS){int id=context.getResources().getIdentifier("up_"+key,"color",context.getPackageName());if(id!=0)out.put(key,themed.getColor(id));}
        return out;
    }
    static boolean systemDark(Context context){return (context.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;}
    /** A theme file's colours laid over the dark palette, as the desktop lays them. */
    static Map<String,Integer> palette(Context context,Variant variant){Map<String,Integer> out=base(context,true);out.putAll(variant.colors);return out;}
    /** The palette for the theme the settings name: system, dark, light or a theme file's id. */
    static Map<String,Integer> palette(Context context,String id){
        if(DARK.equals(id))return base(context,true);
        if(LIGHT.equals(id))return base(context,false);
        if(!SYSTEM.equals(id))for(Variant v:all(context))if(v.id.equals(id))return palette(context,v);
        return base(context,systemDark(context));
    }
    /** Whether a colour reads as light: its lightness, as the desktop measures it, at least one half. */
    static boolean light(Integer color){
        if(color==null)return false;int r=(color>>16)&255,g=(color>>8)&255,b=color&255;
        return (Math.max(r,Math.max(g,b))+Math.min(r,Math.min(g,b)))/510f>=0.5f;
    }

    // ---- Reading -------------------------------------------------------------------------------------
    /** Six or eight hex digits, the eight with alpha last as on the desktop; Android keeps alpha first. */
    static Integer color(String value){
        String v=value.trim();if(v.startsWith("#"))v=v.substring(1);
        if((v.length()!=6&&v.length()!=8)||!v.matches("[0-9A-Fa-f]+"))return null;
        long parsed=Long.parseLong(v,16);
        return v.length()==6?(int)(0xFF000000L|parsed):(int)(((parsed&0xFF)<<24)|(parsed>>>8));
    }
    /** Checks a theme file as strictly as the desktop: known fields, version 1, a name and author, and only colours. */
    static Variant parse(JSONObject file,String id,String family) throws Exception {
        for(Iterator<String> it=file.keys();it.hasNext();){String field=it.next();if(!Arrays.asList("name","author","version","theme").contains(field))throw new Exception("unknown theme file field "+field);}
        if(file.optInt("version",-1)!=1)throw new Exception("unsupported theme format version");
        String title=file.optString("name","").trim(),author=file.optString("author","").trim();
        if(title.isEmpty())throw new Exception("theme name is empty");
        if(author.isEmpty())throw new Exception("theme author is empty");
        for(String label:new String[]{title,author}){
            if(label.codePointCount(0,label.length())>LABEL_LIMIT)throw new Exception("theme label is too long");
            for(int i=0;i<label.length();i++){char c=label.charAt(i);if(Character.isISOControl(c)||Character.getType(c)==Character.FORMAT)throw new Exception("theme label has control characters");}
        }
        JSONObject theme=file.optJSONObject("theme");if(theme==null)throw new Exception("theme must contain an object");
        Variant variant=new Variant();variant.id=id;variant.family=family;variant.title=title;variant.name=title;variant.author=author;
        JSONObject clean=new JSONObject();
        for(Iterator<String> it=theme.keys();it.hasNext();){
            String field=it.next();if(!COLORS.contains(field))throw new Exception(field+" is not a theme color");
            Object value=theme.get(field);if(!(value instanceof String))throw new Exception(field+" is not a valid color");
            Integer parsed=color((String)value);if(parsed==null)throw new Exception(field+" is not a valid color");
            variant.colors.put(field,parsed);clean.put(field,value);
        }
        variant.file=new JSONObject().put("name",title).put("author",author).put("version",1).put("theme",clean);
        return variant;
    }
    /** Every theme: the bundled ones in the desktop's order, then the user's own; a user file with a bundled id replaces it. */
    static List<Variant> all(Context context){
        Map<String,Variant> found=new LinkedHashMap<>();
        try{for(String entry:context.getAssets().list("themes"))readAsset(context,"themes/"+entry,entry,found);}catch(Exception ignored){}
        List<Variant> bundled=new ArrayList<>(found.values());
        bundled.sort(Comparator.comparingInt((Variant v)->ORDER.contains(v.id)?ORDER.indexOf(v.id):ORDER.size()).thenComparing(v->v.id));
        Map<String,Variant> out=new LinkedHashMap<>();for(Variant v:bundled)out.put(v.id,v);
        File[] entries=folder(context).listFiles();
        if(entries!=null){Arrays.sort(entries);for(File entry:entries)readFile(entry,entry.getName(),out);}
        return new ArrayList<>(out.values());
    }
    private static void readAsset(Context context,String path,String name,Map<String,Variant> out) throws Exception {
        String[] inside=context.getAssets().list(path);
        if(inside!=null&&inside.length>0){for(String file:inside)if(file.endsWith(".json")){String id=name+"/"+file.substring(0,file.length()-5);addAsset(context,path+"/"+file,id,name,out);}return;}
        if(name.endsWith(".json")){String id=name.substring(0,name.length()-5);addAsset(context,path,id,id,out);}
    }
    private static void addAsset(Context context,String path,String id,String family,Map<String,Variant> out){
        try(InputStream in=context.getAssets().open(path)){Variant v=parse(new JSONObject(read(in)),id,family);v.bundled=true;out.put(id,v);}
        catch(Exception e){android.util.Log.w("Sonora","cannot load bundled theme "+id+": "+e.getMessage());}
    }
    private static void readFile(File entry,String name,Map<String,Variant> out){
        if(entry.isDirectory()){File[] files=entry.listFiles();if(files==null)return;Arrays.sort(files);
            for(File f:files)if(f.isFile()&&f.getName().endsWith(".json"))addFile(f,name+"/"+f.getName().substring(0,f.getName().length()-5),name,out);}
        else if(name.endsWith(".json")){String id=name.substring(0,name.length()-5);addFile(entry,id,id,out);}
    }
    private static void addFile(File file,String id,String family,Map<String,Variant> out){
        try{out.put(id,parse(new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8)),id,family));}
        catch(Exception e){android.util.Log.w("Sonora","cannot load theme "+id+": "+e.getMessage());}
    }
    private static String read(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
        while((n=in.read(buffer))!=-1)bytes.write(buffer,0,n);return bytes.toString("UTF-8");
    }
    static File folder(Context context){return new File(context.getFilesDir(),"themes");}

    /** Groups the variants into families, named by the words every variant title starts with, as on the desktop. */
    static List<Family> catalog(List<Variant> variants){
        Map<String,Family> families=new LinkedHashMap<>();
        for(Variant v:variants){Family f=families.get(v.family);if(f==null){f=new Family();f.id=v.family;f.bundled=true;families.put(v.family,f);}f.variants.add(v);if(!v.bundled)f.bundled=false;}
        for(Family f:families.values())name(f);
        List<Family> out=new ArrayList<>();for(Family f:families.values())if(f.bundled)out.add(f);
        List<Family> own=new ArrayList<>();for(Family f:families.values())if(!f.bundled)own.add(f);
        own.sort(Comparator.comparing(f->f.name.toLowerCase(Locale.ROOT)));out.addAll(own);return out;
    }
    private static void name(Family family){
        if(family.variants.size()==1){Variant v=family.variants.get(0);family.name=v.title;v.name=v.title;return;}
        String[] first=family.variants.get(0).title.split("\\s+");int shared=first.length;
        for(Variant v:family.variants){String[] words=v.title.split("\\s+");int k=0;while(k<shared&&k<words.length&&words[k].equals(first[k]))k++;shared=k;}
        boolean whole=false;for(Variant v:family.variants)if(v.title.split("\\s+").length<=shared)whole=true;
        if(shared==0||whole){family.name=family.id;for(Variant v:family.variants)v.name=v.title;return;}
        family.name=String.join(" ",Arrays.copyOfRange(first,0,shared));
        for(Variant v:family.variants){String[] words=v.title.split("\\s+");v.name=String.join(" ",Arrays.copyOfRange(words,shared,words.length));}
    }

    // ---- Links and installing --------------------------------------------------------------------------
    static boolean isLink(String text){return text!=null&&text.trim().regionMatches(true,0,LINK,0,LINK.length());}
    /** Reads what a `sonora://theme/` link carries: one theme file, or a family with its files by name. */
    static Offer readLink(String text) throws Exception {
        text=text.trim();if(text.length()>LINK_LIMIT)throw new Exception("theme link is too long");
        if(!isLink(text))throw new Exception("not a theme link");
        String payload=text.substring(LINK.length());if(payload.endsWith("/"))payload=payload.substring(0,payload.length()-1);
        while(payload.endsWith("="))payload=payload.substring(0,payload.length()-1);
        if(payload.isEmpty()||!payload.matches("[A-Za-z0-9_-]+"))throw new Exception("theme link is not base64url");
        String json=new String(Base64.decode(payload,Base64.URL_SAFE|Base64.NO_PADDING|Base64.NO_WRAP),StandardCharsets.UTF_8);
        if(!json.isEmpty()&&json.charAt(0)==0xFEFF)json=json.substring(1);
        JSONObject value=new JSONObject(json);
        Family family=new Family();List<String> names=new ArrayList<>();
        if(value.has("variants")){
            for(Iterator<String> it=value.keys();it.hasNext();){String field=it.next();if(!field.equals("family")&&!field.equals("variants"))throw new Exception("unknown theme family field "+field);}
            String id=value.getString("family");if(!id.equals(slug(id)))throw new Exception("family name is not a slug");
            JSONObject variants=value.getJSONObject("variants");if(variants.length()==0||variants.length()>VARIANT_LIMIT)throw new Exception("theme family has too many variants");
            List<String> keys=new ArrayList<>();for(Iterator<String> it=variants.keys();it.hasNext();)keys.add(it.next());Collections.sort(keys);
            family.id=id;
            for(String key:keys){if(!key.equals(slug(key)))throw new Exception("variant name is not a slug");
                Variant v=parse(variants.getJSONObject(key),id+"/"+key,id);family.variants.add(v);names.add(key);}
        }else{
            Variant v=parse(value,"","");String id=slug(v.title);if(id.isEmpty())throw new Exception("theme name has no letters");
            v.id=id;v.family=id;family.id=id;family.variants.add(v);names.add(id);
        }
        name(family);return new Offer(family,names);
    }
    /** Lowercase letters and digits joined by single hyphens, at most 40 bytes, as the desktop names theme files. */
    static String slug(String text){
        StringBuilder out=new StringBuilder();boolean gap=false;
        for(char c:text.toLowerCase(Locale.ROOT).toCharArray()){
            if((c>='a'&&c<='z')||(c>='0'&&c<='9')){if(gap&&out.length()>0)out.append('-');out.append(c);gap=false;}else gap=true;
            if(out.length()>=SLUG_LIMIT)break;
        }
        return out.toString();
    }
    /** Writes the offer into the themes folder and returns the id of the variant to select. An installed family with
     *  the same id, name and author is replaced; otherwise the first free numbered id is taken. */
    static String install(Context context,Offer offer,boolean preferLight) throws Exception {
        File folder=folder(context);if(!folder.isDirectory()&&!folder.mkdirs())throw new Exception("cannot make the themes folder");
        Set<String> taken=new HashSet<>(Arrays.asList(SYSTEM,DARK,LIGHT));
        for(Variant v:all(context)){if(v.bundled){taken.add(v.family);taken.add(v.id);}}
        boolean folderFamily=offer.family.variants.get(0).id.contains("/");
        String id=offer.family.id;String author=offer.family.variants.get(0).author;
        for(int n=1;n<=100;n++){
            String candidate=n==1?id:id+"-"+n;if(taken.contains(candidate))continue;
            File dir=new File(folder,candidate),loose=new File(folder,candidate+".json");
            if(!dir.exists()&&!loose.exists()){id=candidate;break;}
            Family existing=null;for(Family f:catalog(all(context)))if(f.id.equals(candidate)&&!f.bundled)existing=f;
            if(existing!=null&&existing.name.equals(offer.family.name)&&existing.variants.get(0).author.equals(author)){delete(dir);loose.delete();id=candidate;break;}
            if(n==100)throw new Exception("no free theme name");
        }
        List<String> written=new ArrayList<>();
        if(folderFamily){
            File dir=new File(folder,id);if(!dir.mkdirs())throw new Exception("cannot make the theme folder");
            for(int i=0;i<offer.family.variants.size();i++){write(new File(dir,offer.names.get(i)+".json"),offer.family.variants.get(i).file);written.add(id+"/"+offer.names.get(i));}
        }else{write(new File(folder,id+".json"),offer.family.variants.get(0).file);written.add(id);}
        // The variant that matches the phone's light or dark look is the one chosen, as choosing a card does.
        for(int i=0;i<offer.family.variants.size();i++)if(offer.family.variants.get(i).light(context)==preferLight)return written.get(i);
        return written.get(0);
    }
    /** Deletes one of the user's families from the themes folder. */
    static void remove(Context context,Family family){
        if(family.bundled)return;File folder=folder(context);
        delete(new File(folder,family.id));new File(folder,family.id+".json").delete();
    }
    private static void write(File file,JSONObject json) throws Exception {java.nio.file.Files.write(file.toPath(),json.toString(2).getBytes(StandardCharsets.UTF_8));}
    private static void delete(File file){File[] inside=file.listFiles();if(inside!=null)for(File f:inside)delete(f);file.delete();}
}
