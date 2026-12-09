package org.sonora.personal;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

/**
 * The YouTube player page, owned by the playback service rather than by Sonora's window, so a YouTube song
 * starts from the widget or the notification without Sonora opening. Sonora's window shows the same page
 * while it is on screen.
 */
final class YouTubePlayer implements PlaybackService.VideoHost {
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private PlayerWebView web;
    private boolean pageReady,away=true,seen;
    /** Scripts for the page wait until it has loaded; only the latest one counts. */
    private String pendingScript;
    private int videoGeneration;
    /** Whether Sonora last asked the page to play rather than to pause or stop. */
    private boolean wanted;
    /** The song the page plays for Sonora, or null while another source plays. */
    String videoId;

    YouTubePlayer(Context context){this.context=context;}

    /** The page, for Sonora's window to show; made now if there is none. */
    View view(){ensure();return web;}
    boolean showing(){return videoId!=null;}

    /** Whether Sonora is out of sight: a pause the page sees then comes from the system, not from a tap. */
    void away(boolean on){if(away==on)return;away=on;size();}
    /** Whether Sonora shows the picture now. Unseen, the player shrinks and YouTube streams a small video. */
    void seen(boolean on){if(seen==on)return;seen=on;size();}
    private boolean small(){return away||!seen;}
    private void size(){
        if(web==null||!pageReady)return;boolean small=small();
        // Nobody can tap a picture they cannot see, so while it is hidden any pause comes from the system and is undone.
        web.evaluateJavascript("sonoraAway("+small+")",null);web.evaluateJavascript("sonoraSmall("+small+")",null);
        // What YouTube picked, once it has had a moment to follow the new size.
        main.postDelayed(()->{if(web!=null&&pageReady)web.evaluateJavascript("sonoraQuality()",q->android.util.Log.i("Sonora","youtube "+(small()?"small":"full")+" quality "+q));},8000);
    }

    private void script(String script){ensure();if(pageReady)web.evaluateJavascript(script,null);else pendingScript=script;}

    @SuppressWarnings("SetJavaScriptEnabled")
    void ensure(){
        if(web!=null)return;
        pageReady=false;pendingScript=null;
        web=new PlayerWebView(context);web.setBackgroundColor(Color.BLACK);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setMediaPlaybackRequiresUserGesture(false);
        // Keeps the page's process important while the screen is off, so the song plays on in the background.
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT,false);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return request.isForMainFrame();}
            @Override public void onPageFinished(WebView view,String url){
                if(view!=web||!url.startsWith("https://org.sonora.personal"))return;
                pageReady=true;view.evaluateJavascript("sonoraAway("+small()+")",null);view.evaluateJavascript("sonoraSmall("+small()+")",null);
                String waiting=pendingScript;pendingScript=null;if(waiting!=null)view.evaluateJavascript(waiting,null);
            }
            // The system killed the page's process, most often for memory while Sonora is in the background. A WebView
            // that does not handle this takes the whole app down with it; instead the page is dropped and made again.
            @Override public boolean onRenderProcessGone(WebView view,android.webkit.RenderProcessGoneDetail detail){
                android.util.Log.w("Sonora","youtube page process gone, crashed "+detail.didCrash());
                if(view!=web){view.destroy();return true;}
                int generation=videoGeneration;boolean had=videoId!=null,play=wanted;
                if(web.getParent() instanceof ViewGroup parent)parent.removeView(web);
                web.destroy();web=null;pageReady=false;pendingScript=null;videoId=null;
                if(had)main.post(()->PlaybackService.videoGone(generation,play));
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
                return YouTubeAds.blocked(request.getUrl())?new WebResourceResponse("text/plain","utf-8",204,"No Content",null,new java.io.ByteArrayInputStream(new byte[0])):null;
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        final WebView owner=web;
        web.addJavascriptInterface(new Object(){
            @JavascriptInterface public void error(int code){android.util.Log.w("Sonora","youtube error "+code+" "+videoId);main.post(()->{if(web==owner&&videoId!=null){Toast.makeText(context,R.string.youtube_error,Toast.LENGTH_LONG).show();PlaybackService.videoState(videoGeneration,-2,0,0);}});}
            /** Whether another app makes sound now; this page's own video is paused when it asks. */
            @JavascriptInterface public boolean othersPlaying(){return ((android.media.AudioManager)context.getSystemService(Context.AUDIO_SERVICE)).isMusicActive();}
            @JavascriptInterface public void interrupted(){main.post(()->{if(web==owner&&videoId!=null)PlaybackService.videoInterrupted(videoGeneration);});}
            @JavascriptInterface public void state(int state,double position,double duration){main.post(()->{
                if(web==owner&&videoId!=null)PlaybackService.videoState(videoGeneration,state,(long)(position*1000),(long)(duration*1000));
            });}
        },"Sonora");
        // Out of any window the page still needs a size: YouTube's player does not play in a tiny frame.
        web.detachedSize(context.getResources().getDisplayMetrics().widthPixels);
        try(var stream=context.getAssets().open("youtube-player.html")){
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
            while((n=stream.read(buffer))!=-1)bytes.write(buffer,0,n);
            web.loadDataWithBaseURL("https://org.sonora.personal/",bytes.toString("UTF-8"),"text/html","utf-8",null);
        }catch(Exception e){Toast.makeText(context,R.string.youtube_error,Toast.LENGTH_LONG).show();}
    }

    /** Puts the page away a while after nothing plays in it: its process holds some two hundred megabytes. */
    private final Runnable retire=()->{if(videoId==null&&web!=null){android.util.Log.i("Sonora","youtube page put away");destroy();}};
    void retire(){main.removeCallbacks(retire);if(web!=null&&videoId==null)main.postDelayed(retire,20000);}
    void destroy(){
        videoId=null;
        if(web!=null){
            if(web.getParent() instanceof ViewGroup parent)parent.removeView(web);
            web.removeJavascriptInterface("Sonora");web.loadUrl("about:blank");web.stopLoading();web.destroy();web=null;
        }
    }

    @Override public void video(String action,Track track,int generation,long position){
        if(action.equals("destroy")){destroy();return;}
        if(action.equals("load")||action.equals("resume")||action.equals("crossfade"))wanted=true;
        else if(action.equals("pause")||action.equals("park")||action.equals("close")||action.equals("fadeout")||action.equals("restore"))wanted=false;
        String id=track==null?"":track.id.replaceAll("[^A-Za-z0-9_-]","");
        // Fades between songs; position carries the fade's length.
        if(action.equals("crossfade")){videoGeneration=generation;videoId=track.id;script("sonoraCross('"+id+"',"+position+")");return;}
        if(action.equals("fadeout")){videoId=null;if(web!=null)script("sonoraFadeOut("+position+")");return;}
        if(action.equals("close")){videoId=null;if(web!=null)script("sonoraPause()");return;}
        if(action.equals("load")||action.equals("restore")){
            if(action.equals("restore")&&web!=null&&track.id.equals(videoId))return;
            videoGeneration=generation;videoId=track.id;script((action.equals("load")?"sonoraLoad('":"sonoraCue('")+id+"')");return;
        }
        if(action.equals("resume")&&(web==null||!track.id.equals(videoId))){videoGeneration=generation;videoId=track.id;script("sonoraLoad('"+id+"')");return;}
        if(web==null||!track.id.equals(videoId))return;
        String run=switch(action){case "pause"->"sonoraPause()";case "park"->"sonoraPark()";case "resume"->"sonoraPlay()";case "seek"->"if(player)player.seekTo("+(position/1000.0)+",true)";default->"";};
        if(!run.isEmpty())script(run);
    }
}
