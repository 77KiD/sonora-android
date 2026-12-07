package org.sonora.personal;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.os.Bundle;
import android.util.LruCache;
import android.widget.RemoteViews;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home screen player: the song playing now, its controls, and the songs played before it. */
public final class SonoraWidget extends AppWidgetProvider {
    static final String FAVORITE="org.sonora.personal.WIDGET_FAVORITE";
    private static final int BASE=0xFF1A1C20;
    private static final int[] RECENT={R.id.widget_recent_0,R.id.widget_recent_1,R.id.widget_recent_2,R.id.widget_recent_3,R.id.widget_recent_4};
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final LruCache<String,Bitmap> ROUNDED=new LruCache<>(4096){@Override protected int sizeOf(String key,Bitmap b){return b.getByteCount()/1024;}};
    private static volatile String drawn="";

    /** Redraws when what the widget shows has changed; progress moves in five-second steps. */
    static void update(Context context){
        Track track=PlaybackService.current;
        String state=track==null?"none":track.key()+"|"+(PlaybackService.playing||PlaybackService.loading)+"|"+PlaybackService.position/5000+"|"+PlaybackService.duration+"|"+new Library(context).favorite(track);
        state+="|"+PlaybackService.shuffle+"|"+PlaybackService.repeat;
        if(state.equals(drawn))return;
        drawn=state;
        Context app=context.getApplicationContext();worker.execute(()->render(app));
    }
    static void refresh(Context context){drawn="";update(context);}

    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids){refresh(context);}
    @Override public void onAppWidgetOptionsChanged(Context context,AppWidgetManager manager,int id,Bundle options){refresh(context);}
    @Override public void onReceive(Context context,Intent intent){
        if(FAVORITE.equals(intent.getAction())){
            Track track=shown(new Library(context));
            if(track!=null)new Library(context).toggleFavorite(track);
            refresh(context);return;
        }
        super.onReceive(context,intent);
    }

    /** The song playing, or else the last one played. */
    private static Track shown(Library library){
        Track track=PlaybackService.current;if(track!=null)return track;
        List<Track> history=library.history("all");return history.isEmpty()?null:history.get(0);
    }

    private static void render(Context context){
        AppWidgetManager manager=AppWidgetManager.getInstance(context);
        int[] ids=manager.getAppWidgetIds(new ComponentName(context,SonoraWidget.class));
        if(ids.length==0)return;
        Library library=new Library(context);
        Track track=shown(library);
        boolean live=PlaybackService.current!=null,playing=live&&(PlaybackService.playing||PlaybackService.loading);
        long position=live?PlaybackService.position:0,duration=live?PlaybackService.duration:track==null?0:track.duration;
        List<Track> recent=new ArrayList<>();
        for(Track t:library.history("all")){if(recent.size()==RECENT.length)break;if(track==null||!t.key().equals(track.key()))recent.add(t);}
        Bitmap art=track==null?null:Artwork.bitmap(context,track);
        Bitmap cover=art==null?null:rounded(track.key()+"|cover",art,240,36);
        int color=art==null?BASE:tint(art);
        Bitmap[] covers=new Bitmap[recent.size()];
        for(int i=0;i<covers.length;i++){Bitmap b=Artwork.bitmap(context,recent.get(i));covers[i]=b==null?placeholder():rounded(recent.get(i).key()+"|recent",b,144,24);}
        for(int id:ids){
            Bundle options=manager.getAppWidgetOptions(id);
            boolean small=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,180)<140;
            RemoteViews views=new RemoteViews(context.getPackageName(),small?R.layout.widget_small:R.layout.widget_large);
            views.setInt(R.id.widget_bg,"setColorFilter",color);
            views.setTextViewText(R.id.widget_title,track==null?context.getString(R.string.app_name):track.title);
            String source=track==null?"":context.getString(track.source.equals("spotify")?R.string.spotify:track.source.equals("youtube")?R.string.youtube:R.string.local);
            if(small)views.setTextViewText(R.id.widget_artist,track==null?context.getString(R.string.widget_empty):track.artist+" · "+source);
            else{
                views.setTextViewText(R.id.widget_artist,track==null?context.getString(R.string.widget_empty):track.artist);
                views.setTextViewText(R.id.widget_source,source);
                views.setViewVisibility(R.id.widget_source,track==null?android.view.View.GONE:android.view.View.VISIBLE);
            }
            if(cover!=null){views.setImageViewBitmap(R.id.widget_cover,cover);views.setInt(R.id.widget_cover,"setColorFilter",0);views.setViewPadding(R.id.widget_cover,0,0,0,0);}
            else{views.setImageViewResource(R.id.widget_cover,R.drawable.up_music);views.setInt(R.id.widget_cover,"setColorFilter",0xFF919191);int p=small?12:26;views.setViewPadding(R.id.widget_cover,p,p,p,p);}
            views.setImageViewResource(R.id.widget_toggle,playing?R.drawable.up_pause:R.drawable.up_play);
            views.setContentDescription(R.id.widget_toggle,context.getString(playing?R.string.pause:R.string.play));
            views.setProgressBar(R.id.widget_progress,1000,duration>0?(int)Math.min(1000,position*1000/duration):0,false);
            views.setOnClickPendingIntent(R.id.widget_previous,service(context,"widget_previous",1,null));
            views.setOnClickPendingIntent(R.id.widget_toggle,service(context,"widget_toggle",2,null));
            views.setOnClickPendingIntent(R.id.widget_next,service(context,"widget_next",3,null));
            // Shuffle and repeat, lit when on; repeat shows which of its two modes.
            boolean roomy=!small||options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,0)>=300;
            int shown=roomy?android.view.View.VISIBLE:android.view.View.GONE;
            views.setViewVisibility(R.id.widget_shuffle,shown);views.setViewVisibility(R.id.widget_repeat,shown);
            views.setInt(R.id.widget_shuffle,"setImageAlpha",PlaybackService.shuffle?255:110);
            views.setImageViewResource(R.id.widget_repeat,PlaybackService.repeat==2?R.drawable.up_repeat_one:R.drawable.up_repeat);
            views.setInt(R.id.widget_repeat,"setImageAlpha",PlaybackService.repeat>0?255:110);
            views.setContentDescription(R.id.widget_shuffle,context.getString(R.string.shuffle)+(PlaybackService.shuffle?" ✓":""));
            views.setContentDescription(R.id.widget_repeat,context.getString(R.string.repeat)+(PlaybackService.repeat==2?" 1":PlaybackService.repeat==1?" ✓":""));
            views.setOnClickPendingIntent(R.id.widget_shuffle,service(context,"widget_shuffle",5,null));
            views.setOnClickPendingIntent(R.id.widget_repeat,service(context,"widget_repeat",6,null));
            PendingIntent open=PendingIntent.getActivity(context,0,new Intent(context,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.widget_cover,open);views.setOnClickPendingIntent(R.id.widget_info,open);
            if(!small){
                views.setViewVisibility(R.id.widget_progress_row,duration>0?android.view.View.VISIBLE:android.view.View.INVISIBLE);
                views.setTextViewText(R.id.widget_elapsed,time(position));views.setTextViewText(R.id.widget_total,time(duration));
                boolean favorite=track!=null&&library.favorite(track);
                views.setImageViewResource(R.id.widget_favorite,favorite?R.drawable.up_heart_filled:R.drawable.up_heart);
                views.setOnClickPendingIntent(R.id.widget_favorite,PendingIntent.getBroadcast(context,4,new Intent(context,SonoraWidget.class).setAction(FAVORITE),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
                JSONArray queue=new JSONArray();for(Track t:recent)queue.put(t.json());
                for(int i=0;i<RECENT.length;i++){
                    if(i<covers.length){
                        views.setViewVisibility(RECENT[i],android.view.View.VISIBLE);views.setImageViewBitmap(RECENT[i],covers[i]);
                        views.setContentDescription(RECENT[i],recent.get(i).title);
                        views.setOnClickPendingIntent(RECENT[i],service(context,"widget_recent",10+i,new Intent().putExtra("tracks",queue.toString()).putExtra("index",i)));
                    }else views.setViewVisibility(RECENT[i],android.view.View.INVISIBLE);
                }
            }
            manager.updateAppWidget(id,views);
        }
    }

    private static PendingIntent service(Context context,String action,int code,Intent extras){
        Intent intent=new Intent(context,PlaybackService.class).setAction(action);
        if(extras!=null)intent.putExtras(extras);
        return PendingIntent.getForegroundService(context,code,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private static String time(long ms){long s=Math.max(0,ms/1000);return String.format(Locale.ROOT,"%d:%02d",s/60,s%60);}

    /** A square, centre-cropped copy with round corners, small enough for the launcher. */
    private static Bitmap rounded(String key,Bitmap source,int size,float radius){
        Bitmap cached=ROUNDED.get(key);if(cached!=null)return cached;
        Bitmap out=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        BitmapShader shader=new BitmapShader(source,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        float scale=(float)size/Math.min(source.getWidth(),source.getHeight());
        Matrix matrix=new Matrix();matrix.setScale(scale,scale);
        matrix.postTranslate((size-source.getWidth()*scale)/2f,(size-source.getHeight()*scale)/2f);
        shader.setLocalMatrix(matrix);paint.setShader(shader);
        new Canvas(out).drawRoundRect(0,0,size,size,radius,radius,paint);
        ROUNDED.put(key,out);return out;
    }
    private static Bitmap placeholder(){
        Bitmap cached=ROUNDED.get("placeholder");if(cached!=null)return cached;
        Bitmap out=Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888);Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);paint.setColor(0x26FFFFFF);
        new Canvas(out).drawRoundRect(0,0,144,144,24,24,paint);ROUNDED.put("placeholder",out);return out;
    }
    /** A dark shade of the cover's average colour, so white text stays readable on it. */
    private static int tint(Bitmap art){
        Bitmap tiny=Bitmap.createScaledBitmap(art,12,12,true);
        long r=0,g=0,b=0;
        for(int x=0;x<12;x++)for(int y=0;y<12;y++){int c=tiny.getPixel(x,y);r+=Color.red(c);g+=Color.green(c);b+=Color.blue(c);}
        float[] hsv=new float[3];Color.RGBToHSV((int)(r/144),(int)(g/144),(int)(b/144),hsv);
        hsv[1]=Math.min(hsv[1]*1.2f,0.55f);hsv[2]=0.32f;
        return Color.HSVToColor(hsv);
    }
}
