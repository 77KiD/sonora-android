package org.sonora.personal;

import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/** Small bounded HTTPS client. Response bodies and credentials are never logged. */
final class Http {
    static JSONObject form(String url,String body) throws Exception { return new JSONObject(request(url,body,"application/x-www-form-urlencoded")); }
    static JSONObject json(String url,JSONObject body) throws Exception { return new JSONObject(request(url,body.toString(),"application/json")); }
    static String request(String url,String body,String type) throws Exception {
        return request(url,body,type,java.util.Collections.emptyMap());
    }
    static String request(String url,String body,String type,java.util.Map<String,String> headers) throws Exception {
        URI uri=URI.create(url);
        if(!"https".equals(uri.getScheme())) throw new IllegalArgumentException("HTTPS required");
        HttpURLConnection connection=(HttpURLConnection)uri.toURL().openConnection();
        connection.setConnectTimeout(15000); connection.setReadTimeout(20000);
        connection.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/142.0.0.0 Mobile Safari/537.36");
        connection.setRequestProperty("Accept-Language","zh-TW,zh;q=0.9,en;q=0.8");
        connection.setInstanceFollowRedirects(false);
        for(var header:headers.entrySet())connection.setRequestProperty(header.getKey(),header.getValue());
        try {
            if(body!=null) {
                connection.setRequestMethod("POST"); connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type",type+"; charset=utf-8");
                if(url.contains("music.youtube.com")) {
                    connection.setRequestProperty("Origin","https://music.youtube.com");
                    connection.setRequestProperty("Referer","https://music.youtube.com/");
                }
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try(var out=connection.getOutputStream()) { out.write(bytes); }
            }
            int code=connection.getResponseCode();
            InputStream stream=code>=400?connection.getErrorStream():connection.getInputStream();
            if(stream==null) throw new java.io.IOException("HTTP "+code);
            try(stream;ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                byte[] buffer=new byte[8192]; int n;
                while((n=stream.read(buffer))!=-1) { if(bytes.size()+n>8*1024*1024) throw new java.io.IOException("response too large"); bytes.write(buffer,0,n); }
                String response=bytes.toString("UTF-8");
                // OAuth polling returns useful structured errors at HTTP 400.
                if(code>=400&&!url.startsWith("https://accounts.spotify.com/")) throw new java.io.IOException("HTTP "+code);
                return response;
            }
        } finally { connection.disconnect(); }
    }
}
