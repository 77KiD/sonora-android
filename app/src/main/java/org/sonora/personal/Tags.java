package org.sonora.personal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a music file says of itself: its title, artist, album and the lyrics kept inside it. MP3 (ID3v2 and
 * ID3v1), FLAC (Vorbis comments) and M4A (iTunes atoms) are read; MP3 and FLAC can be written.
 *
 * A file is never changed in place. `write` makes a whole new file beside the old one's sound, which is copied
 * byte for byte, so the caller can look the new file over before it takes the old one's place. A tag this does
 * not wholly understand is not written at all, since writing it would lose what was not understood.
 */
final class Tags {
    static final class Info{
        /** "mp3", "flac", "m4a", or "" for a file of another kind. */
        String kind="";
        /** `title`, `artist`, `album` and `lyrics`, each present only when the file holds it. */
        final Map<String,String> fields=new LinkedHashMap<>();
    }
    private static final int MOST=24<<20,PADDING=1024;

    private static byte[] at(FileChannel ch,long from,long length)throws IOException{
        if(length<0||length>MOST||from<0||from+length>ch.size())throw new IOException("bounds");
        ByteBuffer b=ByteBuffer.allocate((int)length);
        while(b.hasRemaining()){int n=ch.read(b,from+b.position());if(n<0)throw new IOException("short");}
        return b.array();
    }
    private static int be(byte[] b,int at){return (b[at]&255)<<24|(b[at+1]&255)<<16|(b[at+2]&255)<<8|(b[at+3]&255);}
    private static int le(byte[] b,int at){return (b[at+3]&255)<<24|(b[at+2]&255)<<16|(b[at+1]&255)<<8|(b[at]&255);}
    private static int safe(byte[] b,int at){return (b[at]&127)<<21|(b[at+1]&127)<<14|(b[at+2]&127)<<7|(b[at+3]&127);}
    private static String ascii(byte[] b,int at,int n){return new String(b,at,n,StandardCharsets.ISO_8859_1);}
    private static boolean frame(byte[] head){return (head[0]&255)==0xFF&&(head[1]&0xE0)==0xE0;}
    private static String clean(String text){
        StringBuilder out=new StringBuilder();
        for(String part:text.split("\u0000")){String one=part.replace("\uFEFF","").trim();if(one.isEmpty())continue;if(out.length()>0)out.append(", ");out.append(one);}
        return out.toString();
    }
    private static void put(Info info,String key,String value){if(value!=null&&!value.trim().isEmpty()&&!info.fields.containsKey(key))info.fields.put(key,value);}
    /** Lyrics keep their lines; of several sets in one file the longest is the song's. */
    private static void lyrics(Info info,String value){
        String text=value==null?"":value.replace("\uFEFF","").replace("\u0000","").replace("\r\n","\n").replace('\r','\n').trim();
        String had=info.fields.get("lyrics");if(!text.isEmpty()&&(had==null||text.length()>had.length()))info.fields.put("lyrics",text);
    }

    static Info read(FileChannel ch)throws IOException{
        Info info=new Info();if(ch.size()<12)return info;
        byte[] head=at(ch,0,12);
        if(ascii(head,0,3).equals("ID3")){
            info.kind="mp3";Id3 tag=id3(ch);
            for(Object[] f:tag.frames){
                String id=(String)f[0];byte[] d=content(tag,f);if(d==null||d.length<2)continue;int enc=d[0]&255;
                switch(id){
                    case "TIT2":case "TT2":put(info,"title",clean(text(d,1,d.length,enc)));break;
                    case "TPE1":case "TP1":put(info,"artist",clean(text(d,1,d.length,enc)));break;
                    case "TALB":case "TAL":put(info,"album",clean(text(d,1,d.length,enc)));break;
                    case "USLT":case "ULT":{if(d.length<5)break;int stop=end(d,4,enc),from=Math.min(d.length,stop+(enc==1||enc==2?2:1));lyrics(info,text(d,from,d.length,enc));break;}
                    // Some taggers keep lyrics in a frame of their own naming, under a description that says so.
                    case "TXXX":case "TXX":{int stop=end(d,1,enc);String named=text(d,1,stop,enc).replace("\uFEFF","").trim().toUpperCase(Locale.ROOT);
                        if(named.startsWith("LYRICS")||Arrays.asList(LYRIC_KEYS).contains(named))lyrics(info,text(d,Math.min(d.length,stop+(enc==1||enc==2?2:1)),d.length,enc));break;}
                    default:
                }
            }
        }
        else if(ascii(head,0,4).equals("fLaC")){info.kind="flac";flacRead(ch,info);}
        else if(ascii(head,4,4).equals("ftyp")){info.kind="m4a";mp4(ch,info);}
        else if(frame(head))info.kind="mp3";
        if(info.kind.equals("mp3")&&!info.fields.containsKey("title")&&ch.size()>=128){
            byte[] old=at(ch,ch.size()-128,128);
            if(ascii(old,0,3).equals("TAG")){put(info,"title",clean(text(old,3,33,0)));put(info,"artist",clean(text(old,33,63,0)));put(info,"album",clean(text(old,63,93,0)));}
        }
        return info;
    }
    static boolean writable(String kind){return kind.equals("mp3")||kind.equals("flac");}

    // ---- ID3v2 -------------------------------------------------------------------------------------
    private static final class Id3{
        int version=3;long audio;boolean whole=true;
        /** Each frame as its id, its two flag bytes (none before 2.3) and its data as the file holds it. */
        final List<Object[]> frames=new ArrayList<>();
    }
    /** Takes out the zero that follows each 0xFF in a tag written so that no player takes it for sound. */
    private static byte[] plain(byte[] d){
        ByteArrayOutputStream out=new ByteArrayOutputStream(d.length);
        for(int i=0;i<d.length;i++){out.write(d[i]);if((d[i]&255)==0xFF&&i+1<d.length&&d[i+1]==0)i++;}
        return out.toByteArray();
    }
    private static Id3 id3(FileChannel ch)throws IOException{
        byte[] h=at(ch,0,10);Id3 tag=new Id3();tag.version=h[3]&255;int flags=h[5]&255,size=safe(h,6);
        if(tag.version<2||tag.version>4)throw new IOException("id3_version");
        tag.audio=10L+size+((flags&0x10)!=0&&tag.version==4?10:0);
        if(tag.audio>ch.size())throw new IOException("id3_size");
        byte[] body=at(ch,10,size);
        if(tag.version==2&&(flags&0x40)!=0){tag.whole=false;return tag;}
        if((flags&0x80)!=0&&tag.version<4)body=plain(body);
        int p=0;
        if((flags&0x40)!=0){if(body.length<4){tag.whole=false;return tag;}p=tag.version==3?4+be(body,0):safe(body,0);if(p<0||p>body.length){tag.whole=false;return tag;}}
        int name=tag.version==2?3:4,head=tag.version==2?6:10;
        while(p<body.length&&body[p]!=0){
            if(p+head>body.length){tag.whole=false;break;}
            String id=ascii(body,p,name);if(!id.matches("[A-Z0-9]+")){tag.whole=false;break;}
            int n=tag.version==2?(body[p+3]&255)<<16|(body[p+4]&255)<<8|(body[p+5]&255):tag.version==3?be(body,p+4):safe(body,p+4);
            if(n<0||p+head+n>body.length){tag.whole=false;break;}
            tag.frames.add(new Object[]{id,tag.version==2?new byte[0]:new byte[]{body[p+8],body[p+9]},Arrays.copyOfRange(body,p+head,p+head+n)});
            p+=head+n;
        }
        // What follows the last frame is padding, all zeros; anything else is a frame that was not understood.
        for(int i=p;tag.whole&&i<body.length;i++)if(body[i]!=0)tag.whole=false;
        return tag;
    }
    /** A frame's data as it reads, or null when it is packed or locked in a way this does not undo. */
    private static byte[] content(Id3 tag,Object[] f){
        byte[] flags=(byte[])f[1],data=(byte[])f[2];
        if(tag.version==4&&flags.length==2){
            int format=flags[1]&255;if((format&0x0C)!=0)return null;
            if((format&0x01)!=0){if(data.length<4)return null;data=Arrays.copyOfRange(data,4,data.length);}
            if((format&0x02)!=0)data=plain(data);
        }else if(tag.version==3&&flags.length==2&&(flags[1]&0xC0)!=0)return null;
        return data;
    }
    private static int end(byte[] d,int from,int enc){
        if(enc==1||enc==2){for(int i=from;i+1<d.length;i+=2)if(d[i]==0&&d[i+1]==0)return i;return d.length;}
        for(int i=from;i<d.length;i++)if(d[i]==0)return i;
        return d.length;
    }
    private static String text(byte[] d,int from,int to,int enc){
        if(to<=from)return "";
        if(enc==1)return new String(d,from,to-from,StandardCharsets.UTF_16);
        if(enc==2)return new String(d,from,to-from,StandardCharsets.UTF_16BE);
        if(enc==3)return new String(d,from,to-from,StandardCharsets.UTF_8);
        // Text marked as Latin is often UTF-8 in files tagged carelessly, and reads right as that when it is.
        try{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(d,from,to-from)).toString();}
        catch(CharacterCodingException notUtf8){return new String(d,from,to-from,StandardCharsets.ISO_8859_1);}
    }
    private static void id3Write(FileChannel in,FileChannel out,Map<String,String> changes,boolean tagged)throws IOException{
        Id3 tag=tagged?id3(in):new Id3();
        if(tag.version==2||!tag.whole)throw new IOException("unsupported");
        String[][] names={{"album","TALB"},{"artist","TPE1"},{"title","TIT2"}};
        for(String[] name:names){
            String value=changes.get(name[0]);if(value==null)continue;
            tag.frames.removeIf(f->f[0].equals(name[1]));
            if(value.trim().isEmpty())continue;
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            // 2.4 reads UTF-8; 2.3 knows only UTF-16, which is marked with its byte order.
            if(tag.version==4){data.write(3);data.write(value.trim().getBytes(StandardCharsets.UTF_8));}
            else{data.write(1);data.write(0xFF);data.write(0xFE);data.write(value.trim().getBytes(StandardCharsets.UTF_16LE));}
            tag.frames.add(0,new Object[]{name[1],new byte[2],data.toByteArray()});
        }
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        for(Object[] f:tag.frames){
            byte[] data=(byte[])f[2];int n=data.length;
            body.write(((String)f[0]).getBytes(StandardCharsets.ISO_8859_1));
            if(tag.version==4){if(n>=1<<28)throw new IOException("unsupported");body.write(n>>21&127);body.write(n>>14&127);body.write(n>>7&127);body.write(n&127);}
            else{body.write(n>>>24);body.write(n>>16&255);body.write(n>>8&255);body.write(n&255);}
            body.write((byte[])f[1]);body.write(data);
        }
        body.write(new byte[PADDING]);
        int size=body.size();if(size>=1<<28)throw new IOException("unsupported");
        // The unsynchronised form and the extended header are not written back, so neither is marked.
        byte[] head={'I','D','3',(byte)tag.version,0,0,(byte)(size>>21&127),(byte)(size>>14&127),(byte)(size>>7&127),(byte)(size&127)};
        put(out,head);put(out,body.toByteArray());copy(in,tag.audio,out);
    }
    private static void put(FileChannel out,byte[] bytes)throws IOException{ByteBuffer b=ByteBuffer.wrap(bytes);while(b.hasRemaining())out.write(b);}
    /** The sound itself, from where the tags end to the end of the file, byte for byte. */
    private static void copy(FileChannel in,long from,FileChannel out)throws IOException{
        ByteBuffer b=ByteBuffer.allocate(1<<16);long p=from,size=in.size();
        while(p<size){b.clear();int n=in.read(b,p);if(n<=0)throw new IOException("short");b.flip();while(b.hasRemaining())out.write(b);p+=n;}
    }

    // ---- FLAC --------------------------------------------------------------------------------------
    private static final String[] LYRIC_KEYS={"LYRICS","UNSYNCEDLYRICS","UNSYNCED LYRICS","SYNCEDLYRICS"};
    /** The comments of a Vorbis comment block, each `KEY=value`; `vendor[0]` takes the name of what wrote them. */
    private static List<String> comments(byte[] d,String[] vendor)throws IOException{
        List<String> out=new ArrayList<>();
        if(d.length<8)throw new IOException("flac_comment");
        int n=le(d,0);if(n<0||8+(long)n>d.length)throw new IOException("flac_comment");
        vendor[0]=new String(d,4,n,StandardCharsets.UTF_8);int p=4+n,count=le(d,p);p+=4;
        for(int i=0;i<count;i++){
            if(p+4>d.length)throw new IOException("flac_comment");
            int length=le(d,p);p+=4;if(length<0||p+(long)length>d.length)throw new IOException("flac_comment");
            out.add(new String(d,p,length,StandardCharsets.UTF_8));p+=length;
        }
        return out;
    }
    private static void flacRead(FileChannel ch,Info info)throws IOException{
        long p=4;
        while(p+4<=ch.size()){
            byte[] h=at(ch,p,4);int type=h[0]&127;long n=(h[1]&255)<<16|(h[2]&255)<<8|(h[3]&255);
            if(type==4){
                for(String one:comments(at(ch,p+4,n),new String[1])){
                    int eq=one.indexOf('=');if(eq<=0)continue;String key=one.substring(0,eq).toUpperCase(Locale.ROOT),value=one.substring(eq+1);
                    if(key.equals("TITLE"))put(info,"title",value.trim());else if(key.equals("ARTIST"))put(info,"artist",info.fields.containsKey("artist")?null:value.trim());
                    else if(key.equals("ALBUM"))put(info,"album",value.trim());else if(Arrays.asList(LYRIC_KEYS).contains(key))lyrics(info,value);
                }
                return;
            }
            p+=4+n;if((h[0]&128)!=0)return;
        }
    }
    private static void flacWrite(FileChannel in,FileChannel out,Map<String,String> changes)throws IOException{
        List<Object[]> blocks=new ArrayList<>();long p=4;int comment=-1;
        while(true){
            if(p+4>in.size())throw new IOException("unsupported");
            byte[] h=at(in,p,4);int type=h[0]&127;long n=(h[1]&255)<<16|(h[2]&255)<<8|(h[3]&255);
            // Padding is room left for tags and is made anew; every other block is kept as it is.
            if(type!=1){if(type==4)comment=blocks.size();blocks.add(new Object[]{type,at(in,p+4,n)});}
            p+=4+n;if((h[0]&128)!=0)break;
        }
        if(blocks.isEmpty()||(Integer)blocks.get(0)[0]!=0)throw new IOException("unsupported");
        String[] vendor={"Sonora"};List<String> kept=new ArrayList<>();
        if(comment>=0)for(String one:comments((byte[])blocks.get(comment)[1],vendor)){
            int eq=one.indexOf('=');String key=eq<=0?"":one.substring(0,eq).toUpperCase(Locale.ROOT);
            if((key.equals("TITLE")&&changes.containsKey("title"))||(key.equals("ARTIST")&&changes.containsKey("artist"))||(key.equals("ALBUM")&&changes.containsKey("album")))continue;
            kept.add(one);
        }
        String[][] names={{"title","TITLE"},{"artist","ARTIST"},{"album","ALBUM"}};
        for(String[] name:names){String value=changes.get(name[0]);if(value!=null&&!value.trim().isEmpty())kept.add(name[1]+"="+value.trim());}
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        number(data,vendor[0].getBytes(StandardCharsets.UTF_8).length);data.write(vendor[0].getBytes(StandardCharsets.UTF_8));number(data,kept.size());
        for(String one:kept){byte[] bytes=one.getBytes(StandardCharsets.UTF_8);number(data,bytes.length);data.write(bytes);}
        if(data.size()>=1<<24)throw new IOException("unsupported");
        Object[] made={4,data.toByteArray()};
        if(comment>=0)blocks.set(comment,made);else blocks.add(1,made);
        blocks.add(new Object[]{1,new byte[PADDING]});
        put(out,new byte[]{'f','L','a','C'});
        for(int i=0;i<blocks.size();i++){
            byte[] bytes=(byte[])blocks.get(i)[1];int n=bytes.length,type=(Integer)blocks.get(i)[0];
            put(out,new byte[]{(byte)(type|(i==blocks.size()-1?128:0)),(byte)(n>>16&255),(byte)(n>>8&255),(byte)(n&255)});put(out,bytes);
        }
        copy(in,p,out);
    }
    private static void number(ByteArrayOutputStream out,int n){out.write(n&255);out.write(n>>8&255);out.write(n>>16&255);out.write(n>>>24);}

    // ---- M4A ---------------------------------------------------------------------------------------
    /** Where the inside of the box called `name` begins and ends, looking among the boxes from `from` to `to`. */
    private static long[] box(FileChannel ch,long from,long to,String name)throws IOException{
        long p=from;
        while(p+8<=to){
            byte[] h=at(ch,p,8);long size=be(h,0)&0xFFFFFFFFL;int head=8;
            if(size==1){if(p+16>to)return null;byte[] wide=at(ch,p+8,8);size=(long)be(wide,0)<<32|(be(wide,4)&0xFFFFFFFFL);head=16;}else if(size==0)size=to-p;
            if(size<head||p+size>to)return null;
            if(ascii(h,4,4).equals(name))return new long[]{p+head,p+size};
            p+=size;
        }
        return null;
    }
    private static String atom(FileChannel ch,long[] list,String name)throws IOException{
        long[] item=box(ch,list[0],list[1],name);if(item==null)return null;
        long[] data=box(ch,item[0],item[1],"data");if(data==null||data[1]-data[0]<8)return null;
        return new String(at(ch,data[0]+8,data[1]-data[0]-8),StandardCharsets.UTF_8);
    }
    private static void mp4(FileChannel ch,Info info)throws IOException{
        long[] moov=box(ch,0,ch.size(),"moov");if(moov==null)return;
        long[] udta=box(ch,moov[0],moov[1],"udta");if(udta==null)return;
        long[] meta=box(ch,udta[0],udta[1],"meta");if(meta==null)return;
        long[] list=box(ch,meta[0]+4,meta[1],"ilst");if(list==null)return;
        String mark=String.valueOf((char)0xA9);
        put(info,"title",atom(ch,list,mark+"nam"));put(info,"artist",atom(ch,list,mark+"ART"));put(info,"album",atom(ch,list,mark+"alb"));lyrics(info,atom(ch,list,mark+"lyr"));
    }

    /**
     * Writes to `out` the file `in` with its title, artist or album changed: `changes` holds the new text under
     * `title`, `artist` and `album`, an empty text taking the field out and a missing one leaving it as it is.
     * Fails with "unsupported" for a file or a tag it cannot write without loss; `out` is then not to be used.
     */
    static void write(FileChannel in,FileChannel out,Map<String,String> changes)throws IOException{
        if(in.size()<12)throw new IOException("unsupported");
        byte[] head=at(in,0,12);
        if(ascii(head,0,4).equals("fLaC"))flacWrite(in,out,changes);
        else if(ascii(head,0,3).equals("ID3"))id3Write(in,out,changes,true);
        else if(frame(head))id3Write(in,out,changes,false);
        else throw new IOException("unsupported");
    }
    private Tags(){}
}
