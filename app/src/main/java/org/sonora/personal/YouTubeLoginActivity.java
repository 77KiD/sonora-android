package org.sonora.personal;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.*;
import java.util.concurrent.*;

/** Displays the real Google/YouTube website; no scripts or password fields are injected. */
public final class YouTubeLoginActivity extends Activity {
    private WebView browser;
    private TextView status;
    private boolean busy;
    private volatile boolean closed;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    @Override @android.annotation.SuppressLint("SetJavaScriptEnabled") public void onCreate(Bundle state){
        super.onCreate(state);getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(getColor(R.color.up_background));
        panel.setOnApplyWindowInsetsListener((view,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());panel.setPadding(bars.left,bars.top,bars.right,bars.bottom);}
            else panel.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        status=new TextView(this);status.setText(R.string.youtube_login_detail);status.setTextColor(getColor(R.color.up_foreground));status.setPadding(20,20,20,20);panel.addView(status);
        LinearLayout buttons=new LinearLayout(this);Button check=new Button(this);check.setText(R.string.youtube_check_login);check.setOnClickListener(v->check());buttons.addView(check);
        Button cancel=new Button(this);cancel.setText(R.string.cancel);cancel.setOnClickListener(v->finish());buttons.addView(cancel);panel.addView(buttons);
        browser=new WebView(this);browser.getSettings().setJavaScriptEnabled(true);browser.getSettings().setDomStorageEnabled(true);browser.getSettings().setAllowFileAccess(false);browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);CookieManager.getInstance().setAcceptCookie(true);
        browser.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                if(!request.isForMainFrame())return false;
                Uri uri=request.getUrl();String host=uri.getHost();boolean allowed="https".equals(uri.getScheme())&&host!=null&&(host.equals("youtube.com")||host.endsWith(".youtube.com")||host.equals("google.com")||host.endsWith(".google.com"));
                if(allowed){status.setText(host);return false;}return true;
            }
            @Override public void onPageFinished(WebView view,String url){
                if("music.youtube.com".equals(Uri.parse(url).getHost()))check();
            }
        });
        panel.addView(browser,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);browser.loadUrl("https://music.youtube.com/");
    }
    private void check(){
        if(busy||closed)return;String cookie=CookieManager.getInstance().getCookie("https://music.youtube.com/");
        if(cookie==null||(YouTubeAccount.cookie(cookie,"SAPISID").isEmpty()&&YouTubeAccount.cookie(cookie,"__Secure-3PAPISID").isEmpty())){status.setText(R.string.youtube_login_detail);return;}
        if(browser.getUrl()==null||!"music.youtube.com".equals(Uri.parse(browser.getUrl()).getHost())){status.setText(R.string.youtube_return_music);browser.loadUrl("https://music.youtube.com/");return;}
        int fallback=0;try{fallback=Integer.parseInt(Uri.parse(browser.getUrl()).getQueryParameter("authuser"));}catch(Exception ignored){}final int fallbackUser=fallback;
        busy=true;status.setText(R.string.youtube_verifying);
        // Read only YouTube Music's account context, never Google login form fields.
        browser.evaluateJavascript("(function(){var c=window.ytcfg;return JSON.stringify({index:c&&c.get?c.get('SESSION_INDEX'):null,page:c&&c.get?c.get('DELEGATED_SESSION_ID'):null});})()",value->{
            if(closed)return;int index=fallbackUser;String page="";
            try{Object decoded=new org.json.JSONTokener(value).nextValue();org.json.JSONObject config=new org.json.JSONObject(String.valueOf(decoded));index=config.optInt("index",fallbackUser);page=config.optString("page","");if(page.equals("null"))page="";}catch(Exception ignored){}
            final int user=index;final String selectedPage=page;
        worker.execute(()->{
            try{new YouTubeAccount(this).accept(cookie,user,selectedPage,()->!closed);runOnUiThread(()->{if(!closed){setResult(RESULT_OK,new Intent());finish();}});}
            catch(Exception e){runOnUiThread(()->{if(!closed){busy=false;status.setText(R.string.youtube_login_failed);}});}
        });
        });
    }
    @Override public void onBackPressed(){if(browser.canGoBack())browser.goBack();else super.onBackPressed();}
    @Override public void onDestroy(){closed=true;browser.stopLoading();browser.destroy();worker.shutdown();super.onDestroy();}
}
