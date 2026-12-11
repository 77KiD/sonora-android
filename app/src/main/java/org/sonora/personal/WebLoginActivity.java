package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.*;
import android.widget.*;

/**
 * Shows a service's real website to sign in on, as the desktop's sign-in window does, and is
 * through once the site's cookies carry the one that proves the account. No script is run in the
 * page and no field of it is read.
 */
public final class WebLoginActivity extends Activity {
    /** A downloaded language's words over the app's own; see Languages. */
    private final Languages.Holder words=new Languages.Holder();
    @Override public android.content.res.Resources getResources(){
        android.content.res.Resources base=super.getResources();
        return words==null?base:words.get(this,base);
    }

    static final String KIND="kind";
    private final Handler clock=new Handler(Looper.getMainLooper());
    private WebView browser;
    private TextView status;
    private String kind;
    private boolean done;
    @Override @android.annotation.SuppressLint("SetJavaScriptEnabled") public void onCreate(Bundle state){
        super.onCreate(state);getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,android.view.WindowManager.LayoutParams.FLAG_SECURE);
        kind=getIntent().getStringExtra(KIND);if(kind==null||!WebAccount.is(kind)){finish();return;}
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(getColor(R.color.up_background));
        panel.setOnApplyWindowInsetsListener((view,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());panel.setPadding(bars.left,bars.top,bars.right,bars.bottom);}
            else panel.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        status=new TextView(this);status.setText(getString(R.string.web_login_detail,WebAccount.name(kind)));status.setTextColor(getColor(R.color.up_foreground));status.setPadding(20,20,20,20);panel.addView(status);
        LinearLayout buttons=new LinearLayout(this);Button check=new Button(this);check.setText(R.string.youtube_check_login);check.setOnClickListener(v->look(true));buttons.addView(check);
        Button cancel=new Button(this);cancel.setText(R.string.cancel);cancel.setOnClickListener(v->finish());buttons.addView(cancel);panel.addView(buttons);
        browser=new WebView(this);browser.getSettings().setJavaScriptEnabled(true);browser.getSettings().setDomStorageEnabled(true);browser.getSettings().setAllowFileAccess(false);browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);CookieManager.getInstance().setAcceptCookie(true);
        // Apple's sign-in form is a frame from another of its hosts, which signs nobody in without its own cookies.
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser,true);
        browser.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                if(!request.isForMainFrame())return false;
                Uri uri=request.getUrl();return !("https".equals(uri.getScheme())&&allowed(uri.getHost()));
            }
            @Override public void onPageFinished(WebView view,String url){look(false);}
        });
        panel.addView(browser,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);browser.loadUrl(WebAccount.start(kind));
    }
    /** The service's own hosts, and for Deezer the sign-ins it offers through another account. */
    private boolean allowed(String host){
        if(host==null)return false;
        for(String base:kind.equals("deezer")?new String[]{"deezer.com","google.com","apple.com","facebook.com"}:new String[]{"apple.com"})if(host.equals(base)||host.endsWith("."+base))return true;
        return false;
    }
    /** Keeps the account once the cookies prove one. A sign-in that finishes without loading a page is caught by the look each second. */
    private void look(boolean asked){
        if(done||browser==null)return;
        String token=WebAccount.token(kind,CookieManager.getInstance().getCookie(WebAccount.site(kind)));
        if(token.isEmpty()){if(asked)status.setText(R.string.web_login_waiting);return;}
        try{WebAccount.keep(this,kind,token);}
        catch(Exception e){if(asked)status.setText(R.string.sync_reason_storage);return;}
        done=true;Toast.makeText(this,getString(R.string.web_login_done,WebAccount.name(kind)),Toast.LENGTH_LONG).show();
        setResult(RESULT_OK,new Intent().putExtra(KIND,kind));finish();
    }
    private final Runnable tick=new Runnable(){@Override public void run(){look(false);if(!done)clock.postDelayed(this,1000);}};
    @Override public void onResume(){super.onResume();clock.removeCallbacks(tick);clock.postDelayed(tick,1000);}
    @Override public void onPause(){clock.removeCallbacks(tick);super.onPause();}
    @Override public void onBackPressed(){if(browser!=null&&browser.canGoBack())browser.goBack();else super.onBackPressed();}
    @Override public void onDestroy(){clock.removeCallbacks(tick);if(browser!=null){browser.stopLoading();browser.destroy();browser=null;}super.onDestroy();}
}
