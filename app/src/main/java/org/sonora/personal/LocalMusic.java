package org.sonora.personal;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What can be told of, and done with, the phone's own music files: the lyrics and tags inside them, how they
 * are encoded, which of them are the same song twice, and playlist files that name them.
 */
final class LocalMusic {
    /** A file's bytes, to be read from any place in it. The caller closes it. */
    static FileChannel open(Context context,Track track)throws Exception{
        ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(Uri.parse(track.id),"r");
        if(fd==null)throw new IOException("unreadable");
        return new ParcelFileDescriptor.AutoCloseInputStream(fd).getChannel();
    }
    /** The lyrics kept inside a song's file, timed when they are written as an LRC; null when it keeps none. */
    static JSONObject lyrics(Context context,Track track){
        try(FileChannel ch=open(context,track)){
            String text=Tags.read(ch).fields.get("lyrics");if(text==null)return null;
            JSONObject found=MediaServer.lrc(text);JSONArray lines=found.optJSONArray("lines");
            return lines==null||lines.length()==0?null:found;
        }catch(Exception e){android.util.Log.w("Sonora","embedded lyrics "+e.getClass().getSimpleName());return null;}
    }
    /** Whether the file is of a kind whose tags are written: "mp3" or "flac", else "". */
    static String kind(Context context,Track track){
        try(FileChannel ch=open(context,track)){String kind=Tags.read(ch).kind;return Tags.writable(kind)?kind:"";}catch(Exception e){return "";}
    }

    // ---- How a file is encoded ---------------------------------------------------------------------
    private static String codec(String mime){
        switch(mime){
            case "audio/mpeg":return "MP3";case "audio/flac":return "FLAC";case "audio/mp4a-latm":return "AAC";case "audio/alac":return "ALAC";
            case "audio/vorbis":return "Vorbis";case "audio/opus":return "Opus";case "audio/raw":return "PCM";case "audio/ac3":return "AC-3";case "audio/eac3":return "E-AC-3";
            default:return mime.startsWith("audio/")?mime.substring(6).toUpperCase(Locale.ROOT):mime;
        }
    }
    private static String[] named(Context context,Uri uri){
        String[] out={"","0"};
        try(Cursor c=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(c!=null&&c.moveToFirst()){out[0]=c.isNull(0)?"":c.getString(0);out[1]=String.valueOf(c.isNull(1)?0:c.getLong(1));}
        }catch(Exception ignored){}
        return out;
    }
    /**
     * A file's format in two lines: codec, sample rate, bit depth, channels and bit rate, then its name and size.
     * `mono` and `stereo` are the words for one and two channels. Empty when the file cannot be read.
     */
    static String technical(Context context,Track track,String mono,String stereo){
        Uri uri=Uri.parse(track.id);String[] file=named(context,uri);long size=Long.parseLong(file[1]);
        String codec="";int rate=0,channels=0,bits=0;long bitrate=0;
        MediaExtractor extractor=new MediaExtractor();
        try{
            extractor.setDataSource(context,uri,null);
            for(int i=0;i<extractor.getTrackCount();i++){
                MediaFormat f=extractor.getTrackFormat(i);String mime=f.getString(MediaFormat.KEY_MIME);if(mime==null||!mime.startsWith("audio/"))continue;
                codec=codec(mime);
                if(f.containsKey(MediaFormat.KEY_SAMPLE_RATE))rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                if(f.containsKey(MediaFormat.KEY_CHANNEL_COUNT))channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(f.containsKey("bits-per-sample"))bits=f.getInteger("bits-per-sample");
                else if(f.containsKey(MediaFormat.KEY_PCM_ENCODING)){int e=f.getInteger(MediaFormat.KEY_PCM_ENCODING);bits=e==android.media.AudioFormat.ENCODING_PCM_8BIT?8:e==android.media.AudioFormat.ENCODING_PCM_FLOAT?32:e==android.media.AudioFormat.ENCODING_PCM_16BIT?16:0;}
                if(f.containsKey(MediaFormat.KEY_BIT_RATE))bitrate=f.getInteger(MediaFormat.KEY_BIT_RATE);
                break;
            }
        }catch(Exception e){android.util.Log.w("Sonora","technical "+e.getClass().getSimpleName());}
        finally{extractor.release();}
        if(bitrate<=0)try(MediaMetadataRetriever m=new MediaMetadataRetriever()){m.setDataSource(context,uri);String b=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);if(b!=null)bitrate=Long.parseLong(b);}catch(Exception ignored){}
        if(bitrate<=0&&size>0&&track.duration>0)bitrate=size*8000/track.duration;
        List<String> parts=new ArrayList<>();
        if(!codec.isEmpty())parts.add(codec);
        if(rate>0)parts.add((rate%1000==0?String.valueOf(rate/1000):String.format(Locale.ROOT,"%.1f",rate/1000f))+" kHz");
        // A lossy codec has no bit depth of its own; only what is kept sample for sample says one.
        if(bits>0&&(codec.equals("FLAC")||codec.equals("ALAC")||codec.equals("PCM")))parts.add(bits+" bit");
        if(channels>0)parts.add(channels==1?mono:channels==2?stereo:channels+" ch");
        if(bitrate>0)parts.add(Math.round(bitrate/1000f)+" kbps");
        StringBuilder out=new StringBuilder(String.join(" · ",parts));
        List<String> second=new ArrayList<>();
        if(!file[0].isEmpty())second.add(file[0]);
        if(size>0)second.add(size>=1<<20?String.format(Locale.ROOT,"%.1f MB",size/1048576f):Math.max(1,size>>10)+" KB");
        if(!second.isEmpty()){if(out.length()>0)out.append("\n");out.append(String.join(" · ",second));}
        return out.toString();
    }

    // ---- The same song twice -----------------------------------------------------------------------
    private static String plain(String text){return text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}]+","");}
    /** The songs that are in the library more than once: the same title by the same artist, of about the same length. Each set is listed together. */
    static List<Track> duplicates(List<Track> tracks){
        Map<String,List<Track>> sets=new LinkedHashMap<>();
        for(Track t:tracks){
            String artist=t.artist.trim();int comma=artist.indexOf(", ");if(comma>0)artist=artist.substring(0,comma);
            String title=plain(t.title);if(title.isEmpty())continue;
            sets.computeIfAbsent(title+"\u0000"+plain(artist),k->new ArrayList<>()).add(t);
        }
        List<Track> out=new ArrayList<>();
        for(List<Track> set:sets.values()){
            if(set.size()<2)continue;
            for(Track t:set){
                boolean twin=false;
                for(Track other:set)if(other!=t&&(t.duration<=0||other.duration<=0||Math.abs(t.duration-other.duration)<=5000)){twin=true;break;}
                if(twin)out.add(t);
            }
        }
        return out;
    }

    // ---- Playlist files ----------------------------------------------------------------------------
    /** For each song the system knows, by its address: where its file is, and what the file is called. */
    private static Map<String,String[]> files(Context context){
        Map<String,String[]> out=new HashMap<>();Uri all=MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        try(Cursor c=context.getContentResolver().query(all,new String[]{MediaStore.Audio.Media._ID,MediaStore.Audio.Media.DATA,MediaStore.Audio.Media.DISPLAY_NAME},null,null,null)){
            while(c!=null&&c.moveToNext())out.put(android.content.ContentUris.withAppendedId(all,c.getLong(0)).toString(),new String[]{c.isNull(1)?"":c.getString(1),c.isNull(2)?"":c.getString(2)});
        }catch(Exception e){android.util.Log.w("Sonora","file names "+e.getClass().getSimpleName());}
        return out;
    }
    private static String[] where(Context context,Map<String,String[]> files,Track t){
        String[] known=files.get(t.id);if(known!=null)return known;
        return new String[]{"",named(context,Uri.parse(t.id))[0]};
    }
    private static String last(String path){String p=path.replace('\\','/');int slash=p.lastIndexOf('/');return slash<0?p:p.substring(slash+1);}
    /** An extended M3U naming each song by where its file is, or by the file's name where the place is not known. */
    static String m3u(Context context,List<Track> tracks){
        Map<String,String[]> files=files(context);StringBuilder out=new StringBuilder("#EXTM3U\n");
        for(Track t:tracks){
            String[] file=where(context,files,t);String place=file[0].isEmpty()?file[1]:file[0];if(place.isEmpty())continue;
            out.append("#EXTINF:").append(t.duration/1000).append(',').append(t.artist.isEmpty()?"":t.artist+" - ").append(t.title.replace('\n',' ')).append('\n').append(place).append('\n');
        }
        return out.toString();
    }
    /** A playlist file's text: UTF-8 as an .m3u8 is, or else the older encodings such files were saved in. */
    static String decode(byte[] bytes){
        for(Charset charset:new Charset[]{StandardCharsets.UTF_8,Charset.forName("Big5"),Charset.forName("GBK")})
            try{return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}catch(Exception next){}
        return new String(bytes,StandardCharsets.ISO_8859_1);
    }
    /**
     * The library's songs a playlist file names, in the file's order. A line is matched by the whole place of
     * its file, then by the file's name, then by the title its #EXTINF line gives. `counted[0]` takes how many
     * songs the file names in all, so the caller can say how many were not found.
     */
    static List<Track> fromM3u(Context context,String text,List<Track> library,int[] counted){
        Map<String,String[]> files=files(context);Map<String,Track> byPlace=new HashMap<>(),byName=new HashMap<>(),byTitle=new HashMap<>();
        for(Track t:library){
            String[] file=where(context,files,t);
            if(!file[0].isEmpty())byPlace.putIfAbsent(file[0].replace('\\','/').toLowerCase(Locale.ROOT),t);
            if(!file[1].isEmpty())byName.putIfAbsent(file[1].toLowerCase(Locale.ROOT),t);
            byTitle.putIfAbsent(plain(t.title),t);
        }
        List<Track> out=new ArrayList<>();String said="";
        for(String raw:text.replace("\uFEFF","").replace("\r","").split("\n")){
            String line=raw.trim();if(line.isEmpty())continue;
            if(line.startsWith("#EXTINF:")){int comma=line.indexOf(',');said=comma<0?"":line.substring(comma+1).trim();continue;}
            if(line.startsWith("#"))continue;
            counted[0]++;
            String place=line.startsWith("file://")?Uri.decode(line.substring(7)):line;place=place.replace('\\','/');
            Track found=byPlace.get(place.toLowerCase(Locale.ROOT));
            if(found==null)found=byName.get(last(place).toLowerCase(Locale.ROOT));
            if(found==null&&!said.isEmpty()){int dash=said.indexOf(" - ");found=byTitle.get(plain(dash<0?said:said.substring(dash+3)));if(found==null)found=byTitle.get(plain(said));}
            if(found!=null)out.add(found);
            said="";
        }
        return out;
    }

    // ---- Writing tags ------------------------------------------------------------------------------
    /**
     * Writes a new title, artist or album into a song's file. The new file is made whole in the app's own
     * storage and read back before it takes the place of the old one, so a tag that would not write, or wrote
     * wrong, leaves the song's file untouched. False for a file of a kind that is not written.
     */
    static boolean retag(Context context,Track track,Map<String,String> changes)throws Exception{
        Uri uri=Uri.parse(track.id);boolean keep=false;
        // The new file is made where it outlasts the app being stopped, so a copy cut short leaves a whole song behind.
        File folder=context.getExternalFilesDir(null);folder=new File(folder==null?context.getFilesDir():folder,"recovered");folder.mkdirs();
        String called=named(context,uri)[0].replaceAll("[\\\\/:*?\"<>|]","_");
        File made=new File(folder,called.isEmpty()?"song-"+System.currentTimeMillis():called);
        try{
            long before;
            try(FileChannel in=open(context,track);RandomAccessFile out=new RandomAccessFile(made,"rw")){
                if(!Tags.writable(Tags.read(in).kind))return false;
                before=in.size();out.setLength(0);
                try{Tags.write(in,out.getChannel(),changes);}catch(IOException e){if("unsupported".equals(e.getMessage()))return false;throw e;}
            }
            try(RandomAccessFile check=new RandomAccessFile(made,"r")){
                Tags.Info now=Tags.read(check.getChannel());
                for(Map.Entry<String,String> change:changes.entrySet()){
                    String want=change.getValue().trim(),got=now.fields.get(change.getKey());
                    if(want.isEmpty()?got!=null:!want.equals(got))throw new IOException("verify");
                }
                // The sound is most of any song's file: a new file much smaller than the old one lost some of it.
                if(check.length()<before/2)throw new IOException("verify");
            }
            for(int attempt=0;;attempt++){
                try(OutputStream out=context.getContentResolver().openOutputStream(uri,"wt");FileInputStream in=new FileInputStream(made)){
                    if(out==null)throw new IOException("unwritable");
                    byte[] buffer=new byte[1<<16];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);out.flush();break;
                }catch(SecurityException|java.io.FileNotFoundException closed){
                    // Not allowed to write: the old file has not been opened, so nothing is lost.
                    throw new IOException("unwritable");
                }catch(IOException broke){
                    // The old file may be cut short by now. The new one is whole, so it is tried once more and, failing that, kept.
                    if(attempt>=1){keep=true;throw new IOException("copy");}
                }
            }
            return true;
        }finally{if(!keep)made.delete();}
    }
    /** Where a song's new file is kept when it could not be put in the old one's place. */
    static String recovered(Context context){File folder=context.getExternalFilesDir(null);return new File(folder==null?context.getFilesDir():folder,"recovered").getPath();}
    private LocalMusic(){}
}
