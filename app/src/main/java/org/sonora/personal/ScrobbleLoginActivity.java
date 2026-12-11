package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.*;

/**
 * Shows Last.fm's or Libre.fm's own page to approve the link on. The desktop waits for that page to come back
 * to a listener on the computer; here the page's way back is caught as it is about to load, and the token it
 * carries is handed to the app. No script is run in the page and no field of it is read.
 */
public final class ScrobbleLoginActivity extends Activity {
    /** A downloaded language's words over the app's own; see Languages. */
    private final Languages.Holder words=new Languages.Holder();
    @Override public android.content.res.Resources getResources(){
        android.content.res.Resources base=super.getResources();
        return words==null?base:words.get(this,base);
    }

    static final String URL="url",CALLBACK="callback",TITLE="title",TOKEN="token";
    private WebView browser;
    private String callback;
    private boolean done;
    @Override @android.annotation.SuppressLint("SetJavaScriptEnabled") public void onCreate(Bundle state){
        super.onCreate(state);getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,android.view.WindowManager.LayoutParams.FLAG_SECURE);
        String url=getIntent().getStringExtra(URL);callback=getIntent().getStringExtra(CALLBACK);
        if(url==null||!url.startsWith("https://")||callback==null||callback.isEmpty()){finish();return;}
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(getColor(R.color.up_background));
        panel.setOnApplyWindowInsetsListener((view,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());panel.setPadding(bars.left,bars.top,bars.right,bars.bottom);}
            else panel.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout bar=new LinearLayout(this);bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView status=new TextView(this);status.setText(getIntent().getStringExtra(TITLE));status.setTextColor(getColor(R.color.up_foreground));status.setPadding(20,20,20,20);bar.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        Button cancel=new Button(this);cancel.setText(R.string.cancel);cancel.setOnClickListener(v->finish());bar.addView(cancel);panel.addView(bar);
        browser=new WebView(this);browser.getSettings().setJavaScriptEnabled(true);browser.getSettings().setDomStorageEnabled(true);browser.getSettings().setAllowFileAccess(false);browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);CookieManager.getInstance().setAcceptCookie(true);
        browser.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                if(!request.isForMainFrame())return false;
                Uri uri=request.getUrl();
                if(back(uri))return true;
                return !"https".equals(uri.getScheme());
            }
            // A way back that arrives without being asked about first is still never loaded.
            @Override public void onPageStarted(WebView view,String address,android.graphics.Bitmap icon){if(back(Uri.parse(address)))view.stopLoading();}
        });
        panel.addView(browser,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);browser.loadUrl(url);
    }
    /** Whether this address is the approval coming back; its token ends the screen. */
    private boolean back(Uri uri){
        if(!uri.toString().startsWith(callback))return false;
        if(done)return true;
        String token=uri.getQueryParameter("token");
        done=true;
        if(token!=null&&!token.isEmpty())setResult(RESULT_OK,new Intent().putExtra(TOKEN,token));
        finish();return true;
    }
    @Override public void onBackPressed(){if(browser!=null&&browser.canGoBack())browser.goBack();else super.onBackPressed();}
    @Override public void onDestroy(){if(browser!=null){browser.stopLoading();browser.destroy();browser=null;}super.onDestroy();}
}
