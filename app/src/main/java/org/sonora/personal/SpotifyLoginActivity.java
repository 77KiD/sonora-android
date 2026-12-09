package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.widget.*;
import org.json.JSONObject;
import java.util.concurrent.*;

/** Shows Spotify's site; PKCE, state, token exchange and grant storage stay in upstream Rust. */
public final class SpotifyLoginActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService callbacks=Executors.newSingleThreadExecutor();
    private WebView browser;
    private TextView status;
    private SpotifyAccount account;
    private boolean closed,loaded,forwarded;
    @Override @android.annotation.SuppressLint("SetJavaScriptEnabled") public void onCreate(Bundle state){
        super.onCreate(state);getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        account=SpotifyAccount.get(this);
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(getColor(R.color.up_background));
        panel.setOnApplyWindowInsetsListener((view,insets)->{if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());panel.setPadding(bars.left,bars.top,bars.right,bars.bottom);}else panel.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        status=new TextView(this);status.setText(R.string.spotify_web_detail);status.setTextColor(getColor(R.color.up_foreground));status.setPadding(20,20,20,20);panel.addView(status);
        Button back=new Button(this);back.setText(R.string.spotify_return);back.setOnClickListener(v->finish());panel.addView(back);
        browser=new WebView(this);browser.getSettings().setJavaScriptEnabled(true);browser.getSettings().setDomStorageEnabled(true);browser.getSettings().setAllowFileAccess(false);browser.getSettings().setAllowContentAccess(false);browser.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        browser.setWebViewClient(new WebViewClient(){@Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
            if(!request.isForMainFrame())return false;Uri uri=request.getUrl();
            if(SpotifyWeb.isRedirect(uri)){
                if(!forwarded){forwarded=true;status.setText(R.string.spotify_connecting);account.finishWeb(uri,(success,message)->{if(closed)return;if(success){setResult(RESULT_OK,new Intent());finish();}else status.setText(message==0?R.string.spotify_web_failed:message);});}
                return true;
            }
            if("http".equals(uri.getScheme())&&"127.0.0.1".equals(uri.getHost())&&uri.getPort()==8989&&"/login".equals(uri.getPath())){
                if(!forwarded){forwarded=true;status.setText(R.string.spotify_connecting);callbacks.execute(()->{try{NativeBridge.INSTANCE.call("spotify_oauth_callback",new JSONObject().put("url",uri.toString()));}catch(Exception e){main.post(()->{if(!closed)status.setText(R.string.spotify_web_failed);});}});}return true;
            }
            String host=uri.getHost();boolean allowed="https".equals(uri.getScheme())&&host!=null&&(host.equals("spotify.com")||host.endsWith(".spotify.com")||host.equals("google.com")||host.endsWith(".google.com")||host.equals("appleid.apple.com"));
            if(allowed){status.setText(host);return false;}return true;
        }});
        panel.addView(browser,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);
        if(account.web()){
            // Signed in as the user's own app: Spotify's page is opened straight away and its answer is read here.
            try{loaded=true;browser.loadUrl(SpotifyWeb.authorizeUrl(this));}catch(Exception e){status.setText(R.string.spotify_web_failed);}
            return;
        }
        account.beginWeb((success,message)->{if(closed)return;if(success){setResult(RESULT_OK,new Intent());finish();}else status.setText(message==0?R.string.spotify_web_failed:message);});main.post(poll);
    }
    private final Runnable poll=new Runnable(){@Override public void run(){
        if(closed||loaded)return;
        try{String url=NativeBridge.INSTANCE.call("spotify_oauth_url").optString("url");Uri uri=Uri.parse(url);if("https".equals(uri.getScheme())&&"accounts.spotify.com".equals(uri.getHost())){loaded=true;browser.loadUrl(url);return;}}catch(Exception ignored){}
        if(account.awaitingAuth)main.postDelayed(this,400);
    }};
    @Override public void onBackPressed(){if(browser.canGoBack()&&!forwarded)browser.goBack();else finish();}
    @Override public void onDestroy(){closed=true;if(account.awaitingAuth)account.cancelAuthorization(this);main.removeCallbacksAndMessages(null);browser.stopLoading();browser.destroy();callbacks.shutdown();super.onDestroy();}
}
