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
    private static volatile long step=-1;
    /** The shade behind each song's cover, worked out once. */
    private static final LruCache<String,Integer> TINTS=new LruCache<>(64);

    /** Redraws when what the widget shows has changed. Time passing alone, in five-second steps, moves only the
     *  progress: nothing else is sent to the launcher then, and no picture. */
    static void update(Context context){
        if(!placed(context))return;
        Track track=PlaybackService.current;
        String state=track==null?"none":track.key()+"|"+PlaybackService.playing+"|"+PlaybackService.loading+"|"+PlaybackService.duration+"|"+new Library(context).favorite(track);
        state+="|"+PlaybackService.shuffle+"|"+PlaybackService.repeat;
        long now=PlaybackService.position/5000;
        Context app=context.getApplicationContext();
        if(!state.equals(drawn)){drawn=state;step=now;worker.execute(()->render(app));}
        else if(now!=step){step=now;worker.execute(()->progress(app));}
    }
    static void refresh(Context context){drawn="";update(context);}
    /** Whether any widget is on a home screen, asked of the system once and then kept: the player calls here twice
     *  a second while a song plays, and with no widget placed there is nothing to work out or to send. */
    private static volatile Boolean placed;
    private static boolean placed(Context context){
        Boolean known=placed;
        if(known==null){try{known=AppWidgetManager.getInstance(context).getAppWidgetIds(new ComponentName(context,SonoraWidget.class)).length>0;}catch(Exception e){known=true;}placed=known;}
        return known;
    }

    @Override public void onUpdate(Context context,AppWidgetManager manager,int[] ids){placed=null;refresh(context);}
    @Override public void onDeleted(Context context,int[] ids){placed=null;}
    @Override public void onEnabled(Context context){placed=null;}
    @Override public void onDisabled(Context context){placed=null;}
    @Override public void onAppWidgetOptionsChanged(Context context,AppWidgetManager manager,int id,Bundle options){refresh(context);}
    @Override public void onReceive(Context context,Intent intent){
        if(FAVORITE.equals(intent.getAction())){
            Library library=new Library(context);Track track=shown(context,library.history("all"));
            if(track!=null)library.toggleFavorite(track);
            refresh(context);return;
        }
        super.onReceive(context,intent);
    }

    /** Whether the service a song is from is signed in; the phone's own songs always count. */
    static boolean signedIn(Context context,String source){
        return source.equals("spotify")?SpotifyWeb.ready(context):source.equals("youtube")?YouTubeAccount.signedIn(context):!MediaServer.is(source)||MediaServer.ready(context,source);
    }
    private static int label(String source){return source.equals("spotify")?R.string.spotify:source.equals("youtube")?R.string.youtube:MediaServer.is(source)?MediaServer.label(source):R.string.local;}
    /** The song playing, or else the one last left, or else the last one played from a service still signed in. */
    private static Track shown(Context context,List<Track> history){
        Track track=PlaybackService.current;if(track!=null)return track;
        Track left=PlaybackService.lastTrack(context);if(left!=null&&signedIn(context,left.source))return left;
        for(Track t:history)if(signedIn(context,t.source))return t;
        return null;
    }
    /** The layouts a widget may be shown in, by the room it has: the bar, the bar with shuffle and repeat, and the
     *  full player. */
    private static final int BAR=0,WIDE_BAR=1,FULL=2;
    private static int kind(Bundle options){
        boolean small=options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,180)<140;
        return !small?FULL:options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,0)>=300?WIDE_BAR:BAR;
    }
    private interface Maker{RemoteViews make(int kind);}
    /** The layout for the size the launcher last reported. Every layout at once, by size, is not handed over: the
     *  system does not merge a partial update into such a set, and the progress then stands still. */
    private static RemoteViews sized(Bundle options,Maker maker){return maker.make(kind(options));}
    private static RemoteViews blank(Context context,int kind){return new RemoteViews(context.getPackageName(),kind==FULL?R.layout.widget_large:R.layout.widget_small);}
    /** Only how far the song is: the bar, and the time beside it where it shows. */
    private static void progress(Context context){
        AppWidgetManager manager=AppWidgetManager.getInstance(context);
        int[] ids=manager.getAppWidgetIds(new ComponentName(context,SonoraWidget.class));
        if(ids.length==0||PlaybackService.current==null)return;
        long position=PlaybackService.position,duration=PlaybackService.duration;
        for(int id:ids)manager.partiallyUpdateAppWidget(id,sized(manager.getAppWidgetOptions(id),kind->{
            RemoteViews views=blank(context,kind);
            views.setProgressBar(R.id.widget_progress,1000,duration>0?(int)Math.min(1000,position*1000/duration):0,false);
            if(kind==FULL)views.setTextViewText(R.id.widget_elapsed,time(position));
            return views;
        }));
    }

    private static void render(Context context){
        AppWidgetManager manager=AppWidgetManager.getInstance(context);
        int[] ids=manager.getAppWidgetIds(new ComponentName(context,SonoraWidget.class));
        if(ids.length==0)return;
        Library library=new Library(context);
        List<Track> history=library.history("all");
        Track track=shown(context,history);
        boolean live=PlaybackService.current!=null,loading=live&&PlaybackService.loading,playing=live&&(PlaybackService.playing||loading);
        // With nothing loaded, the song last left shows how far it got.
        Track left=live?null:PlaybackService.lastTrack(context);boolean kept=left!=null&&track!=null&&left.key().equals(track.key());
        long keptLength=kept?PlaybackService.lastDuration(context):0;
        long position=live?PlaybackService.position:kept?PlaybackService.lastPosition(context):0;
        long duration=live?PlaybackService.duration:keptLength>0?keptLength:track==null?0:track.duration;
        if(kept)android.util.Log.i("Sonora","widget: nothing loaded, shows the song last left at "+time(position)+" of "+time(duration));
        List<Track> recent=new ArrayList<>();
        for(Track t:history){if(recent.size()==RECENT.length)break;if(signedIn(context,t.source)&&(track==null||!t.key().equals(track.key())))recent.add(t);}
        Bitmap art=track==null?null:Artwork.bitmap(context,track);
        Bitmap cover=art==null?null:rounded(track.key()+"|cover",art,240,36);
        int color=BASE;
        if(art!=null){Integer known=TINTS.get(track.key());if(known==null){known=tint(art);TINTS.put(track.key(),known);}color=known;}
        int shade=color;
        Bitmap[] covers=new Bitmap[recent.size()];
        for(int i=0;i<covers.length;i++){Bitmap b=Artwork.bitmap(context,recent.get(i));covers[i]=b==null?placeholder():rounded(recent.get(i).key()+"|recent",b,144,24);}
        boolean favorite=track!=null&&library.favorite(track);
        JSONArray queue=new JSONArray();for(Track t:recent)queue.put(t.json());
        String source=track==null?"":context.getString(label(track.source));
        for(int id:ids)manager.updateAppWidget(id,sized(manager.getAppWidgetOptions(id),kind->{
            boolean small=kind!=FULL;
            RemoteViews views=blank(context,kind);
            views.setInt(R.id.widget_bg,"setColorFilter",shade);
            views.setTextViewText(R.id.widget_title,track==null?Languages.string(context,R.string.app_name):track.title);
            if(small)views.setTextViewText(R.id.widget_artist,track==null?Languages.string(context,R.string.widget_empty):track.artist+" · "+source);
            else{
                views.setTextViewText(R.id.widget_artist,track==null?Languages.string(context,R.string.widget_empty):track.artist);
                views.setTextViewText(R.id.widget_source,source);
                views.setViewVisibility(R.id.widget_source,track==null?android.view.View.GONE:android.view.View.VISIBLE);
            }
            if(cover!=null){views.setImageViewBitmap(R.id.widget_cover,cover);views.setInt(R.id.widget_cover,"setColorFilter",0);views.setViewPadding(R.id.widget_cover,0,0,0,0);}
            else{views.setImageViewResource(R.id.widget_cover,R.drawable.up_music);views.setInt(R.id.widget_cover,"setColorFilter",0xFF919191);int p=small?12:26;views.setViewPadding(R.id.widget_cover,p,p,p,p);}
            views.setImageViewResource(R.id.widget_toggle,playing?R.drawable.up_pause:R.drawable.up_play);
            // A song still on its way shows its button dimmed until it sounds.
            views.setInt(R.id.widget_toggle,"setImageAlpha",loading?90:255);
            views.setContentDescription(R.id.widget_toggle,context.getString(loading?R.string.loading:playing?R.string.pause:R.string.play));
            views.setProgressBar(R.id.widget_progress,1000,duration>0?(int)Math.min(1000,position*1000/duration):0,false);
            views.setOnClickPendingIntent(R.id.widget_previous,service(context,"widget_previous",1,null));
            views.setOnClickPendingIntent(R.id.widget_toggle,service(context,"widget_toggle",2,null));
            views.setOnClickPendingIntent(R.id.widget_next,service(context,"widget_next",3,null));
            // Shuffle and repeat, lit when on; repeat shows which of its two modes.
            int shown=kind!=BAR?android.view.View.VISIBLE:android.view.View.GONE;
            views.setViewVisibility(R.id.widget_shuffle,shown);views.setViewVisibility(R.id.widget_repeat,shown);
            views.setInt(R.id.widget_shuffle,"setImageAlpha",PlaybackService.shuffle?255:110);
            views.setImageViewResource(R.id.widget_repeat,PlaybackService.repeat==2?R.drawable.up_repeat_one:R.drawable.up_repeat);
            views.setInt(R.id.widget_repeat,"setImageAlpha",PlaybackService.repeat>0?255:110);
            views.setContentDescription(R.id.widget_shuffle,Languages.string(context,R.string.shuffle)+(PlaybackService.shuffle?" ✓":""));
            views.setContentDescription(R.id.widget_repeat,Languages.string(context,R.string.repeat)+(PlaybackService.repeat==2?" 1":PlaybackService.repeat==1?" ✓":""));
            views.setOnClickPendingIntent(R.id.widget_shuffle,service(context,"widget_shuffle",5,null));
            views.setOnClickPendingIntent(R.id.widget_repeat,service(context,"widget_repeat",6,null));
            PendingIntent open=PendingIntent.getActivity(context,0,new Intent(context,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.widget_cover,open);views.setOnClickPendingIntent(R.id.widget_info,open);
            if(!small){
                views.setViewVisibility(R.id.widget_progress_row,duration>0?android.view.View.VISIBLE:android.view.View.INVISIBLE);
                views.setTextViewText(R.id.widget_elapsed,time(position));views.setTextViewText(R.id.widget_total,time(duration));
                views.setImageViewResource(R.id.widget_favorite,favorite?R.drawable.up_heart_filled:R.drawable.up_heart);
                views.setOnClickPendingIntent(R.id.widget_favorite,PendingIntent.getBroadcast(context,4,new Intent(context,SonoraWidget.class).setAction(FAVORITE),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
                for(int i=0;i<RECENT.length;i++){
                    if(i<covers.length){
                        views.setViewVisibility(RECENT[i],android.view.View.VISIBLE);views.setImageViewBitmap(RECENT[i],covers[i]);
                        views.setContentDescription(RECENT[i],recent.get(i).title);
                        views.setOnClickPendingIntent(RECENT[i],service(context,"widget_recent",10+i,new Intent().putExtra("tracks",queue.toString()).putExtra("index",i)));
                    }else views.setViewVisibility(RECENT[i],android.view.View.INVISIBLE);
                }
            }
            return views;
        }));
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
