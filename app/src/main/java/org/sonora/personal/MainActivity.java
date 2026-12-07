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
 * Sonora's desktop layout on a phone: the sidebar becomes a drawer, pages keep the desktop's
 * headers, track tables and cover grids, and the player bar stays docked at the bottom.
 */
public final class MainActivity extends Activity implements SpotifyAccount.Listener {
    private int BG,CARD,TEXT,MUTED,PRIMARY,ON_PRIMARY,BORDER,ACTIVE,SIDEBAR,ROW_ACTIVE,ROW_BORDER,MUTED_BG;
    private Typeface inter,interBold;
    private static final int IMPORT=10,PERMISSION=11;
    private final ExecutorService io=Executors.newFixedThreadPool(3);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Track> visible=new ArrayList<>();
    private List<Track> results=new ArrayList<>();
    private String source="all";
    /** home, search, history, songs, favorites, albums, artists, playlists or detail. */
    private String page="home",returnPage="home";
    private String detailKind="",detailTitle="",detailMeta="",detailArtwork="";
    private Track detailCover;
    private boolean seeking=false,alive=true;
    private String highlighted="";
    private int request=0;
    private Library library;
    private SpotifyAccount account;
    private YouTubeAccount youtube;
    private boolean youtubeBusy=false,foreground=false;
    private boolean spotifyBusy=false,spotifyWasReady=false;
    private int spotifyRevision=0,youtubeRevision=0;
    private String searchNotice="";
    private JSONArray playlists=new JSONArray();
    private LinearLayout root,rows,videoPanel,playerPanel,searchBox;
    private ScrollView scroll;
    private EditText search;
    private TextView subtitle,nowTitle,nowArtist,timeLeft,timeRight,videoTitle,providerLabel;
    private ImageView nowCover;
    private Glyph back,nowHeart;
    private Dialog nowPlaying;
    private SeekBar fullProgress;
    private TextView fullTime,fullTitle,fullArtist;
    private Glyph fullToggle;
    // Now playing: the cover, or the song's lyrics in its place.
    private ImageView fullCover;private ScrollView lyricScroll;private LinearLayout lyricBox;private TextView lyricChip;
    private static boolean lyricsShown=false;
    private String lyricKey="",coverKey="";private long[] lyricStarts=new long[0];private boolean lyricSynced;private int lyricAt=-1;
    private long lastPosition=-1,lastPositionAt;
    private final Runnable lyricTick=new Runnable(){@Override public void run(){
        if(nowPlaying==null||!nowPlaying.isShowing())return;followLyrics();main.postDelayed(this,250);
    }};
    private SeekBar progress;
    private Glyph toggle,shuffle,repeat;
    private final BroadcastReceiver updates=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){updatePlayer();int error=i.getIntExtra("error",0);if(error==R.string.spotify_open_app)openSpotify();else if(error!=0)toast(error);}};
    /** The queue to start again once the Spotify app runs, and when Sonora last opened it. */
    private List<Track> spotifyRetry;private int spotifyRetryIndex;private long spotifyOpened;
    /** Opens the Spotify app, whose Connect device plays Spotify songs, then retries on return. */
    private void openSpotify(){
        Intent launch=getPackageManager().getLaunchIntentForPackage("com.spotify.music");
        if(launch==null){toast(R.string.spotify_app_missing);return;}
        if(!foreground||System.currentTimeMillis()-spotifyOpened<60_000){toast(R.string.spotify_app_offline);return;}
        List<Track> queue=PlaybackService.queue();Track now=PlaybackService.current;int at=0;
        for(int i=0;i<queue.size();i++)if(now!=null&&queue.get(i).key().equals(now.key()))at=i;
        spotifyRetry=queue;spotifyRetryIndex=at;spotifyOpened=System.currentTimeMillis();
        toast(R.string.spotify_open_app);startActivity(launch);
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        BG=getColor(R.color.up_background);CARD=getColor(R.color.up_secondary);TEXT=getColor(R.color.up_foreground);MUTED=getColor(R.color.up_muted_foreground);
        PRIMARY=getColor(R.color.up_primary);ON_PRIMARY=getColor(R.color.up_primary_foreground);BORDER=getColor(R.color.up_title_bar_border);ACTIVE=getColor(R.color.up_sidebar_accent);
        SIDEBAR=getColor(R.color.up_sidebar);ROW_ACTIVE=getColor(R.color.up_table_active);ROW_BORDER=getColor(R.color.up_table_row_border);MUTED_BG=getColor(R.color.up_muted);
        inter=getResources().getFont(R.font.inter_regular);interBold=getResources().getFont(R.font.inter_semibold);
        library=new Library(this);account=SpotifyAccount.get(this);youtube=new YouTubeAccount(this);
        root=vertical();root.setBackgroundColor(BG);setContentView(root);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                root.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            }else root.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        // Title bar: sidebar toggle and back on the left, the source filter, account and queue on the right.
        LinearLayout header=horizontal();header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(6),0,dp(6),0);
        header.addView(icon("sidebar",R.string.open_sidebar,this::navigation));
        back=icon("back",R.string.back,this::goBack);header.addView(back);
        View stretch=new View(this);header.addView(stretch,new LinearLayout.LayoutParams(0,1,1));
        providerLabel=text("",13,MUTED);providerLabel.setPadding(dp(10),0,dp(10),0);providerLabel.setBackground(round(CARD,14));providerLabel.setOnClickListener(this::providers);providerLabel.setClickable(true);providerLabel.setFocusable(true);
        LinearLayout.LayoutParams chip=new LinearLayout.LayoutParams(-2,dp(30));chip.rightMargin=dp(4);header.addView(providerLabel,chip);
        header.addView(icon("user",R.string.accounts,this::accounts));
        header.addView(icon("queue",R.string.queue,this::showQueue));root.addView(header,new LinearLayout.LayoutParams(-1,dp(52)));
        root.addView(rule(BORDER));
        subtitle=text("",12,MUTED);subtitle.setPadding(dp(18),dp(8),dp(18),dp(8));subtitle.setBackgroundColor(CARD);subtitle.setVisibility(View.GONE);root.addView(subtitle);
        videoPanel=vertical();videoPanel.setVisibility(View.GONE);videoPanel.setPadding(dp(16),dp(8),dp(16),dp(8));root.addView(videoPanel);
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        rows=vertical();rows.setPadding(dp(16),dp(4),dp(16),dp(24));scroll.addView(rows);
        createSearchBox();
        createPlayer();selectSource(source);account.attach(this);account.restore();
        registerUpdates();
        handleIntent(getIntent());
        restoreYouTube();
    }
    private void selectSource(String next){source=next;drawTabs();showRows();updatePlayer();}
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerUpdates(){
        if(Build.VERSION.SDK_INT>=33)registerReceiver(updates,new IntentFilter(PlaybackService.UPDATE),Context.RECEIVER_NOT_EXPORTED);
        // Old Android has no NOT_EXPORTED flag; a signature permission limits senders to this app.
        else registerReceiver(updates,new IntentFilter(PlaybackService.UPDATE),"org.sonora.personal.INTERNAL",main);
    }
    private void drawTabs(){
        providerLabel.setText(getString(sourceLabel(source))+"  ▾");
        back.setVisibility(page.equals("detail")?View.VISIBLE:View.GONE);
    }
    /** The status line under the title bar: sync progress and search notices, hidden when idle. */
    private void drawActions(){notice(searchNotice);}
    private void notice(CharSequence value){subtitle.setText(value);subtitle.setVisibility(value==null||value.length()==0?View.GONE:View.VISIBLE);}
    private void createSearchBox(){
        searchBox=horizontal();searchBox.setGravity(Gravity.CENTER_VERTICAL);searchBox.setPadding(0,dp(12),0,dp(6));
        search=new EditText(this);search.setSingleLine(true);search.setTextSize(14);search.setTextColor(TEXT);search.setHintTextColor(MUTED);search.setHint(R.string.search_prompt);
        search.setTypeface(inter);search.setPadding(dp(14),0,dp(14),0);GradientDrawable field=round(BG,8);field.setStroke(dp(1),BORDER);search.setBackground(field);search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setInputType(InputType.TYPE_CLASS_TEXT);search.setContentDescription(getString(R.string.search_hint));
        search.setOnEditorActionListener((v,action,event)->{if(action==EditorInfo.IME_ACTION_SEARCH){search();return true;}return false;});
        searchBox.addView(search,new LinearLayout.LayoutParams(0,dp(44),1));
        TextView go=pill(R.string.search,false,this::search);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(44));lp.leftMargin=dp(8);searchBox.addView(go,lp);
    }
    private void search(){
        String query=search.getText().toString().trim();if(query.isEmpty())return;
        page="search";drawTabs();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);search.clearFocus();
        int token=++request;results=new ArrayList<>();searchNotice="";
        final int[] remaining={account.ready?3:2};
        if(!account.ready)searchNotice=getString(R.string.search_spotify_skipped);
        drawActions();showRows();notice(join(searchNotice,getString(R.string.searching)));
        for(String provider:account.ready?new String[]{"local","spotify","youtube"}:new String[]{"local","youtube"})io.execute(()->{
            List<Track> found=new ArrayList<>();boolean failed=false;
            try{
                if(provider.equals("local")){
                    String term=query.toLowerCase(Locale.ROOT);for(Track track:library.all())if(track.source.equals("local")&&(track.title+" "+track.artist+" "+track.album).toLowerCase(Locale.ROOT).contains(term))found.add(track);
                }else if(provider.equals("youtube"))found=YouTubeSearch.videoId(query)!=null?YouTubeSearch.search(query):youtube.search(query);
                else{String id=spotifyId(query);if(id!=null)found.add(new Track(id,getString(R.string.spotify),"","","spotify",0));
                    else{JSONArray a=NativeBridge.INSTANCE.call("search",new JSONObject().put("query",query)).getJSONArray("tracks");for(int i=0;i<a.length();i++)found.add(Track.from(a.getJSONObject(i)));}}
            }catch(Exception e){failed=true;}
            List<Track> batch=found;boolean error=failed;
            main.post(()->{if(!alive||token!=request)return;
                results.addAll(batch);if(error)searchNotice=join(searchNotice,getString(R.string.search_source_failed,getString(sourceLabel(provider))));
                remaining[0]--;showRows();notice(remaining[0]>0?join(searchNotice,getString(R.string.searching)):searchNotice);
            });
        });
    }
    private static String join(String a,String b){return a.isEmpty()?b:b.isEmpty()?a:a+"\n"+b;}
    private String spotifyId(String value){
        if(value.matches("spotify:track:[A-Za-z0-9]{22}"))return value;
        try{Uri u=Uri.parse(value);if("open.spotify.com".equals(u.getHost())){List<String> parts=u.getPathSegments();for(int i=0;i+1<parts.size();i++)if(parts.get(i).equals("track")&&parts.get(i+1).matches("[A-Za-z0-9]{22}"))return "spotify:track:"+parts.get(i+1);}}catch(Exception ignored){}
        return null;
    }
    private List<Track> filtered(List<Track> tracks){List<Track> out=new ArrayList<>();for(Track t:tracks)if(source.equals("all")||source.equals(t.source))out.add(t);return out;}

    // ---- Pages ---------------------------------------------------------------------------------
    private void showRows(){
        if(rows==null)return;rows.removeAllViews();visible.clear();
        if(searchBox.getParent()!=null)((ViewGroup)searchBox.getParent()).removeView(searchBox);
        switch(page){
            case "home"->homePage();
            case "search"->{pageTitle(R.string.search);rows.addView(searchBox);if(results.isEmpty())browse();else table(filtered(results));}
            case "history"->{pageTitle(R.string.history);List<Track> t=filtered(library.history("all"));if(t.isEmpty())empty(R.string.no_results);else table(t);}
            case "songs"->{List<Track> t=sortSongs(filtered(library.all()));collectionHeader(null,"",getString(R.string.library),getString(R.string.songs),meta(t,""),t,"music",t.isEmpty()?null:sortButton());if(t.isEmpty())empty(R.string.library_empty);else table(t);}
            case "favorites"->{List<Track> t=filtered(library.favorites("all"));collectionHeader(null,"",getString(R.string.pinned),getString(R.string.favorites),meta(t,""),t,"heart");if(t.isEmpty())empty(R.string.favorites_empty);else table(t);}
            case "albums"->albumsPage();
            case "artists"->artistsPage();
            case "playlists"->playlistsPage();
            case "detail"->{List<Track> t=filtered(results);collectionHeader(detailCover,detailArtwork,detailKind,detailTitle,results.isEmpty()&&!detailMeta.isEmpty()?detailMeta:meta(t,detailMeta),t,"music");if(!t.isEmpty())table(t);}
            default->{page="home";homePage();}
        }
    }
    private void pageTitle(int title){TextView t=text(getString(title),26,TEXT);t.setTypeface(interBold);t.setPadding(dp(2),dp(14),0,dp(6));rows.addView(t);}
    private void sectionTitle(String title,Runnable more){
        LinearLayout line=horizontal();line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(dp(2),dp(22),0,dp(10));
        TextView t=text(title,19,TEXT);t.setTypeface(interBold);line.addView(t,new LinearLayout.LayoutParams(0,-2,1));
        if(more!=null){Glyph g=icon("forward",R.string.browse_sources,more);line.addView(g,new LinearLayout.LayoutParams(dp(36),dp(36)));}
        rows.addView(line);
    }
    private static final String[] SORTS={"default","added_new","added_old","title","title_desc","artist","album","duration"};
    private static final int[] SORT_LABELS={R.string.sort_default,R.string.sort_added_new,R.string.sort_added_old,R.string.sort_title,R.string.sort_title_desc,R.string.sort_artist,R.string.sort_album,R.string.sort_duration};
    private String songSort(){String v=getSharedPreferences("view",0).getString("song_sort","default");return Arrays.asList(SORTS).contains(v)?v:"default";}
    /** The songs page in the chosen order; "default" keeps the library's own order, source by source. */
    private List<Track> sortSongs(List<Track> tracks){
        String sort=songSort();if(sort.equals("default"))return tracks;
        java.text.Collator words=java.text.Collator.getInstance(Locale.TRADITIONAL_CHINESE);words.setStrength(java.text.Collator.SECONDARY);
        Comparator<Track> byTitle=(a,b)->words.compare(sortKey(a.title),sortKey(b.title));
        Map<String,Long> added=sort.startsWith("added")?library.addedTimes(tracks):Map.of();
        Comparator<Track> byAdded=Comparator.comparingLong(t->added.getOrDefault(t.key(),0L));
        Comparator<Track> order=switch(sort){
            case "added_new"->byAdded.reversed();
            case "added_old"->byAdded;
            case "title_desc"->byTitle.reversed();
            case "artist"->Comparator.<Track,String>comparing(t->sortKey(t.artist),words).thenComparing(byTitle);
            case "album"->Comparator.<Track,String>comparing(t->sortKey(t.album),words).thenComparing(byTitle);
            case "duration"->Comparator.<Track>comparingLong(t->t.duration).thenComparing(byTitle);
            default->byTitle;
        };
        List<Track> sorted=new ArrayList<>(tracks);
        // Songs without an album sort after those with one.
        if(sort.equals("album"))order=Comparator.<Track,Boolean>comparing(t->t.album.trim().isEmpty()).thenComparing(order);
        sorted.sort(order);return sorted;
    }
    /** Brackets, marks and emoji in front of a name do not decide where it sorts. */
    private static String sortKey(String value){return value.trim().replaceFirst("^[\\p{P}\\p{S}\\p{M}\\p{Z}\\s\\p{Cf}]+","");}
    private TextView sortButton(){
        String sort=songSort();int label=SORT_LABELS[Arrays.asList(SORTS).indexOf(sort)];
        TextView button=text(getString(R.string.sort_by,getString(label))+"  ▾",13,TEXT);button.setGravity(Gravity.CENTER);button.setPadding(dp(14),0,dp(14),0);
        GradientDrawable ring=round(BG,19);ring.setStroke(dp(1),BORDER);button.setBackground(ring);
        button.setOnClickListener(v->{
            PopupMenu popup=new PopupMenu(this,v);for(int i=0;i<SORTS.length;i++)popup.getMenu().add(0,i,i,SORT_LABELS[i]).setCheckable(true).setChecked(SORTS[i].equals(sort));
            popup.setOnMenuItemClickListener(item->{getSharedPreferences("view",0).edit().putString("song_sort",SORTS[item.getItemId()]).apply();showRows();scroll.scrollTo(0,0);return true;});popup.show();
        });
        return button;
    }
    private String meta(List<Track> tracks,String prefix){
        long total=0;for(Track t:tracks)total+=Math.max(0,t.duration);long minutes=total/60000;
        String length=minutes>=60?getString(R.string.hours_minutes,(int)(minutes/60),(int)(minutes%60)):getString(R.string.minutes_only,(int)minutes);
        String value=getString(R.string.track_meta,tracks.size(),length);return prefix.isEmpty()?value:prefix+" • "+value;
    }
    /** The desktop's collection header: cover, kind, title, counts, then Play and Shuffle. */
    private void collectionHeader(Track cover,String address,String kind,String title,String metaLine,List<Track> tracks,String glyph){collectionHeader(cover,address,kind,title,metaLine,tracks,glyph,null);}
    private void collectionHeader(Track cover,String address,String kind,String title,String metaLine,List<Track> tracks,String glyph,View extra){
        LinearLayout head=horizontal();head.setGravity(Gravity.BOTTOM);head.setPadding(0,dp(16),0,dp(14));
        ImageView art;
        if(cover!=null)art=artwork(cover);
        else if(!address.isEmpty()){art=placeholder("music");Artwork.url(this,art,address,io);}
        else art=placeholder(glyph);
        head.addView(art,new LinearLayout.LayoutParams(dp(112),dp(112)));
        LinearLayout info=vertical();info.setPadding(dp(16),0,0,0);
        if(!kind.isEmpty())info.addView(text(kind,11,MUTED));
        TextView name=text(title,24,TEXT);name.setTypeface(interBold);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,dp(2),0,dp(4));info.addView(name);
        info.addView(text(metaLine,12,MUTED));
        head.addView(info,new LinearLayout.LayoutParams(0,-2,1));rows.addView(head);
        LinearLayout buttons=horizontal();buttons.setGravity(Gravity.CENTER_VERTICAL);buttons.setPadding(0,0,0,dp(10));
        TextView play=pill(R.string.play,true,()->playAll(tracks,false));play.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(R.drawable.up_play,ON_PRIMARY,16),null,null,null);play.setCompoundDrawablePadding(dp(6));
        buttons.addView(play,new LinearLayout.LayoutParams(-2,dp(38)));
        Glyph mix=icon("shuffle",R.string.shuffle,()->playAll(tracks,true));GradientDrawable ring=round(BG,19);ring.setStroke(dp(1),BORDER);mix.setBackground(ring);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(38),dp(38));lp.leftMargin=dp(10);buttons.addView(mix,lp);
        play.setEnabled(!tracks.isEmpty());play.setAlpha(tracks.isEmpty()?0.4f:1);mix.setEnabled(!tracks.isEmpty());mix.setAlpha(tracks.isEmpty()?0.4f:1);
        if(extra!=null){buttons.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));buttons.addView(extra,new LinearLayout.LayoutParams(-2,dp(38)));}
        rows.addView(buttons);
    }
    private void playAll(List<Track> tracks,boolean shuffled){
        if(tracks.isEmpty())return;List<Track> queue=new ArrayList<>(tracks);visible.clear();visible.addAll(queue);
        PlaybackService.shuffle=shuffled;play(shuffled?new Random().nextInt(queue.size()):0);
    }
    /** Track table: number, cover, title and artist, then length; the playing row is highlighted. */
    private void table(List<Track> tracks){
        visible.addAll(tracks);
        TextView count=text(getString(R.string.song_count,tracks.size()),11,MUTED);count.setPadding(dp(4),dp(6),0,dp(6));rows.addView(count);
        rows.addView(rule(ROW_BORDER));
        Track playing=PlaybackService.current;
        int limit=Math.min(tracks.size(),600);
        for(int i=0;i<limit;i++){
            int index=i;Track track=tracks.get(i);boolean current=playing!=null&&playing.key().equals(track.key());
            LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(2),dp(7),dp(4),dp(7));
            TextView number=text(String.valueOf(i+1),12,current?TEXT:MUTED);number.setGravity(Gravity.CENTER);row.addView(number,new LinearLayout.LayoutParams(dp(30),-2));
            row.addView(artwork(track),new LinearLayout.LayoutParams(dp(42),dp(42)));
            LinearLayout titles=vertical();titles.setPadding(dp(12),0,dp(8),0);
            TextView title=text(track.title,14,TEXT);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);if(current)title.setTypeface(interBold);titles.addView(title);
            String who=track.artist.trim().isEmpty()?getString(R.string.unknown_artist):track.artist;
            TextView artist=text(who+" · "+getString(sourceLabel(track.source)),12,MUTED);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.END);artist.setPadding(0,dp(3),0,0);titles.addView(artist);
            row.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
            if(library.favorite(track)){ImageView heart=new ImageView(this);heart.setImageDrawable(tinted(R.drawable.up_heart_filled,TEXT,14));row.addView(heart,new LinearLayout.LayoutParams(dp(14),dp(14)));}
            TextView length=text(track.duration>0?clock(track.duration):"",12,MUTED);length.setPadding(dp(10),0,0,0);row.addView(length);
            row.setClickable(true);row.setFocusable(true);row.setContentDescription(track.title+"，"+track.artist);
            if(current)row.setBackground(round(ROW_ACTIVE,6));else row.setBackground(selectable());
            row.setOnClickListener(v->play(index));row.setOnLongClickListener(v->{trackMenu(track);return true;});rows.addView(row);
        }
    }
    private void homePage(){
        List<Track> recent=filtered(library.history("all")),all=filtered(library.all());
        List<Track> picks=new ArrayList<>(all);Collections.shuffle(picks,new Random(System.currentTimeMillis()/3_600_000));
        if(picks.isEmpty()&&recent.isEmpty()&&playlists.length()==0){pageTitle(R.string.home);empty(R.string.library_empty_detail);return;}
        if(!picks.isEmpty()){sectionTitle(getString(R.string.quick_picks),null);quickPicks(picks.subList(0,Math.min(8,picks.size())),picks);}
        List<JSONObject> lists=playlistObjects();
        if(!lists.isEmpty()){sectionTitle(getString(R.string.your_playlists),()->open("playlists"));
            LinearLayout strip=strip();for(JSONObject p:lists.subList(0,Math.min(12,lists.size())))strip.addView(playlistCard(p,dp(140)),cardParams(dp(140)));}
        if(!recent.isEmpty()){sectionTitle(getString(R.string.history),()->open("history"));
            LinearLayout strip=strip();List<Track> shown=recent.subList(0,Math.min(12,recent.size()));
            for(int i=0;i<shown.size();i++){int index=i;strip.addView(card(artwork(shown.get(i)),shown.get(i).title,shown.get(i).artist,false,()->{visible.clear();visible.addAll(shown);play(index);}),cardParams(dp(140)));}}
        if(!all.isEmpty()){sectionTitle(getString(R.string.songs),()->open("songs"));
            List<Track> first=all.subList(0,Math.min(5,all.size()));table(first);}
    }
    /** Two compact columns of songs, like the desktop's Quick picks card; a pick plays its station, as there. */
    private void quickPicks(List<Track> picks,List<Track> library){
        LinearLayout box=vertical();box.setPadding(dp(6),dp(6),dp(6),dp(6));GradientDrawable card=round(BG,10);card.setStroke(dp(1),BORDER);box.setBackground(card);
        for(int i=0;i<picks.size();i++){int index=i;Track t=picks.get(i);
            LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(6),dp(6),dp(6),dp(6));
            row.addView(artwork(t),new LinearLayout.LayoutParams(dp(38),dp(38)));
            LinearLayout titles=vertical();titles.setPadding(dp(10),0,0,0);
            TextView title=text(t.title,13,TEXT);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);titles.addView(title);
            TextView artist=text(getString(R.string.songs)+" · "+t.artist,11,MUTED);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.END);titles.addView(artist);
            row.addView(titles,new LinearLayout.LayoutParams(0,-2,1));row.setBackground(selectable());row.setOnClickListener(v->radio(t,library));box.addView(row);
        }
        rows.addView(box);
    }
    private void browse(){
        TextView label=text(getString(R.string.browse_sources),12,MUTED);label.setPadding(dp(2),dp(14),0,dp(8));rows.addView(label);
        String[] ids={"all","spotify","youtube","local"};List<View> cards=new ArrayList<>();
        for(String id:ids){LinearLayout tile=horizontal();tile.setGravity(Gravity.CENTER_VERTICAL);tile.setPadding(dp(8),dp(8),dp(8),dp(8));tile.setBackground(round(CARD,8));
            ImageView art=placeholder(id.equals("local")?"music":id.equals("all")?"home":"queue");tile.addView(art,new LinearLayout.LayoutParams(dp(36),dp(36)));
            TextView name=text(getString(sourceLabel(id)),13,TEXT);name.setTypeface(interBold);name.setPadding(dp(10),0,0,0);tile.addView(name);
            tile.setClickable(true);tile.setOnClickListener(v->{source=id;page="songs";drawTabs();showRows();});cards.add(tile);}
        grid(cards,2,dp(56));
    }
    private void albumsPage(){
        pageTitle(R.string.albums);
        LinkedHashMap<String,List<Track>> groups=new LinkedHashMap<>();
        for(Track t:filtered(library.all()))if(!t.album.trim().isEmpty())groups.computeIfAbsent(t.album.trim()+"\u0000"+firstArtist(t),k->new ArrayList<>()).add(t);
        if(groups.isEmpty()){empty(R.string.albums_empty);return;}
        List<View> cards=new ArrayList<>();
        for(var entry:groups.entrySet()){List<Track> tracks=entry.getValue();Track first=tracks.get(0);
            cards.add(card(artwork(first),first.album,firstArtist(first),false,()->openDetail(getString(R.string.album_label),first.album,firstArtist(first),first,"",tracks)));}
        grid(cards,2,0);
    }
    private void artistsPage(){
        pageTitle(R.string.artists);
        TreeMap<String,List<Track>> groups=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(Track t:filtered(library.all())){String a=firstArtist(t);if(!a.isEmpty())groups.computeIfAbsent(a,k->new ArrayList<>()).add(t);}
        if(groups.isEmpty()){empty(R.string.artists_empty);return;}
        List<View> cards=new ArrayList<>();
        for(var entry:groups.entrySet()){List<Track> tracks=entry.getValue();String name=entry.getKey();
            cards.add(card(artwork(tracks.get(0)),name,getString(R.string.song_count,tracks.size()),true,()->openDetail(getString(R.string.artist_label),name,"",tracks.get(0),"",tracks)));}
        grid(cards,3,0);
    }
    private void playlistsPage(){
        pageTitle(R.string.playlists);
        List<JSONObject> lists=playlistObjects();
        if(lists.isEmpty()){String detail=youtube.ready?getSharedPreferences("youtube_library",0).getString("sync_status",getString(R.string.youtube_empty_playlists)):getString(R.string.playlists_empty);
            TextView t=text(detail,13,MUTED);t.setPadding(dp(2),dp(20),dp(2),dp(12));rows.addView(t);
            LinearLayout b=horizontal();b.addView(pill(R.string.accounts,true,this::accounts),new LinearLayout.LayoutParams(-2,dp(38)));rows.addView(b);return;}
        List<View> cards=new ArrayList<>();for(JSONObject p:lists)cards.add(playlistCard(p,0));grid(cards,2,0);
    }
    private List<JSONObject> playlistObjects(){
        List<JSONObject> out=new ArrayList<>();
        for(int i=0;i<playlists.length();i++){JSONObject p=playlists.optJSONObject(i);if(p!=null&&(source.equals("all")||source.equals(p.optString("source"))))out.add(p);}
        return out;
    }
    private View playlistCard(JSONObject p,int width){
        ImageView art=placeholder("queue");String address=p.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);
        String owner=p.optString("owner");String sub=(owner.isEmpty()?"":owner+" · ")+getString(sourceLabel(p.optString("source")));
        return card(art,p.optString("title"),sub,false,()->loadPlaylist(p));
    }
    private static String firstArtist(Track t){String a=t.artist.trim();int comma=a.indexOf(", ");return comma>0?a.substring(0,comma):a;}
    private void openDetail(String kind,String title,String metaPrefix,Track cover,String address,List<Track> tracks){
        if(!page.equals("detail"))returnPage=page;request++;page="detail";detailKind=kind;detailTitle=title;detailMeta=metaPrefix;detailCover=cover;detailArtwork=address;results=new ArrayList<>(tracks);
        searchNotice="";drawTabs();drawActions();showRows();scroll.scrollTo(0,0);
    }
    private void open(String next){request++;page=next;searchNotice="";drawTabs();drawActions();showRows();scroll.scrollTo(0,0);}
    private void goBack(){if(page.equals("detail"))open(returnPage);}

    // ---- Building blocks -----------------------------------------------------------------------
    private LinearLayout strip(){HorizontalScrollView h=new HorizontalScrollView(this);h.setHorizontalScrollBarEnabled(false);LinearLayout s=horizontal();h.addView(s);rows.addView(h);return s;}
    private LinearLayout.LayoutParams cardParams(int width){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(width,-2);lp.rightMargin=dp(12);return lp;}
    /** A cover card: square (or round, for artists) picture with a title and a muted line. */
    private View card(ImageView art,String title,String sub,boolean round,Runnable action){
        LinearLayout box=vertical();box.setPadding(0,0,0,dp(10));
        Square frame=new Square(this);frame.setClipToOutline(true);frame.setBackground(round(MUTED_BG,round?999:8));frame.addView(art,new FrameLayout.LayoutParams(-1,-1));
        art.setBackground(null);box.addView(frame,new LinearLayout.LayoutParams(-1,-2));
        TextView name=text(title,13,TEXT);name.setTypeface(interBold);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,dp(7),0,0);if(round)name.setGravity(Gravity.CENTER);box.addView(name);
        TextView line=text(sub,11,MUTED);line.setSingleLine(true);line.setEllipsize(TextUtils.TruncateAt.END);line.setPadding(0,dp(2),0,0);if(round)line.setGravity(Gravity.CENTER);box.addView(line);
        box.setClickable(true);box.setFocusable(true);box.setBackground(selectable());box.setContentDescription(title);box.setOnClickListener(v->action.run());return box;
    }
    private void grid(List<View> cards,int columns,int height){
        for(int i=0;i<cards.size();i+=columns){
            LinearLayout line=horizontal();line.setPadding(0,dp(4),0,dp(4));
            for(int c=0;c<columns;c++){
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,height==0?-2:height,1);if(c>0)lp.leftMargin=dp(12);
                if(i+c<cards.size())line.addView(cards.get(i+c),lp);else line.addView(new View(this),lp);
            }
            rows.addView(line);
        }
    }
    private ImageView placeholder(String glyph){
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);image.setBackground(round(MUTED_BG,8));image.setClipToOutline(true);
        int resource=switch(glyph){case "heart"->R.drawable.up_heart_filled;case "queue"->R.drawable.up_queue;case "home"->R.drawable.up_home;default->R.drawable.up_music;};
        image.setImageDrawable(tinted(resource,MUTED,28));return image;
    }
    private android.graphics.drawable.Drawable tinted(int resource,int color,int size){var d=getDrawable(resource).mutate();d.setTint(color);d.setBounds(0,0,dp(size),dp(size));return new android.graphics.drawable.InsetDrawable(d,0){@Override public int getIntrinsicWidth(){return dp(size);}@Override public int getIntrinsicHeight(){return dp(size);}};}
    private void empty(int messageId){
        LinearLayout box=vertical();box.setGravity(Gravity.CENTER);box.setPadding(dp(22),dp(40),dp(22),dp(35));
        ImageView symbol=new ImageView(this);symbol.setImageDrawable(tinted(R.drawable.up_music,MUTED,44));box.addView(symbol,new LinearLayout.LayoutParams(dp(44),dp(44)));
        TextView message=text(getString(messageId),14,MUTED);message.setGravity(Gravity.CENTER);message.setPadding(0,dp(18),0,dp(18));box.addView(message);
        rows.addView(box,new LinearLayout.LayoutParams(-1,-2));
    }
    private void trackMenu(Track track){
        List<String> options=new ArrayList<>();options.add(getString(library.favorite(track)?R.string.unfavorite:R.string.favorite));options.add(getString(R.string.add_queue));if(track.source.equals("local"))options.add(getString(R.string.remove));
        new AlertDialog.Builder(this).setTitle(track.title).setItems(options.toArray(new String[0]),(dialog,which)->{
            if(which==0){library.toggleFavorite(track);showRows();updatePlayer();}
            else if(which==1){requestNotificationPermission();PlaybackService.enqueue(this,track);toast(R.string.added_queue);}
            else new AlertDialog.Builder(this).setTitle(R.string.remove).setMessage(R.string.remove_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.remove,(d,w)->{
                List<Track> all=library.read();all.removeIf(t->t.id.equals(track.id));library.save(all);showRows();
            }).show();
        }).show();
    }
    private void play(int index){
        if(index<0||index>=visible.size())return;Track track=visible.get(index);
        // A search result plays on its own with its station after it, as on the desktop.
        if(page.equals("search")){radio(track,visible);return;}
        if(track.source.equals("spotify")&&!account.ready){toast(R.string.login);return;}
        requestNotificationPermission();PlaybackService.play(this,new ArrayList<>(visible),index);
    }

    /** The song, then its station; if no station comes, `fallback` follows it instead. */
    private void radio(Track track,List<Track> fallback){
        if(track.source.equals("spotify")&&!account.ready){toast(R.string.login);return;}
        requestNotificationPermission();
        List<Track> rest=new ArrayList<>();for(Track t:fallback)if(!t.key().equals(track.key())&&(!t.source.equals("spotify")||account.ready))rest.add(t);
        PlaybackService.radio(this,track,rest);
    }

    // ---- Player bar ----------------------------------------------------------------------------
    private void createPlayer(){
        root.addView(rule(BORDER));
        playerPanel=vertical();playerPanel.setPadding(dp(14),dp(10),dp(14),dp(6));playerPanel.setBackgroundColor(BG);
        root.addView(playerPanel,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout info=horizontal();info.setGravity(Gravity.CENTER_VERTICAL);nowCover=artwork(null);info.addView(nowCover,new LinearLayout.LayoutParams(dp(44),dp(44)));nowCover.setOnClickListener(v->openNowPlaying());
        LinearLayout names=vertical();names.setPadding(dp(12),0,dp(6),0);names.setOnClickListener(v->openNowPlaying());
        nowTitle=text(getString(R.string.nothing_playing),14,TEXT);nowTitle.setSingleLine(true);nowTitle.setEllipsize(TextUtils.TruncateAt.END);names.addView(nowTitle);
        nowArtist=text("",12,MUTED);nowArtist.setPadding(0,dp(3),0,0);nowArtist.setSingleLine(true);nowArtist.setEllipsize(TextUtils.TruncateAt.END);names.addView(nowArtist);info.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        nowHeart=icon("heart",R.string.favorite,()->{if(PlaybackService.current!=null){library.toggleFavorite(PlaybackService.current);showRows();updatePlayer();}});info.addView(nowHeart);playerPanel.addView(info);
        LinearLayout seekRow=horizontal();seekRow.setGravity(Gravity.CENTER_VERTICAL);seekRow.setPadding(0,dp(4),0,0);
        timeLeft=text("0:00",11,MUTED);seekRow.addView(timeLeft,new LinearLayout.LayoutParams(dp(40),-2));
        progress=new SeekBar(this);progress.setMax(1000);progress.setProgressTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.up_progress_bar)));progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));progress.setThumbTintList(android.content.res.ColorStateList.valueOf(PRIMARY));
        progress.setContentDescription(getString(R.string.seek));seekRow.addView(progress,new LinearLayout.LayoutParams(0,dp(28),1));
        timeRight=text("0:00",11,MUTED);timeRight.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);seekRow.addView(timeRight,new LinearLayout.LayoutParams(dp(40),-2));playerPanel.addView(seekRow);
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){seeking=true;}public void onStopTrackingTouch(SeekBar bar){PlaybackService.seek(PlaybackService.duration*bar.getProgress()/1000);seeking=false;}public void onProgressChanged(SeekBar bar,int p,boolean user){if(user)timeLeft.setText(clock(PlaybackService.duration*p/1000));}});
        LinearLayout controls=horizontal();controls.setGravity(Gravity.CENTER);
        shuffle=icon("shuffle",R.string.shuffle,()->PlaybackService.command(this,"shuffle"));controls.addView(shuffle);
        controls.addView(icon("previous",R.string.previous,()->PlaybackService.command(this,"previous")));
        toggle=icon("play",R.string.play,()->{requestNotificationPermission();PlaybackService.command(this,"toggle");});toggle.filled=true;
        LinearLayout.LayoutParams big=new LinearLayout.LayoutParams(dp(52),dp(52));big.leftMargin=dp(10);big.rightMargin=dp(10);controls.addView(toggle,big);
        controls.addView(icon("next",R.string.next,()->PlaybackService.command(this,"next")));
        repeat=icon("repeat",R.string.repeat,()->PlaybackService.command(this,"repeat"));controls.addView(repeat);playerPanel.addView(controls);
    }
    private void updatePlayer(){
        if(nowTitle==null)return;
        showVideo();
        Track track=PlaybackService.current;boolean has=track!=null;
        String key=has?track.key():"";if(!key.equals(highlighted)){highlighted=key;if(!visible.isEmpty()){int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));}}
        nowTitle.setText(has?track.title:getString(R.string.nothing_playing));nowArtist.setText(has?track.artist+" · "+getString(sourceLabel(track.source)):"");
        if(has&&!(track.id+"|"+track.artwork).equals(nowCover.getTag(R.id.artwork_key)))Artwork.load(this,nowCover,track,io);
        boolean liked=has&&library.favorite(track);if(nowHeart.active!=liked){nowHeart.active=liked;nowHeart.kind=liked?"heart_filled":"heart";nowHeart.invalidate();}
        String state=PlaybackService.playing||PlaybackService.loading?"pause":"play";
        if(!state.equals(toggle.kind)){toggle.kind=state;toggle.invalidate();}toggle.setContentDescription(getString(state.equals("pause")?R.string.pause:R.string.play));
        // Play with nothing chosen starts the songs played last, as the widget does, so the button stays live.
        toggle.setEnabled(true);toggle.setAlpha(1);
        shuffle.active=PlaybackService.shuffle;shuffle.invalidate();repeat.active=PlaybackService.repeat>0;repeat.single=PlaybackService.repeat==2;repeat.invalidate();
        progress.setEnabled(has&&PlaybackService.duration>0&&!PlaybackService.loading);
        if(!seeking){long duration=PlaybackService.duration;progress.setProgress(duration>0?(int)(PlaybackService.position*1000/duration):0);timeLeft.setText(clock(PlaybackService.position));timeRight.setText(clock(duration));}
        if(nowPlaying!=null&&nowPlaying.isShowing()&&has){
            fullTitle.setText(track.title);fullArtist.setText(track.artist);
            if(!track.key().equals(coverKey)){coverKey=track.key();Artwork.load(this,fullCover,track,io);}
            loadLyrics(track);fullToggle.kind=toggle.kind;fullToggle.setContentDescription(toggle.getContentDescription());fullToggle.invalidate();
            fullProgress.setEnabled(PlaybackService.duration>0&&!PlaybackService.loading);
            if(!seeking){fullProgress.setProgress(PlaybackService.duration>0?(int)(PlaybackService.position*1000/PlaybackService.duration):0);fullTime.setText(getString(R.string.times,clock(PlaybackService.position),clock(PlaybackService.duration)));}
        }
    }
    private ImageView artwork(Track track){
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);image.setBackground(round(MUTED_BG,6));image.setClipToOutline(true);
        image.setImageResource(R.drawable.up_music);image.setImageTintList(android.content.res.ColorStateList.valueOf(MUTED));
        image.setContentDescription(track==null?getString(R.string.now_playing):track.album);
        if(track!=null)Artwork.load(this,image,track,io);return image;
    }
    private void providers(View anchor){
        PopupMenu popup=new PopupMenu(this,anchor);String[] ids={"all","spotify","youtube","local"};int[] labels={R.string.all_sources,R.string.spotify,R.string.youtube,R.string.local};
        for(int i=0;i<ids.length;i++)popup.getMenu().add(0,i,i,labels[i]).setCheckable(true).setChecked(source.equals(ids[i]));
        popup.setOnMenuItemClickListener(item->{selectSource(ids[item.getItemId()]);return true;});popup.show();
    }
    private int sourceLabel(String provider){return switch(provider){case "spotify"->R.string.spotify;case "youtube"->R.string.youtube;case "local"->R.string.local;default->R.string.all_sources;};}

    // ---- Accounts and sync (unchanged behaviour) -------------------------------------------------
    private void accounts(){
        LinearLayout panel=vertical();panel.setPadding(dp(20),dp(12),dp(20),dp(20));ScrollView box=new ScrollView(this);box.addView(panel);
        TextView info=text(getString(R.string.spotify)+" · "+getString(account.status),14,TEXT);panel.addView(info);
        String spotifyStatus=getSharedPreferences("spotify_library",0).getString("sync_status","");if(!spotifyStatus.isEmpty())panel.addView(text(spotifyStatus,12,MUTED));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.accounts).setView(box).setNegativeButton(R.string.done,null).create();
        if(account.ready){
            button(panel,R.string.sync_library,()->{dialog.dismiss();syncSpotify();},true).setEnabled(!spotifyBusy&&!account.busy);
            button(panel,R.string.spotify_relogin,()->{dialog.dismiss();loginSpotify();},false).setEnabled(!spotifyBusy&&!account.busy);
            button(panel,R.string.logout,()->{spotifyRevision++;if(PlaybackService.current!=null&&PlaybackService.current.source.equals("spotify"))PlaybackService.command(this,"stop");account.logout();library.synced("spotify",Collections.emptyList());getSharedPreferences("spotify_library",0).edit().clear().apply();loadPlaylists();dialog.dismiss();showRows();},false);
        }
        else if(account.awaitingAuth)button(panel,R.string.cancel,()->{account.cancelAuthorization(this);dialog.dismiss();},false);
        else button(panel,account.canRetry?R.string.spotify_retry_connect:R.string.spotify_web_login,()->{dialog.dismiss();if(account.canRetry)account.restore();else loginSpotify();},true).setEnabled(!account.busy);
        if(account.canRetry&&!account.busy&&!account.ready)button(panel,R.string.spotify_web_login,()->{dialog.dismiss();loginSpotify();},false);
        TextView yt=text(youtube.ready?getString(R.string.youtube_connected)+" · "+youtube.name():getString(R.string.youtube_disconnected),14,TEXT);yt.setPadding(0,dp(20),0,dp(10));panel.addView(yt);
        String syncStatus=getSharedPreferences("youtube_library",0).getString("sync_status","");if(!syncStatus.isEmpty())panel.addView(text(syncStatus,12,MUTED));
        if(youtube.ready){
            button(panel,R.string.sync_library,()->{dialog.dismiss();syncYouTube();},true).setEnabled(!youtubeBusy);
            button(panel,R.string.youtube_select_account,()->{dialog.dismiss();selectYouTubeAccount();},false).setEnabled(!youtubeBusy);
            button(panel,R.string.youtube_logout,()->{youtubeRevision++;youtube.logout();library.synced("youtube",Collections.emptyList());getSharedPreferences("youtube_library",0).edit().clear().apply();loadPlaylists();CookieManager.getInstance().removeAllCookies(null);dialog.dismiss();showRows();},false);
        }else button(panel,R.string.youtube_login,()->{dialog.dismiss();startActivityForResult(new Intent(this,YouTubeLoginActivity.class),992);},true);
        TextView limitation=text(getString(R.string.youtube_login_limit),12,MUTED);limitation.setPadding(0,dp(10),0,dp(15));panel.addView(limitation);
        button(panel,R.string.copy_sync_diagnostics,()->SyncDiagnostics.copy(this),false);
        button(panel,R.string.import_music,()->{dialog.dismiss();importMusic();},false);
        button(panel,R.string.scan_music,()->{dialog.dismiss();scan();},false);dialog.show();
    }
    private void restoreYouTube(){
        if(youtubeBusy)return;youtubeBusy=true;
        loadPlaylists();
        io.execute(()->{boolean success=false;try{youtube.restore();success=youtube.ready;}catch(Exception e){SyncDiagnostics.record(this,"youtube","restore",SyncDiagnostics.code(e),-1);}boolean restored=success;
            main.post(()->{youtubeBusy=false;if(alive){drawActions();if(restored)syncYouTube();}});
        });
    }
    private void loadPlaylists(){
        playlists=new JSONArray();
        for(String provider:new String[]{"spotify","youtube"})try{JSONArray lists=new JSONArray(getSharedPreferences(provider+"_library",0).getString("playlists","[]"));for(int i=0;i<lists.length();i++)playlists.put(lists.getJSONObject(i));}catch(Exception ignored){}
    }
    private void syncSpotify(){if(spotifyBusy||!account.ready||account.busy)return;spotifyBusy=true;syncProvider(true);}
    private void syncYouTube(){if(youtubeBusy||!youtube.ready)return;youtubeBusy=true;syncProvider(false);}
    private void syncProvider(boolean spotify){
        String provider=spotify?"spotify":"youtube";notice(getString(R.string.syncing_library));
        final int revision=spotify?spotifyRevision:youtubeRevision;
        final int[] remaining={2};final String[] outcome={getString(R.string.youtube_loading_playlists),getString(R.string.youtube_loading_liked)};
        for(int part=0;part<2;part++){final boolean listsPart=part==0;final int slot=part;
            io.execute(()->{JSONArray lists=null;List<Track> songs=null;String failure=null,failureStage="android";
                try{if(listsPart)lists=spotify?SpotifyLibrary.playlists(this):youtube.playlists();else songs=spotify?SpotifyLibrary.liked(this):youtube.liked();}catch(Exception e){failure=SyncDiagnostics.code(e);if(e instanceof NativeBridge.RequestException request)failureStage=request.stage;}
                JSONArray gotLists=lists;List<Track> gotSongs=songs;String failed=failure,stage=failureStage;
                main.post(()->{remaining[0]--;if(remaining[0]==0){if(spotify)spotifyBusy=false;else youtubeBusy=false;}
                    if(!alive||revision!=(spotify?spotifyRevision:youtubeRevision)||!(spotify?account.ready:youtube.ready))return;
                    String code=failed;int count=-1;
                    if(code==null){boolean saved;
                        if(listsPart){count=gotLists.length();saved=getSharedPreferences(provider+"_library",0).edit().putString("playlists",gotLists.toString()).commit();if(saved)loadPlaylists();}
                        else{count=gotSongs.size();saved=library.synced(provider,gotSongs);}
                        if(!saved)code="storage_failed";
                    }
                    SyncDiagnostics.record(this,provider,listsPart?"playlists":"liked",code==null?"ok":code,count,code==null?"complete":stage);
                    outcome[slot]=code==null?getString(listsPart?R.string.youtube_playlists_synced:R.string.youtube_liked_synced,count):getString(R.string.sync_part_failed,getString(listsPart?R.string.playlists:R.string.liked_songs),getString(SyncDiagnostics.message(code)));
                    String status=String.join("\n",outcome);getSharedPreferences(provider+"_library",0).edit().putString("sync_status",status).apply();
                    // Successful syncs stay quiet, like the desktop; only failures stay on screen.
                    searchNotice=status.contains("：已同步")&&!status.contains("；")?"":getString(sourceLabel(provider))+"\n"+status;
                    if(remaining[0]==0||!searchNotice.isEmpty())drawActions();if(!page.equals("detail")&&!page.equals("search"))showRows();
                });
            });
        }
    }
    private void selectYouTubeAccount(){
        if(youtubeBusy)return;youtubeBusy=true;notice(getString(R.string.loading));
        io.execute(()->{try{JSONArray identities=youtube.identities();main.post(()->{youtubeBusy=false;if(!alive)return;drawActions();
            String[] labels=new String[identities.length()];for(int i=0;i<labels.length;i++)labels[i]=identities.optJSONObject(i).optString("name");
            new AlertDialog.Builder(this).setTitle(R.string.youtube_select_account).setItems(labels,(dialog,which)->{
                youtubeBusy=true;youtubeRevision++;io.execute(()->{try{youtube.selectPage(identities.optJSONObject(which).optString("page_id"));main.post(()->{
                    youtubeBusy=false;if(!alive)return;library.synced("youtube",Collections.emptyList());getSharedPreferences("youtube_library",0).edit().clear().apply();loadPlaylists();syncYouTube();
                });}catch(Exception e){SyncDiagnostics.record(this,"youtube","select_channel",SyncDiagnostics.code(e),-1,e instanceof NativeBridge.RequestException r?r.stage:"android");main.post(()->{youtubeBusy=false;if(alive)toast(R.string.youtube_login_failed);});}});
            }).setNegativeButton(R.string.cancel,null).show();
        });}catch(Exception e){main.post(()->{youtubeBusy=false;if(alive){drawActions();toast(R.string.youtube_read_failed);}});}});
    }
    private void loadPlaylist(JSONObject playlist){
        boolean spotify=playlist.optString("source").equals("spotify");
        if(spotify?!account.ready:!youtube.ready){accounts();return;}
        String owner=playlist.optString("owner");
        openDetail(getString(R.string.playlist_label),playlist.optString("title"),(owner.isEmpty()?"":owner+" · ")+getString(sourceLabel(playlist.optString("source"))),null,playlist.optString("artwork"),new ArrayList<>());
        int token=request;notice(getString(R.string.loading));
        io.execute(()->{try{List<Track> tracks=spotify?SpotifyLibrary.playlist(this,playlist.getString("id")):youtube.playlist(playlist.getString("id"));main.post(()->{if(alive&&token==request){results=tracks;drawActions();showRows();}});}
            catch(Exception e){main.post(()->{if(alive&&token==request){searchNotice=getString(R.string.network_error);drawActions();}});}});
    }

    // ---- Sidebar ---------------------------------------------------------------------------------
    private void navigation(){
        Dialog drawer=new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar);LinearLayout menu=vertical();menu.setPadding(dp(12),dp(18),dp(12),dp(18));menu.setBackgroundColor(SIDEBAR);
        LinearLayout logo=horizontal();logo.setGravity(Gravity.CENTER_VERTICAL);logo.setPadding(dp(8),0,0,dp(14));ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.ic_sonora);logo.addView(mark,new LinearLayout.LayoutParams(dp(26),dp(26)));
        TextView title=text("Sonora",17,TEXT);title.setTypeface(interBold);title.setPadding(dp(10),0,0,0);logo.addView(title);menu.addView(logo);
        navItem(menu,"home",R.string.home,"home",drawer);
        navItem(menu,"search",R.string.search,"search",drawer);
        navItem(menu,"history",R.string.history,"history",drawer);
        navLabel(menu,R.string.library);
        navItem(menu,"music",R.string.songs,"songs",drawer);
        navItem(menu,"album",R.string.albums,"albums",drawer);
        navItem(menu,"artist",R.string.artists,"artists",drawer);
        navItem(menu,"queue",R.string.playlists,"playlists",drawer);
        navLabel(menu,R.string.pinned);
        navItem(menu,"heart",R.string.favorites,"favorites",drawer);
        for(JSONObject p:playlistObjects().subList(0,Math.min(6,playlistObjects().size()))){
            LinearLayout row=navRow(menu,p.optString("title"),"queue");row.setOnClickListener(v->{drawer.dismiss();loadPlaylist(p);});}
        View stretch=new View(this);menu.addView(stretch,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout accountsRow=navRow(menu,getString(R.string.accounts),"user");accountsRow.setOnClickListener(v->{drawer.dismiss();accounts();});
        LinearLayout settingsRow=navRow(menu,getString(R.string.settings),"settings");settingsRow.setOnClickListener(v->{drawer.dismiss();new AlertDialog.Builder(this).setTitle(R.string.app_name).setMessage(R.string.about).setPositiveButton(R.string.done,null).show();});
        ScrollView holder=new ScrollView(this);holder.setFillViewport(true);holder.setBackgroundColor(SIDEBAR);holder.addView(menu);
        drawer.setContentView(holder);drawer.show();Window w=drawer.getWindow();w.setBackgroundDrawableResource(android.R.color.transparent);w.setGravity(Gravity.START);w.setLayout(dp(270),-1);
        w.setWindowAnimations(android.R.style.Animation_Translucent);
    }
    private void navLabel(LinearLayout menu,int label){TextView t=text(getString(label),11,MUTED);t.setPadding(dp(10),dp(18),0,dp(6));menu.addView(t);}
    private LinearLayout navRow(LinearLayout menu,String label,String kind){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(10),0,dp(10),0);
        ImageView glyph=new ImageView(this);glyph.setImageDrawable(tinted(glyphResource(kind),TEXT,17));row.addView(glyph,new LinearLayout.LayoutParams(dp(17),dp(17)));
        TextView title=text(label,14,TEXT);title.setPadding(dp(12),0,0,0);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        row.setClickable(true);row.setFocusable(true);row.setBackground(selectable());row.setContentDescription(label);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(40));lp.bottomMargin=dp(2);menu.addView(row,lp);return row;
    }
    private void navItem(LinearLayout menu,String kind,int label,String target,Dialog drawer){
        LinearLayout row=navRow(menu,getString(label),kind);
        if(page.equals(target))row.setBackground(round(ACTIVE,7));
        row.setOnClickListener(v->{drawer.dismiss();open(target);if(target.equals("search")){search.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search,InputMethodManager.SHOW_IMPLICIT);}});
    }
    private void showQueue(){
        List<Track> queue=PlaybackService.queue();if(queue.isEmpty()){toast(R.string.queue_empty);return;}
        String[] labels=new String[queue.size()];int selected=0;for(int i=0;i<queue.size();i++){labels[i]=queue.get(i).title+"\n"+getString(sourceLabel(queue.get(i).source))+" · "+queue.get(i).artist;if(PlaybackService.current!=null&&queue.get(i).key().equals(PlaybackService.current.key()))selected=i;}
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.queue).setSingleChoiceItems(labels,selected,(d,which)->{PlaybackService.play(this,queue,which);d.dismiss();}).setNegativeButton(R.string.done,null).create();dialog.show();
    }
    private void openNowPlaying(){
        Track track=PlaybackService.current;if(track==null)return;
        nowPlaying=new Dialog(this,android.R.style.Theme_Material_NoActionBar);ScrollView box=new ScrollView(this);LinearLayout panel=vertical();panel.setBackgroundColor(BG);panel.setPadding(dp(24),dp(30),dp(24),dp(30));box.addView(panel);box.setBackgroundColor(BG);
        LinearLayout bar=horizontal();bar.setGravity(Gravity.CENTER_VERTICAL);bar.addView(icon("close",R.string.close_video,()->nowPlaying.dismiss()));TextView label=text(getString(R.string.now_playing),13,MUTED);label.setGravity(Gravity.CENTER);bar.addView(label,new LinearLayout.LayoutParams(0,dp(48),1));
        lyricChip=text(getString(R.string.lyrics),13,TEXT);lyricChip.setGravity(Gravity.CENTER);lyricChip.setPadding(dp(14),0,dp(14),0);lyricChip.setOnClickListener(v->{lyricsShown=!lyricsShown;showLyricsMode();});
        bar.addView(lyricChip,new LinearLayout.LayoutParams(-2,dp(34)));bar.addView(icon("queue",R.string.queue,this::showQueue));panel.addView(bar);
        int size=Math.min(dp(360),getResources().getDisplayMetrics().widthPixels-dp(48));
        FrameLayout stage=new FrameLayout(this);fullCover=artwork(track);coverKey=track.key();fullCover.setOnClickListener(v->{lyricsShown=true;showLyricsMode();});stage.addView(fullCover,new FrameLayout.LayoutParams(-1,-1));
        lyricScroll=new ScrollView(this);lyricScroll.setVerticalScrollBarEnabled(false);lyricScroll.setBackground(round(MUTED_BG,6));lyricBox=vertical();lyricBox.setPadding(dp(20),size/2-dp(20),dp(20),size/2);lyricScroll.addView(lyricBox);stage.addView(lyricScroll,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout.LayoutParams artParams=new LinearLayout.LayoutParams(size,size);artParams.gravity=Gravity.CENTER;artParams.setMargins(0,dp(28),0,dp(28));panel.addView(stage,artParams);
        lyricKey="";loadLyrics(track);showLyricsMode();
        fullTitle=text(track.title,24,TEXT);fullTitle.setTypeface(interBold);panel.addView(fullTitle);fullArtist=text(track.artist,15,MUTED);fullArtist.setPadding(0,dp(8),0,dp(20));panel.addView(fullArtist);
        fullProgress=new SeekBar(this);fullProgress.setMax(1000);fullProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.up_progress_bar)));fullProgress.setThumbTintList(android.content.res.ColorStateList.valueOf(PRIMARY));fullProgress.setContentDescription(getString(R.string.seek));panel.addView(fullProgress,new LinearLayout.LayoutParams(-1,dp(48)));
        fullProgress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){seeking=true;}public void onStopTrackingTouch(SeekBar b){PlaybackService.seek(PlaybackService.duration*b.getProgress()/1000);seeking=false;}public void onProgressChanged(SeekBar b,int value,boolean user){}});
        fullTime=text("",12,MUTED);fullTime.setGravity(Gravity.CENTER);panel.addView(fullTime);
        LinearLayout controls=horizontal();controls.setGravity(Gravity.CENTER);controls.setPadding(0,dp(14),0,0);controls.addView(icon("shuffle",R.string.shuffle,()->PlaybackService.command(this,"shuffle")));controls.addView(icon("previous",R.string.previous,()->PlaybackService.command(this,"previous")));
        fullToggle=icon("play",R.string.play,()->PlaybackService.command(this,"toggle"));fullToggle.filled=true;LinearLayout.LayoutParams big=new LinearLayout.LayoutParams(dp(60),dp(60));big.leftMargin=dp(12);big.rightMargin=dp(12);controls.addView(fullToggle,big);
        controls.addView(icon("next",R.string.next,()->PlaybackService.command(this,"next")));controls.addView(icon("repeat",R.string.repeat,()->PlaybackService.command(this,"repeat")));panel.addView(controls);
        nowPlaying.setContentView(box);nowPlaying.show();nowPlaying.getWindow().setLayout(-1,-1);nowPlaying.getWindow().setStatusBarColor(BG);nowPlaying.getWindow().setNavigationBarColor(BG);updatePlayer();
        main.removeCallbacks(lyricTick);main.post(lyricTick);
    }
    private void showLyricsMode(){
        if(fullCover==null)return;
        fullCover.setVisibility(lyricsShown?View.GONE:View.VISIBLE);lyricScroll.setVisibility(lyricsShown?View.VISIBLE:View.GONE);
        lyricChip.setBackground(round(lyricsShown?PRIMARY:MUTED_BG,17));lyricChip.setTextColor(lyricsShown?ON_PRIMARY:TEXT);
        if(lyricsShown){lyricAt=-1;followLyrics();}
    }
    /** The desktop's Spotify lyrics; other sources have none yet. */
    private void loadLyrics(Track track){
        String key=track.key();if(key.equals(lyricKey))return;lyricKey=key;lyricStarts=new long[0];lyricSynced=false;lyricAt=-1;
        if(!track.source.equals("spotify")){lyricMessage(R.string.lyrics_spotify_only);return;}
        lyricMessage(R.string.lyrics_loading);
        String directory=new java.io.File(getNoBackupFilesDir(),"spotify").getAbsolutePath();
        io.execute(()->{
            JSONObject found=null;
            try{found=NativeBridge.INSTANCE.call("spotify_lyrics",new JSONObject().put("id",track.id).put("directory",directory));}
            catch(Exception e){android.util.Log.w("Sonora","lyrics failed: "+e.getMessage());}
            JSONObject result=found;
            main.post(()->{if(!alive||!key.equals(lyricKey)||lyricBox==null)return;showLyricLines(result);});
        });
    }
    private void lyricMessage(int message){
        if(lyricBox==null)return;lyricBox.removeAllViews();lyricStarts=new long[0];
        TextView note=text(getString(message),16,MUTED);note.setGravity(Gravity.CENTER);lyricBox.addView(note,new LinearLayout.LayoutParams(-1,-2));
    }
    private void showLyricLines(JSONObject result){
        JSONArray lines=result==null?null:result.optJSONArray("lines");
        if(result==null){lyricMessage(R.string.lyrics_failed);return;}
        if(lines==null||lines.length()==0){lyricMessage(R.string.no_lyrics);return;}
        lyricBox.removeAllViews();lyricSynced=result.optBoolean("synced");lyricStarts=new long[lines.length()];lyricAt=-1;
        for(int i=0;i<lines.length();i++){
            JSONObject line=lines.optJSONObject(i);long start=line.optLong("start");lyricStarts[i]=start;
            TextView row=text(line.optString("text"),20,lyricSynced?MUTED:TEXT);row.setTypeface(interBold);row.setLineSpacing(0,1.15f);row.setPadding(0,dp(9),0,dp(9));
            // A timed line plays from its start when tapped, as on the desktop.
            if(lyricSynced)row.setOnClickListener(v->{PlaybackService.seek(start);lastPosition=start;lastPositionAt=SystemClock.elapsedRealtime();});
            lyricBox.addView(row,new LinearLayout.LayoutParams(-1,-2));
        }
        followLyrics();
    }
    /** Lights the line being sung and keeps it in the middle; between status updates the time runs on. */
    private void followLyrics(){
        if(lyricBox==null||!lyricSynced||lyricStarts.length==0||lyricBox.getChildCount()!=lyricStarts.length)return;
        long now=SystemClock.elapsedRealtime(),reported=PlaybackService.position;
        if(reported!=lastPosition){lastPosition=reported;lastPositionAt=now;}
        long at=lastPosition+(PlaybackService.playing&&!PlaybackService.loading?Math.min(now-lastPositionAt,3000):0);
        int line=-1;for(int i=0;i<lyricStarts.length;i++){if(lyricStarts[i]<=at+150)line=i;else break;}
        if(line==lyricAt)return;
        if(lyricAt>=0&&lyricAt<lyricBox.getChildCount())((TextView)lyricBox.getChildAt(lyricAt)).setTextColor(MUTED);
        lyricAt=line;if(line<0){lyricScroll.smoothScrollTo(0,0);return;}
        TextView row=(TextView)lyricBox.getChildAt(line);row.setTextColor(TEXT);
        if(lyricsShown)lyricScroll.post(()->lyricScroll.smoothScrollTo(0,Math.max(0,row.getTop()+row.getHeight()/2-lyricScroll.getHeight()/2)));
    }
    private void importMusic(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,IMPORT);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==SpotifyAccount.AUTH_REQUEST){if(result==RESULT_OK){spotifyRevision++;spotifyWasReady=false;}return;}
        if(code==992){if(result==RESULT_OK)restoreYouTube();return;}
        if(code!=IMPORT||result!=RESULT_OK||data==null)return;
        List<Uri> uris=new ArrayList<>();if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());else if(data.getData()!=null)uris.add(data.getData());
        List<Uri> permitted=new ArrayList<>();
        for(Uri uri:uris)try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);permitted.add(uri);}catch(SecurityException e){toast(R.string.import_failed);}
        io.execute(()->{
            List<Track> added=new ArrayList<>();for(Uri uri:permitted)try{added.add(library.document(uri));}catch(Exception ignored){}
            library.add(added);main.post(()->{if(!alive)return;afterImport();Toast.makeText(this,getString(added.isEmpty()?R.string.import_failed:R.string.imported,added.size()),Toast.LENGTH_SHORT).show();});
        });
    }
    private void scan(){
        String permission=Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_AUDIO:Manifest.permission.READ_EXTERNAL_STORAGE;
        if(checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{permission},PERMISSION);return;}
        notice(getString(R.string.loading));io.execute(()->{
            try{List<Track> added=library.scan();library.add(added);main.post(()->{if(alive){afterImport();Toast.makeText(this,getString(R.string.imported,added.size()),Toast.LENGTH_SHORT).show();}});}
            catch(Exception e){main.post(()->{if(alive){drawActions();toast(R.string.permission_denied);}});}
        });
    }
    private void afterImport(){searchNotice="";source="all";drawActions();open("songs");}
    private void requestNotificationPermission(){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},12);}
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){super.onRequestPermissionsResult(code,permissions,grants);if(code==PERMISSION){if(grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED)scan();else toast(R.string.permission_denied);}}
    /** Shows the service's YouTube player page while a YouTube song plays; the page itself lives in the service. */
    private void showVideo(){
        if(videoPanel==null)return;
        android.view.View page=PlaybackService.playerView();Track track=PlaybackService.current;
        if(page==null||track==null||!track.source.equals("youtube")){
            if(videoPanel.getVisibility()!=View.GONE)videoPanel.setVisibility(View.GONE);
            return;
        }
        if(videoTitle==null){
            LinearLayout heading=horizontal();heading.setGravity(Gravity.CENTER_VERTICAL);videoTitle=text("",13,TEXT);videoTitle.setMaxLines(1);videoTitle.setEllipsize(TextUtils.TruncateAt.END);heading.addView(videoTitle,new LinearLayout.LayoutParams(0,dp(40),1));heading.addView(icon("close",R.string.stop,()->PlaybackService.command(this,"stop")));videoPanel.addView(heading,0);
        }
        if(!track.title.contentEquals(videoTitle.getText()))videoTitle.setText(track.title);
        if(page.getParent()!=videoPanel){
            if(page.getParent() instanceof android.view.ViewGroup parent)parent.removeView(page);
            int height=Math.round((getResources().getDisplayMetrics().widthPixels-dp(32))*9f/16f);
            page.setBackground(round(Color.BLACK,8));page.setClipToOutline(true);
            videoPanel.addView(page,new LinearLayout.LayoutParams(-1,height));
        }
        if(videoPanel.getVisibility()!=View.VISIBLE)videoPanel.setVisibility(View.VISIBLE);
    }
    /** Gives the page back to the service when Sonora's window goes, so it plays on without it. */
    private void releaseVideo(){
        if(videoPanel==null)return;
        for(int i=videoPanel.getChildCount()-1;i>=0;i--)if(videoPanel.getChildAt(i) instanceof PlayerWebView)videoPanel.removeViewAt(i);
    }
    private void loginSpotify(){account.login(this);}
    @Override public void changed(){if(alive){drawActions();if(account.ready&&!spotifyWasReady){spotifyWasReady=true;syncSpotify();}else if(!account.ready)spotifyWasReady=false;}}
    @Override public void error(int message){if(alive)toast(message);}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);handleIntent(intent);}
    private void handleIntent(Intent intent){if(intent!=null&&intent.getData()!=null){String id=spotifyId(intent.getData().toString());if(id!=null){source="all";search.setText(intent.getData().toString());open("search");}}}
    @Override protected void onResume(){super.onResume();foreground=true;if(spotifyRetry!=null&&!spotifyRetry.isEmpty()){List<Track> again=spotifyRetry;int at=spotifyRetryIndex;spotifyRetry=null;main.postDelayed(()->{if(alive)PlaybackService.play(this,again,at);},2500);}PlaybackService.playerAway(false);if(account!=null)account.attach(this);updatePlayer();}
    @Override protected void onPause(){foreground=false;PlaybackService.playerAway(true);super.onPause();}
    // Back only moves between pages or leaves the window; the song plays on, as the service owns the player.
    @Override public void onBackPressed(){if(page.equals("detail")){goBack();return;}if(!page.equals("home")){open("home");return;}super.onBackPressed();}
    @Override protected void onDestroy(){PlaybackService.playerAway(true);releaseVideo();alive=false;request++;account.detach(this);unregisterReceiver(updates);main.removeCallbacksAndMessages(null);io.shutdown();super.onDestroy();}
    private void toast(int message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setTypeface(inter);v.setGravity(Gravity.CENTER_VERTICAL);v.setIncludeFontPadding(false);return v;}
    private LinearLayout vertical(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private LinearLayout horizontal(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.HORIZONTAL);return v;}
    private View rule(int color){View v=new View(this);v.setBackgroundColor(color);v.setLayoutParams(new LinearLayout.LayoutParams(-1,Math.max(1,dp(0.7f))));return v;}
    private GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private android.graphics.drawable.Drawable selectable(){android.util.TypedValue value=new android.util.TypedValue();getTheme().resolveAttribute(android.R.attr.selectableItemBackground,value,true);return getDrawable(value.resourceId);}
    /** The desktop's buttons: a dark pill for the main action, a light outlined pill otherwise. */
    private TextView pill(int label,boolean primary,Runnable action){
        TextView b=text(getString(label),13,primary?ON_PRIMARY:TEXT);b.setTypeface(interBold);b.setGravity(Gravity.CENTER);b.setPadding(dp(16),0,dp(16),0);
        GradientDrawable shape=round(primary?PRIMARY:CARD,999);if(!primary)shape.setStroke(dp(1),BORDER);b.setBackground(shape);
        b.setClickable(true);b.setFocusable(true);b.setOnClickListener(v->action.run());return b;
    }
    private TextView button(LinearLayout parent,int label,Runnable action,boolean primary){TextView b=pill(label,primary,action);b.setTextSize(12);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(40));lp.topMargin=dp(8);parent.addView(b,lp);return b;}
    private Glyph icon(String kind,int label,Runnable action){Glyph v=new Glyph(kind);v.setContentDescription(getString(label));v.setClickable(true);v.setFocusable(true);v.setBackground(selectable());v.setOnClickListener(w->action.run());v.setLayoutParams(new LinearLayout.LayoutParams(dp(44),dp(44)));return v;}
    private static String clock(long ms){long seconds=Math.max(0,ms/1000);return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);}
    private static int glyphResource(String key){return switch(key){case "play"->R.drawable.up_play;case "pause"->R.drawable.up_pause;case "previous"->R.drawable.up_previous;case "next"->R.drawable.up_next;case "shuffle"->R.drawable.up_shuffle;case "repeat"->R.drawable.up_repeat;case "repeat_one"->R.drawable.up_repeat_one;case "search"->R.drawable.up_search;case "close"->R.drawable.up_close;case "menu"->R.drawable.up_menu;case "queue"->R.drawable.up_queue;case "user"->R.drawable.up_user;case "heart"->R.drawable.up_heart;case "heart_filled"->R.drawable.up_heart_filled;case "home"->R.drawable.up_home;case "history"->R.drawable.up_history;case "music"->R.drawable.up_music;case "album"->R.drawable.up_album;case "artist"->R.drawable.up_artist;case "sidebar"->R.drawable.up_sidebar;case "back"->R.drawable.up_back;case "forward"->R.drawable.up_forward;case "more"->R.drawable.up_more;default->R.drawable.up_settings;};}
    /** A frame as tall as it is wide, for cover cards. */
    private static final class Square extends FrameLayout{Square(Context c){super(c);}@Override protected void onMeasure(int w,int h){super.onMeasure(w,w);}}
    /** Consistent scalable vector controls, with touch targets and announced button names. */
    private final class Glyph extends View {
        String kind;boolean active=false,single=false,filled=false;String rendered="";android.graphics.drawable.Drawable drawable;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(String kind){super(MainActivity.this);this.kind=kind;}
        @Override public CharSequence getAccessibilityClassName(){return "android.widget.Button";}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);String key=single&&kind.equals("repeat")?"repeat_one":kind;
            if(!rendered.equals(key)){drawable=getDrawable(glyphResource(key)).mutate();rendered=key;}
            int size=dp(filled?22:20),left=(getWidth()-size)/2,top=(getHeight()-size)/2;
            if(filled){paint.setColor(PRIMARY);float r=Math.min(getWidth(),getHeight())/2f;c.drawCircle(getWidth()/2f,getHeight()/2f,r,paint);drawable.setTint(ON_PRIMARY);}
            else drawable.setTint(active||kind.equals("play")||kind.equals("pause")||kind.equals("sidebar")||kind.equals("back")||kind.equals("heart_filled")?TEXT:MUTED);
            drawable.setBounds(left,top,left+size,top+size);drawable.draw(c);
            if(active&&!filled&&(kind.equals("shuffle")||kind.equals("repeat"))){paint.setColor(TEXT);c.drawCircle(getWidth()/2f,top+size+dp(4),dp(2),paint);}
        }
    }
}
