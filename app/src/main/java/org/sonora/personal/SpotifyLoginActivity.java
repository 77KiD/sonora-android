package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.webkit.*;
import android.widget.*;

/**
 * Shows Spotify's own sign-in page, as the desktop app shows it in the browser. PKCE, state, the token exchange and
 * the grant stay in the native core, which also listens at the address Spotify sends the page back to.
 */
public final class SpotifyLoginActivity extends Activity {
    private WebView browser;
    private TextView status;
    private SpotifyAccount account;
    private boolean closed,done;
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
            // Spotify's answer goes to the native core's listener on this phone, which trades it for the tokens.
            if(SpotifyWeb.isRedirect(uri)){status.setText(R.string.spotify_connecting);return false;}
            String host=uri.getHost();boolean allowed="https".equals(uri.getScheme())&&host!=null&&(host.equals("spotify.com")||host.endsWith(".spotify.com")||host.equals("google.com")||host.endsWith(".google.com")||host.equals("appleid.apple.com")||host.equals("facebook.com")||host.endsWith(".facebook.com"));
            if(allowed){status.setText(host);return false;}return true;
        }});
        panel.addView(browser,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);
        if(account.busy){finish();return;}
        account.begin(url->{if(!closed)browser.loadUrl(url);},(success,message)->{
            done=true;if(closed)return;
            if(success){setResult(RESULT_OK,new Intent());finish();}else status.setText(message==0?R.string.spotify_web_failed:message);
        });
    }
    @Override public void onDestroy(){closed=true;if(!done)account.cancel();browser.stopLoading();browser.destroy();super.onDestroy();}
}
