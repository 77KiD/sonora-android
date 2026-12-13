package org.sonora.personal;

import org.json.JSONObject;

/** Process-wide bridge to the native YouTube Music and lyrics code. */
final class NativeBridge {
    static final NativeBridge INSTANCE=new NativeBridge();
    final boolean available;
    private NativeBridge() {
        boolean loaded;
        try { System.loadLibrary("sonora_android"); nativeInit(); loaded=true; }
        catch(UnsatisfiedLinkError e) { loaded=false; }
        available=loaded;
    }
    private native void nativeInit();
    private native void nativeAttach(android.content.Context context);
    /** Hands the app to the native library once, so the desktop's `music` crate can check certificates against Android's
     *  trust store. Every entry point that may reach the network calls it before its first native request. */
    void attach(android.content.Context context){
        if(!available||context==null)return;
        try{nativeAttach(context.getApplicationContext());}catch(Throwable e){android.util.Log.w("Sonora","native attach failed",e);}
    }
    private native String nativeCall(String command,String payload);
    JSONObject call(String command,JSONObject payload) throws Exception {
        if(!available) throw new IllegalStateException("native core unavailable");
        JSONObject response=new JSONObject(nativeCall(command,payload.toString()));
        if(!response.optBoolean("ok")) throw new RequestException(response.optString("error","sync_source_error"),response.optString("stage","request"));
        return response.getJSONObject("data");
    }
    JSONObject call(String command) throws Exception { return call(command,new JSONObject()); }
    static final class RequestException extends Exception {
        final String code,stage;RequestException(String code){this(code,"android");}RequestException(String code,String stage){super(code);this.code=code;this.stage=stage;}
    }
}
