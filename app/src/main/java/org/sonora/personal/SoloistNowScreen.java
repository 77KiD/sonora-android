package org.sonora.personal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * The window that shows what this phone's Soloist plays, as it changes (SoloistNow): the song with its cover, its
 * place, the buttons, and what comes next. It shows a song whoever started it, so one picked in a Spotify app for
 * "Sonora Phone Soloist" is seen and steered here although Sonora's own player knows nothing of it.
 */
final class SoloistNowScreen{
    private SoloistNowScreen(){}

    /** How often the place moves on screen while a song plays. Nothing runs while it is paused or the window is shut. */
    private static final long TICK=500;

    /** `builder` and the colours are the window's own, so this looks like the rest of Sonora in either theme. */
    static void open(Activity a,AlertDialog.Builder builder,int text,int muted,int accent,Executor io,Runnable signIn){
        Handler main=new Handler(Looper.getMainLooper());
        float density=a.getResources().getDisplayMetrics().density;
        java.util.function.IntUnaryOperator dp=v->Math.round(v*density);
        LinearLayout form=new LinearLayout(a);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp.applyAsInt(22),dp.applyAsInt(8),dp.applyAsInt(22),dp.applyAsInt(4));

        TextView where=label(a,12,muted);where.setPadding(0,0,0,dp.applyAsInt(10));form.addView(where);
        // Soloist on the phone leaves what Sonora asks of it unanswered, and Sonora then asks Spotify to pass it on:
        // without Sonora's own sign-in the buttons below would do nothing and say nothing.
        LinearLayout needs=new LinearLayout(a);needs.setOrientation(LinearLayout.VERTICAL);needs.setPadding(0,0,0,dp.applyAsInt(10));
        TextView why=label(a,13,text);why.setText(R.string.soloist_now_signin);needs.addView(why);
        Button in=new Button(a);in.setAllCaps(false);in.setText(R.string.spotify_web_login);
        LinearLayout.LayoutParams inAt=new LinearLayout.LayoutParams(-2,-2);inAt.topMargin=dp.applyAsInt(4);needs.addView(in,inAt);
        form.addView(needs);
        LinearLayout player=new LinearLayout(a);player.setOrientation(LinearLayout.VERTICAL);form.addView(player);

        ImageView cover=new ImageView(a);
        GradientDrawable frame=new GradientDrawable();frame.setCornerRadius(dp.applyAsInt(12));frame.setColor(muted&0x00ffffff|0x22000000);
        cover.setBackground(frame);cover.setClipToOutline(true);
        LinearLayout.LayoutParams coverAt=new LinearLayout.LayoutParams(dp.applyAsInt(200),dp.applyAsInt(200));coverAt.gravity=Gravity.CENTER_HORIZONTAL;
        player.addView(cover,coverAt);

        TextView title=label(a,17,text);title.setTypeface(title.getTypeface(),Typeface.BOLD);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(0,dp.applyAsInt(14),0,dp.applyAsInt(2));player.addView(title);
        TextView by=label(a,13,muted);by.setSingleLine(true);by.setEllipsize(TextUtils.TruncateAt.END);player.addView(by);

        SeekBar bar=new SeekBar(a);bar.setMax(1000);bar.setProgressTintList(ColorStateList.valueOf(accent));bar.setThumbTintList(ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams barAt=new LinearLayout.LayoutParams(-1,-2);barAt.topMargin=dp.applyAsInt(10);barAt.leftMargin=-dp.applyAsInt(12);barAt.rightMargin=-dp.applyAsInt(12);
        player.addView(bar,barAt);
        LinearLayout times=new LinearLayout(a);times.setOrientation(LinearLayout.HORIZONTAL);
        TextView at=label(a,11,muted),length=label(a,11,muted);length.setGravity(Gravity.END);
        times.addView(at,new LinearLayout.LayoutParams(0,-2,1));times.addView(length,new LinearLayout.LayoutParams(0,-2,1));player.addView(times);

        LinearLayout keys=new LinearLayout(a);keys.setOrientation(LinearLayout.HORIZONTAL);keys.setGravity(Gravity.CENTER);
        ImageView shuffle=key(a,R.drawable.up_shuffle,R.string.shuffle,22,dp),previous=key(a,R.drawable.up_previous,R.string.previous,26,dp),
            toggle=key(a,R.drawable.up_play,R.string.play,34,dp),next=key(a,R.drawable.up_next,R.string.next,26,dp),repeat=key(a,R.drawable.up_repeat,R.string.repeat,22,dp);
        for(ImageView one:new ImageView[]{shuffle,previous,toggle,next,repeat})keys.addView(one,new LinearLayout.LayoutParams(0,dp.applyAsInt(56),1));
        LinearLayout.LayoutParams keysAt=new LinearLayout.LayoutParams(-1,-2);keysAt.topMargin=dp.applyAsInt(6);player.addView(keys,keysAt);

        Button take=new Button(a);take.setAllCaps(false);take.setText(R.string.soloist_now_take);
        LinearLayout.LayoutParams takeAt=new LinearLayout.LayoutParams(-2,-2);takeAt.gravity=Gravity.CENTER_HORIZONTAL;player.addView(take,takeAt);

        TextView ahead=label(a,13,text);ahead.setTypeface(ahead.getTypeface(),Typeface.BOLD);ahead.setText(R.string.up_next);ahead.setPadding(0,dp.applyAsInt(14),0,dp.applyAsInt(6));player.addView(ahead);
        LinearLayout list=new LinearLayout(a);list.setOrientation(LinearLayout.VERTICAL);player.addView(list);

        ScrollView scroll=new ScrollView(a);scroll.addView(form);
        AlertDialog shown=builder.setTitle(R.string.soloist_now).setView(scroll).setNegativeButton(R.string.close,null).show();

        // What is on screen, so a message that changes none of it redraws nothing.
        String[] drawn={null,null,null};       // the cover's address, the songs that come next, and the song
        boolean[] dragging={false};
        long[] held={0,0};                      // a place just asked for, and until when it is shown instead of Soloist's
        Runnable[] tick={null};
        Runnable place=()->{
            SoloistNow.Seen s=SoloistNow.seen();
            long total=s.song==null?0:s.song.duration,now=System.currentTimeMillis();
            long is=now<held[1]?held[0]:s.place(now);
            length.setText(total>0?SoloistNow.clock(total):"");
            if(dragging[0])return;
            at.setText(SoloistNow.clock(is));
            bar.setProgress(total>0?(int)Math.min(1000,is*1000/total):0);
        };
        Runnable render=()->{
            if(a.isFinishing()||a.isDestroyed()||!shown.isShowing())return;
            SoloistNow.Seen s=SoloistNow.seen();
            boolean on=SoloistRemote.chosen();
            needs.setVisibility(on&&!SpotifyWeb.ready(a)?View.VISIBLE:View.GONE);
            if(!on||s.song==null){
                where.setText(!on?a.getString(R.string.soloist_now_off):a.getString(s.active||s.device.isEmpty()?R.string.soloist_now_nothing:R.string.soloist_now_elsewhere));
                player.setVisibility(View.GONE);drawn[0]=null;drawn[1]=null;drawn[2]=null;
                main.removeCallbacks(tick[0]);
                return;
            }
            player.setVisibility(View.VISIBLE);
            where.setText(s.active?(s.device.isEmpty()?Soloist.DEVICE:s.device):a.getString(R.string.soloist_now_elsewhere));
            title.setText(s.song.title);
            by.setText(s.song.album.isEmpty()||s.song.album.equals(s.song.title)?s.song.artist:s.song.artist.isEmpty()?s.song.album:s.song.artist+" · "+s.song.album);
            if(!s.song.cover.equals(drawn[0])){
                drawn[0]=s.song.cover;
                if(s.song.cover.isEmpty()){cover.setTag(null);cover.setImageDrawable(null);}else Artwork.url(a,cover,s.song.cover,io);
            }
            // Another song has other songs after it, and Soloist may not tell of them by itself.
            if(!s.song.uri.equals(drawn[2])){boolean first=drawn[2]==null;drawn[2]=s.song.uri;if(!first)SoloistRemote.look();}
            boolean sonoras=sonoras(s),steers=sonoras||s.active;
            toggle.setImageResource(s.playing()?R.drawable.up_pause:R.drawable.up_play);toggle.setContentDescription(a.getString(s.playing()?R.string.pause:R.string.play));
            repeat.setImageResource(s.repeat.equals("track")?R.drawable.up_repeat_one:R.drawable.up_repeat);
            tint(toggle,text,steers);tint(previous,text,steers);tint(next,text,steers);
            // Sonora's own player orders its queue itself: Soloist's shuffle and repeat are not what it plays by.
            tint(shuffle,s.shuffle?accent:muted,s.active&&!sonoras);tint(repeat,s.repeat.equals("off")?muted:accent,s.active&&!sonoras);
            bar.setEnabled(steers&&s.song.duration>0);
            take.setVisibility(s.active||sonoras?View.GONE:View.VISIBLE);
            String rows=rows(s.next);
            if(!rows.equals(drawn[1])){
                drawn[1]=rows;list.removeAllViews();
                for(SoloistNow.Song one:s.next)list.addView(row(a,one,text,muted,dp,io));
                ahead.setVisibility(s.next.isEmpty()?View.GONE:View.VISIBLE);
            }
            place.run();
            main.removeCallbacks(tick[0]);
            if(s.playing())main.postDelayed(tick[0],TICK);
        };
        tick[0]=()->{
            if(a.isFinishing()||a.isDestroyed()||!shown.isShowing())return;
            place.run();
            if(SoloistNow.seen().playing())main.postDelayed(tick[0],TICK);
        };

        in.setOnClickListener(v->{shown.dismiss();signIn.run();});
        // A key pressed without the sign-in is still tried, and the reason nothing may come of it is said.
        long[] said={0};
        Runnable unsigned=()->{
            long now=android.os.SystemClock.elapsedRealtime();
            if(SpotifyWeb.ready(a)||now-said[0]<4000)return;
            said[0]=now;Toast.makeText(a,R.string.soloist_now_signin,Toast.LENGTH_LONG).show();
        };
        toggle.setOnClickListener(v->{
            SoloistNow.Seen s=SoloistNow.seen();if(s.song==null)return;
            unsigned.run();
            if(sonoras(s))PlaybackService.command(a,"toggle");
            else if(s.playing())SoloistRemote.pause();
            else SoloistRemote.resume();
        });
        next.setOnClickListener(v->{SoloistNow.Seen s=SoloistNow.seen();unsigned.run();if(sonoras(s))PlaybackService.command(a,"next");else SoloistRemote.next();});
        previous.setOnClickListener(v->{SoloistNow.Seen s=SoloistNow.seen();unsigned.run();if(sonoras(s))PlaybackService.command(a,"previous");else SoloistRemote.previous();});
        shuffle.setOnClickListener(v->{SoloistNow.Seen s=SoloistNow.seen();unsigned.run();if(!sonoras(s))SoloistRemote.shuffle(!s.shuffle);});
        repeat.setOnClickListener(v->{SoloistNow.Seen s=SoloistNow.seen();unsigned.run();if(!sonoras(s))SoloistRemote.repeat(SoloistNow.repeatAfter(s.repeat));});
        take.setOnClickListener(v->{
            take.setEnabled(false);
            SoloistRemote.takeOver(ok->{
                if(a.isFinishing()||a.isDestroyed()||!shown.isShowing())return;
                take.setEnabled(true);
                if(!ok)Toast.makeText(a,R.string.soloist_now_refused,Toast.LENGTH_LONG).show();
            });
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar b,int progress,boolean byHand){
                SoloistNow.Seen s=SoloistNow.seen();
                if(byHand&&s.song!=null)at.setText(SoloistNow.clock(s.song.duration*progress/1000));
            }
            @Override public void onStartTrackingTouch(SeekBar b){dragging[0]=true;}
            @Override public void onStopTrackingTouch(SeekBar b){
                dragging[0]=false;
                SoloistNow.Seen s=SoloistNow.seen();if(s.song==null||s.song.duration<=0)return;
                long to=s.song.duration*b.getProgress()/1000;
                // Soloist tells the new place a moment later: until then the place asked for is shown, not the old one.
                held[0]=to;held[1]=System.currentTimeMillis()+1500;
                if(sonoras(s))PlaybackService.seek(to);else SoloistRemote.seek(to);
            }
        });

        Runnable heard=()->main.post(render);
        Soloist.Listener soloist=()->main.post(render);
        SoloistNow.listen(heard);Soloist.listen(soloist);
        shown.setOnDismissListener(d->{SoloistNow.unlisten(heard);Soloist.unlisten(soloist);main.removeCallbacks(tick[0]);});
        render.run();
        // Back from signing in, or from another app: what is shown is brought up to date.
        if(shown.getWindow()!=null)shown.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(has->{if(has)render.run();});
        // The player's own service drops the connection when it closes: it is taken up again to see what plays.
        if(SoloistRemote.chosen()){if(SoloistRemote.ready())SoloistRemote.look();else SoloistRemote.connect(ok->{if(ok)SoloistRemote.look();});}
    }

    /** Whether the song Soloist plays is the one Sonora's own player holds. */
    private static boolean sonoras(SoloistNow.Seen s){
        Track held=PlaybackService.current;
        return held!=null&&s.song!=null&&SoloistNow.sonoras(held.source,SpotifyWeb.uri(held),PlaybackService.playing||PlaybackService.loading,s.song.uri);
    }

    private static String rows(List<SoloistNow.Song> songs){
        StringBuilder all=new StringBuilder();
        for(SoloistNow.Song one:songs)all.append(one.uri).append('\n');
        return all.toString();
    }

    private static TextView label(Activity a,int size,int color){
        TextView v=new TextView(a);v.setTextSize(size);v.setTextColor(color);v.setIncludeFontPadding(false);return v;
    }

    private static ImageView key(Activity a,int icon,int name,int size,java.util.function.IntUnaryOperator dp){
        ImageView v=new ImageView(a);v.setImageResource(icon);v.setContentDescription(a.getString(name));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad=dp.applyAsInt((56-size)/2);v.setPadding(0,pad,0,pad);
        TypedValue ripple=new TypedValue();
        if(a.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,ripple,true))v.setBackgroundResource(ripple.resourceId);
        v.setClickable(true);v.setFocusable(true);
        return v;
    }

    /** A button that cannot act just now is shown faint and takes no taps. */
    private static void tint(ImageView key,int color,boolean acts){
        key.setImageTintList(ColorStateList.valueOf(color));key.setAlpha(acts?1f:0.35f);key.setEnabled(acts);
    }

    private static View row(Activity a,SoloistNow.Song song,int text,int muted,java.util.function.IntUnaryOperator dp,Executor io){
        LinearLayout row=new LinearLayout(a);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(0,dp.applyAsInt(4),0,dp.applyAsInt(4));
        ImageView thumb=new ImageView(a);
        GradientDrawable frame=new GradientDrawable();frame.setCornerRadius(dp.applyAsInt(6));frame.setColor(muted&0x00ffffff|0x22000000);
        thumb.setBackground(frame);thumb.setClipToOutline(true);
        row.addView(thumb,new LinearLayout.LayoutParams(dp.applyAsInt(40),dp.applyAsInt(40)));
        if(!song.thumb.isEmpty())Artwork.url(a,thumb,song.thumb,io);
        LinearLayout words=new LinearLayout(a);words.setOrientation(LinearLayout.VERTICAL);words.setPadding(dp.applyAsInt(12),0,0,0);
        TextView title=label(a,14,text);title.setText(song.title);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);words.addView(title);
        TextView by=label(a,12,muted);by.setText(song.artist);by.setSingleLine(true);by.setEllipsize(TextUtils.TruncateAt.END);by.setPadding(0,dp.applyAsInt(3),0,0);words.addView(by);
        row.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        return row;
    }
}
