package org.sonora.personal;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The little of multicast DNS that asking "which devices offer this service?" takes: one question, and the names in an answer. */
final class Mdns{
    static final String GROUP="224.0.0.251";
    static final int PORT=5353;
    private static final int PTR=12;

    private Mdns(){}

    /** A question for every instance of {@code service}, such as {@code _spotify-connect._tcp.local}. */
    static byte[] question(String service){
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        out.write(new byte[]{0,0,0,0,0,1,0,0,0,0,0,0},0,12);
        for(String label:service.split("\\.")){
            byte[] bytes=label.getBytes(StandardCharsets.UTF_8);
            out.write(bytes.length);out.write(bytes,0,bytes.length);
        }
        out.write(0);out.write(0);out.write(PTR);out.write(0);out.write(1);
        return out.toByteArray();
    }

    /** Whether the packet is a question rather than an answer. */
    static boolean isQuestion(byte[] packet,int length){return length>=12&&(packet[2]&0x80)==0;}

    /** The instances of {@code service} an answer names, or null when the packet is not an answer that can be read. */
    static List<String> instances(byte[] packet,int length,String service){
        if(length<12||(packet[2]&0x80)==0)return null;
        try{
            int[] at={12};
            int questions=u16(packet,4),records=u16(packet,6)+u16(packet,8)+u16(packet,10);
            for(int i=0;i<questions;i++){name(packet,length,at);at[0]+=4;}
            List<String> found=new ArrayList<>();
            for(int i=0;i<records;i++){
                String owner=name(packet,length,at);
                if(at[0]+10>length)return null;
                int type=u16(packet,at[0]),size=u16(packet,at[0]+8);
                at[0]+=10;
                if(at[0]+size>length)return null;
                if(type==PTR&&owner.equalsIgnoreCase(service)){
                    String target=name(packet,length,new int[]{at[0]});
                    String suffix="."+service;
                    if(target.toLowerCase(java.util.Locale.ROOT).endsWith(suffix.toLowerCase(java.util.Locale.ROOT)))target=target.substring(0,target.length()-suffix.length());
                    if(!found.contains(target))found.add(target);
                }
                at[0]+=size;
            }
            return found;
        }catch(RuntimeException e){return null;}
    }

    private static int u16(byte[] p,int at){return (p[at]&0xff)<<8|(p[at+1]&0xff);}

    /** Reads a possibly compressed name at {@code at[0]} and moves it past the name. */
    private static String name(byte[] p,int length,int[] at){
        StringBuilder out=new StringBuilder();
        int position=at[0],after=-1,jumps=0;
        while(true){
            if(position>=length)throw new IllegalArgumentException("name runs past the packet");
            int size=p[position]&0xff;
            if(size==0){position++;break;}
            if((size&0xC0)==0xC0){
                if(position+1>=length||++jumps>32)throw new IllegalArgumentException("bad pointer");
                if(after<0)after=position+2;
                position=(size&0x3F)<<8|(p[position+1]&0xff);
                continue;
            }
            if(position+1+size>length)throw new IllegalArgumentException("label runs past the packet");
            if(out.length()>0)out.append('.');
            out.append(new String(p,position+1,size,StandardCharsets.UTF_8));
            position+=1+size;
        }
        at[0]=after>=0?after:position;
        return out.toString();
    }
}
