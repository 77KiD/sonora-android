package org.sonora.personal;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The theme chooser of the appearance settings: the strip of themes, a theme's variants, removing one, the browser of more themes and the offer to install one. Moved out of MainActivity as it was; `a` is the activity.
 */
final class ThemeSettings {
    final MainActivity a;
    ThemeSettings(MainActivity a){this.a=a;}
    /** Switches to a theme, the way choosing its card does, and paints everything again with it. */
    private void chooseTheme(String id){
        if(a.nowPlaying!=null){Dialog upright=a.nowPlaying;a.nowPlaying=null;a.clearPlayer();upright.dismiss();}
        else if(a.wide!=null){a.frame.removeView(a.wide);a.clearPlayer();}
        a.view().edit().putString("theme",id).apply();a.applyPalette();a.rebuild();
    }
    /** The variant of a family to choose: the one in use, else the one matching the phone's light or dark look. */
    private Themes.Variant preferred(Themes.Family family){
        Themes.Variant current=family.variant(a.themeId());if(current!=null)return current;
        boolean dark=Themes.systemDark(a);
        for(Themes.Variant v:family.variants)if(v.light(a)!=dark)return v;
        return family.variants.get(0);
    }
    /** The desktop's theme cards: System, Dark and Light, the bundled themes, the installed ones, then a way to more. */
    void themeStrip(){
        HorizontalScrollView strip=new HorizontalScrollView(a);strip.setHorizontalScrollBarEnabled(false);strip.setClipToPadding(false);
        LinearLayout line=a.horizontal();line.setPadding(0,a.dp(8),a.dp(8),a.dp(4));strip.addView(line);
        String current=a.themeId();View[] chosen={null};
        Map<String,Integer> dark=Themes.base(a,true),light=Themes.base(a,false);
        boolean systemDark=Themes.systemDark(a);
        chosen[0]=themeCard(line,a.getString(R.string.theme_system),systemDark?Arrays.asList(dark,light):Arrays.asList(light,dark),current.equals(Themes.SYSTEM),()->chooseTheme(Themes.SYSTEM),null,null,chosen[0]);
        chosen[0]=themeCard(line,a.getString(R.string.theme_dark),Collections.singletonList(dark),current.equals(Themes.DARK),()->chooseTheme(Themes.DARK),null,null,chosen[0]);
        chosen[0]=themeCard(line,a.getString(R.string.theme_light),Collections.singletonList(light),current.equals(Themes.LIGHT),()->chooseTheme(Themes.LIGHT),null,null,chosen[0]);
        for(Themes.Family family:Themes.catalog(Themes.all(a))){
            List<Map<String,Integer>> palettes=new ArrayList<>();for(Themes.Variant v:family.variants.subList(0,Math.min(4,family.variants.size())))palettes.add(Themes.palette(a,v));
            Themes.Variant shown=preferred(family);boolean selected=family.variant(current)!=null;
            Runnable pickVariant=family.variants.size()>1?()->chooseVariant(family,line):null;
            Runnable remove=family.bundled?null:()->deleteTheme(family);
            String label=shown.title+(family.variants.size()>1?"  ⌄":"");
            chosen[0]=themeCard(line,label,palettes,selected,()->{if(selected&&pickVariant!=null)pickVariant.run();else chooseTheme(shown.id);},pickVariant,remove,chosen[0]);
        }
        // The last card opens the community themes, where the desktop's opens its themes folder.
        LinearLayout more=a.vertical();more.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView plus=a.text("+",26,a.MUTED);plus.setGravity(Gravity.CENTER);GradientDrawable dashed=a.round(a.CARD,10);dashed.setStroke(a.dp(1),a.BORDER,a.dp(4),a.dp(3));plus.setBackground(dashed);
        more.addView(plus,new LinearLayout.LayoutParams(a.dp(132),a.dp(84)));
        TextView label=a.text(a.getString(R.string.explore_themes),12,a.MUTED);label.setGravity(Gravity.CENTER);label.setPadding(0,a.dp(8),0,0);more.addView(label,new LinearLayout.LayoutParams(a.dp(132),-2));
        more.setClickable(true);more.setOnClickListener(v->exploreThemes());line.addView(more);
        a.rows.addView(strip,new LinearLayout.LayoutParams(-1,-2));
        View target=chosen[0];if(target!=null)strip.post(()->strip.scrollTo(Math.max(0,target.getLeft()-a.dp(40)),0));
    }
    /** Adds one card and returns it when it is the chosen theme, else what was chosen before. */
    private View themeCard(LinearLayout line,String label,List<Map<String,Integer>> palettes,boolean selected,Runnable pick,Runnable variants,Runnable remove,View chosen){
        LinearLayout card=a.vertical();card.setGravity(Gravity.CENTER_HORIZONTAL);
        ThemeMini mini=new ThemeMini(palettes,selected);card.addView(mini,new LinearLayout.LayoutParams(a.dp(132),a.dp(84)));
        TextView name=a.text(label,12,selected?a.TEXT:a.MUTED);name.setGravity(Gravity.CENTER);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,a.dp(8),0,0);if(selected)name.setTypeface(a.interBold);
        card.addView(name,new LinearLayout.LayoutParams(a.dp(132),-2));
        card.setClickable(true);card.setFocusable(true);card.setContentDescription(label);card.setOnClickListener(v->pick.run());
        if(variants!=null)name.setOnClickListener(v->variants.run());
        if(remove!=null)card.setOnLongClickListener(v->{remove.run();return true;});
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(-2,-2);at.rightMargin=a.dp(12);line.addView(card,at);
        return selected?card:chosen;
    }
    /** A family's variants in a menu under its card, as the desktop's arrow opens them. */
    private void chooseVariant(Themes.Family family,View anchor){
        View card=null;for(int i=0;i<((ViewGroup)anchor).getChildCount();i++){View c=((ViewGroup)anchor).getChildAt(i);if(family.variants.get(0).title.length()>0&&c.getContentDescription()!=null&&c.getContentDescription().toString().startsWith(preferred(family).title))card=c;}
        PopupMenu popup=new PopupMenu(a.themed(),card==null?anchor:card);
        for(int i=0;i<family.variants.size();i++)popup.getMenu().add(0,i,i,family.variants.get(i).title).setCheckable(true).setChecked(family.variants.get(i).id.equals(a.themeId()));
        popup.setOnMenuItemClickListener(item->{chooseTheme(family.variants.get(item.getItemId()).id);return true;});popup.show();
    }
    private void deleteTheme(Themes.Family family){
        a.dialog().setTitle(R.string.theme_delete).setMessage(a.getString(R.string.theme_delete_detail,family.name)).setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.theme_delete,(d,w)->{boolean inUse=family.variant(a.themeId())!=null;Themes.remove(a,family);if(inUse)chooseTheme(Themes.SYSTEM);else a.showRows();}).show();
    }
    /** A miniature of the app in a theme's colours: sidebar, title, covers and the player bar. A family shows one slice per variant. */
    private final class ThemeMini extends View{
        final List<Map<String,Integer>> palettes;final boolean selected;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final Path clip=new Path();final RectF box=new RectF();
        ThemeMini(List<Map<String,Integer>> palettes,boolean selected){super(a);this.palettes=palettes;this.selected=selected;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),radius=a.dp(10);clip.reset();clip.addRoundRect(0,0,w,h,radius,radius,Path.Direction.CW);
            c.save();c.clipPath(clip);int n=palettes.size();
            for(int i=0;i<n;i++){c.save();c.clipRect(w*i/n,0,w*(i+1)/n,h);mock(c,palettes.get(i),w,h);c.restore();}
            c.restore();
            paint.setStyle(Paint.Style.STROKE);float stroke=selected?a.dp(2):a.dp(1);paint.setStrokeWidth(stroke);paint.setColor(selected?a.TEXT:a.BORDER);
            box.set(stroke/2,stroke/2,w-stroke/2,h-stroke/2);c.drawRoundRect(box,radius,radius,paint);paint.setStyle(Paint.Style.FILL);
        }
        private int get(Map<String,Integer> m,String key){Integer v=m.get(key);return v==null?Color.GRAY:v;}
        private void bar(Canvas c,float x,float y,float width,float height,int color){paint.setColor(color);box.set(x,y,x+width,y+height);c.drawRoundRect(box,height/2,height/2,paint);}
        private void mock(Canvas c,Map<String,Integer> m,float w,float h){
            c.drawColor(get(m,"background"));
            paint.setColor(get(m,"sidebar"));c.drawRect(0,0,w*0.26f,h,paint);
            int lines=(get(m,"muted_foreground")&0xFFFFFF)|0x99000000;
            bar(c,w*0.05f,h*0.14f,w*0.14f,a.dp(3),lines);bar(c,w*0.05f,h*0.25f,w*0.1f,a.dp(3),lines);bar(c,w*0.05f,h*0.36f,w*0.1f,a.dp(3),lines);
            float x=w*0.32f;bar(c,x,h*0.14f,w*0.22f,a.dp(3),get(m,"muted_foreground"));
            float size=h*0.3f,gap=a.dp(5);int[] tiles={get(m,"primary"),get(m,"muted"),get(m,"muted")};
            for(int i=0;i<3;i++){paint.setColor(tiles[i]);box.set(x+i*(size+gap),h*0.3f,x+i*(size+gap)+size,h*0.3f+size);c.drawRoundRect(box,a.dp(3),a.dp(3),paint);}
            float pill=h*0.14f;bar(c,x,h*0.72f,w-x-w*0.05f,pill,get(m,"secondary"));
            paint.setColor(get(m,"primary"));c.drawCircle(x+pill/2+a.dp(3),h*0.72f+pill/2,pill*0.22f,paint);
        }
    }
    /** The community themes page inside Sonora; its install buttons are theme links, which Sonora takes itself. */
    private Dialog themeBrowser;
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    void exploreThemes(){
        if(themeBrowser!=null)return;
        Dialog browser=new Dialog(a,a.lightTheme?android.R.style.Theme_DeviceDefault_Light_NoActionBar:android.R.style.Theme_DeviceDefault_NoActionBar);themeBrowser=browser;
        LinearLayout box=a.vertical();box.setBackgroundColor(a.BG);
        box.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);}
            else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;});
        LinearLayout top=a.horizontal();top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(a.dp(6),0,a.dp(6),0);
        top.addView(a.icon("close",R.string.close_video,browser::dismiss));
        TextView title=a.text(a.getString(R.string.community_themes),15,a.TEXT);title.setTypeface(a.interBold);title.setPadding(a.dp(6),0,0,0);top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        MainActivity.Glyph outside=a.icon("external",R.string.open_in_browser,()->a.openUrl(MainActivity.THEMES_URL));top.addView(outside);
        box.addView(top,new LinearLayout.LayoutParams(-1,a.dp(52)));box.addView(a.rule(a.BORDER));
        ProgressBar loading=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal);loading.setIndeterminate(true);loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(a.PRIMARY));
        box.addView(loading,new LinearLayout.LayoutParams(-1,a.dp(3)));
        WebView web=new WebView(a);web.getSettings().setJavaScriptEnabled(true);web.getSettings().setDomStorageEnabled(true);web.setBackgroundColor(a.BG);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return a.route(request.getUrl());}
            @Override public void onPageFinished(WebView view,String url){loading.setVisibility(View.GONE);}
        });
        box.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        browser.setContentView(box);
        browser.setOnDismissListener(d->{web.stopLoading();web.destroy();if(themeBrowser==browser)themeBrowser=null;});
        browser.show();Window w=browser.getWindow();if(w!=null){w.setLayout(-1,-1);w.setStatusBarColor(a.BG);w.setNavigationBarColor(a.BG);if(Build.VERSION.SDK_INT>=30){WindowInsetsController bars=w.getInsetsController();if(bars!=null){int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;bars.setSystemBarsAppearance(a.lightTheme?flags:0,flags);}}}
        web.loadUrl(MainActivity.THEMES_URL);
    }
    /** Shows what a theme link carries, with a preview, and installs and applies it on a yes, as the desktop asks. */
    void offerTheme(String link){
        Themes.Offer offer;
        try{offer=Themes.readLink(link);}catch(Exception e){android.util.Log.w("Sonora","theme link refused: "+e.getMessage());a.toast(R.string.theme_link_invalid);return;}
        LinearLayout panel=a.vertical();panel.setPadding(a.dp(22),a.dp(12),a.dp(22),a.dp(4));
        List<Map<String,Integer>> palettes=new ArrayList<>();for(Themes.Variant v:offer.family.variants.subList(0,Math.min(4,offer.family.variants.size())))palettes.add(Themes.palette(a,v));
        panel.addView(new ThemeMini(palettes,false),new LinearLayout.LayoutParams(-1,a.dp(120)));
        TextView by=a.text(a.getString(R.string.theme_by,offer.family.variants.get(0).author),13,a.MUTED);by.setPadding(0,a.dp(12),0,0);panel.addView(by);
        if(offer.family.variants.size()>1){List<String> names=new ArrayList<>();for(Themes.Variant v:offer.family.variants)names.add(v.name);
            TextView kinds=a.text(a.getString(R.string.theme_variants,offer.family.variants.size(),String.join("、",names)),13,a.MUTED);kinds.setPadding(0,a.dp(6),0,0);panel.addView(kinds);}
        String name=offer.family.variants.size()>1?offer.family.name:offer.family.variants.get(0).title;
        a.dialog().setTitle(a.getString(R.string.theme_install_title,name)).setView(panel).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.theme_install,(d,w)->{
            try{String id=Themes.install(a,offer,!Themes.systemDark(a));if(themeBrowser!=null)themeBrowser.dismiss();chooseTheme(id);
                Toast.makeText(a,a.getString(R.string.theme_installed,name),Toast.LENGTH_SHORT).show();}
            catch(Exception e){android.util.Log.w("Sonora","theme install failed: "+e.getMessage());a.toast(R.string.theme_install_failed);}
        }).show();
    }
}
