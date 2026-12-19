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
    private int BG,CARD,TEXT,MUTED,PRIMARY,ON_PRIMARY,BORDER,ACTIVE,SIDEBAR,ROW_ACTIVE,ROW_BORDER,MUTED_BG,PROGRESS;
    /** Whether the chosen theme has a light background, which decides the system bars and the dialogs. */
    private boolean lightTheme;
    private Map<String,Integer> palette=new HashMap<>();
    private Typeface inter,interBold;
    private static final int IMPORT=10,PERMISSION=11,IMPORT_FOLDER=13,DELETE_FILE=14,RETAG=15,EXPORT_M3U=16,IMPORT_M3U=17,AVATAR=18;
    private final ExecutorService io=Executors.newFixedThreadPool(3);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Track> visible=new ArrayList<>();
    private List<Track> results=new ArrayList<>();
    private String source="all";
    /** home, search, history, songs, favorites, albums, artists, playlists or detail. */
    private String page="home",returnPage="home";
    private String detailKind="",detailTitle="",detailMeta="",detailArtwork="";
    /** The playlist the detail page shows, when it shows one, so a song in it can be taken out of it. */
    private JSONObject shownList;
    /** The albums the detail page shows above its songs, when it is an artist's page. */
    private JSONArray detailAlbums=new JSONArray();
    private Track detailCover;
    private boolean seeking=false,alive=true;
    private String highlighted="";
    /** The song rows on the page, each as its song's key, the row, its number and its title: what marks the one playing. */
    private final List<Object[]> songRows=new ArrayList<>();
    private int request=0;
    private Library library;
    private SpotifyAccount account;
    private YouTubeAccount youtube;
    private boolean youtubeBusy=false,foreground=false;
    private boolean spotifyBusy=false,spotifyWasReady=false;
    private int spotifyRevision=0,youtubeRevision=0;
    private String searchNotice="";
    private JSONArray playlists=new JSONArray();
    private FrameLayout frame;
    private LinearLayout root,rows,videoPanel,playerPanel,searchBox;
    private ScrollView scroll;
    private EditText search;
    private TextView subtitle,nowTitle,nowArtist,timeLeft,timeRight,videoTitle,providerLabel;
    private ImageView nowCover;
    private Glyph back,nowHeart;
    /** The full screen player opened over the upright window, or null. */
    private Dialog nowPlaying;
    // Now playing: the cover, or the song's lyrics in its place.
    private ScrollView lyricScroll;private LinearLayout lyricBox;
    private String lyricKey="";private long[] lyricStarts=new long[0];private boolean lyricSynced;private int lyricAt=-1;
    private long lastPosition=-1,lastPositionAt;
    private final Runnable lyricTick=new Runnable(){@Override public void run(){
        if(wide==null)return;followLyrics();boolean rolling=rollLyrics();
        // A line that fills as its words are sung is drawn often enough to run smoothly, and so are lyrics that roll
        // with the song; any other only when the line changes.
        boolean filling=lyricWords!=null&&lyricAt>=0&&lyricAt<lyricWords.length&&lyricWords[lyricAt]!=null&&nowPlays();
        // So are the dots of a break, which move all through it.
        long delay=lyricBreak>=0&&nowPlays()?16:filling||rolling?33:250;
        // A break about to start is caught as it does, so its dots spring in from the first frame.
        int next=lyricAt+1;
        if(delay>16&&nowPlays()&&next>=0&&next<lyricBreakFrom.length&&lyricBreakFrom[next]>=0){long until=lyricBreakFrom[next]-lyricNow;if(until>=0&&until<delay)delay=Math.max(16,until);}
        main.postDelayed(this,delay);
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
        applyPalette();
        inter=getResources().getFont(R.font.inter_regular);interBold=getResources().getFont(R.font.inter_semibold);
        library=new Library(this);warmLibrary();account=SpotifyAccount.get(this);youtube=new YouTubeAccount(this);
        // The window holds the library layout, with the full screen player laid over it sideways; the layout stays
        // attached underneath, so the YouTube page in it keeps playing.
        frame=new FrameLayout(this);setContentView(frame);
        // The page to open on: home, or where Sonora was left, as the desktop's start setting chooses.
        if(getSharedPreferences("view",0).getString("start_page","home").equals("last"))page=getSharedPreferences("view",0).getString("last_page","home");
        buildLayout();
        selectSource(source);account.attach(this);account.restore();
        registerUpdates();
        handleIntent(getIntent());
        // A reminder of the Soloist build's last days that is due, and the alarm for the next: here too, as the phone
        // forgets alarms. With Sonora's notifications turned off it is shown on the screen instead.
        io.execute(()->{String due=SoloistReminder.opened(this);if(due!=null)main.post(()->{if(alive)Toast.makeText(this,due,Toast.LENGTH_LONG).show();});});
        restoreYouTube();
        checkUpdate(false);
        if(landscape)systemBars(false);
        offerDesktop();
    }
    /** Whether the window is laid out sideways, as the desktop's library: sidebar, page, queue and a bar below. */
    private boolean landscape;
    private ScrollView sideScroll,sideQueueScroll;
    private LinearLayout sideMenu,sideQueue,queuePanel,pageColumn;
    private Glyph barQueue;
    private String sideDrawn="",sideQueueDrawn="";
    private static final int SIDE_WIDTH=190,QUEUE_WIDTH=250;
    private boolean sideOpen(){return getSharedPreferences("view",0).getBoolean("side_open",true);}
    private boolean queueOpen(){return getSharedPreferences("view",0).getBoolean("queue_open",true);}
    /** Builds the window for the way the phone is held; the search text carries over. */
    private void buildLayout(){
        landscape=getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        String typed=search==null?"":search.getText().toString();
        releaseVideo();videoTitle=null;sideDrawn="";sideQueueDrawn="";sideMenu=null;sideQueue=null;queuePanel=null;barQueue=null;
        if(root!=null)frame.removeView(root);
        root=vertical();root.setBackgroundColor(BG);frame.addView(root,0,new FrameLayout.LayoutParams(-1,-1));
        root.setOnApplyWindowInsetsListener((view,insets)->{
            if(Build.VERSION.SDK_INT>=30){
                var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
                root.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            }else root.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;
        });
        // Title bar: sidebar toggle and back on the left, the source filter, account and queue on the right.
        LinearLayout header=horizontal();header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(6),0,dp(6),0);
        // Sideways the sidebar and queue buttons fold their panels away, as on the desktop; upright they open a drawer and a list.
        header.addView(icon("sidebar",R.string.open_sidebar,()->{if(landscape)toggleSide();else navigation();}));
        back=icon("back",R.string.back,this::goBack);header.addView(back);
        View stretch=new View(this);header.addView(stretch,new LinearLayout.LayoutParams(0,1,1));
        providerLabel=text("",13,MUTED);providerLabel.setPadding(dp(10),0,dp(10),0);providerLabel.setBackground(round(CARD,14));providerLabel.setOnClickListener(this::providers);providerLabel.setClickable(true);providerLabel.setFocusable(true);
        LinearLayout.LayoutParams chip=new LinearLayout.LayoutParams(-2,dp(30));chip.rightMargin=dp(4);
        if(landscape)header.addView(icon("search",R.string.search,this::openSearch));
        Glyph user=icon("user",R.string.accounts,()->{});user.setOnClickListener(this::accountMenu);header.addView(user);userIcon=user;user.picture=avatar();
        header.addView(icon("queue",R.string.queue,()->{if(landscape)toggleQueue();else showQueue();}));root.addView(header,new LinearLayout.LayoutParams(-1,dp(landscape?44:52)));
        root.addView(rule(BORDER));
        subtitle=text("",12,MUTED);subtitle.setPadding(dp(18),dp(8),dp(18),dp(8));subtitle.setBackgroundColor(CARD);subtitle.setVisibility(View.GONE);
        videoPanel=vertical();videoPanel.setVisibility(View.GONE);videoPanel.setPadding(dp(16),dp(8),dp(16),dp(8));
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        scroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{View inside=scroll.getChildAt(0);if(more!=null&&inside!=null&&inside.getHeight()-y-scroll.getHeight()<scroll.getHeight()*2)more.run();if(tableWindow!=null)tableWindow.run();});
        rows=vertical();rows.setPadding(dp(16),dp(4),dp(16),dp(24));scroll.addView(rows);
        refresh=new PullRefresh(this);refresh.setColorSchemeColors(PRIMARY);refresh.setProgressBackgroundColorSchemeColor(CARD);refresh.setOnRefreshListener(this::refreshPage);
        refresh.addView(scroll,new ViewGroup.LayoutParams(-1,-1));
        if(!landscape){
            root.addView(subtitle);root.addView(videoPanel);root.addView(refresh,new LinearLayout.LayoutParams(-1,0,1));
            createSearchBox();createPlayer();
        }else{
            LinearLayout body=horizontal();root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
            sideMenu=vertical();sideMenu.setPadding(dp(8),dp(8),dp(8),dp(12));
            sideScroll=new ScrollView(this);sideScroll.setFillViewport(true);sideScroll.setBackgroundColor(SIDEBAR);sideScroll.setVerticalScrollBarEnabled(false);sideScroll.addView(sideMenu);
            body.addView(sideScroll,new LinearLayout.LayoutParams(dp(SIDE_WIDTH),-1));
            pageColumn=vertical();pageColumn.addView(subtitle);pageColumn.addView(refresh,new LinearLayout.LayoutParams(-1,0,1));
            body.addView(pageColumn,new LinearLayout.LayoutParams(0,-1,1));
            // The queue panel: what plays now and next, with the YouTube picture on top while a video plays.
            queuePanel=vertical();queuePanel.setBackgroundColor(BG);
            View edge=new View(this);edge.setBackgroundColor(BORDER);
            LinearLayout queueBox=horizontal();queueBox.addView(edge,new LinearLayout.LayoutParams(Math.max(1,dp(0.7f)),-1));queueBox.addView(queuePanel,new LinearLayout.LayoutParams(0,-1,1));
            TextView heading=text(getString(R.string.queue),15,TEXT);heading.setTypeface(interBold);heading.setPadding(dp(16),dp(12),dp(16),dp(4));queuePanel.addView(heading);
            videoPanel.setPadding(dp(12),0,dp(12),dp(4));
            sideQueue=vertical();sideQueue.setPadding(dp(4),0,dp(4),dp(16));
            sideQueueScroll=new ScrollView(this);sideQueueScroll.setVerticalScrollBarEnabled(false);sideQueueScroll.addView(sideQueue);
            queuePanel.addView(sideQueueScroll,new LinearLayout.LayoutParams(-1,0,1));
            body.addView(queueBox,new LinearLayout.LayoutParams(dp(QUEUE_WIDTH),-1));
            sideScroll.setVisibility(sideOpen()?View.VISIBLE:View.GONE);queueBox.setVisibility(queueOpen()?View.VISIBLE:View.GONE);
            placeVideo();
            createSearchBox();createBar();
        }
        search.setText(typed);
    }
    private void toggleSide(){getSharedPreferences("view",0).edit().putBoolean("side_open",!sideOpen()).apply();if(sideScroll!=null)sideScroll.setVisibility(sideOpen()?View.VISIBLE:View.GONE);showRows();}
    private void toggleQueue(){
        getSharedPreferences("view",0).edit().putBoolean("queue_open",!queueOpen()).apply();
        if(queuePanel!=null){((View)queuePanel.getParent()).setVisibility(queueOpen()?View.VISIBLE:View.GONE);placeVideo();showRows();updatePlayer();}
    }
    /** Sideways the YouTube picture sits atop the queue panel, or atop the page while that panel is folded away. */
    private void placeVideo(){
        if(queuePanel==null)return;ViewGroup target=queueOpen()?queuePanel:pageColumn;
        if(videoPanel.getParent()==target)return;
        if(videoPanel.getParent() instanceof ViewGroup parent)parent.removeView(videoPanel);
        target.addView(videoPanel,1);
        if(videoPanel.getChildCount()>0){releaseVideo();showVideo();}
    }
    private void openSearch(){open("search");search.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search,InputMethodManager.SHOW_IMPLICIT);}
    /** The desktop's player bar: the song on the left, the controls and progress in the middle, then the lyrics,
     *  the queue panel and the full screen player on the right. */
    private void createBar(){
        root.addView(rule(BORDER));
        playerPanel=horizontal();playerPanel.setGravity(Gravity.CENTER_VERTICAL);playerPanel.setPadding(dp(12),dp(6),dp(4),dp(6));playerPanel.setBackgroundColor(BG);
        root.addView(playerPanel,new LinearLayout.LayoutParams(-1,dp(70)));
        LinearLayout info=horizontal();info.setGravity(Gravity.CENTER_VERTICAL);
        nowCover=artwork(null);info.addView(nowCover,new LinearLayout.LayoutParams(dp(48),dp(48)));nowCover.setOnClickListener(v->openNowPlaying());
        LinearLayout names=vertical();names.setPadding(dp(10),0,dp(4),0);names.setOnClickListener(v->openNowPlaying());
        nowTitle=text(getString(R.string.nothing_playing),14,TEXT);nowTitle.setSingleLine(true);nowTitle.setEllipsize(TextUtils.TruncateAt.END);names.addView(nowTitle);
        nowArtist=text("",12,MUTED);nowArtist.setPadding(0,dp(3),0,0);nowArtist.setSingleLine(true);nowArtist.setEllipsize(TextUtils.TruncateAt.END);names.addView(nowArtist);
        info.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        nowHeart=icon("heart",R.string.favorite,this::toggleFavoriteNow);info.addView(nowHeart,new LinearLayout.LayoutParams(dp(38),dp(38)));
        playerPanel.addView(info,new LinearLayout.LayoutParams(0,-1,1));
        LinearLayout middle=vertical();middle.setGravity(Gravity.CENTER);
        LinearLayout controls=horizontal();controls.setGravity(Gravity.CENTER);
        shuffle=icon("shuffle",R.string.shuffle,()->control("shuffle"));controls.addView(shuffle,new LinearLayout.LayoutParams(dp(40),dp(32)));
        controls.addView(icon("previous",R.string.previous,()->control("previous")),new LinearLayout.LayoutParams(dp(40),dp(32)));
        toggle=icon("play",R.string.play,()->{requestNotificationPermission();control("toggle");});toggle.filled=true;
        LinearLayout.LayoutParams big=new LinearLayout.LayoutParams(dp(34),dp(34));big.leftMargin=dp(6);big.rightMargin=dp(6);controls.addView(toggle,big);
        controls.addView(icon("next",R.string.next,()->control("next")),new LinearLayout.LayoutParams(dp(40),dp(32)));
        repeat=icon("repeat",R.string.repeat,()->control("repeat"));controls.addView(repeat,new LinearLayout.LayoutParams(dp(40),dp(32)));
        middle.addView(controls);
        LinearLayout seekRow=horizontal();seekRow.setGravity(Gravity.CENTER_VERTICAL);
        timeLeft=text("0:00",11,MUTED);timeLeft.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);seekRow.addView(timeLeft,new LinearLayout.LayoutParams(dp(36),-2));
        progress=seekBar(timeLeft);seekRow.addView(progress,new LinearLayout.LayoutParams(0,dp(22),1));
        timeRight=text("0:00",11,MUTED);seekRow.addView(timeRight,new LinearLayout.LayoutParams(dp(36),-2));
        middle.addView(seekRow,new LinearLayout.LayoutParams(-1,-2));
        playerPanel.addView(middle,new LinearLayout.LayoutParams(dp(330),-1));
        LinearLayout tools=horizontal();tools.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
        barDevice=icon("monitor",R.string.playback_device,()->deviceMenu(barDevice));tools.addView(barDevice,new LinearLayout.LayoutParams(dp(38),dp(38)));
        tools.addView(icon("lyrics",R.string.lyrics,()->{getSharedPreferences("view",0).edit().putString("wide_mode","lyrics").apply();openNowPlaying();}),new LinearLayout.LayoutParams(dp(38),dp(38)));
        barQueue=icon("queue",R.string.queue,this::toggleQueue);tools.addView(barQueue,new LinearLayout.LayoutParams(dp(38),dp(38)));
        tools.addView(icon("maximize",R.string.full_screen,this::openNowPlaying),new LinearLayout.LayoutParams(dp(38),dp(38)));
        playerPanel.addView(tools,new LinearLayout.LayoutParams(0,-1,1));
    }
    private SeekBar seekBar(TextView elapsed){
        SeekBar bar=new SeekBar(this);bar.setMax(1000);bar.setProgressTintList(android.content.res.ColorStateList.valueOf(PROGRESS));bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));bar.setThumbTintList(android.content.res.ColorStateList.valueOf(PRIMARY));
        bar.setContentDescription(getString(R.string.seek));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){seeking=true;}public void onStopTrackingTouch(SeekBar b){seekNow(nowDuration()*b.getProgress()/1000);seeking=false;}public void onProgressChanged(SeekBar b,int p,boolean user){if(user)elapsed.setText(clock(nowDuration()*p/1000));}});
        return bar;
    }
    /** Whether a source has anything to show: a service only while it is signed in. */
    private boolean signedIn(String id){return id.equals("spotify")?account.ready:id.equals("youtube")?youtube.ready:!MediaServer.is(id)||MediaServer.ready(this,id);}
    private void selectSource(String next){source=next;drawTabs();showRows();updatePlayer();}
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerUpdates(){
        if(Build.VERSION.SDK_INT>=33)registerReceiver(updates,new IntentFilter(PlaybackService.UPDATE),Context.RECEIVER_NOT_EXPORTED);
        // Old Android has no NOT_EXPORTED flag; a signature permission limits senders to this app.
        else registerReceiver(updates,new IntentFilter(PlaybackService.UPDATE),getPackageName()+".INTERNAL",main);
    }
    private void drawTabs(){
        providerLabel.setText(getString(sourceLabel(source))+"  ▾");
        back.setVisibility(page.equals("detail")||page.equals("accounts")||page.equals("scrobbling")?View.VISIBLE:View.GONE);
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
        // An emptied box goes back to what the page shows before a search: the sources, and YouTube Music's moods and genres.
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count){}
            @Override public void afterTextChanged(android.text.Editable text){
                if(text.length()>0||!page.equals("search")||results.isEmpty())return;
                boolean typing=search.hasFocus();request++;results=new ArrayList<>();searchNotice="";drawActions();showRows();
                if(typing){search.requestFocus();((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search,InputMethodManager.SHOW_IMPLICIT);}
            }
        });
        searchBox.addView(search,new LinearLayout.LayoutParams(0,dp(44),1));
        TextView go=pill(R.string.search,false,this::search);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(44));lp.leftMargin=dp(8);searchBox.addView(go,lp);
    }
    private void search(){
        String query=search.getText().toString().trim();if(query.isEmpty())return;
        page="search";drawTabs();
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);search.clearFocus();
        int token=++request;results=new ArrayList<>();searchNotice="";
        // Only the services that are signed in are searched; the phone's own songs always are.
        List<String> searched=new ArrayList<>(List.of("local"));if(account.ready)searched.add("spotify");if(youtube.ready)searched.add("youtube");
        // Deezer and Apple Music are searched in their catalogs, as the desktop searches them.
        for(String kind:MediaServer.KINDS)if(WebAccount.is(kind)&&MediaServer.ready(this,kind))searched.add(kind);
        final int[] remaining={searched.size()};
        if(!account.ready&&!youtube.ready)searchNotice=getString(R.string.search_signed_out);else if(!account.ready)searchNotice=getString(R.string.search_spotify_skipped);else if(!youtube.ready)searchNotice=getString(R.string.search_youtube_skipped);
        drawActions();showRows();notice(join(searchNotice,getString(R.string.searching)));
        for(String provider:searched)io.execute(()->{
            List<Track> found=new ArrayList<>();boolean failed=false;
            try{
                if(provider.equals("local")){
                    String term=query.toLowerCase(Locale.ROOT);for(Track track:library.all())if((track.source.equals("local")||(MediaServer.is(track.source)&&!WebAccount.is(track.source)))&&(track.title+" "+track.artist+" "+track.album).toLowerCase(Locale.ROOT).contains(term))found.add(track);
                }else if(provider.equals("applemusic")&&WebMusic.link(query)!=null)found=WebMusic.linked(this,WebMusic.link(query));
                else if(WebAccount.is(provider))found=WebMusic.search(this,provider,query);
                else if(provider.equals("youtube"))found=YouTubeSearch.videoId(query)!=null?YouTubeSearch.search(query):youtube.search(query);
                else{String id=spotifyId(query);if(id!=null)found.add(new Track(id,getString(R.string.spotify),"","","spotify",0));
                    else found.addAll(SpotifyWeb.search(this,query));}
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
    private List<Track> filtered(List<Track> tracks){List<Track> out=new ArrayList<>();for(Track t:tracks)if((source.equals("all")||source.equals(t.source))&&signedIn(t.source))out.add(t);return out;}

    // ---- Pages ---------------------------------------------------------------------------------
    /** Whether each account was signed in when the page was last drawn. */
    private boolean drawnSpotify,drawnYouTube;
    private PullRefresh refresh;
    /** The page pulled down: what it shows is read again from where it came, and the mark turns until that is done. */
    private void refreshPage(){
        long began=System.currentTimeMillis();android.util.Log.i("Sonora","page "+page+" pulled down, read again");
        switch(page){
            case "home"->{
                // Each service's own home page is asked for again the next time the page is drawn, which is now.
                homeAgain.addAll(Arrays.asList("youtube","spotify","applemusic","deezer"));
                homeFailed.clear();homeFailedAt.clear();showRows();
            }
            case "songs","albums","artists","playlists","favorites","history"->{if(page.equals("artists")){subscribedAsked=false;deezerFollowedAsked=false;}syncShown();showRows();}
            case "detail"->{if(shownList!=null){detailReplace=true;loadPlaylist(shownList);}}
            case "search"->{if(results.isEmpty())showRows();else search();}
            case "radio"->{radioAsked=false;showRows();}
            default->showRows();
        }
        Runnable[] watch={null};
        watch[0]=()->{
            if(!alive||refresh==null)return;
            long spent=System.currentTimeMillis()-began;
            boolean busy=youtubeBusy||spotifyBusy||!serverBusy.isEmpty()||!homeLoading.isEmpty()||subscribing;
            if(spent<700||busy&&spent<20000)main.postDelayed(watch[0],250);
            else{refresh.setRefreshing(false);android.util.Log.i("Sonora","read again in "+spent+"ms"+(busy?", still reading":""));}
        };
        main.postDelayed(watch[0],250);
    }
    /** Reads again the library of each service whose music is shown. The phone's own songs are looked for again only when they alone are shown. */
    private void syncShown(){
        boolean all=source.equals("all");
        if(all||source.equals("youtube"))syncYouTube();
        if(all||source.equals("spotify"))syncSpotify();
        for(String kind:MediaServer.KINDS)if(all||source.equals(kind))syncServer(kind);
        String permission=Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_AUDIO:Manifest.permission.READ_EXTERNAL_STORAGE;
        if(source.equals("local")&&checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED)scan();
    }
    /** Reads the library behind while the window is being built, so the first page finds it read instead of
     *  parsing every service's songs in front before anything shows. */
    private void warmLibrary(){
        Thread warm=new Thread(()->{
            // The home pages kept on the phone first: they are small, and the first page drawn is usually home.
            for(String provider:new String[]{"youtube","spotify"})try{homeWarm.put(provider,new JSONObject(new String(java.nio.file.Files.readAllBytes(homeFile(provider).toPath()),java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception none){}
            library.all();library.history("all");for(String provider:new String[]{"spotify","youtube","applemusic","tidal","deezer","jellyfin","plex","subsonic","local"})getSharedPreferences(provider+"_library",0).contains("playlists");},"library-warm");
        warm.setDaemon(true);warm.start();
    }
    private final Map<String,JSONObject> homeWarm=new java.util.concurrent.ConcurrentHashMap<>();
    private long missingAt;
    /** Looks for songs whose files are gone, which opens every one of the phone's own songs in the queue, the
     *  history and the favorites: once in ten minutes is enough, not each time the window comes to the front. */
    private void clearMissingSoon(){
        long now=SystemClock.elapsedRealtime();if(missingAt!=0&&now-missingAt<10*60*1000L)return;missingAt=now;
        io.execute(()->{if(library.clearMissing())main.post(()->{if(alive)showRows();});});
    }
    private void showRows(){
        long began=System.nanoTime();drawRows();long took=(System.nanoTime()-began)/1000000;
        // A page is drawn whole each time; one that takes long enough to be felt says so.
        if(took>=50)android.util.Log.d("Sonora","page "+page+" drawn in "+took+"ms");
    }
    private void drawRows(){
        if(rows==null)return;rows.removeAllViews();visible.clear();songRows.clear();more=null;tableWindow=null;exploreHolder=null;drawnSpotify=account.ready;drawnYouTube=youtube.ready;drawSide();
        if(searchBox.getParent()!=null)((ViewGroup)searchBox.getParent()).removeView(searchBox);
        // Settings and the accounts have nothing to read again, and their sliders are dragged up and down.
        if(refresh!=null)refresh.setEnabled(!page.equals("settings")&&!page.equals("accounts")&&!page.equals("scrobbling"));
        switch(page){
            case "home"->homePage();
            case "search","explore"->{page="search";pageTitle(R.string.search);rows.addView(searchBox);if(results.isEmpty()){browse();exploreShelves();}else table(filtered(results));}
            case "history"->{pageTitle(R.string.history);List<Track> t=filtered(library.history("all"));if(t.isEmpty())empty(R.string.no_results);else table(t);}
            case "songs"->{List<Track> t=sortSongs(filtered(library.all()));collectionHeader(null,"",getString(R.string.library),getString(R.string.songs),meta(t,""),t,"music",t.isEmpty()?null:sortButton());if(t.isEmpty())empty(R.string.library_empty);else table(t);}
            case "favorites"->{List<Track> t=sortSongs(filtered(library.favorites("all")),"favorite_sort");collectionHeader(null,"",getString(R.string.library),getString(R.string.favorites),meta(t,""),t,"heart",t.isEmpty()?null:sortButton("favorite_sort"));if(t.isEmpty())empty(R.string.favorites_empty);else table(t);}
            case "albums"->albumsPage();
            case "artists"->artistsPage();
            case "playlists"->playlistsPage();
            case "settings"->settingsPage();
            case "radio"->radioPage();
            case "downloads"->downloadsPage();
            case "subscriptions"->{page="artists";artistsPage();}
            case "genre"->genrePage();
            case "accounts"->accountsPage();
            case "scrobbling"->scrobblingPage();
            // An opened album or playlist has no date a song joined it, so it is not sorted by one: asking the
            // library for those dates would also date its songs by when the list was looked at.
            case "detail"->{List<Track> t=sortSongs(filtered(results),"detail_sort");collectionHeader(detailCover,detailArtwork,detailKind,detailTitle,results.isEmpty()&&!detailMeta.isEmpty()?detailMeta:meta(t,detailMeta),t,"music",t.size()<2?null:sortButton("detail_sort"));if(detailAlbums.length()>0)albumStrip();if(!t.isEmpty())table(t);}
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
    private String songSort(){return songSort("song_sort");}
    /** The order chosen for one list: the songs page, the favorites and an opened album or playlist each keep
     *  their own. */
    private String songSort(String list){String v=getSharedPreferences("view",0).getString(list,"default");return Arrays.asList(SORTS).contains(v)&&!(list.equals("detail_sort")&&v.startsWith("added"))?v:"default";}
    private List<Track> sortSongs(List<Track> tracks){return sortSongs(tracks,"song_sort");}
    /** The songs page in the chosen order; "default" keeps the library's own order, source by source. */
    private List<Track> sortSongs(List<Track> tracks,String list){
        String sort=songSort(list);if(sort.equals("default"))return tracks;
        // The home page is drawn again each time something on it arrives, with the same songs in the same order
        // asked for: the order worked out last is given again while neither changed. The songs are the library's
        // own objects, so comparing the lists is a walk over references.
        if(sort.equals(sortedBy)&&tracks.equals(sortedOf))return new ArrayList<>(sortedAs);
        java.text.Collator words=java.text.Collator.getInstance(Locale.TRADITIONAL_CHINESE);words.setStrength(java.text.Collator.SECONDARY);
        // A name's place is worked out once for the whole sort: comparing thousands of songs asked for it at every
        // comparison, which held the window up for seconds.
        Map<String,java.text.CollationKey> places=new java.util.HashMap<>();
        java.util.function.Function<String,java.text.CollationKey> place=name->places.computeIfAbsent(name,n->words.getCollationKey(sortKey(n)));
        Comparator<Track> byTitle=Comparator.comparing(t->place.apply(t.title));
        Map<String,Long> added=sort.startsWith("added")?library.addedTimes(tracks):Map.of();
        Comparator<Track> byAdded=Comparator.comparingLong(t->added.getOrDefault(t.key(),0L));
        Comparator<Track> order=switch(sort){
            case "added_new"->byAdded.reversed();
            case "added_old"->byAdded;
            case "title_desc"->byTitle.reversed();
            case "artist"->Comparator.<Track,java.text.CollationKey>comparing(t->place.apply(t.artist)).thenComparing(byTitle);
            case "album"->Comparator.<Track,java.text.CollationKey>comparing(t->place.apply(t.album)).thenComparing(byTitle);
            case "duration"->Comparator.<Track>comparingLong(t->t.duration).thenComparing(byTitle);
            default->byTitle;
        };
        List<Track> sorted=new ArrayList<>(tracks);
        // Songs without an album sort after those with one.
        if(sort.equals("album"))order=Comparator.<Track,Boolean>comparing(t->t.album.trim().isEmpty()).thenComparing(order);
        sorted.sort(order);sortedBy=sort;sortedOf=new ArrayList<>(tracks);sortedAs=new ArrayList<>(sorted);return sorted;
    }
    private String sortedBy;private List<Track> sortedOf,sortedAs;
    /** Brackets, marks and emoji in front of a name do not decide where it sorts. */
    private static final java.util.regex.Pattern LEADING=java.util.regex.Pattern.compile("^[\\p{P}\\p{S}\\p{M}\\p{Z}\\s\\p{Cf}]+");
    private static String sortKey(String value){return LEADING.matcher(value.trim()).replaceFirst("");}
    private TextView sortButton(){return sortButton("song_sort");}
    private TextView sortButton(String list){
        String sort=songSort(list);int label=SORT_LABELS[Arrays.asList(SORTS).indexOf(sort)];
        TextView button=text(getString(R.string.sort_by,getString(label))+"  ▾",13,TEXT);button.setGravity(Gravity.CENTER);button.setPadding(dp(14),0,dp(14),0);
        GradientDrawable ring=round(BG,19);ring.setStroke(dp(1),BORDER);button.setBackground(ring);
        button.setOnClickListener(v->{
            PopupMenu popup=new PopupMenu(themed(),v);for(int i=0;i<SORTS.length;i++)if(!(list.equals("detail_sort")&&SORTS[i].startsWith("added")))popup.getMenu().add(0,i,i,SORT_LABELS[i]).setCheckable(true).setChecked(SORTS[i].equals(sort));
            popup.setOnMenuItemClickListener(item->{getSharedPreferences("view",0).edit().putString(list,SORTS[item.getItemId()]).apply();showRows();scroll.scrollTo(0,0);return true;});popup.show();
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
        int size=dp(landscape?96:112);head.addView(art,new LinearLayout.LayoutParams(size,size));
        LinearLayout info=vertical();info.setPadding(dp(16),0,0,0);
        if(!kind.isEmpty())info.addView(text(kind,11,MUTED));
        TextView name=text(title,24,TEXT);name.setTypeface(interBold);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,dp(2),0,dp(4));info.addView(name);
        info.addView(text(metaLine,12,MUTED));
        head.addView(info,new LinearLayout.LayoutParams(0,-2,1));rows.addView(head);
        // Sideways the buttons sit beside the cover, under the title, as on the desktop.
        LinearLayout buttons=horizontal();buttons.setGravity(Gravity.CENTER_VERTICAL);buttons.setPadding(0,landscape?dp(10):0,0,landscape?0:dp(10));
        TextView play=pill(R.string.play,true,()->playAll(tracks,false));play.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(R.drawable.up_play,ON_PRIMARY,16),null,null,null);play.setCompoundDrawablePadding(dp(6));
        buttons.addView(play,new LinearLayout.LayoutParams(-2,dp(38)));
        Glyph mix=icon("shuffle",R.string.shuffle,()->playAll(tracks,true));GradientDrawable ring=round(BG,19);ring.setStroke(dp(1),BORDER);mix.setBackground(ring);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(38),dp(38));lp.leftMargin=dp(10);buttons.addView(mix,lp);
        play.setEnabled(!tracks.isEmpty());play.setAlpha(tracks.isEmpty()?0.4f:1);mix.setEnabled(!tracks.isEmpty());mix.setAlpha(tracks.isEmpty()?0.4f:1);
        // Where some song here can be kept on the phone, one button asks for them all.
        boolean keepable=false;if(!page.equals("downloads"))for(Track t:tracks)if(Offline.can(this,t)){keepable=true;break;}
        if(keepable){Glyph keep=icon("download",R.string.download_all,()->downloadAll(tracks));GradientDrawable around=round(BG,19);around.setStroke(dp(1),BORDER);keep.setBackground(around);
            LinearLayout.LayoutParams kp=new LinearLayout.LayoutParams(dp(38),dp(38));kp.leftMargin=dp(10);buttons.addView(keep,kp);}
        // What is left of the row is the extra button's, at its end: a long label (the sort order's) is cut short with
        // an ellipsis there instead of running off the screen.
        if(extra!=null){
            if(extra instanceof TextView label){label.setSingleLine(true);label.setEllipsize(TextUtils.TruncateAt.END);}
            FrameLayout room=new FrameLayout(this);room.setPadding(dp(10),0,0,0);
            room.addView(extra,new FrameLayout.LayoutParams(-2,dp(38),Gravity.END|Gravity.CENTER_VERTICAL));
            buttons.addView(room,new LinearLayout.LayoutParams(0,-2,1));
        }
        if(landscape)info.addView(buttons);else rows.addView(buttons);
    }
    private void playAll(List<Track> tracks,boolean shuffled){
        if(tracks.isEmpty())return;List<Track> queue=new ArrayList<>(tracks);visible.clear();visible.addAll(queue);
        PlaybackService.shuffle=shuffled;play(shuffled?new Random().nextInt(queue.size()):0);
    }
    /** Track table: number, cover, title and artist, then length; the playing row is highlighted. */
    private void table(List<Track> tracks){table(tracks,tracks.size());}
    /** total is how many songs the list stands for, when it shows only the first of them. */
    private void table(List<Track> tracks,int total){
        visible.addAll(tracks);
        TextView count=text(getString(R.string.song_count,total),11,MUTED);count.setPadding(dp(4),dp(6),0,dp(6));rows.addView(count);
        rows.addView(rule(ROW_BORDER));
        int many=tracks.size();if(many==0)return;
        markAi(tracks);
        FrameLayout sheet=new FrameLayout(this);Map<Integer,Object[]> built=new HashMap<>();
        // Every row is one line of title over one line of artist, so the first few give the height of them all.
        int tall=dp(56);int width=View.MeasureSpec.makeMeasureSpec(getResources().getDisplayMetrics().widthPixels,View.MeasureSpec.EXACTLY);
        for(int i=0;i<Math.min(3,many);i++){Object[] made=tableRow(tracks,i);built.put(i,made);((View)made[1]).measure(width,View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));tall=Math.max(tall,((View)made[1]).getMeasuredHeight());}
        int height=tall;
        for(Map.Entry<Integer,Object[]> made:built.entrySet()){FrameLayout.LayoutParams at=new FrameLayout.LayoutParams(-1,height);at.topMargin=made.getKey()*height;sheet.addView((View)made.getValue()[1],at);songRows.add(made.getValue());}
        rows.addView(sheet,new LinearLayout.LayoutParams(-1,height*many));
        // Rows are made as the page reaches them and let go once it has left them well behind, so a list of any
        // length costs what a screenful of it costs.
        Runnable window=()->{
            if(sheet.getParent()==null)return;
            int top=0;for(View v=sheet;v!=null&&v!=scroll;v=v.getParent() instanceof View?(View)v.getParent():null)top+=v.getTop();
            int screen=scroll.getHeight()>0?scroll.getHeight():getResources().getDisplayMetrics().heightPixels,y=scroll.getScrollY()-top;
            int from=Math.max(0,(y-screen)/height),to=Math.min(many-1,(y+screen*2)/height);
            int keepFrom=Math.max(0,(y-screen*2)/height),keepTo=Math.min(many-1,(y+screen*3)/height);
            for(Iterator<Map.Entry<Integer,Object[]>> all=built.entrySet().iterator();all.hasNext();){Map.Entry<Integer,Object[]> one=all.next();
                if(one.getKey()<keepFrom||one.getKey()>keepTo){sheet.removeView((View)one.getValue()[1]);songRows.remove(one.getValue());all.remove();}}
            for(int i=from;i<=to;i++)if(!built.containsKey(i)){Object[] made=tableRow(tracks,i);built.put(i,made);songRows.add(made);
                FrameLayout.LayoutParams at=new FrameLayout.LayoutParams(-1,height);at.topMargin=i*height;sheet.addView((View)made[1],at);}
        };
        tableWindow=window;window.run();
        // Where the sheet stands is known only once the page is laid out.
        sheet.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(t!=ot||b!=ob)sheet.post(()->{if(tableWindow==window)window.run();});});
        sheet.post(()->{if(tableWindow==window)window.run();});
    }
    private Runnable tableWindow;
    private final Set<String> aiSongs=new HashSet<>(),aiAsked=new HashSet<>();
    /** Deezer's own mark for music made by AI: asked once for the Deezer songs of a list, then shown on their rows. */
    private void markAi(List<Track> tracks){
        List<String> ask=new ArrayList<>();
        for(Track t:tracks)if(t.source.equals("deezer")&&aiAsked.add(t.id)){ask.add(t.id);if(ask.size()>=400)break;}
        if(ask.isEmpty())return;
        if(!MediaServer.ready(this,"deezer")){aiAsked.removeAll(ask);return;}
        io.execute(()->{
            try{
                Set<String> marked=WebMusic.deezerMadeByAi(this,ask);if(marked.isEmpty())return;
                main.post(()->{if(!alive)return;aiSongs.addAll(marked);int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));});
            }catch(Exception e){android.util.Log.w("Sonora","deezer ai marks "+why(e));main.post(()->aiAsked.removeAll(ask));}
        });
    }
    /** One row of the table: what marks it as the song playing, then the row and the two texts the mark changes. */
    private Object[] tableRow(List<Track> tracks,int i){
            int index=i;Track track=tracks.get(i);Track playing=PlaybackService.current;boolean current=playing!=null&&playing.key().equals(track.key());
            LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(2),dp(7),dp(4),dp(7));
            TextView number=text(String.valueOf(i+1),12,current?TEXT:MUTED);number.setGravity(Gravity.CENTER);row.addView(number,new LinearLayout.LayoutParams(dp(30),-2));
            row.addView(artwork(track),new LinearLayout.LayoutParams(dp(42),dp(42)));
            LinearLayout titles=vertical();titles.setPadding(dp(12),0,dp(8),0);
            TextView title=text(track.title,14,TEXT);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);titles.addView(title);
            String who=track.source.equals("radio")?String.valueOf(Uri.parse(track.id).getHost()):track.artist.trim().isEmpty()?getString(R.string.unknown_artist):track.artist;
            String mark=Offline.has(this,track)?"\u2193 ":Offline.waiting(track)?"\u22EF ":"";
            if(track.source.equals("deezer")&&aiSongs.contains(track.id))mark+="AI · ";
            TextView artist=text(mark+who+" · "+getString(sourceLabel(track.source)),12,MUTED);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.END);artist.setPadding(0,dp(3),0,0);titles.addView(artist);
            row.addView(titles,new LinearLayout.LayoutParams(0,-2,1));
            // Every row has its heart in the same place: a tap keeps the song or lets it go.
            ImageView heart=new ImageView(this);heart.setScaleType(ImageView.ScaleType.CENTER);
            Runnable drawHeart=()->{boolean kept=library.favorite(track);heart.setImageDrawable(tinted(kept?R.drawable.up_heart_filled:R.drawable.up_heart,kept?TEXT:MUTED,16));heart.setContentDescription(getString(kept?R.string.unfavorite:R.string.favorite));};
            drawHeart.run();heart.setBackground(selectable());heart.setOnClickListener(v->{library.toggleFavorite(track);drawHeart.run();updatePlayer();});
            row.addView(heart,new LinearLayout.LayoutParams(dp(38),dp(38)));
            TextView length=text(track.duration>0?clock(track.duration):"",12,MUTED);length.setGravity(Gravity.END);length.setSingleLine(true);row.addView(length,new LinearLayout.LayoutParams(dp(46),-2));
            row.setClickable(true);row.setFocusable(true);row.setContentDescription(track.title+"，"+track.artist);
            markRow(row,number,title,current);
            row.setOnClickListener(v->play(index));row.setOnLongClickListener(v->{trackMenu(track);return true;});
            return new Object[]{track.key(),row,number,title};
    }
    private void markRow(View row,TextView number,TextView title,boolean current){
        number.setTextColor(current?TEXT:MUTED);title.setTypeface(current?interBold:inter);row.setBackground(current?round(ROW_ACTIVE,6):selectable());
    }
    /** A song that starts moves the mark from the row that had it to the row that takes it; no other row is touched. */
    private void markPlaying(String was,String now){
        for(Object[] r:songRows){String key=(String)r[0];if(key.equals(was)||key.equals(now))markRow((View)r[1],(TextView)r[2],(TextView)r[3],key.equals(now));}
    }
    // ---- A service's own home page ------------------------------------------------------------------
    /** Each service's home page as the service itself lays it out, kept for half an hour. */
    private final Map<String,JSONObject> homeFeeds=new HashMap<>();private final Map<String,Long> homeRead=new HashMap<>();private final Map<String,String> homeText=new HashMap<>();
    private final Set<String> homeLoading=new HashSet<>(),homeFailed=new HashSet<>(),homeGuest=new HashSet<>();
    /** When a home page last failed to load: it is not asked for again at every redraw, only after a while. */
    private final Map<String,Long> homeFailedAt=new HashMap<>();
    /** The services whose home page was asked to be read again, by pulling the page down, and has not been yet. */
    private final Set<String> homeAgain=new HashSet<>();
    /** Draws the service's home page; false when there is none to draw and the library's own page shows. */
    private boolean providerHome(String provider){
        if(provider.equals("spotify")&&!account.ready)return false;
        if(WebAccount.is(provider)&&!WebAccount.signedIn(this,provider))return false;
        JSONObject feed=homeFeed(provider);
        if(feed==null&&homeFailed.contains(provider)&&!homeLoading.contains(provider))return false;
        // Every home page opens with the same Quick picks card: the service's own picks when it sends them, else
        // the songs of the library that are shown.
        List<Track> picks=new ArrayList<>();JSONArray quick=feed==null?null:feed.optJSONArray("quick_picks");
        for(int i=0;quick!=null&&i<quick.length();i++){JSONObject o=quick.optJSONObject(i);if(o!=null)try{picks.add(Track.from(o));}catch(Exception ignored){}}
        if(picks.isEmpty()){picks.addAll(filtered(library.all()));Collections.shuffle(picks,new Random(System.currentTimeMillis()/3_600_000));}
        if(!picks.isEmpty())quickPicks(picks.subList(0,Math.min(QUICK_PICKS,picks.size())),picks);
        if(feed==null){TextView wait=text(getString(R.string.loading),13,MUTED);wait.setPadding(dp(2),dp(26),0,dp(26));rows.addView(wait);return true;}
        JSONArray sections=feed.optJSONArray("sections");
        for(int s=0;s<sections.length();s++)shelf(sections.optJSONObject(s),null);
        return true;
    }
    /** The service's home page as last read, or null while it is being read; a page gone old is read again. */
    /** The services whose kept home page was looked for, and where each is kept. */
    private final Set<String> homeKept=new HashSet<>();
    /** A signed-out account's home page is not kept, on the phone or in the window. */
    private void forgetHome(String provider){homeFeeds.remove(provider);homeText.remove(provider);homeRead.remove(provider);homeFile(provider).delete();}
    private java.io.File homeFile(String provider){return new java.io.File(getCacheDir(),"home-"+provider+".json");}
    private JSONObject homeFeed(String provider){
        boolean spotify=provider.equals("spotify");
        if(spotify&&!account.ready)return null;
        // Sonora opens on the page as it was last read, kept on the phone, and reads it again behind when it is old.
        if(!homeFeeds.containsKey(provider)&&homeKept.add(provider))try{
            JSONObject warmed=homeWarm.remove(provider);
            JSONObject kept=warmed!=null?warmed:new JSONObject(new String(java.nio.file.Files.readAllBytes(homeFile(provider).toPath()),java.nio.charset.StandardCharsets.UTF_8)),was=kept.optJSONObject("feed");
            if(was!=null&&was.optJSONArray("sections")!=null){homeFeeds.put(provider,was);homeRead.put(provider,kept.optLong("at"));if(kept.optBoolean("guest"))homeGuest.add(provider);}
        }catch(Exception none){}
        JSONObject feed=homeFeeds.get(provider);Long read=homeRead.get(provider);
        boolean old=homeAgain.remove(provider)||read==null||System.currentTimeMillis()-read>30*60*1000L;
        // A page read before the YouTube account was back is a guest's page: it is read again as the account's.
        boolean apple=WebAccount.is(provider),signed=spotify||apple||youtube.ready;if(!spotify&&feed!=null&&signed&&homeGuest.contains(provider))old=true;
        Long failed=homeFailedAt.get(provider);boolean wait=failed!=null&&System.currentTimeMillis()-failed<60_000;
        if((feed==null||old)&&!wait&&homeLoading.add(provider)){
            io.execute(()->{
                JSONObject got=null;
                try{got=spotify?SpotifyLibrary.home(this):apple?WebMusic.home(this,provider):youtube.home();}catch(Exception e){android.util.Log.w("Sonora","home "+provider+" "+SyncDiagnostics.code(e));}
                // Written out here, behind, to tell whether the page changed: a page is hundreds of kilobytes.
                JSONObject found=got;String foundText=got==null?null:got.toString();
                if(got!=null&&got.optJSONArray("sections")!=null&&got.optJSONArray("sections").length()>0)try{
                    java.nio.file.Files.write(homeFile(provider).toPath(),new JSONObject().put("at",System.currentTimeMillis()).put("guest",!signed).put("feed",got).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }catch(Exception ignored){}
                if(got!=null){StringBuilder names=new StringBuilder();JSONArray all=got.optJSONArray("sections");for(int i=0;all!=null&&i<all.length();i++)names.append(all.optJSONObject(i).optString("title")).append("(").append(all.optJSONObject(i).optJSONArray("items").length()).append(") ");android.util.Log.i("Sonora","home "+provider+": quick "+(got.optJSONArray("quick_picks")==null?0:got.optJSONArray("quick_picks").length())+", "+names);}
                main.post(()->{
                    homeLoading.remove(provider);
                    // The same page read again changes nothing on screen, so it is not drawn again.
                    JSONObject shown=homeFeeds.get(provider);String shownText=homeText.get(provider);if(shownText==null&&shown!=null&&found!=null)shownText=shown.toString();
                    boolean same=found!=null&&shown!=null&&foundText.equals(shownText);
                    if(found!=null&&found.optJSONArray("sections")!=null&&found.optJSONArray("sections").length()>0){homeFeeds.put(provider,found);homeText.put(provider,foundText);homeRead.put(provider,System.currentTimeMillis());if(signed)homeGuest.remove(provider);else homeGuest.add(provider);homeFailed.remove(provider);homeFailedAt.remove(provider);}
                    else{homeFailed.add(provider);homeFailedAt.put(provider,System.currentTimeMillis());}
                    if(alive&&!same&&page.equals("home")&&(source.equals(provider)||source.equals("all"))){int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));}
                });
            });
        }
        return feed;
    }
    /** One shelf of a service's home page: a heading, under the service's mark when several services share the
     *  page, and its cards in a row. */
    private void shelf(JSONObject section,String provider){
        JSONArray items=section==null?null:section.optJSONArray("items");if(items==null||items.length()==0)return;
        String title=section.optString("title");
        // Spotify opens its page with the things played lately, as a grid of small tiles with no heading.
        if(title.isEmpty()){if(provider==null)shortcuts(items);return;}
        if(provider==null)sectionTitle(title,null);
        else{
            boolean spotify=provider.equals("spotify");
            LinearLayout line=horizontal();line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(dp(2),dp(22),0,dp(10));
            ImageView mark=new ImageView(this);mark.setImageDrawable(tinted(spotify?R.drawable.up_spotify:R.drawable.up_youtubemusic,spotify?0xff1ed760:0xffff0033,17));
            mark.setContentDescription(getString(spotify?R.string.spotify:R.string.youtube));line.addView(mark,new LinearLayout.LayoutParams(dp(17),dp(17)));
            TextView t=text(title,19,TEXT);t.setTypeface(interBold);t.setSingleLine(true);t.setEllipsize(TextUtils.TruncateAt.END);t.setPadding(dp(9),0,0,0);line.addView(t,new LinearLayout.LayoutParams(0,-2,1));
            rows.addView(line);
        }
        List<Track> songs=new ArrayList<>();
        for(int i=0;i<items.length();i++){JSONObject item=items.optJSONObject(i);if(item!=null&&item.optString("kind").equals("track"))try{songs.add(Track.from(item.getJSONObject("track")));}catch(Exception ignored){}}
        LinearLayout strip=strip();
        for(int i=0;i<items.length();i++){JSONObject item=items.optJSONObject(i);if(item==null)continue;
            View card=homeCard(item,songs);if(card!=null)strip.addView(card,cardParams(dp(140)));}
    }
    /** A card of a service's home page: a playlist or an album opens, a song plays with its station after it. */
    private View homeCard(JSONObject item,List<Track> songs){
        if(item.optString("kind").equals("track")){
            Track track;try{track=Track.from(item.getJSONObject("track"));}catch(Exception e){return null;}
            return card(artwork(track),track.title,track.artist,false,()->radio(track,songs));
        }
        ImageView art=placeholder("queue");String address=item.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);
        String owner=item.optString("owner");boolean album=item.optString("kind").equals("album");
        String sub=owner.isEmpty()?getString(album?R.string.album_label:R.string.playlist_label):(album?getString(R.string.album_label)+" · ":"")+owner;
        return card(art,item.optString("title"),sub,false,()->loadPlaylist(item));
    }
    /** Spotify's shortcuts: two tiles to a row, each a small picture beside a name. */
    private void shortcuts(JSONArray items){
        LinearLayout grid=vertical();grid.setPadding(0,dp(14),0,0);LinearLayout line=null;int placed=0;
        for(int i=0;i<items.length()&&placed<8;i++){
            JSONObject item=items.optJSONObject(i);if(item==null)continue;
            boolean song=item.optString("kind").equals("track");Track track=null;
            if(song)try{track=Track.from(item.getJSONObject("track"));}catch(Exception e){continue;}
            LinearLayout tile=horizontal();tile.setGravity(Gravity.CENTER_VERTICAL);tile.setBackground(round(CARD,6));tile.setClipToOutline(true);
            ImageView art;if(song)art=artwork(track);else{art=placeholder("queue");String address=item.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);}
            tile.addView(art,new LinearLayout.LayoutParams(dp(52),dp(52)));
            TextView name=text(song?track.title:item.optString("title"),12,TEXT);name.setTypeface(interBold);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(dp(9),0,dp(8),0);
            tile.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            Track played=track;List<Track> one=song?Collections.singletonList(track):null;
            tile.setClickable(true);tile.setFocusable(true);tile.setForeground(selectable());tile.setContentDescription(name.getText());
            tile.setOnClickListener(v->{if(song)radio(played,one);else loadPlaylist(item);});
            if(placed%2==0){line=horizontal();LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);grid.addView(line,lp);}
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(52),1);if(placed%2==1)lp.leftMargin=dp(8);line.addView(tile,lp);placed++;
        }
        if(placed%2==1&&line!=null){View gap=new View(this);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,1,1);lp.leftMargin=dp(8);line.addView(gap,lp);}
        if(placed>0)rows.addView(grid);
    }
    private void homePage(){
        // A service picked by itself shows that service's own home page, as the desktop does.
        if((source.equals("youtube")||source.equals("spotify")||WebAccount.is(source))&&providerHome(source))return;
        List<Track> recent=filtered(library.history("all")),all=filtered(library.all());
        List<Track> picks=new ArrayList<>(all);Collections.shuffle(picks,new Random(System.currentTimeMillis()/3_600_000));
        // Every service's music together: the library first, then the shelves of each service's own home page in
        // turn, each under its service's mark.
        boolean together=source.equals("all");
        // With no account signed in there is nobody to recommend anything to: no picks and no guest's page, only
        // what the user put in the library themselves.
        boolean anyone=account.ready||youtube.ready;for(String kind:MediaServer.KINDS)anyone|=MediaServer.ready(this,kind);
        JSONObject tube=together&&anyone?homeFeed("youtube"):null,spot=together?homeFeed("spotify"):null;
        if(picks.isEmpty()&&recent.isEmpty()&&playlists.length()==0&&tube==null&&spot==null&&(homeLoading.isEmpty()||!anyone)){pageTitle(R.string.home);empty(R.string.library_empty_detail);return;}
        if(anyone&&!picks.isEmpty())quickPicks(picks.subList(0,Math.min(QUICK_PICKS,picks.size())),picks);
        List<JSONObject> lists=playlistObjects();
        if(!lists.isEmpty()){sectionTitle(getString(R.string.your_playlists),()->open("playlists"));
            LinearLayout strip=strip();for(JSONObject p:lists.subList(0,Math.min(12,lists.size())))strip.addView(playlistCard(p,dp(140)),cardParams(dp(140)));}
        // A recent song plays with its station after it, so playing from here does not go round the same few songs.
        if(!recent.isEmpty()){sectionTitle(getString(R.string.history),()->open("history"));
            LinearLayout strip=strip();List<Track> shown=recent.subList(0,Math.min(12,recent.size()));
            for(int i=0;i<shown.size();i++){int index=i;strip.addView(card(artwork(shown.get(i)),shown.get(i).title,shown.get(i).artist,false,()->radio(shown.get(index),all)),cardParams(dp(140)));}}
        if(together){
            List<JSONObject> first=mixable(tube),second=mixable(spot);
            for(int i=0;i<MIXED;i++){if(i<first.size())shelf(first.get(i),"youtube");if(i<second.size())shelf(second.get(i),"spotify");}
            if(anyone&&first.isEmpty()&&second.isEmpty()&&!homeLoading.isEmpty()){TextView wait=text(getString(R.string.loading),13,MUTED);wait.setPadding(dp(2),dp(26),0,dp(10));rows.addView(wait);}
        }
        if(!all.isEmpty()){
            // The library's songs, in the songs page's order, five to a page that a swipe turns; a pick plays on
            // through the whole library from there.
            List<Track> sorted=sortSongs(all);
            deck(getString(R.string.songs),sorted,songsAt,t->PlaybackService.play(this,sorted,sorted.indexOf(t)),()->open("songs"));
            visible.addAll(sorted);}
    }
    /** How many shelves of each service the page of every service shows. */
    private static final int MIXED=6;
    /** A service's shelves for the page of every service: the ones about the library are left out, as the library's
     *  own playlists and history already stand above them. */
    private List<JSONObject> mixable(JSONObject feed){
        List<JSONObject> out=new ArrayList<>();JSONArray sections=feed==null?null:feed.optJSONArray("sections");
        for(int i=0;sections!=null&&i<sections.length()&&out.size()<MIXED;i++){JSONObject section=sections.optJSONObject(i);if(section==null)continue;
            String title=section.optString("title");
            if(title.isEmpty()||title.equals("From your library")||title.equals("Your playlists")||title.equals("Recently played")||title.equals(getString(R.string.your_playlists))||title.equals(getString(R.string.spotify_home_recent)))continue;
            out.add(section);}
        return out;
    }
    /** How many songs Quick picks offers, five rows to a column, as on the desktop. */
    private static final int QUICK_PICKS=30,QUICK_ROWS=5;
    private final int[] quickAt={0,0},songsAt={0,0};
    /** The desktop's Quick picks card: columns of five songs, paged with the arrows beside its title or by a swipe
     *  to either side; a pick plays its station. */
    private void quickPicks(List<Track> picks,List<Track> library){deck(getString(R.string.quick_picks),picks,quickAt,t->radio(t,library),null);}
    /** A card of songs, five to a column, paged with the arrows beside its title or by a swipe to either side. `at`
     *  keeps the page and the columns it was laid out for; `more`, when given, opens the whole list. */
    private void deck(String heading,List<Track> picks,int[] at,java.util.function.Consumer<Track> pick,Runnable more){
        int columns=Math.min(3,columns(1,300));
        if(columns!=at[1]){at[1]=columns;at[0]=0;}
        int slots=columns*QUICK_ROWS,pages=Math.max(1,(picks.size()+slots-1)/slots);at[0]=Math.min(at[0],pages-1);
        LinearLayout line=horizontal();line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(dp(2),dp(22),0,dp(10));
        TextView t=text(heading,19,TEXT);t.setTypeface(interBold);line.addView(t,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout box=horizontal();box.setPadding(dp(6),dp(6),dp(6),dp(6));GradientDrawable card=round(BG,10);card.setStroke(dp(1),BORDER);
        View previous=pageButton("back",R.string.previous_page),next=pageButton("forward",R.string.next_page);
        Runnable[] draw=new Runnable[1];
        draw[0]=()->{
            box.removeAllViews();int from=at[0]*slots;
            for(int c=0;c<columns;c++){
                if(c>0){View rule=new View(this);rule.setBackgroundColor(BORDER);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(Math.max(1,dp(0.7f)),-1);lp.setMargins(dp(4),dp(6),dp(4),dp(6));box.addView(rule,lp);}
                LinearLayout column=vertical();
                for(int r=0;r<QUICK_ROWS;r++){int index=from+c*QUICK_ROWS+r;if(index>=picks.size())break;column.addView(quickRow(picks.get(index),pick));}
                box.addView(column,new LinearLayout.LayoutParams(0,-2,1));
            }
            previous.setEnabled(at[0]>0);previous.setAlpha(at[0]>0?1f:0.4f);
            next.setEnabled(at[0]<pages-1);next.setAlpha(at[0]<pages-1?1f:0.4f);
        };
        // The page slides out to the side it is turned to and the new one slides in after it; the card stays put.
        FrameLayout[] frame=new FrameLayout[1];
        java.util.function.IntConsumer turn=direction->{
            int by=direction>0&&at[0]<pages-1?1:direction<0&&at[0]>0?-1:0,width=frame[0].getWidth();
            box.animate().cancel();
            if(by==0||width==0){box.animate().translationX(0).setDuration(150).withEndAction(null).start();return;}
            box.animate().translationX(-by*width).setDuration(130).withEndAction(()->{
                at[0]=Math.max(0,Math.min(pages-1,at[0]+by));draw[0].run();box.setTranslationX(by*width);
                box.animate().translationX(0).setDuration(190).setInterpolator(new android.view.animation.DecelerateInterpolator()).withEndAction(null).start();
            }).start();
        };
        frame[0]=new FrameLayout(this){
            private float downX,downY;private boolean dragging;private android.view.VelocityTracker tracker;
            private final int slop=android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
            /** A drag to the side turns the page; one up or down is left to the list the card is in. */
            private boolean follow(MotionEvent e){
                int action=e.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN){downX=e.getX();downY=e.getY();dragging=false;if(tracker!=null)tracker.recycle();tracker=android.view.VelocityTracker.obtain();}
                if(tracker!=null)tracker.addMovement(e);
                if(action==MotionEvent.ACTION_MOVE){
                    float dx=e.getX()-downX,dy=e.getY()-downY;
                    if(!dragging&&Math.abs(dx)>slop&&Math.abs(dx)>Math.abs(dy)*1.5f){dragging=true;downX=e.getX();dx=0;box.animate().cancel();if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(true);}
                    // A side with no page gives way only a little.
                    if(dragging)box.setTranslationX((dx<0?at[0]<pages-1:at[0]>0)?dx:dx*0.25f);
                }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
                    if(dragging){
                        float moved=box.getTranslationX(),speed=0,fast=dp(500);
                        if(tracker!=null){tracker.computeCurrentVelocity(1000);speed=tracker.getXVelocity();}
                        int direction=action==MotionEvent.ACTION_CANCEL?0:moved<0&&(moved<-getWidth()/4f||speed<-fast)?1:moved>0&&(moved>getWidth()/4f||speed>fast)?-1:0;
                        turn.accept(direction);
                    }
                    dragging=false;if(tracker!=null){tracker.recycle();tracker=null;}
                }
                return dragging;
            }
            @Override public boolean onInterceptTouchEvent(MotionEvent e){return follow(e);}
            @Override public boolean onTouchEvent(MotionEvent e){follow(e);return true;}
        };
        frame[0].setBackground(card);frame[0].setClipToOutline(true);frame[0].addView(box,new FrameLayout.LayoutParams(-1,-2));
        previous.setOnClickListener(v->turn.accept(-1));
        next.setOnClickListener(v->turn.accept(1));
        LinearLayout.LayoutParams gap=new LinearLayout.LayoutParams(dp(36),dp(32));gap.leftMargin=dp(6);
        if(more!=null){Glyph all=icon("forward",R.string.browse_sources,more);line.addView(all,new LinearLayout.LayoutParams(dp(36),dp(36)));previous.setVisibility(View.GONE);next.setVisibility(View.GONE);}
        line.addView(previous,new LinearLayout.LayoutParams(dp(36),dp(32)));line.addView(next,gap);
        rows.addView(line);draw[0].run();rows.addView(frame[0]);
    }
    /** A bordered arrow beside a deck's title, as the desktop draws its pager. */
    private View pageButton(String kind,int label){
        FrameLayout button=new FrameLayout(this);GradientDrawable shape=round(BG,8);shape.setStroke(dp(1),BORDER);button.setBackground(shape);
        ImageView glyph=new ImageView(this);glyph.setImageDrawable(tinted(glyphResource(kind),TEXT,15));button.addView(glyph,new FrameLayout.LayoutParams(dp(15),dp(15),Gravity.CENTER));
        button.setClickable(true);button.setFocusable(true);button.setForeground(selectable());button.setContentDescription(getString(label));return button;
    }
    private View quickRow(Track t,java.util.function.Consumer<Track> pick){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(6),dp(6),dp(6),dp(6));
        row.addView(artwork(t),new LinearLayout.LayoutParams(dp(38),dp(38)));
        LinearLayout titles=vertical();titles.setPadding(dp(10),0,0,0);
        TextView title=text(t.title,13,TEXT);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);titles.addView(title);
        TextView artist=text(getString(R.string.songs)+" · "+t.artist,11,MUTED);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.END);titles.addView(artist);
        row.addView(titles,new LinearLayout.LayoutParams(0,-2,1));row.setBackground(selectable());row.setOnClickListener(v->pick.accept(t));
        row.setOnLongClickListener(v->{trackMenu(t);return true;});
        return row;
    }
    private void browse(){
        TextView label=text(getString(R.string.browse_sources),12,MUTED);label.setPadding(dp(2),dp(14),0,dp(8));rows.addView(label);
        String[] ids={"all","spotify","youtube","local"};List<View> cards=new ArrayList<>();
        for(String id:ids){LinearLayout tile=horizontal();tile.setGravity(Gravity.CENTER_VERTICAL);tile.setPadding(dp(8),dp(8),dp(8),dp(8));tile.setBackground(round(CARD,8));
            ImageView art=placeholder(id.equals("local")?"music":id.equals("all")?"home":"queue");tile.addView(art,new LinearLayout.LayoutParams(dp(36),dp(36)));
            TextView name=text(getString(sourceLabel(id)),13,TEXT);name.setTypeface(interBold);name.setPadding(dp(10),0,0,0);tile.addView(name);
            tile.setClickable(true);tile.setOnClickListener(v->{source=id;page="songs";drawTabs();showRows();});cards.add(tile);}
        grid(cards,columns(2,170),dp(56));
    }
    private void albumsPage(){
        pageTitle(R.string.albums);
        LinkedHashMap<String,List<Track>> groups=new LinkedHashMap<>();
        for(Track t:filtered(library.all()))if(!t.album.trim().isEmpty())groups.computeIfAbsent(t.album.trim()+"\u0000"+firstArtist(t),k->new ArrayList<>()).add(t);
        if(groups.isEmpty()){empty(R.string.albums_empty);return;}
        List<Map.Entry<String,List<Track>>> entries=new ArrayList<>(groups.entrySet());
        grid(entries.size(),i->{var entry=entries.get(i);List<Track> tracks=entry.getValue();Track first=tracks.get(0);
            View c=card(artwork(first),first.album,firstArtist(first),false,()->openDetail(getString(R.string.album_label),first.album,firstArtist(first),first,"",tracks));
            JSONObject pin=pinFor("album",entry.getKey(),first.album,null);c.setOnLongClickListener(v->{pinMenu(v,pin);return true;});return c;},columns(2,150));
    }
    /**
     * Every artist of the music shown: the ones its songs name and, where YouTube Music is among the services
     * shown, the ones its account follows. A followed artist opens on their own YouTube Music page, the others on
     * the songs kept of them.
     */
    @SuppressWarnings("unchecked")
    private void artistsPage(){
        pageTitle(R.string.artists);
        TreeMap<String,List<Track>> groups=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(Track t:filtered(library.all())){String a=firstArtist(t);if(!a.isEmpty())groups.computeIfAbsent(a,k->new ArrayList<>()).add(t);}
        boolean follows=youtube.ready&&(source.equals("all")||source.equals("youtube"));
        TreeMap<String,JSONObject> followed=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if(follows&&subscribed!=null)for(int i=0;i<subscribed.length();i++){JSONObject o=subscribed.optJSONObject(i);if(o!=null&&!o.optString("name").trim().isEmpty())followed.putIfAbsent(o.optString("name").trim(),o);}
        if(follows)askSubscribed();
        // The artists a Deezer account follows are shown the same way, and open on their own Deezer page.
        boolean deezer=MediaServer.ready(this,"deezer")&&(source.equals("all")||source.equals("deezer"));
        if(deezer&&deezerFollowed!=null)for(int i=0;i<deezerFollowed.length();i++){JSONObject o=deezerFollowed.optJSONObject(i);if(o!=null)followed.putIfAbsent(o.optString("name"),o);}
        if(deezer)askDeezerFollowed();
        // One card for each name: {name, the songs kept of them or null, how YouTube Music describes them or null}.
        List<Object[]> entries=new ArrayList<>();
        for(var group:groups.entrySet())entries.add(new Object[]{group.getKey(),group.getValue(),followed.remove(group.getKey())});
        for(var only:followed.entrySet())entries.add(new Object[]{only.getKey(),null,only.getValue()});
        entries.sort((a,b)->String.CASE_INSENSITIVE_ORDER.compare((String)a[0],(String)b[0]));
        if(entries.isEmpty()){if((follows&&subscribed==null&&!subscribedFailed)||(deezer&&deezerFollowed==null&&!deezerFollowedFailed))pageNote(R.string.loading);else empty(R.string.artists_empty);return;}
        if(follows&&subscribed!=null)newReleases();
        grid(entries.size(),i->{
            Object[] entry=entries.get(i);String name=(String)entry[0];List<Track> tracks=(List<Track>)entry[1];JSONObject follow=(JSONObject)entry[2];
            String address=follow==null?"":follow.optString("artwork"),count=tracks==null?"":getString(R.string.song_count,tracks.size());
            ImageView art;
            if(follow==null)art=artwork(tracks.get(0));else{art=placeholder("artist");if(!address.isEmpty())Artwork.url(this,art,address,io);}
            String detail=follow==null?count:tracks!=null?count+" · "+getString(R.string.artist_followed):follow.optString("detail").isEmpty()?getString(R.string.artist_followed):follow.optString("detail");
            Runnable songs=tracks==null?null:()->openDetail(getString(R.string.artist_label),name,"",tracks.get(0),"",tracks);
            View c=card(art,name,detail,true,follow==null?songs:follow.optString("source").equals("deezer")?()->openCatalogArtist("deezer",follow.optString("id"),follow.optString("name")):()->openArtist(follow.optString("id"),follow.optString("name"),address));
            // Only an artist with songs kept can be pinned, since a pin opens on those songs.
            if(tracks!=null){JSONObject pin=pinFor("artist",name,name,null);c.setOnLongClickListener(v->{if(follow!=null)artistMenu(v,pin,songs);else pinMenu(v,pin);return true;});}
            return c;},columns(3,115));
    }
    // ---- New releases of the artists followed on YouTube Music, as the desktop lists them ---------------
    /** How far back the releases go, how long a reading is kept before it is read again, and how many are shown. */
    private static final int RELEASE_MONTHS=6,RELEASES_SHOWN=20;private static final long RELEASES_KEPT=12*60*60*1000L;
    /** The releases shown, newest first, and for which followed artists; whether a reading is under way; and when a
     *  reading last left artists unread, after which it is not tried again for ten minutes. */
    private JSONArray releases;private String releasesWho="";private boolean releasesReading;private long releasesMissed;
    /** The artists of the set shown, for a reading of them once one of another set ends. */
    private List<String> releasesIds;
    /** The newest releases of the artists followed, as a row above them. The reading is kept for half a day; past
     *  that, or for another set of artists, it is read again, eight artists at a time, and the row fills as it goes. */
    private void newReleases(){
        List<String> ids=new ArrayList<>();
        for(int i=0;i<subscribed.length();i++){JSONObject o=subscribed.optJSONObject(i);if(o!=null&&o.optString("id").startsWith("UC"))ids.add(o.optString("id"));}
        if(ids.isEmpty())return;
        // The same artists in another order are the same set.
        List<String> ordered=new ArrayList<>(ids);Collections.sort(ordered);
        SharedPreferences kept=getSharedPreferences("youtube_releases",0);String who=Integer.toHexString(String.join(",",ordered).hashCode());
        // Other artists followed, or another account: what was shown is of them no more.
        if(!who.equals(releasesWho)){
            releasesWho=who;releasesIds=ids;releases=null;releasesMissed=0;
            if(who.equals(kept.getString("artists","")))try{releases=new JSONArray(kept.getString("releases","[]"));}catch(JSONException ignored){}
        }
        boolean stale=!who.equals(kept.getString("artists",""))||System.currentTimeMillis()-kept.getLong("read_at",0)>RELEASES_KEPT;
        if(stale&&!releasesReading&&(releasesMissed==0||SystemClock.elapsedRealtime()-releasesMissed>10*60*1000L))readReleases(ids,who);
        LinearLayout holder=vertical();rows.addView(holder);releaseHolder=holder;fillReleases();
    }
    private LinearLayout releaseHolder;
    private void fillReleases(){
        LinearLayout holder=releaseHolder,outer=rows;if(holder==null)return;
        holder.removeAllViews();
        int shown=releases==null?0:Math.min(RELEASES_SHOWN,releases.length());
        if(shown==0&&!releasesReading)return;
        rows=holder;
        try{
            sectionTitle(getString(R.string.new_releases),null);
            if(shown==0){pageNote(R.string.loading);return;}
            LinearLayout strip=strip();
            for(int i=0;i<shown;i++){
                JSONObject release=releases.optJSONObject(i);if(release==null)continue;
                ImageView art=placeholder("queue");String address=release.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);
                String day=release.optString("day"),sub=release.optString("artist")+(day.isEmpty()?"":" · "+day);
                strip.addView(card(art,release.optString("title"),sub,false,()->loadPlaylist(release)),cardParams(dp(140)));
            }
        }finally{rows=outer;}
    }
    /** Reads the releases again. What is shown stays until the reading ends, and an artist it could not read keeps
     *  the releases read of them before; with nothing shown yet, the row fills as the reading goes. A reading that
     *  left some unread is kept for half an hour only, and one that read nobody is not kept at all. */
    private void readReleases(List<String> ids,String who){
        releasesReading=true;JSONArray before=releases;boolean filling=before==null||before.length()==0;
        java.util.Calendar from=java.util.Calendar.getInstance();from.add(java.util.Calendar.MONTH,-RELEASE_MONTHS);
        String since=String.format(Locale.ROOT,"%04d-%02d-%02d",from.get(java.util.Calendar.YEAR),from.get(java.util.Calendar.MONTH)+1,from.get(java.util.Calendar.DAY_OF_MONTH));
        io.execute(()->{
            List<JSONObject> found=new ArrayList<>();Set<String> placed=new HashSet<>(),unread=new HashSet<>();
            for(int at=0;at<ids.size();at+=8){
                List<String> batch=ids.subList(at,Math.min(ids.size(),at+8));
                try{
                    JSONObject answer=youtube.releases(new JSONArray(batch),since);
                    JSONArray missed=answer.optJSONArray("failed");if(missed!=null)for(int i=0;i<missed.length();i++)unread.add(missed.optString(i));
                    JSONArray got=answer.optJSONArray("releases");
                    // Only a release whose day is known is listed, as on the desktop: a year alone cannot be placed. A
                    // release by two artists followed is in both their lists, and shown once.
                    if(got!=null)for(int i=0;i<got.length();i++){JSONObject r=got.optJSONObject(i);if(r!=null&&!r.optString("day").isEmpty()&&placed.add(r.optString("id")))found.add(r);}
                }catch(Exception e){unread.addAll(batch);android.util.Log.w("Sonora","youtube releases "+why(e));}
                boolean last=at+8>=ids.size();
                if(!last&&!filling)continue;
                List<JSONObject> sorted=new ArrayList<>(found);
                if(last&&before!=null)for(int i=0;i<before.length();i++){JSONObject r=before.optJSONObject(i);if(r!=null&&unread.contains(r.optString("artistId"))&&placed.add(r.optString("id")))sorted.add(r);}
                sorted.sort((a,b)->b.optString("day").compareTo(a.optString("day")));
                JSONArray now=new JSONArray(sorted);boolean nobody=unread.size()>=ids.size(),some=!unread.isEmpty();
                main.post(()->{
                    if(!alive)return;if(last)releasesReading=false;
                    // The artists followed changed while it read: what it found is of the others, which are read now.
                    if(!who.equals(releasesWho)){if(last&&releasesIds!=null)readReleases(releasesIds,releasesWho);return;}
                    if(last&&some)releasesMissed=SystemClock.elapsedRealtime();
                    if(last&&nobody&&!filling)return;
                    releases=now;
                    if(last&&!nobody)getSharedPreferences("youtube_releases",0).edit().putString("artists",who).putString("releases",now.toString())
                        .putLong("read_at",System.currentTimeMillis()-(some?RELEASES_KEPT-30*60*1000L:0)).apply();
                    if(page.equals("artists")&&releaseHolder!=null&&releaseHolder.getParent()==rows)fillReleases();
                });
            }
            android.util.Log.i("Sonora","new releases: "+found.size()+" from "+ids.size()+" artists, "+unread.size()+" unread");
        });
    }
    /** For an artist who is both followed and in the library: the pin, and the way to the songs kept of them, since a tap opens their own page. */
    private void artistMenu(View anchor,JSONObject pin,Runnable songs){
        PopupMenu popup=new PopupMenu(themed(),anchor);
        popup.getMenu().add(0,1,0,pinned(pin.optString("kind"),pin.optString("key"))?R.string.unpin:R.string.pin);
        popup.getMenu().add(0,2,0,R.string.artist_library_songs);
        popup.setOnMenuItemClickListener(item->{if(item.getItemId()==2)songs.run();else togglePin(pin);return true;});popup.show();
    }
    private void playlistsPage(){
        pageTitle(R.string.playlists);
        List<JSONObject> lists=playlistObjects();
        if(lists.isEmpty()){String detail=youtube.ready?getSharedPreferences("youtube_library",0).getString("sync_status",getString(R.string.youtube_empty_playlists)):getString(R.string.playlists_empty);
            TextView t=text(detail,13,MUTED);t.setPadding(dp(2),dp(20),dp(2),dp(12));rows.addView(t);
            LinearLayout b=horizontal();b.addView(pill(R.string.accounts,true,this::accounts),new LinearLayout.LayoutParams(-2,dp(38)));rows.addView(b);return;}
        List<View> cards=new ArrayList<>();cards.add(favoritesCard());for(JSONObject p:lists)cards.add(playlistCard(p,0));grid(cards,columns(2,150),0);
    }
    private View favoritesCard(){
        View c=card(placeholder("heart"),getString(R.string.favorites),getString(R.string.song_count,filtered(library.favorites("all")).size()),false,()->open("favorites"));
        return c;
    }
    private List<JSONObject> playlistObjects(){
        List<JSONObject> out=new ArrayList<>();
        for(int i=0;i<playlists.length();i++){JSONObject p=playlists.optJSONObject(i);if(p!=null&&(source.equals("all")||source.equals(p.optString("source"))))out.add(p);}
        return out;
    }
    private View playlistCard(JSONObject p,int width){
        ImageView art=placeholder("queue");String address=p.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);
        String owner=p.optString("owner");String sub=(owner.isEmpty()?"":owner+" · ")+getString(sourceLabel(p.optString("source")));
        View c=card(art,p.optString("title"),sub,false,()->loadPlaylist(p));
        JSONObject pin=pinFor("playlist",p.optString("source")+":"+p.optString("id"),p.optString("title"),p);c.setOnLongClickListener(v->{pinMenu(v,pin);return true;});
        return c;
    }
    private static String firstArtist(Track t){String a=t.artist.trim();int comma=a.indexOf(", ");return comma>0?a.substring(0,comma):a;}
    private void openDetail(String kind,String title,String metaPrefix,Track cover,String address,List<Track> tracks){
        // A detail page opened from another is gone back to, so an artist's album returns to the artist.
        if(!page.equals("detail")){returnPage=page;detailStack.clear();}
        else if(detailReplace){}
        else{if(detailStack.size()>=12)detailStack.removeLast();detailStack.push(new Object[]{detailKind,detailTitle,detailMeta,detailCover,detailArtwork,results,shownList,detailAlbums,scroll.getScrollY()});}
        detailReplace=false;request++;gridOf="";page="detail";shownList=null;detailAlbums=new JSONArray();detailKind=kind;detailTitle=title;detailMeta=metaPrefix;detailCover=cover;detailArtwork=address;results=new ArrayList<>(tracks);
        searchNotice="";drawTabs();drawActions();showRows();scroll.scrollTo(0,0);
    }
    private static final List<String> REMEMBERED=Arrays.asList("home","history","songs","favorites","albums","artists","playlists");
    private String accountsReturn="home";
    private void open(String next){
        if(next.equals("radio"))radioAsked=false;
        if(next.equals("artists")||next.equals("subscriptions")){subscribedAsked=false;deezerFollowedAsked=false;}
        if(next.equals("accounts")&&!page.equals("accounts"))accountsReturn=page.equals("detail")?returnPage:page;
        if(REMEMBERED.contains(next))getSharedPreferences("view",0).edit().putString("last_page",next).apply();
        if(!next.equals("detail"))detailStack.clear();detailReplace=false;
        // The search page opened with nothing in its box shows no songs left over from another page.
        if(next.equals("search")&&!page.equals("search")&&search!=null&&search.getText().toString().trim().isEmpty())results=new ArrayList<>();
        request++;page=next;searchNotice="";gridOf="";drawTabs();drawActions();showRows();toTop();}
    /** Back to the top of the page, once the new page has been laid out. */
    private void toTop(){scroll.scrollTo(0,0);scroll.post(()->scroll.scrollTo(0,0));}
    @SuppressWarnings("unchecked")
    private void goBack(){
        if(page.equals("detail")&&!detailStack.isEmpty()){
            Object[] was=detailStack.pop();request++;gridOf="";
            detailKind=(String)was[0];detailTitle=(String)was[1];detailMeta=(String)was[2];detailCover=(Track)was[3];detailArtwork=(String)was[4];results=(List<Track>)was[5];shownList=(JSONObject)was[6];detailAlbums=(JSONArray)was[7];
            int y=(Integer)was[8];searchNotice="";drawTabs();drawActions();showRows();scroll.post(()->scroll.scrollTo(0,y));return;
        }
        if(page.equals("detail"))open(returnPage);else if(page.equals("accounts"))open(accountsReturn);else if(page.equals("scrobbling"))open("settings");
    }
    private final java.util.ArrayDeque<Object[]> detailStack=new java.util.ArrayDeque<>();
    /** Set when the detail page is about to be read again in place, which is not a page to go back to. */
    private boolean detailReplace;
    /** What went wrong, for the log: the kind of failure and, where a service answered, its status. Never an address. */
    private static String why(Exception e){String m=e.getMessage();return SyncDiagnostics.code(e)+(m!=null&&(m.startsWith("HTTP ")||m.equals("rejected"))?" "+m:"");}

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
    /** Upright the grid keeps its columns; sideways as many cards fit as the page has room for. */
    private int columns(int upright,int cardWidth){
        if(!landscape)return upright;
        float width=getResources().getConfiguration().screenWidthDp-(sideOpen()?SIDE_WIDTH:0)-(queueOpen()?QUEUE_WIDTH:0)-32;
        return Math.max(upright,(int)(width/cardWidth));
    }
    /** How wide the page column is, sideways. */
    private int pageWidth(){return getResources().getDisplayMetrics().widthPixels-(sideOpen()?dp(SIDE_WIDTH):0)-(queueOpen()?dp(QUEUE_WIDTH):0);}
    /** What adds the next rows of a long list, when there are more; and how far the list last shown had been built. */
    private Runnable more;private String gridOf="";private int gridBuilt;
    /** A long list is built as it is scrolled to: a couple of screens of it first, more as the end comes near.
     *  Drawn again in place, it is built as far as it had been, so the page stays where it was.
     *  `add` builds the row that starts at the item it is given; a row holds `step` items. */
    private void lazily(String shape,int count,int step,int batch,java.util.function.IntConsumer add){
        String key=page+"|"+source+"|"+shape+"|"+count;int first=key.equals(gridOf)?Math.max(batch*2,gridBuilt):batch*2;gridOf=key;
        int[] built={0};
        java.util.function.IntConsumer next=many->{int to=Math.min(count,built[0]+many);for(int i=built[0];i<to;i+=step)add.accept(i);built[0]=to;gridBuilt=to;};
        do next.accept(batch);while(built[0]<count&&built[0]<first);
        // While the page moves, a few rows at a time: a whole batch built within one frame is a stutter.
        int few=Math.max(step,batch/5/step*step);
        more=()->{if(built[0]<count)next.accept(few);};
    }
    private void grid(int count,java.util.function.IntFunction<View> make,int columns){
        lazily("grid"+columns,count,columns,columns*6,i->{
            LinearLayout line=horizontal();line.setPadding(0,dp(4),0,dp(4));
            for(int c=0;c<columns;c++){
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);if(c>0)lp.leftMargin=dp(12);
                line.addView(i+c<count?make.apply(i+c):new View(this),lp);
            }
            rows.addView(line);
        });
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
        int resource=switch(glyph){case "heart"->R.drawable.up_heart_filled;case "queue"->R.drawable.up_queue;case "user"->R.drawable.up_user;case "home"->R.drawable.up_home;default->R.drawable.up_music;};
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
        List<String> options=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
        options.add(getString(library.favorite(track)?R.string.unfavorite:R.string.favorite));actions.add(()->{library.toggleFavorite(track);showRows();updatePlayer();});
        options.add(getString(R.string.add_queue));actions.add(()->{requestNotificationPermission();PlaybackService.enqueue(this,track);toast(R.string.added_queue);});
        // Where the song's own service lets a playlist be changed, the song can be put in one or taken out of the one open.
        if(Playlists.editable(this,track.source)){
            options.add(getString(R.string.playlist_add));actions.add(()->addToPlaylist(track));
            JSONObject open=page.equals("detail")?shownList:null;
            if(open!=null&&open.optString("source").equals(track.source)){options.add(getString(R.string.playlist_remove_song));actions.add(()->playlistJob(()->Playlists.remove(this,open,track),R.string.playlist_removed,()->{if(page.equals("detail")&&shownList==open){detailReplace=true;loadPlaylist(open);}}));}
        }
        if(track.source.equals("local")){options.add(getString(R.string.remove));actions.add(()->{
            dialog().setTitle(R.string.remove).setMessage(R.string.remove_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.remove_only,(d,w)->{
                List<Track> all=library.read();all.removeIf(t->t.id.equals(track.id));library.save(all);if(page.equals("detail"))results.removeIf(t->t.key().equals(track.key()));showRows();
            }).setNeutralButton(R.string.delete_file,(d,w)->{
                // Android asks before it deletes a scanned file; for a picked file the question is asked here.
                if("media".equals(Uri.parse(track.id).getAuthority())&&Build.VERSION.SDK_INT>=30)deleteFile(track);
                else dialog().setTitle(R.string.delete_file).setMessage(getString(R.string.delete_file_detail,track.title)).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.delete_file_confirm,(d2,w2)->deleteFile(track)).show();
            }).show();
        });}
        if(!track.album.trim().isEmpty()||Catalog.has(this,track.source)){options.add(getString(R.string.go_album));actions.add(()->goAlbum(track));}
        if(!firstArtist(track).isEmpty()){options.add(getString(R.string.go_artist));actions.add(()->goArtist(track));}
        if(track.source.equals("local")){options.add(getString(R.string.tags_edit));actions.add(()->editTags(track));}
        if(Offline.has(this,track)){options.add(getString(R.string.download_remove));actions.add(()->{Offline.remove(this,track);showRows();});}
        else if(Offline.waiting(track)){options.add(getString(R.string.download_cancel));actions.add(()->{Offline.remove(this,track);showRows();});}
        else if(Offline.can(this,track)){options.add(getString(R.string.download));actions.add(()->download(Collections.singletonList(track)));}
        if(track.source.equals("jellyfin")&&MediaServer.ready(this,"jellyfin")){options.add(getString(R.string.remote_play_on));actions.add(()->pickPlayer(track));}
        if(track.source.equals("youtube")){options.add(getString(R.string.comments));actions.add(()->comments(track));}
        if(Casting.can(this,track)){options.add(getString(R.string.cast_to));actions.add(()->cast(track));
            if(Casting.connected()){options.add(getString(R.string.cast_controls));actions.add(this::castPanel);}}
        if(shareable(track)){options.add(getString(R.string.share));actions.add(()->share(track));}
        if(track.source.equals("radio")){if(Radio.mine(this,track)){options.add(getString(R.string.radio_remove));actions.add(()->{Radio.remove(this,track);showRows();});}}
        else{options.add(getString(R.string.song_info));actions.add(()->songInfo(track));}
        dialog().setTitle(track.title).setItems(options.toArray(new String[0]),(dialog,which)->actions.get(which).run()).show();
    }
    /** Whether a song has a link that opens it for someone else: its service's own page, or one its server makes. */
    private boolean shareable(Track track){
        return switch(track.source){case "spotify","youtube","tidal","deezer","radio"->true;case "subsonic"->MediaServer.ready(this,"subsonic");case "applemusic"->track.id.matches("\\d+");default->false;};
    }
    private void share(Track track){
        String id=track.id,link=switch(track.source){
            case "spotify"->"https://open.spotify.com/track/"+(id.startsWith("spotify:track:")?id.substring(14):id);
            case "youtube"->"https://music.youtube.com/watch?v="+id;
            case "tidal"->"https://tidal.com/browse/track/"+id;
            case "deezer"->"https://www.deezer.com/track/"+id;
            case "applemusic"->"https://music.apple.com/song/"+id;
            case "radio"->id;
            default->null;};
        if(link!=null){shareText(track,link);return;}
        io.execute(()->{
            String made=null;try{made=MediaServer.share(this,track);}catch(Exception e){android.util.Log.w("Sonora","share "+why(e));}
            String got=made;main.post(()->{if(!alive)return;if(got==null)toast(R.string.share_failed);else shareText(track,got);});
        });
    }
    private void shareText(Track track,String link){
        String words=track.title+(track.artist.trim().isEmpty()?"":" - "+track.artist)+"\n"+link;
        try{startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,words),getString(R.string.share)));}catch(Exception e){toast(R.string.open_link_failed);}
    }
    // ---- YouTube: followed artists, moods and genres, comments ---------------------------------------
    private JSONArray subscribed;private boolean subscribedAsked,subscribedFailed,subscribing;
    private JSONObject genres;private boolean genresAsked,genresFailed;
    private String genreTitle="";private JSONArray genreShelves;private boolean genreFailed;private int genreAsked;
    private void pageNote(int message){TextView t=text(getString(message),13,MUTED);t.setLineSpacing(0,1.2f);t.setPadding(dp(2),dp(18),dp(2),dp(18));rows.addView(t);}
    private JSONArray deezerFollowed;private boolean deezerFollowedAsked,deezerFollowedFailed;
    /** Asks Deezer whom the account follows, once each time the artists are opened. */
    private void askDeezerFollowed(){
        if(deezerFollowedAsked)return;
        deezerFollowedAsked=true;
        io.execute(()->{
            JSONArray found=null;try{found=WebMusic.deezerFollowed(this);}catch(Exception e){android.util.Log.w("Sonora","deezer artists "+why(e));}
            JSONArray got=found;
            main.post(()->{
                if(!alive)return;
                boolean same=got!=null&&deezerFollowed!=null&&deezerFollowed.toString().equals(got.toString());
                if(got!=null)deezerFollowed=got;deezerFollowedFailed=got==null;
                if(page.equals("artists")&&!same){int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));}
            });
        });
    }
    /** An artist's own page on a service that lists one, opened by the artist's id there. */
    private void openCatalogArtist(String kind,String id,String name){
        openDetail(getString(R.string.artist_label),name,getString(sourceLabel(kind)),null,"",new ArrayList<>());
        int token=request;notice(getString(R.string.loading));
        io.execute(()->{
            Catalog.Page found=null;
            try{Catalog.Ref ref=new Catalog.Ref();ref.artist=id;ref.artistName=name;found=Catalog.artist(this,kind,ref);}catch(Exception e){android.util.Log.w("Sonora","artist page "+why(e));}
            Catalog.Page got=found;
            main.post(()->{
                if(!alive||token!=request||!page.equals("detail"))return;
                if(got==null||(got.songs.isEmpty()&&got.albums.length()==0)){searchNotice=getString(R.string.catalog_none);drawActions();return;}
                if(!got.name.isEmpty())detailTitle=got.name;detailArtwork=got.artwork;detailAlbums=got.albums;results=new ArrayList<>(got.songs);drawActions();showRows();
            });
        });
    }
    /** Asks YouTube Music whom the account follows, once each time the artists are opened, so someone followed since shows up. */
    private void askSubscribed(){
        if(subscribedAsked)return;
        subscribedAsked=true;subscribing=true;
        io.execute(()->{
            JSONArray found=null;try{found=youtube.subscriptions();}catch(Exception e){android.util.Log.w("Sonora","youtube subscriptions "+why(e));}
            JSONArray got=found;
            main.post(()->{
                subscribing=false;if(!alive)return;
                // The same answer changes nothing on screen, so the page is not drawn again.
                boolean same=got!=null&&subscribed!=null&&subscribed.toString().equals(got.toString());
                if(got!=null)subscribed=got;subscribedFailed=got==null;
                if(page.equals("artists")&&!same){int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));}
            });
        });
    }
    /** An artist's own page on YouTube Music: the best known songs, and the albums in a row above them. */
    private void openArtist(String id,String name,String artwork){
        openDetail(getString(R.string.artist_label),name,getString(R.string.youtube),null,artwork,new ArrayList<>());
        int token=request;notice(getString(R.string.loading));
        io.execute(()->{
            JSONObject found=null;try{found=youtube.artist(id);}catch(Exception e){android.util.Log.w("Sonora","youtube artist "+why(e));}
            JSONObject got=found;
            main.post(()->{
                if(!alive||token!=request||!page.equals("detail"))return;
                if(got==null){searchNotice=getString(R.string.network_error);drawActions();return;}
                List<Track> songs=new ArrayList<>();try{songs=YouTubeAccount.tracks(got.optJSONArray("tracks"));}catch(Exception ignored){}
                if(!got.optString("artwork").isEmpty())detailArtwork=got.optString("artwork");
                JSONArray albums=got.optJSONArray("albums");detailAlbums=albums==null?new JSONArray():albums;results=songs;drawActions();showRows();
            });
        });
    }
    /**
     * YouTube Music's moods and genres, as tiles with the colour YouTube gives each. They sit under the search box
     * while nothing is searched for, in a holder of their own: when they arrive only the holder is filled, so the
     * search box above keeps its place, its focus and the keyboard.
     */
    private LinearLayout exploreHolder;
    private void exploreShelves(){exploreHolder=vertical();rows.addView(exploreHolder);fillExplore();}
    private void fillExplore(){
        LinearLayout holder=exploreHolder,outer=rows;if(holder==null)return;
        holder.removeAllViews();rows=holder;
        try{exploreTiles();}finally{rows=outer;}
    }
    private void exploreTiles(){
        if(genres==null){
            // Offline, the search page simply has no tiles; it is asked again the next time the page is drawn.
            if(!genresFailed)pageNote(R.string.loading);
            if(!genresAsked){
                genresAsked=true;
                io.execute(()->{
                    JSONObject found=null;try{found=youtube.genres();}catch(Exception e){android.util.Log.w("Sonora","youtube genres "+why(e));}
                    JSONObject got=found;
                    main.post(()->{if(!alive)return;genres=got;genresFailed=got==null;if(got==null)genresAsked=false;if(page.equals("search")&&exploreHolder!=null&&exploreHolder.getParent()==rows)fillExplore();});
                });
            }
            return;
        }
        JSONArray sections=genres.optJSONArray("sections");
        for(int s=0;sections!=null&&s<sections.length();s++){
            JSONObject section=sections.optJSONObject(s);JSONArray items=section==null?null:section.optJSONArray("items");if(items==null||items.length()==0)continue;
            String title=section.optString("title");
            sectionTitle(title.equals("Moods & moments")?getString(R.string.explore_moods):title.equals("Genres")?getString(R.string.explore_genres):title,null);
            List<View> tiles=new ArrayList<>();
            for(int i=0;i<items.length();i++){
                JSONObject item=items.optJSONObject(i);if(item==null)continue;
                LinearLayout tile=horizontal();tile.setGravity(Gravity.CENTER_VERTICAL);tile.setBackground(round(CARD,8));tile.setClipToOutline(true);
                View stripe=new View(this);stripe.setBackgroundColor((int)item.optLong("color",0xff888888L)|0xff000000);tile.addView(stripe,new LinearLayout.LayoutParams(dp(6),-1));
                TextView name=text(item.optString("title"),13,TEXT);name.setTypeface(interBold);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(dp(12),0,dp(8),0);tile.addView(name);
                tile.setClickable(true);tile.setFocusable(true);tile.setContentDescription(item.optString("title"));tile.setOnClickListener(v->openGenre(item));tiles.add(tile);
            }
            grid(tiles,columns(2,170),dp(52));
        }
    }
    private void openGenre(JSONObject item){
        genreTitle=item.optString("title");genreShelves=null;genreFailed=false;int asked=++genreAsked;open("genre");
        io.execute(()->{
            JSONArray found=null;
            try{
                found=youtube.genre(item.optString("id"),item.optString("params")).optJSONArray("sections");
                // A shelf can hold fifty playlists; the first two dozen are drawn.
                for(int s=0;found!=null&&s<found.length();s++){JSONArray items=found.getJSONObject(s).optJSONArray("items");while(items!=null&&items.length()>24)items.remove(items.length()-1);}
            }catch(Exception e){android.util.Log.w("Sonora","youtube genre "+why(e));found=null;}
            JSONArray got=found;
            main.post(()->{if(!alive||asked!=genreAsked)return;genreShelves=got;genreFailed=got==null;if(page.equals("genre"))showRows();});
        });
    }
    private void genrePage(){
        TextView crumb=text("\u2039  "+getString(R.string.search),12,MUTED);crumb.setPadding(dp(2),dp(14),0,0);crumb.setOnClickListener(v->open("search"));rows.addView(crumb);
        TextView t=text(genreTitle,26,TEXT);t.setTypeface(interBold);t.setPadding(dp(2),dp(4),0,dp(6));rows.addView(t);
        if(genreShelves==null){pageNote(genreFailed?R.string.network_error:R.string.loading);return;}
        if(genreShelves.length()==0){pageNote(R.string.no_results);return;}
        for(int s=0;s<genreShelves.length();s++)shelf(genreShelves.optJSONObject(s),null);
    }
    /** What people wrote under a YouTube song, a page at a time. Reading only: Sonora writes nothing there. */
    private void comments(Track track){
        LinearLayout list=vertical();list.setPadding(dp(22),dp(4),dp(22),dp(4));
        TextView status=text(getString(R.string.loading),13,MUTED);status.setPadding(0,dp(12),0,dp(12));list.addView(status);
        String[] next={null};boolean[] busy={false};Runnable[] load=new Runnable[1];
        TextView more=pill(R.string.comments_more,false,()->load[0].run());more.setVisibility(View.GONE);
        LinearLayout foot=horizontal();foot.setPadding(0,dp(6),0,dp(10));foot.addView(more,new LinearLayout.LayoutParams(-2,dp(38)));list.addView(foot);
        ScrollView scroller=new ScrollView(this);scroller.addView(list);
        AlertDialog shown=dialog().setTitle(getString(R.string.comments_of,track.title)).setView(scroller).setNegativeButton(R.string.close,null).show();
        load[0]=()->{
            if(busy[0])return;busy[0]=true;String from=next[0];status.setText(R.string.loading);status.setVisibility(View.VISIBLE);more.setVisibility(View.GONE);
            io.execute(()->{
                JSONObject found=null;try{found=YouTubeAccount.comments(track.id,from);}catch(Exception e){android.util.Log.w("Sonora","youtube comments "+why(e));}
                JSONObject got=found;
                main.post(()->{
                    busy[0]=false;if(!alive||!shown.isShowing())return;
                    if(got==null){status.setText(R.string.network_error);more.setVisibility(View.VISIBLE);return;}
                    JSONArray all=got.optJSONArray("comments");
                    if(from==null&&(all==null||all.length()==0)){status.setText(got.optBoolean("closed")?R.string.comments_closed:R.string.comments_none);return;}
                    status.setVisibility(View.GONE);
                    for(int i=0;all!=null&&i<all.length();i++){
                        JSONObject c=all.optJSONObject(i);if(c==null)continue;
                        String when=c.optString("when"),likes=c.optString("likes"),replies=c.optString("replies");
                        TextView who=text(c.optString("author")+(when.isEmpty()?"":" \u00B7 "+when),11,MUTED);who.setPadding(0,dp(12),0,dp(3));
                        TextView body=text(c.optString("text"),14,TEXT);body.setLineSpacing(0,1.2f);body.setTextIsSelectable(true);
                        int at=list.indexOfChild(status);list.addView(who,at);list.addView(body,at+1);
                        String counts=(likes.isEmpty()?"":"\u2665 "+likes)+(replies.isEmpty()?"":(likes.isEmpty()?"":"   ")+getString(R.string.comments_replies,replies));
                        if(!counts.isEmpty()){TextView line=text(counts,11,MUTED);line.setPadding(0,dp(4),0,0);list.addView(line,at+2);}
                    }
                    next[0]=got.isNull("continuation")?null:got.optString("continuation");
                    more.setVisibility(next[0]==null||next[0].isEmpty()?View.GONE:View.VISIBLE);
                });
            });
        };
        load[0].run();
    }

    // ---- Jellyfin: steering another player ---------------------------------------------------------
    /** The other players of the Jellyfin server: one is picked to be steered, or to play a song from here. */
    private void pickPlayer(Track play){
        notice(getString(R.string.loading));
        io.execute(()->{
            JSONArray found=null;try{found=MediaServer.players(this);}catch(Exception e){android.util.Log.w("Sonora","jellyfin players "+why(e));}
            JSONArray all=found;
            main.post(()->{
                if(!alive)return;notice("");
                if(all==null){toast(R.string.server_failed);return;}
                if(all.length()==0){toast(R.string.remote_none);return;}
                String[] names=new String[all.length()];
                for(int i=0;i<names.length;i++){JSONObject o=all.optJSONObject(i);String playing=o.optString("title");names[i]=o.optString("name")+" \u00B7 "+o.optString("client")+(playing.isEmpty()?"":"\n"+playing);}
                dialog().setTitle(play==null?R.string.remote_players:R.string.remote_play_on).setItems(names,(d,which)->{
                    JSONObject o=all.optJSONObject(which);
                    if(play==null){remotePanel(o);return;}
                    // The song and the server's songs after it on the page, so the other player goes on as this one would.
                    List<Track> queue=new ArrayList<>();int at=-1;for(int i=0;i<visible.size();i++)if(visible.get(i).key().equals(play.key())){at=i;break;}
                    if(at<0)queue.add(play);else for(int i=at;i<visible.size()&&queue.size()<100;i++)if(visible.get(i).source.equals("jellyfin"))queue.add(visible.get(i));
                    io.execute(()->{
                        boolean ok=true;try{MediaServer.remotePlay(this,o.optString("id"),queue);}catch(Exception e){ok=false;android.util.Log.w("Sonora","jellyfin play on "+why(e));}
                        boolean sent=ok;main.post(()->{if(!alive)return;if(sent){toast(R.string.remote_sent);remotePanel(o);}else toast(R.string.server_failed);});
                    });
                }).setNegativeButton(R.string.cancel,null).show();
            });
        });
    }
    /** The keys that steer another player, with what it plays above them, asked for again every few seconds. */
    private void remotePanel(JSONObject player){
        String id=player.optString("id");
        LinearLayout box=vertical();box.setPadding(dp(22),dp(10),dp(22),dp(4));
        TextView title=text("",15,TEXT);title.setTypeface(interBold);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);box.addView(title);
        TextView line=text("",12,MUTED);line.setPadding(0,dp(3),0,dp(14));box.addView(line);
        Runnable[] refresh=new Runnable[1];
        java.util.function.Consumer<String> send=command->io.execute(()->{
            try{MediaServer.remote(this,id,command);}catch(Exception e){android.util.Log.w("Sonora","jellyfin remote "+why(e));main.post(()->{if(alive)toast(R.string.server_failed);});return;}
            main.postDelayed(()->refresh[0].run(),900);
        });
        LinearLayout first=horizontal(),second=horizontal();second.setPadding(0,dp(10),0,dp(6));
        java.util.function.Supplier<LinearLayout.LayoutParams> key=()->{LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(38),1);lp.rightMargin=dp(8);return lp;};
        first.addView(pill(R.string.previous,false,()->send.accept("Playing/PreviousTrack")),key.get());
        first.addView(pill(R.string.remote_play_pause,true,()->send.accept("Playing/PlayPause")),key.get());
        first.addView(pill(R.string.next,false,()->send.accept("Playing/NextTrack")),key.get());
        second.addView(pill(R.string.remote_stop,false,()->send.accept("Playing/Stop")),key.get());
        second.addView(pill(R.string.remote_quieter,false,()->send.accept("Command/VolumeDown")),key.get());
        second.addView(pill(R.string.remote_louder,false,()->send.accept("Command/VolumeUp")),key.get());
        box.addView(first);box.addView(second);
        java.util.function.Consumer<JSONObject> show=o->{
            String playing=o.optString("title"),by=o.optString("artist");int volume=o.optInt("volume",-1);
            title.setText(playing.isEmpty()?getString(R.string.remote_idle):playing);
            List<String> parts=new ArrayList<>();if(!by.isEmpty())parts.add(by);if(!playing.isEmpty()&&o.optBoolean("paused"))parts.add(getString(R.string.remote_paused));if(volume>=0)parts.add(getString(R.string.remote_volume,volume));
            line.setText(TextUtils.join(" \u00B7 ",parts));
        };
        show.accept(player);
        AlertDialog shown=dialog().setTitle(player.optString("name")).setView(box).setNegativeButton(R.string.close,null).show();
        refresh[0]=()->{
            if(!alive||!shown.isShowing())return;
            io.execute(()->{
                JSONArray all;try{all=MediaServer.players(this);}catch(Exception e){return;}
                main.post(()->{if(!alive||!shown.isShowing())return;for(int i=0;i<all.length();i++){JSONObject o=all.optJSONObject(i);if(o!=null&&o.optString("id").equals(id))show.accept(o);}});
            });
        };
        Runnable[] tick=new Runnable[1];tick[0]=()->{if(!alive||!shown.isShowing())return;refresh[0].run();main.postDelayed(tick[0],5000);};main.postDelayed(tick[0],5000);
    }

    // ---- Google Cast -------------------------------------------------------------------------------
    /** Plays a song on a Cast device: on the one already connected, else on one picked from those found nearby. */
    private void cast(Track track){
        if(!Casting.begin(this)){toast(R.string.cast_unavailable);return;}
        if(Casting.connected()){Casting.end();castSend(track);return;}
        LinearLayout box=vertical();box.setPadding(dp(22),dp(8),dp(22),dp(4));
        TextView status=text(getString(R.string.cast_looking),13,MUTED);status.setLineSpacing(0,1.2f);status.setPadding(0,dp(8),0,dp(10));box.addView(status);
        LinearLayout list=vertical();box.addView(list);
        AlertDialog shown=dialog().setTitle(R.string.cast_to).setView(box).setNegativeButton(R.string.cancel,null).show();
        shown.setOnDismissListener(d->Casting.end());
        boolean[] busy={false};String[] drawn={""};Runnable[] draw=new Runnable[1];
        // Devices turn up a few at a time, so the list is drawn again whenever it has changed.
        draw[0]=()->{
            if(!alive||!shown.isShowing())return;
            List<androidx.mediarouter.media.MediaRouter.RouteInfo> found=Casting.devices();
            StringBuilder names=new StringBuilder();for(var route:found)names.append(route.getId()).append('\n');
            if(!busy[0]&&!names.toString().equals(drawn[0])){
                drawn[0]=names.toString();list.removeAllViews();
                for(var route:found){
                    TextView row=text(route.getName(),15,TEXT);row.setPadding(dp(4),dp(13),dp(4),dp(13));row.setBackground(selectable());row.setClickable(true);row.setFocusable(true);
                    row.setOnClickListener(v->{
                        if(busy[0])return;busy[0]=true;status.setText(getString(R.string.cast_connecting,route.getName()));
                        Casting.connect(route,()->{if(!alive)return;shown.dismiss();castSend(track);},()->{busy[0]=false;if(alive&&shown.isShowing())status.setText(R.string.cast_failed);});
                    });
                    list.addView(row);
                }
            }
            main.postDelayed(draw[0],1500);
        };
        draw[0].run();
    }
    /** Hands the connected device the song and the castable songs after it on the page, and stops the phone playing. */
    private void castSend(Track track){
        List<Track> line=new ArrayList<>();int at=-1;
        if(!track.source.equals(Radio.SOURCE))for(int i=0;i<visible.size();i++)if(visible.get(i).key().equals(track.key())){at=i;break;}
        if(at<0)line.add(track);else for(int i=at;i<visible.size()&&line.size()<50;i++)if(!visible.get(i).source.equals(Radio.SOURCE)&&Casting.can(this,visible.get(i)))line.add(visible.get(i));
        notice(getString(R.string.loading));
        io.execute(()->{
            List<Casting.Item> items=new ArrayList<>();
            for(Track t:line)try{boolean station=t.source.equals(Radio.SOURCE);items.add(new Casting.Item(station?Radio.resolve(t.id):MediaServer.stream(this,t),t,station));}
                catch(Exception e){android.util.Log.w("Sonora","cast address "+why(e));}
            main.post(()->{
                if(!alive)return;notice("");
                if(items.isEmpty()||!Casting.load(items)){toast(R.string.cast_failed);return;}
                if(PlaybackService.playing||PlaybackService.loading)PlaybackService.command(this,"pause");
                Toast.makeText(this,getString(R.string.cast_sent,Casting.device()),Toast.LENGTH_SHORT).show();castPanel();
            });
        });
    }
    /** The keys that steer the Cast device, with what it plays above them. */
    private void castPanel(){
        if(!Casting.connected()){toast(R.string.cast_failed);return;}
        LinearLayout box=vertical();box.setPadding(dp(22),dp(10),dp(22),dp(4));
        TextView title=text("",15,TEXT);title.setTypeface(interBold);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);box.addView(title);
        TextView line=text("",12,MUTED);line.setPadding(0,dp(3),0,dp(14));box.addView(line);
        Runnable show=()->{
            String playing=Casting.title(),by=Casting.artist();int volume=Casting.volume();
            title.setText(playing.isEmpty()?getString(R.string.remote_idle):playing);
            List<String> parts=new ArrayList<>();if(!by.isEmpty())parts.add(by);if(!playing.isEmpty()&&Casting.paused())parts.add(getString(R.string.remote_paused));if(volume>=0)parts.add(getString(R.string.remote_volume,volume));
            line.setText(TextUtils.join(" \u00B7 ",parts));
        };
        AlertDialog[] shown=new AlertDialog[1];
        java.util.function.Consumer<Runnable> press=action->{action.run();main.postDelayed(()->{if(alive&&shown[0]!=null&&shown[0].isShowing())show.run();},700);};
        java.util.function.Supplier<LinearLayout.LayoutParams> key=()->{LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(38),1);lp.rightMargin=dp(8);return lp;};
        LinearLayout first=horizontal(),second=horizontal();second.setPadding(0,dp(10),0,dp(6));
        first.addView(pill(R.string.previous,false,()->press.accept(Casting::previous)),key.get());
        first.addView(pill(R.string.remote_play_pause,true,()->press.accept(Casting::toggle)),key.get());
        first.addView(pill(R.string.next,false,()->press.accept(Casting::next)),key.get());
        second.addView(pill(R.string.cast_stop,false,()->{Casting.stop();if(shown[0]!=null)shown[0].dismiss();}),key.get());
        second.addView(pill(R.string.remote_quieter,false,()->press.accept(()->Casting.volume(-5))),key.get());
        second.addView(pill(R.string.remote_louder,false,()->press.accept(()->Casting.volume(5))),key.get());
        box.addView(first);box.addView(second);show.run();
        shown[0]=dialog().setTitle(Casting.device()).setView(box).setNegativeButton(R.string.close,null).show();
        Runnable[] tick=new Runnable[1];tick[0]=()->{if(!alive||!shown[0].isShowing())return;if(!Casting.connected()){shown[0].dismiss();return;}show.run();main.postDelayed(tick[0],2000);};main.postDelayed(tick[0],2000);
    }

    // ---- Downloads ---------------------------------------------------------------------------------
    private void downloadsPage(){
        List<Track> kept=Offline.list(this);int waiting=Offline.pending();
        String line=getString(R.string.song_count,kept.size())+" \u2022 "+Offline.size(Offline.bytes(this))+(waiting>0?" \u2022 "+getString(R.string.downloads_waiting,waiting):"");
        collectionHeader(null,"",getString(R.string.library),getString(R.string.downloads),line,kept,"download",kept.isEmpty()?null:pill(R.string.downloads_clear,false,this::clearDownloads));
        if(kept.isEmpty()){TextView t=text(getString(R.string.downloads_empty),13,MUTED);t.setLineSpacing(0,1.2f);t.setPadding(dp(2),dp(12),dp(2),dp(12));rows.addView(t);}
        else table(kept);
    }
    private boolean metered(){android.net.ConnectivityManager net=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);return net!=null&&net.isActiveNetworkMetered();}
    private void download(List<Track> tracks){
        List<Track> wanted=new ArrayList<>();for(Track t:tracks)if(Offline.can(this,t)&&!Offline.has(this,t)&&!Offline.waiting(t))wanted.add(t);
        if(wanted.isEmpty()){toast(R.string.download_all_have);return;}
        if(view().getBoolean("download_wifi",false)&&metered()){toast(R.string.download_metered);return;}
        Offline.failures=0;Offline.want(this,wanted);
        Toast.makeText(this,getString(R.string.download_started,wanted.size()),Toast.LENGTH_SHORT).show();showRows();
    }
    private void downloadAll(List<Track> tracks){
        int can=0,missing=0;for(Track t:tracks)if(Offline.can(this,t)){can++;if(!Offline.has(this,t)&&!Offline.waiting(t))missing++;}
        if(can==0){toast(R.string.download_none);return;}
        if(missing==0){toast(R.string.download_all_have);return;}
        dialog().setTitle(R.string.download_all).setMessage(getString(R.string.download_all_ask,missing)).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.download,(d,w)->download(tracks)).show();
    }
    private void clearDownloads(){
        List<Track> kept=Offline.list(this);
        dialog().setTitle(R.string.downloads_clear).setMessage(getString(R.string.downloads_clear_ask,kept.size())).setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.downloads_clear,(d,w)->io.execute(()->{for(Track t:kept)Offline.remove(this,t);main.post(()->{if(alive)showRows();});})).show();
    }
    /** A song arrived, failed or was removed: the page of downloads is drawn again, and failures are said once the line is empty. */
    private void downloadsChanged(){
        if(!alive)return;
        if(Offline.pending()==0&&Offline.failures>0){Toast.makeText(this,getString(R.string.download_failed,Offline.failures),Toast.LENGTH_LONG).show();Offline.failures=0;}
        if(page.equals("downloads"))showRows();
    }
    private void chooseCacheLimit(){
        String[] names=new String[YouTubeAudio.LIMITS.length];int at=0;
        for(int i=0;i<names.length;i++){names[i]=Offline.size(YouTubeAudio.LIMITS[i]*1048576L);if(YouTubeAudio.LIMITS[i]==YouTubeAudio.limit(this))at=i;}
        dialog().setTitle(R.string.cache_limit).setSingleChoiceItems(names,at,(d,which)->{
            view().edit().putInt("cache_limit",YouTubeAudio.LIMITS[which]).apply();d.dismiss();if(page.equals("settings"))showRows();
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private void clearCache(){
        dialog().setTitle(R.string.cache_clear).setMessage(R.string.cache_clear_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.cache_clear,(d,w)->
            io.execute(()->{YouTubeAudio.clear(this);main.post(()->{if(!alive)return;toast(R.string.cache_cleared);if(page.equals("settings"))showRows();});})).show();
    }

    // ---- Internet radio ----------------------------------------------------------------------------
    private List<Track> radioServer=new ArrayList<>();private boolean radioAsked;
    private void radioPage(){
        pageTitle(R.string.radio);
        LinearLayout bar=horizontal();bar.setPadding(0,dp(4),0,dp(10));bar.addView(pill(R.string.radio_add,true,this::addStation),new LinearLayout.LayoutParams(-2,dp(38)));rows.addView(bar);
        List<Track> all=Radio.own(this);
        for(Track t:radioServer){boolean have=false;for(Track o:all)if(o.id.equals(t.id)){have=true;break;}if(!have)all.add(t);}
        if(all.isEmpty()){TextView t=text(getString(R.string.radio_empty),13,MUTED);t.setLineSpacing(0,1.2f);t.setPadding(dp(2),dp(12),dp(2),dp(12));rows.addView(t);}
        else table(all);
        // A Subsonic server's own list of stations is asked for once each time the page is opened.
        if(!radioAsked&&MediaServer.ready(this,"subsonic")){
            radioAsked=true;
            io.execute(()->{
                List<Track> found;try{found=MediaServer.stations(this);}catch(Exception e){android.util.Log.w("Sonora","radio stations "+why(e));return;}
                main.post(()->{if(!alive||found.isEmpty())return;radioServer=found;if(page.equals("radio"))showRows();});
            });
        }
    }
    private void addStation(){
        EditText name=field(R.string.radio_name,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES),address=field(R.string.radio_address,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        // A name and an address look like a sign-in to the phone's password keeper, which then offers to save them.
        name.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);address.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout form=vertical();form.setPadding(dp(22),dp(8),dp(22),0);form.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);form.addView(name);form.addView(address);
        TextView note=text(getString(R.string.radio_note),12,MUTED);note.setLineSpacing(0,1.2f);note.setPadding(dp(4),dp(10),dp(4),0);form.addView(note);
        dialog().setTitle(R.string.radio_add).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
            String url=Radio.address(address.getText().toString()),called=name.getText().toString().trim();
            if(url==null){toast(R.string.radio_bad_address);return;}
            try{Radio.add(this,called.isEmpty()?String.valueOf(Uri.parse(url).getHost()):called,url);}catch(Exception e){toast(R.string.radio_bad_address);return;}
            showRows();
        }).show();
    }
    private interface PlaylistJob{void run()throws Exception;}
    /** Makes a change to a playlist off the main thread, says how it went, and draws the playlists as they now are. */
    private void playlistJob(PlaylistJob job,int done,Runnable after){
        io.execute(()->{
            String problem=null;
            try{job.run();}catch(Exception e){problem=String.valueOf(e.getMessage());android.util.Log.w("Sonora","playlist change "+why(e));}
            String failed=problem;
            main.post(()->{
                if(!alive)return;loadPlaylists();
                toast(failed==null?done:"rejected".equals(failed)?R.string.playlist_refused:R.string.playlist_failed);
                if(failed==null&&after!=null)after.run();else if(page.equals("playlists")||page.equals("home"))showRows();
            });
        });
    }
    private void askName(int title,String was,java.util.function.Consumer<String> then){
        EditText box=field(R.string.playlist_name,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);box.setText(was);box.setSelection(box.getText().length());
        LinearLayout form=vertical();form.setPadding(dp(22),dp(8),dp(22),0);form.addView(box);
        dialog().setTitle(title).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(android.R.string.ok,(d,w)->{String name=box.getText().toString().trim();if(!name.isEmpty())then.accept(name);}).show();
    }
    private void addToPlaylist(Track track){
        List<JSONObject> lists=Playlists.of(this,track.source);String[] names=new String[lists.size()+1];names[0]=getString(R.string.playlist_new);
        for(int i=0;i<lists.size();i++)names[i+1]=lists.get(i).optString("title");
        dialog().setTitle(R.string.playlist_add).setItems(names,(d,which)->{
            if(which==0)askName(R.string.playlist_new,"",name->playlistJob(()->Playlists.create(this,track.source,name,track),R.string.playlist_added,null));
            else{JSONObject list=lists.get(which-1);playlistJob(()->Playlists.add(this,list,track),R.string.playlist_added,null);}
        }).setNegativeButton(R.string.cancel,null).show();
    }
    /** The places Spotify can play on just now: the one playing is marked and has its volume, and another takes the music over when picked. */
    private void spotifyDevices(){
        AlertDialog waiting=dialog().setTitle(R.string.spotify_devices).setMessage(getString(R.string.loading)).setNegativeButton(R.string.close,null).show();
        io.execute(()->{
            JSONArray found=null;try{found=SpotifyWeb.devices(this);}catch(Exception e){android.util.Log.w("Sonora","spotify devices "+why(e));}
            JSONArray devices=found;
            main.post(()->{
                if(!alive||!waiting.isShowing())return;
                if(devices==null||devices.length()==0){waiting.setMessage(getString(devices==null?R.string.spotify_devices_failed:R.string.spotify_devices_none));return;}
                waiting.dismiss();
                AlertDialog.Builder builder=dialog();Context themed=builder.getContext();AlertDialog[] shown={null};
                LinearLayout box=new LinearLayout(themed);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(8),dp(18),0);
                // Soloist, desktop Sonora's player, comes first, and starts the phone's Spotify queue when the phone has one.
                List<JSONObject> ordered=new ArrayList<>();for(int i=0;i<devices.length();i++){JSONObject device=devices.optJSONObject(i);if(device!=null)ordered.add(SpotifyWeb.soloist(device)?0:ordered.size(),device);}
                boolean queued=SpotifyWeb.uri(PlaybackService.current)!=null;
                // The computer's Soloist is only missed while this phone does not run one of its own.
                boolean here=false;for(JSONObject device:ordered)here|=Soloist.device(device);
                if(queued&&!here&&SpotifyWeb.soloist(devices)==null){TextView missing=new TextView(themed);missing.setText(R.string.soloist_missing);missing.setPadding(dp(6),dp(4),0,dp(6));box.addView(missing);}
                for(JSONObject device:ordered){
                    String id=device.optString("id");if(id.isEmpty())continue;
                    boolean phone=Soloist.device(device),active=device.optBoolean("is_active"),soloist=queued&&(SpotifyWeb.soloist(device)||phone);
                    Button row=new Button(themed);row.setAllCaps(false);row.setEnabled(!device.optBoolean("is_restricted"));
                    row.setText(device.optString("name")+" · "+device.optString("type")+(active?" · "+getString(R.string.in_use):""));
                    row.setOnClickListener(v->{
                        if(shown[0]!=null)shown[0].dismiss();
                        // This phone's own Soloist, signed in, is what Sonora plays Spotify songs through anyway: the song just starts.
                        if(soloist&&phone&&SoloistRemote.chosen()){if(!PlaybackService.playing&&!PlaybackService.loading)PlaybackService.command(getApplicationContext(),"toggle");toast(R.string.soloist_phone_playing);return;}
                        if(soloist){playOnSoloist(id,phone?R.string.soloist_phone_playing:R.string.soloist_started);return;}
                        if(active)return;
                        io.execute(()->{boolean moved=false;try{SpotifyWeb.transfer(this,id);moved=true;}catch(Exception e){android.util.Log.w("Sonora","spotify transfer "+why(e));}
                            boolean ok=moved;main.post(()->{if(alive)toast(ok?R.string.spotify_device_moved:R.string.spotify_devices_failed);});});
                    });
                    box.addView(row,new LinearLayout.LayoutParams(-1,-2));
                    if(active&&device.optBoolean("supports_volume",true)&&!device.isNull("volume_percent")){
                        TextView label=new TextView(themed);label.setText(getString(R.string.spotify_device_volume,device.optInt("volume_percent")));label.setPadding(dp(6),dp(6),0,0);box.addView(label);
                        SeekBar bar=new SeekBar(themed);bar.setMax(100);bar.setProgress(device.optInt("volume_percent"));box.addView(bar,new LinearLayout.LayoutParams(-1,dp(40)));
                        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                            @Override public void onProgressChanged(SeekBar b,int progress,boolean user){if(user)label.setText(getString(R.string.spotify_device_volume,progress));}
                            @Override public void onStartTrackingTouch(SeekBar b){}
                            @Override public void onStopTrackingTouch(SeekBar b){int level=b.getProgress();io.execute(()->{try{SpotifyWeb.volume(MainActivity.this,id,level);}catch(Exception e){android.util.Log.w("Sonora","spotify volume "+why(e));}});}
                        });
                    }
                }
                ScrollView scroll=new ScrollView(themed);scroll.addView(box);
                shown[0]=builder.setTitle(R.string.spotify_devices).setView(scroll).setNegativeButton(R.string.close,null).show();
            });
        });
    }
    /** A song's credits sheet, as Apple's own player shows it, and whether its artist is listed as making music with AI. */
    private void songInfo(Track track){
        AlertDialog shown=dialog().setTitle(track.title).setMessage(getString(R.string.loading)).setPositiveButton(R.string.close,null).show();
        boolean apple=track.source.equals("applemusic")&&WebAccount.signedIn(this,"applemusic");
        io.execute(()->{
            StringBuilder sheet=new StringBuilder(track.artist);if(!track.album.isEmpty())sheet.append("\n").append(track.album);
            // A file on the phone says how it is encoded.
            if(track.source.equals("local")){String file=LocalMusic.technical(this,track,getString(R.string.audio_mono),getString(R.string.audio_stereo));if(!file.isEmpty())sheet.append("\n\n").append(file);}
            JSONObject about=null;
            if(track.source.equals("deezer")&&MediaServer.ready(this,"deezer"))try{
                about=WebMusic.deezerAbout(this,track.id);StringBuilder facts=new StringBuilder();
                if(!about.optString("released").isEmpty())facts.append(getString(R.string.song_info_released,about.optString("released")));
                if(!about.optString("track").isEmpty())facts.append(facts.length()>0?"\n":"").append(getString(R.string.song_info_position,about.optString("disc").isEmpty()||about.optString("disc").equals("1")?about.optString("track"):about.optString("disc")+"-"+about.optString("track")));
                if(!about.optString("isrc").isEmpty())facts.append(facts.length()>0?"\n":"").append("ISRC ").append(about.optString("isrc"));
                if(!about.optString("loudness").isEmpty())facts.append(facts.length()>0?"\n":"").append(getString(R.string.song_info_loudness,about.optString("loudness")));
                if(about.optBoolean("explicit"))facts.append(facts.length()>0?"\n":"").append(getString(R.string.song_info_explicit));
                if(facts.length()>0)sheet.append("\n\n").append(facts);
                if(WebMusic.deezerMadeByAi(this,Collections.singletonList(track.id)).contains(track.id))sheet.append("\n\n").append(getString(R.string.song_info_ai_deezer));
            }catch(Exception e){android.util.Log.w("Sonora","deezer song "+why(e));}
            JSONArray own=about==null?null:about.optJSONArray("credits");
            if(apple)try{if(WebMusic.madeByAi(this,track.id))sheet.append("\n\n").append(getString(R.string.song_info_ai));}catch(Exception e){android.util.Log.w("Sonora","ai mark "+SyncDiagnostics.code(e));}
            try{
                // Apple names its own credits; every other song is looked up in MusicBrainz by title and artist.
                JSONArray credits;String matched="";
                if(apple)credits=WebMusic.credits(this,track.id);
                else if(own!=null&&own.length()>0)credits=own; // Deezer names its own.
                else{JSONObject found=Credits.find(track);credits=found.getJSONArray("rows");matched=found.optString("matched");}
                if(credits.length()==0)sheet.append("\n\n").append(getString(apple?R.string.credits_none:R.string.credits_none_any));
                for(String section:new String[]{"performance","writing","production","other"}){
                    boolean titled=false;
                    for(int i=0;i<credits.length();i++){JSONObject credit=credits.optJSONObject(i);if(credit==null||!credit.optString("section").equals(section))continue;
                        if(!titled){titled=true;sheet.append("\n\n").append(getString(section.equals("performance")?R.string.credits_performance:section.equals("writing")?R.string.credits_writing:section.equals("production")?R.string.credits_production:R.string.credits_other));}
                        sheet.append("\n").append(credit.optString("name"));if(!credit.optString("role").isEmpty())sheet.append(" · ").append(credit.optString("role"));}
                }
                if(!matched.isEmpty())sheet.append("\n\n").append(getString(R.string.credits_source,matched));
            }catch(Exception e){android.util.Log.w("Sonora","credits "+why(e));sheet.append("\n\n").append(getString(R.string.credits_failed));}
            main.post(()->{if(alive&&shown.isShowing())shown.setMessage(sheet.toString());});
        });
    }
    private List<Track> ownAlbum(Track track){
        List<Track> tracks=new ArrayList<>();String key=track.album.trim()+"\u0000"+firstArtist(track);
        if(!track.album.trim().isEmpty())for(Track t:library.all())if(signedIn(t.source)&&(t.album.trim()+"\u0000"+firstArtist(t)).equals(key))tracks.add(t);
        return tracks;
    }
    private List<Track> ownArtist(String name){
        List<Track> tracks=new ArrayList<>();
        if(!name.isEmpty())for(Track t:library.all())if(signedIn(t.source)&&firstArtist(t).equalsIgnoreCase(name))tracks.add(t);
        return tracks;
    }
    private void libraryAlbum(Track track){
        List<Track> tracks=ownAlbum(track);if(tracks.isEmpty()){toast(R.string.catalog_none);return;}
        openDetail(getString(R.string.album_label),track.album,firstArtist(track),tracks.get(0),"",tracks);
    }
    /** The whole album a song is on, from the song's own service; where that is not to be had, the part of it in the library. */
    private void goAlbum(Track track){
        if(!Catalog.has(this,track.source)){libraryAlbum(track);return;}
        notice(getString(R.string.loading));
        io.execute(()->{
            Catalog.Ref found=null;try{found=Catalog.about(this,track);}catch(Exception e){android.util.Log.w("Sonora","album of "+why(e));}
            Catalog.Ref ref=found;
            main.post(()->{
                if(!alive)return;notice("");
                if(ref==null||ref.album.isEmpty()){libraryAlbum(track);return;}
                try{loadPlaylist(Catalog.card(track.source,ref.album,ref.albumTitle.isEmpty()?track.album:ref.albumTitle,firstArtist(track),ref.albumArt));}catch(Exception e){libraryAlbum(track);}
            });
        });
    }
    /** An artist's page: the best known songs and the albums as the service lists them, or the library's songs by the artist. */
    private void goArtist(Track track){
        String name=firstArtist(track);List<Track> own=ownArtist(name);
        if(!Catalog.has(this,track.source)){
            if(own.isEmpty()){toast(R.string.catalog_none);return;}
            openDetail(getString(R.string.artist_label),name,"",own.get(0),"",own);return;
        }
        openDetail(getString(R.string.artist_label),name,getString(sourceLabel(track.source)),track,"",new ArrayList<>());
        int token=request;notice(getString(R.string.loading));
        io.execute(()->{
            Catalog.Page found=null;
            try{Catalog.Ref ref=Catalog.about(this,track);if(!ref.artist.isEmpty())found=Catalog.artist(this,track.source,ref);}catch(Exception e){android.util.Log.w("Sonora","artist of "+why(e));}
            Catalog.Page got=found;
            main.post(()->{
                if(!alive||token!=request||!page.equals("detail"))return;
                if(got==null||(got.songs.isEmpty()&&got.albums.length()==0)){
                    if(own.isEmpty()){searchNotice=getString(R.string.catalog_none);drawActions();return;}
                    results=own;drawActions();showRows();return;
                }
                if(!got.name.isEmpty())detailTitle=got.name;detailArtwork=got.artwork;detailAlbums=got.albums;results=new ArrayList<>(got.songs);drawActions();showRows();
            });
        });
    }
    /** An artist's albums, in a row above the songs. */
    private void albumStrip(){
        sectionTitle(getString(R.string.albums),null);LinearLayout strip=strip();
        for(int i=0;i<detailAlbums.length();i++){
            JSONObject p=detailAlbums.optJSONObject(i);if(p==null)continue;
            ImageView art=placeholder("queue");String address=p.optString("artwork");if(!address.isEmpty())Artwork.url(this,art,address,io);
            strip.addView(card(art,p.optString("title"),p.optString("owner"),false,()->loadPlaylist(p)),cardParams(dp(140)));
        }
    }
    private void play(int index){
        if(index<0||index>=visible.size())return;Track track=visible.get(index);
        // A search result plays on its own with its station after it, as on the desktop.
        if(page.equals("search")){radio(track,visible);return;}
        if(!signedIn(track.source)){toast(R.string.login);return;}
        requestNotificationPermission();PlaybackService.play(this,new ArrayList<>(visible),index);
    }

    /** The song, then its station; if no station comes, `fallback` follows it instead. */
    private void radio(Track track,List<Track> fallback){
        if(!signedIn(track.source)){toast(R.string.login);return;}
        requestNotificationPermission();
        List<Track> rest=new ArrayList<>();for(Track t:fallback)if(!t.key().equals(track.key())&&signedIn(t.source))rest.add(t);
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
        // With a computer paired, the song moves between the phone and the computer from this key.
        barDevice=icon("monitor",R.string.playback_device,()->deviceMenu(barDevice));info.addView(barDevice,new LinearLayout.LayoutParams(dp(44),dp(44)));
        nowHeart=icon("heart",R.string.favorite,this::toggleFavoriteNow);LinearLayout.LayoutParams heartAt=new LinearLayout.LayoutParams(dp(44),dp(44));heartAt.rightMargin=-dp(11);info.addView(nowHeart,heartAt);playerPanel.addView(info);
        LinearLayout seekRow=horizontal();seekRow.setGravity(Gravity.CENTER_VERTICAL);seekRow.setPadding(0,dp(4),0,0);
        timeLeft=text("0:00",11,MUTED);seekRow.addView(timeLeft,new LinearLayout.LayoutParams(dp(40),-2));
        progress=new SeekBar(this);progress.setMax(1000);progress.setProgressTintList(android.content.res.ColorStateList.valueOf(PROGRESS));progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));progress.setThumbTintList(android.content.res.ColorStateList.valueOf(PRIMARY));
        progress.setContentDescription(getString(R.string.seek));seekRow.addView(progress,new LinearLayout.LayoutParams(0,dp(28),1));
        timeRight=text("0:00",11,MUTED);timeRight.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);seekRow.addView(timeRight,new LinearLayout.LayoutParams(dp(40),-2));playerPanel.addView(seekRow);
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){seeking=true;}public void onStopTrackingTouch(SeekBar bar){seekNow(nowDuration()*bar.getProgress()/1000);seeking=false;}public void onProgressChanged(SeekBar bar,int p,boolean user){if(user)timeLeft.setText(clock(nowDuration()*p/1000));}});
        LinearLayout controls=horizontal();controls.setGravity(Gravity.CENTER);
        shuffle=icon("shuffle",R.string.shuffle,()->control("shuffle"));controls.addView(shuffle);
        controls.addView(icon("previous",R.string.previous,()->control("previous")));
        toggle=icon("play",R.string.play,()->{requestNotificationPermission();control("toggle");});toggle.filled=true;
        LinearLayout.LayoutParams big=new LinearLayout.LayoutParams(dp(52),dp(52));big.leftMargin=dp(10);big.rightMargin=dp(10);controls.addView(toggle,big);
        controls.addView(icon("next",R.string.next,()->control("next")));
        repeat=icon("repeat",R.string.repeat,()->control("repeat"));controls.addView(repeat);playerPanel.addView(controls);
    }
    /** Sets a line only when it reads differently: the tick comes twice a second, the words seldom change. */
    private static void put(TextView view,CharSequence value){if(!TextUtils.equals(view.getText(),value))view.setText(value);}
    private void updatePlayer(){
        if(nowTitle==null)return;
        showVideo();
        Track track=nowTrack();boolean has=track!=null;
        String key=has?track.key():"";if(!key.equals(highlighted)){String was=highlighted;highlighted=key;markPlaying(was,key);}
        put(nowTitle,has?track.title:getString(R.string.nothing_playing));boolean preview=has&&PlaybackService.preview&&WebAccount.is(track.source);
        put(nowArtist,has?(preview?getString(R.string.preview_playing)+" · ":"")+(track.artist.trim().isEmpty()?"":track.artist+" · ")+(following()?getString(R.string.desktop_playing_there,DesktopLink.name(this)):getString(sourceLabel(track.source))):"");
        if(has&&!(track.id+"|"+track.artwork).equals(nowCover.getTag(R.id.artwork_key)))Artwork.load(this,nowCover,track,io);
        boolean liked=has&&(following()?followLiked:library.favorite(track));if(nowHeart.active!=liked){nowHeart.active=liked;nowHeart.kind=liked?"heart_filled":"heart";nowHeart.setContentDescription(getString(liked?R.string.unfavorite:R.string.favorite));nowHeart.invalidate();}
        String state=nowPlays()||nowLoading()?"pause":"play";
        if(!state.equals(toggle.kind)){toggle.kind=state;toggle.invalidate();}toggle.setContentDescription(getString(state.equals("pause")?R.string.pause:R.string.play));
        // Play with nothing chosen starts the songs played last, as the widget does, so the button stays live.
        toggle.setEnabled(true);toggle.setAlpha(1);
        if(shuffle.active!=nowShuffle()){shuffle.active=nowShuffle();shuffle.invalidate();}
        if(repeat.active!=nowRepeat()>0||repeat.single!=(nowRepeat()==2)){repeat.active=nowRepeat()>0;repeat.single=nowRepeat()==2;repeat.invalidate();}
        progress.setEnabled(has&&nowDuration()>0&&!nowLoading());
        if(!seeking){long duration=nowDuration();progress.setProgress(duration>0?(int)(nowPosition()*1000/duration):0);put(timeLeft,clock(nowPosition()));put(timeRight,clock(duration));}
        if(barQueue!=null&&barQueue.active!=queueOpen()){barQueue.active=queueOpen();barQueue.invalidate();}
        if(sideQueue!=null&&queueOpen())sideQueueDrawn=drawQueue(sideQueue,sideQueueScroll,sideQueueDrawn,TEXT);
        if(sheetQueue!=null)sheetQueueDrawn=drawQueue(sheetQueue,sheetQueueScroll,sheetQueueDrawn,TEXT);
        if(wide!=null)updateWide();
    }
    private ImageView artwork(Track track){
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);image.setBackground(round(MUTED_BG,6));image.setClipToOutline(true);
        image.setImageResource(R.drawable.up_music);image.setImageTintList(android.content.res.ColorStateList.valueOf(MUTED));
        image.setContentDescription(track==null?getString(R.string.now_playing):track.album);
        if(track!=null)Artwork.load(this,image,track,io);return image;
    }
    /** Which service's music shows: every one of them, or one, under its own mark and ticked when chosen. */
    private void providers(View anchor){
        LinearLayout list=vertical();android.widget.PopupWindow window=menuWindow(list);
        String[] ids={"all","spotify","youtube","local"};int[] labels={R.string.all_sources,R.string.spotify,R.string.youtube,R.string.local};
        int[] marks={R.drawable.up_queue,R.drawable.up_spotify,R.drawable.up_youtubemusic,R.drawable.up_music};int[] brands={TEXT,0xff1ed760,0xffff0033,TEXT};
        for(int i=0;i<ids.length;i++){String id=ids[i];
            if(!signedIn(id))continue; // A service that is signed out has no music to show.
            list.addView(menuRow(marks[i],brands[i],getString(labels[i]),source.equals(id),()->{window.dismiss();selectSource(id);}));
            if(i==0)list.addView(menuRule());}
        for(String kind:MediaServer.KINDS)if(MediaServer.ready(this,kind))list.addView(menuRow(brandMark(kind),brandColor(kind),getString(MediaServer.label(kind)),source.equals(kind),()->{window.dismiss();selectSource(kind);}));
        dropMenu(window,anchor);
    }
    /** The card a menu opens in, as the desktop draws its pickers. */
    /** Opens a menu by its key: below it when it fits there, otherwise above it when there is more room above,
     *  and never taller than the room on that side, so the window's edge does not cut it off. */
    private void dropMenu(android.widget.PopupWindow window,View anchor){
        placeMenu(window,anchor,false);
        // A row that grows once shown, as the computer's does when it says what it plays, would push the menu past
        // the room it was given: the menu is measured and placed again whenever its rows change height.
        View rows=((ViewGroup)window.getContentView()).getChildAt(0);
        rows.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(b-t!=ob-ot)main.post(()->{if(alive&&window.isShowing())placeMenu(window,anchor,true);});});
    }
    /** Puts a menu below its key when it fits there or there is more room below, else above it; a menu taller than
     *  its room scrolls. */
    private void placeMenu(android.widget.PopupWindow window,View anchor,boolean shown){
        View content=window.getContentView();
        content.measure(View.MeasureSpec.makeMeasureSpec(window.getWidth()>0?window.getWidth():dp(228),View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int wanted=content.getMeasuredHeight();
        android.graphics.Rect frame=new android.graphics.Rect();anchor.getWindowVisibleDisplayFrame(frame);
        int[] at=new int[2];anchor.getLocationOnScreen(at);
        int gap=dp(6),edge=dp(8);
        int below=frame.bottom-(at[1]+anchor.getHeight())-gap-edge,above=at[1]-frame.top-gap-edge;
        boolean down=wanted<=below||below>=above;
        int height=down?Math.min(wanted,Math.max(below,dp(120))):Math.min(wanted,above);
        int y=down?gap:-(anchor.getHeight()+height+gap);
        window.setHeight(height);
        if(shown)window.update(anchor,0,y,window.getWidth(),height);else window.showAsDropDown(anchor,0,y,Gravity.END);
    }
    private android.widget.PopupWindow menuWindow(LinearLayout list){
        list.setPadding(dp(5),dp(5),dp(5),dp(5));GradientDrawable card=round(CARD,12);card.setStroke(dp(1),BORDER);list.setBackground(card);
        // A menu taller than the room it has scrolls, as one near the edge of a phone held sideways would be.
        ScrollView scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);scroll.addView(list);
        android.widget.PopupWindow window=new android.widget.PopupWindow(scroll,dp(228),-2,true);
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));window.setElevation(dp(10));window.setOutsideTouchable(true);
        return window;
    }
    private int sourceLabel(String provider){return switch(provider){case "spotify"->R.string.spotify;case "youtube"->R.string.youtube;case "local"->R.string.local;case "applemusic"->R.string.applemusic;case "deezer"->R.string.deezer;case "tidal"->R.string.tidal;case "jellyfin"->R.string.jellyfin;case "plex"->R.string.plex;case "subsonic"->R.string.subsonic;case "radio"->R.string.radio;default->R.string.all_sources;};}

    // ---- Accounts and sync (unchanged behaviour) -------------------------------------------------
    private void accounts(){open("accounts");}
    /** The desktop's account menu: each service under its own mark, the one whose music shows ticked, then the
     *  accounts and the settings, each set apart by a rule. */
    // ---- The listener's own picture, shown in place of the account icon.
    private Glyph userIcon;private Bitmap avatarPicture;private boolean avatarRead;
    private java.io.File avatarFile(){return new java.io.File(getFilesDir(),"avatar.jpg");}
    /** The picture chosen, or null when the plain icon stands. It is small and read once. */
    private Bitmap avatar(){
        if(!avatarRead){avatarRead=true;java.io.File file=avatarFile();avatarPicture=file.isFile()?BitmapFactory.decodeFile(file.getPath()):null;}
        return avatarPicture;
    }
    private void avatarChanged(Bitmap picture){avatarPicture=picture;avatarRead=true;if(userIcon!=null){userIcon.picture=picture;userIcon.invalidate();}if(page.equals("accounts"))showRows();}
    private void avatarActions(){
        List<Integer> labels=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
        // The phone's own picture chooser, which shows the gallery and asks for no permission; before Android 13 the
        // gallery app is asked instead. The file chooser stays for a picture that is kept somewhere else.
        labels.add(R.string.avatar_pick);actions.add(()->{
            Intent gallery=android.os.Build.VERSION.SDK_INT>=33?new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*")
                :new Intent(Intent.ACTION_PICK,android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            try{startActivityForResult(gallery,AVATAR);}
            catch(Exception none){
                try{startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),AVATAR);}
                catch(Exception neither){toast(R.string.avatar_failed);}
            }
        });
        labels.add(R.string.avatar_file);actions.add(()->{
            try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),AVATAR);}
            catch(Exception none){toast(R.string.avatar_failed);}
        });
        if(avatar()!=null){labels.add(R.string.avatar_remove);actions.add(()->{if(!avatarFile().delete()&&avatarFile().exists()){toast(R.string.avatar_failed);return;}avatarChanged(null);});}
        choose(R.string.avatar_custom,labels,actions);
    }
    /** Reads the picture chosen, keeps its middle as a square of 256 pixels in the app's own files, and shows it. Nothing else of it is kept. */
    private void avatarPicked(android.net.Uri uri){
        io.execute(()->{
            Bitmap square=null;
            try{
                final int SIDE=256;Bitmap read;
                if(android.os.Build.VERSION.SDK_INT>=28)read=android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(),uri),(decoder,info,from)->{
                    // The decoder turns the picture the way it was taken and shrinks it as it reads, so a large photo costs little memory.
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    float scale=Math.min(1f,SIDE/(float)Math.max(1,Math.min(w,h)));decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
                });
                else{
                    BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
                    try(java.io.InputStream in=getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,bounds);}
                    BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=1;
                    while(Math.min(bounds.outWidth,bounds.outHeight)/(options.inSampleSize*2)>=SIDE)options.inSampleSize*=2;
                    try(java.io.InputStream in=getContentResolver().openInputStream(uri)){read=BitmapFactory.decodeStream(in,null,options);}
                }
                if(read==null)throw new java.io.IOException("unreadable");
                int side=Math.min(read.getWidth(),read.getHeight());
                Bitmap middle=Bitmap.createBitmap(read,(read.getWidth()-side)/2,(read.getHeight()-side)/2,side,side);
                square=side==SIDE?middle:Bitmap.createScaledBitmap(middle,SIDE,SIDE,true);
                java.io.File part=new java.io.File(getFilesDir(),"avatar.part");
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(part)){if(!square.compress(Bitmap.CompressFormat.JPEG,90,out))throw new java.io.IOException("unwritten");}
                if(!part.renameTo(avatarFile())){part.delete();throw new java.io.IOException("unkept");}
            }catch(Throwable failed){android.util.Log.w("Sonora","avatar "+failed.getClass().getSimpleName());square=null;}
            Bitmap picture=square;
            main.post(()->{if(!alive)return;if(picture==null)toast(R.string.avatar_failed);else avatarChanged(picture);});
        });
    }
    private void accountMenu(View anchor){
        LinearLayout list=vertical();android.widget.PopupWindow window=menuWindow(list);
        String[] ids={"all","youtube","spotify","local"};int[] labels={R.string.all_sources,R.string.youtube,R.string.spotify,R.string.local};
        int[] marks={R.drawable.up_queue,R.drawable.up_youtubemusic,R.drawable.up_spotify,R.drawable.up_music};int[] brands={TEXT,0xffff0033,0xff1ed760,TEXT};
        for(int i=0;i<ids.length;i++){String id=ids[i];
            if(!signedIn(id))continue; // A service that is signed out has no music to show.
            list.addView(menuRow(marks[i],brands[i],getString(labels[i]),source.equals(id),()->{window.dismiss();selectSource(id);}));}
        // A server the user has signed in to shows its music like any other service.
        for(String kind:MediaServer.KINDS)if(MediaServer.ready(this,kind))list.addView(menuRow(brandMark(kind),brandColor(kind),getString(MediaServer.label(kind)),source.equals(kind),()->{window.dismiss();selectSource(kind);}));
        list.addView(menuRule());
        list.addView(menuRow(R.drawable.up_user,MUTED,getString(R.string.manage_accounts),false,()->{window.dismiss();open("accounts");}));
        list.addView(menuRow(R.drawable.up_image,MUTED,getString(R.string.avatar_custom),false,()->{window.dismiss();avatarActions();}));
        list.addView(menuRule());
        list.addView(menuRow(R.drawable.up_settings,MUTED,getString(R.string.settings),false,()->{window.dismiss();open("settings");}));
        dropMenu(window,anchor);
    }
    /** A row of a menu as the desktop draws it: a mark, a name, and a tick when it is the one chosen. */
    private View menuRow(int mark,int tint,String label,boolean chosen,Runnable action){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(10),0,dp(10),0);row.setMinimumHeight(dp(42));
        ImageView icon=new ImageView(this);icon.setImageDrawable(tinted(mark,tint,17));row.addView(icon,new LinearLayout.LayoutParams(dp(17),dp(17)));
        TextView name=text(label,14,TEXT);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(dp(12),0,dp(8),0);
        if(chosen)name.setTypeface(interBold);
        row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        if(chosen){ImageView tick=new ImageView(this);tick.setImageDrawable(tinted(R.drawable.up_check,TEXT,15));row.addView(tick,new LinearLayout.LayoutParams(dp(15),dp(15)));}
        android.graphics.drawable.Drawable press=selectable();
        row.setBackground(chosen?new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{round(ROW_ACTIVE,8),press}):press);
        row.setClipToOutline(true);row.setOutlineProvider(new android.view.ViewOutlineProvider(){@Override public void getOutline(View v,android.graphics.Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(8));}});
        row.setClickable(true);row.setFocusable(true);row.setContentDescription(label);row.setOnClickListener(v->action.run());
        return row;
    }
    private View menuRule(){
        View rule=new View(this);rule.setBackgroundColor(BORDER);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,Math.max(1,dp(0.7f)));lp.setMargins(dp(4),dp(5),dp(4),dp(5));rule.setLayoutParams(lp);return rule;
    }
    /** The desktop's streaming services page: who is signed in, then a card for each service Sonora plays from. */
    // ---- Scrobbling: the services a play is reported to, linked the way the desktop links them ------
    private static final int SCROBBLE=994;
    private static final String[] SCROBBLE_NAMES={"Last.fm","Libre.fm","ListenBrainz","Maloja","teal.fm"};
    private static String scrobbleName(String service){return SCROBBLE_NAMES[Math.max(0,Arrays.asList(Scrobbler.SERVICES).indexOf(service))];}
    private String scrobbleDetail(String service){
        return switch(service){case "lastfm"->getString(R.string.scrobble_lastfm_detail);case "listenbrainz"->getString(R.string.scrobble_listenbrainz_detail);case "maloja"->getString(R.string.scrobble_maloja_detail);case "tealfm"->getString(R.string.scrobble_tealfm_detail);default->null;};
    }
    private void scrobblingPage(){
        TextView crumb=text("‹  "+getString(R.string.settings),12,MUTED);crumb.setPadding(dp(2),dp(14),0,0);crumb.setOnClickListener(v->open("settings"));rows.addView(crumb);
        pageTitle(R.string.scrobbling);
        for(String service:Scrobbler.SERVICES){
            if(!Scrobbler.linked(this,service)){settingRow(scrobbleName(service),scrobbleDetail(service),valueChevron(getString(R.string.scrobble_connect)),()->scrobbleConnect(service));continue;}
            String who=Scrobbler.name(this,service);
            String detail=Scrobbler.keyRefused(this,service)?getString(R.string.scrobble_key_refused):who.isEmpty()?getString(R.string.scrobble_on):getString(R.string.scrobble_as,who);
            // The switch pauses the service; a tap on the row offers to unlink it.
            settingRow(scrobbleName(service),detail,toggleSwitch(Scrobbler.enabled(this,service),on->Scrobbler.setEnabled(this,service,on)),
                ()->dialog().setTitle(scrobbleName(service)).setMessage(detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.scrobble_disconnect,(d,w)->{Scrobbler.forget(this,service);showRows();}).show());
        }
        // A service that already reports its own plays is switched off here, so no listen counts twice.
        List<String> sources=new ArrayList<>();if(youtube.ready)sources.add("youtube");if(account.ready)sources.add("spotify");for(String kind:MediaServer.KINDS)if(MediaServer.ready(this,kind))sources.add(kind);
        if(sources.isEmpty())return;
        settingGroup(R.string.streaming_services);
        for(String from:sources){String label=getString(sourceLabel(from));
            settingRow(getString(R.string.scrobble_source,label),getString(R.string.scrobble_source_detail,label),toggleSwitch(Scrobbler.scrobbles(this,from),on->Scrobbler.setScrobbles(this,from,on)),null);}
    }
    /** What was typed for the service being approved on its own page, held until that page comes back. */
    private JSONObject scrobbleTyped;private String scrobbleFor;
    /** The form a service asks for. What is typed goes to the service once, for the account it makes, and is not kept. */
    private void scrobbleConnect(String service){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(6),dp(22),0);
        int plain=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,hidden=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,address=InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI;
        // Each field by the name the native side reads it under; a field of the last kind may be left empty.
        String[] names;int[] hints,kinds;int needed;int asks=0;String signup=null;
        switch(service){
            case "lastfm"->{names=new String[]{"key","secret"};hints=new int[]{R.string.scrobble_api_key,R.string.scrobble_secret};kinds=new int[]{plain,hidden};needed=2;asks=R.string.scrobble_request;signup="https://www.last.fm/api/account/create";}
            case "listenbrainz"->{names=new String[]{"token","server"};hints=new int[]{R.string.scrobble_token,R.string.scrobble_server_optional};kinds=new int[]{hidden,address};needed=1;asks=R.string.scrobble_token_request;signup="https://listenbrainz.org/settings/";}
            case "maloja"->{names=new String[]{"server","key"};hints=new int[]{R.string.scrobble_server_address,R.string.scrobble_api_key};kinds=new int[]{address,hidden};needed=2;}
            case "tealfm"->{names=new String[]{"identifier","password"};hints=new int[]{R.string.scrobble_handle,R.string.scrobble_app_password};kinds=new int[]{plain,hidden};needed=2;asks=R.string.scrobble_password_request;signup="https://bsky.app/settings/app-passwords";}
            default->{names=new String[0];hints=new int[0];kinds=new int[0];needed=0;}
        }
        EditText[] boxes=new EditText[names.length];
        for(int i=0;i<names.length;i++){boxes[i]=field(hints[i],kinds[i]);form.addView(boxes[i]);}
        String detail=scrobbleDetail(service);
        if(detail!=null){TextView note=text(detail,12,MUTED);note.setLineSpacing(0,1.2f);note.setPadding(dp(4),dp(10),dp(4),0);form.addView(note);}
        AlertDialog.Builder asking=dialog().setTitle(getString(R.string.scrobble_title,scrobbleName(service))).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.scrobble_connect,null);
        if(signup!=null)asking.setNeutralButton(asks,null);
        android.app.AlertDialog shown=asking.show();
        // The page that makes a key opens beside the form, which stays to take the key.
        String where=signup;if(where!=null)shown.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->openUrl(where));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        go.setOnClickListener(v->{
            JSONObject typed=new JSONObject();
            try{for(int i=0;i<names.length;i++){String value=boxes[i].getText().toString().trim();if(value.isEmpty()&&i<needed){boxes[i].requestFocus();return;}typed.put(names[i],value);}}catch(JSONException e){return;}
            go.setEnabled(false);go.setText(R.string.server_connecting);
            boolean approved=service.equals("lastfm")||service.equals("librefm");
            io.execute(()->{
                String failure=null;JSONObject step=null;
                try{if(approved)step=Scrobbler.begin(service,typed);else Scrobbler.connect(this,service,typed);}
                catch(Exception e){failure=SyncDiagnostics.code(e);android.util.Log.w("Sonora","scrobble "+service+" link failed: "+failure);}
                String failed=failure;JSONObject next=step;
                main.post(()->{
                    if(!alive)return;
                    if(failed!=null){go.setEnabled(true);go.setText(R.string.scrobble_connect);toast(failed.equals("scrobble_key_refused")?R.string.scrobble_key_refused:R.string.scrobble_failed);return;}
                    shown.dismiss();
                    if(next==null){showRows();return;}
                    scrobbleTyped=typed;scrobbleFor=service;
                    startActivityForResult(new Intent(this,ScrobbleLoginActivity.class).putExtra(ScrobbleLoginActivity.URL,next.optString("url")).putExtra(ScrobbleLoginActivity.CALLBACK,next.optString("callback"))
                        .putExtra(ScrobbleLoginActivity.TITLE,getString(R.string.scrobble_title,scrobbleName(service))),SCROBBLE);
                });
            });
        });
    }
    /** The approval page came back: its token is traded for the account. Without one the link was given up. */
    private void scrobbleApproved(String token){
        String service=scrobbleFor;JSONObject typed=scrobbleTyped;scrobbleFor=null;scrobbleTyped=null;
        if(token==null||service==null||typed==null)return;
        io.execute(()->{
            String failure=null;
            try{Scrobbler.finish(this,service,typed,token);}catch(Exception e){failure=SyncDiagnostics.code(e);android.util.Log.w("Sonora","scrobble "+service+" link failed: "+failure);}
            String failed=failure;
            main.post(()->{if(!alive)return;if(failed!=null)toast(failed.equals("scrobble_key_refused")?R.string.scrobble_key_refused:R.string.scrobble_failed);if(page.equals("scrobbling")||page.equals("settings"))showRows();});
        });
    }
    private void accountsPage(){
        TextView crumb=text("‹  "+getString(R.string.settings),12,MUTED);crumb.setPadding(dp(2),dp(14),0,0);crumb.setOnClickListener(v->open("settings"));rows.addView(crumb);
        pageTitle(R.string.streaming_services);
        String name=youtube.ready?youtube.name():null;
        if(name!=null&&!name.isEmpty()){
            LinearLayout who=horizontal();who.setGravity(Gravity.CENTER_VERTICAL);who.setPadding(0,dp(8),0,dp(16));
            ImageView face=placeholder("user");face.setBackground(round(MUTED_BG,999));
            if(avatar()!=null){face.setImageBitmap(avatar());face.setPadding(0,0,0,0);face.setScaleType(ImageView.ScaleType.CENTER_CROP);face.setClipToOutline(true);}
            face.setContentDescription(getString(R.string.avatar_custom));face.setClickable(true);face.setFocusable(true);face.setOnClickListener(v->avatarActions());
            who.addView(face,new LinearLayout.LayoutParams(dp(52),dp(52)));
            LinearLayout names=vertical();names.setPadding(dp(14),0,0,0);
            TextView title=text(name,18,TEXT);title.setTypeface(interBold);names.addView(title);
            TextView line=text(getString(R.string.youtube),12,MUTED);line.setPadding(0,dp(4),0,0);names.addView(line);
            who.addView(names);rows.addView(who);
        }
        List<View> cards=new ArrayList<>();
        cards.add(serviceCard(getString(R.string.youtube),"youtube",youtube.ready,source.equals("youtube"),youtube.ready?getString(source.equals("youtube")?R.string.in_use:R.string.signed_in):null,youtube.ready?null:getString(R.string.sign_in),this::youtubeActions));
        boolean spotify=account.ready;
        cards.add(serviceCard(getString(R.string.spotify),"spotify",spotify,source.equals("spotify"),spotify?getString(source.equals("spotify")?R.string.in_use:R.string.signed_in):null,spotify?null:account.busy?getString(account.status):getString(R.string.sign_in),this::spotifyActions));
        // The desktop's other services, in its order.
        for(String kind:new String[]{"applemusic","tidal","deezer","jellyfin","plex","subsonic"}){
            boolean on=MediaServer.ready(this,kind);
            String state=!on?null:source.equals(kind)?getString(R.string.in_use):MediaServer.name(this,kind);
            cards.add(serviceCard(getString(MediaServer.label(kind)),kind,on,source.equals(kind),state,on?null:getString(R.string.sign_in),()->serverActions(kind)));}
        int local=0;for(Track t:library.all())if(t.source.equals("local"))local++;
        cards.add(serviceCard(getString(R.string.local),"local",true,source.equals("local"),getString(R.string.song_count,local),null,this::localActions));
        boolean linked=DesktopLink.paired(this);
        cards.add(serviceCard(getString(R.string.desktop_link),"desktop",linked,false,linked?DesktopLink.name(this):null,linked?null:getString(R.string.desktop_pair),this::desktopActions));
        grid(cards,columns(2,220),0);
        for(String provider:new String[]{"spotify","youtube"}){
            String status=getSharedPreferences(provider+"_library",0).getString("sync_status","");
            if(!status.isEmpty()){TextView t=text(getString(sourceLabel(provider))+"\n"+status,12,MUTED);t.setLineSpacing(0,1.2f);t.setPadding(dp(2),dp(14),0,0);rows.addView(t);}
        }
        if(MediaServer.ready(this,"deezer")||MediaServer.ready(this,"applemusic")){TextView previews=text(getString(R.string.preview_only_detail),12,MUTED);previews.setLineSpacing(0,1.2f);previews.setPadding(dp(2),dp(16),0,0);rows.addView(previews);}
        TextView limitation=text(getString(R.string.youtube_login_limit),12,MUTED);limitation.setLineSpacing(0,1.2f);limitation.setPadding(dp(2),dp(16),0,dp(4));rows.addView(limitation);
        LinearLayout tools=horizontal();button(tools,R.string.copy_sync_diagnostics,()->SyncDiagnostics.copy(this),false);rows.addView(tools);
    }
    /** Each service's own mark, and the colour it takes while its music is the one showing. */
    private static int brandMark(String kind){return switch(kind){case "youtube"->R.drawable.up_youtubemusic;case "spotify"->R.drawable.up_spotify;case "applemusic"->R.drawable.up_applemusic;case "tidal"->R.drawable.up_tidal;case "deezer"->R.drawable.up_deezer;case "jellyfin"->R.drawable.up_jellyfin;case "plex"->R.drawable.up_plex;case "subsonic"->R.drawable.up_subsonic;case "desktop"->R.drawable.up_monitor;default->R.drawable.up_music;};}
    private int brandColor(String kind){return switch(kind){case "youtube"->0xffff0033;case "spotify"->0xff1ed760;case "applemusic"->0xfffa243c;case "deezer"->0xffa238ff;case "jellyfin"->0xffaa5cc3;case "plex"->0xffe5a00d;case "subsonic"->0xffff9a07;default->TEXT;};}
    /** A service as the desktop's card: its mark and name, solid once signed in and outlined darker while its music
     *  shows, dashed with "sign in" at its end while it waits for one. With no action it is a service this app
     *  cannot play yet. */
    private View serviceCard(String name,String kind,boolean on,boolean active,String state,String side,Runnable action){
        LinearLayout card=horizontal();card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(14),dp(12),dp(14),dp(12));card.setMinimumHeight(dp(68));
        GradientDrawable shape=round(on?CARD:BG,12);if(on)shape.setStroke(dp(1),active?MUTED:BORDER);else shape.setStroke(dp(1),BORDER,dp(5),dp(4));card.setBackground(shape);
        ImageView mark=new ImageView(this);mark.setImageDrawable(tinted(brandMark(kind),active?brandColor(kind):on?TEXT:MUTED,24));if(!on)mark.setAlpha(0.7f);card.addView(mark,new LinearLayout.LayoutParams(dp(26),dp(26)));
        LinearLayout names=vertical();names.setPadding(dp(12),0,dp(6),0);
        TextView title=text(name,15,on?TEXT:MUTED);title.setTypeface(interBold);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);names.addView(title);
        if(state!=null&&!state.isEmpty()){TextView line=text(state,11,MUTED);line.setSingleLine(true);line.setEllipsize(TextUtils.TruncateAt.END);line.setPadding(0,dp(2),0,0);names.addView(line);}
        card.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        if(side!=null&&!side.isEmpty()){TextView end=text(side,13,MUTED);end.setSingleLine(true);card.addView(end);}
        else if(active&&action!=null){ImageView more=new ImageView(this);more.setImageDrawable(tinted(R.drawable.up_external,TEXT,16));card.addView(more,new LinearLayout.LayoutParams(dp(18),dp(18)));}
        card.setContentDescription(name+(state==null?"":"，"+state)+(side==null?"":"，"+side));
        if(action!=null){card.setClickable(true);card.setFocusable(true);card.setForeground(selectable());card.setOnClickListener(v->action.run());}else card.setAlpha(0.75f);
        return card;
    }
    /** The services in a row of marks, as the desktop's settings show them: in colour once signed in, grey until then. */
    private View serviceMarks(){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);
        String[] kinds={"youtube","spotify","applemusic","tidal","deezer","jellyfin","plex","subsonic","local"};
        for(String kind:kinds){
            boolean on=kind.equals("youtube")?youtube.ready:kind.equals("spotify")?account.ready:kind.equals("local")||(MediaServer.is(kind)&&MediaServer.ready(this,kind));
            ImageView mark=new ImageView(this);mark.setImageDrawable(tinted(brandMark(kind),on?brandColor(kind):MUTED,16));if(!on)mark.setAlpha(0.45f);
            LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(17),dp(17));at.leftMargin=dp(7);row.addView(mark,at);
        }
        ImageView more=new ImageView(this);more.setImageDrawable(tinted(R.drawable.up_forward,MUTED,14));LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(14),dp(14));at.leftMargin=dp(8);row.addView(more,at);
        return row;
    }
    /** Runs what was picked from a short list, each item with its action. */
    // ---- Language ---------------------------------------------------------------------------------
    /** The languages Sonora carries, by tag, each named in itself. The first is the phone's own. Every other language the desktop
     *  is written in is a pack the listener downloads from GitHub (see Languages), so the app holds only these six. */
    private static final String[] LANGUAGE_TAGS={"","zh-TW","zh-CN","en","ja","ko","es"};
    private static final String[] LANGUAGE_NAMES={null,"繁體中文","简体中文","English","日本語","한국어","Español"};
    /** The tag of the language chosen for Sonora; empty while it follows the phone. */
    private String language(){
        if(Build.VERSION.SDK_INT>=33){LocaleList chosen=getSystemService(LocaleManager.class).getApplicationLocales();return chosen.isEmpty()?"":chosen.get(0).toLanguageTag();}
        return view().getString("language","");
    }
    private String languageName(String tag){
        for(int i=1;i<LANGUAGE_TAGS.length;i++)if(LANGUAGE_TAGS[i].equalsIgnoreCase(tag))return LANGUAGE_NAMES[i];
        String packed=Languages.name(this,tag);if(packed!=null)return packed;
        // a tag the system settings gave in another spelling, such as zh-Hant-TW or de-AT
        if(!tag.isEmpty()){
            Locale l=Locale.forLanguageTag(tag);
            String pack=Languages.tagFor(this,new LocaleList(l));
            if(pack!=null&&(packed=Languages.name(this,pack))!=null)return packed;
            boolean traditional="Hant".equals(l.getScript())||(l.getScript().isEmpty()&&("TW".equals(l.getCountry())||"HK".equals(l.getCountry())||"MO".equals(l.getCountry())));
            for(int i=1;i<LANGUAGE_TAGS.length;i++){
                if(!Locale.forLanguageTag(LANGUAGE_TAGS[i]).getLanguage().equals(l.getLanguage()))continue;
                // the two kinds of Chinese part by script
                if(l.getLanguage().equals("zh")&&traditional!=LANGUAGE_TAGS[i].equals("zh-TW"))continue;
                return LANGUAGE_NAMES[i];
            }
        }
        return getString(R.string.language_system);
    }
    // ---- Updates ------------------------------------------------------------------------------------
    private boolean updateAsking;
    private boolean updatesAuto(){return view().getBoolean("update_auto",true);}
    /** Whether versions handed out for testing, before they are released, are offered too. */
    private boolean updatePreviews(){return view().getBoolean("update_preview",false);}
    /** Looks for a newer Sonora: on opening, once a day at most and only when that is wanted, and whenever asked
     *  from the settings. One the listener put off is not offered again on opening; asking offers it. */
    private void checkUpdate(boolean asked){
        if(updateAsking)return;
        var kept=getSharedPreferences("updates",0);
        if(!asked&&(!updatesAuto()||Math.abs(System.currentTimeMillis()-kept.getLong("checked",0))<24*3600*1000L))return;
        updateAsking=true;
        io.execute(()->{
            Updates.Release found=null;Exception trouble=null;
            try{found=Updates.newer(this,updatePreviews());}catch(Exception e){trouble=e;android.util.Log.w("Sonora","update check failed: "+e);}
            Updates.Release release=found;Exception failed=trouble;
            main.post(()->{
                updateAsking=false;if(!alive)return;
                if(failed!=null){if(asked)toast(R.string.update_failed);return;}
                kept.edit().putLong("checked",System.currentTimeMillis()).apply();
                if(release==null){android.util.Log.i("Sonora","update check: "+Updates.installed(this)+" is the latest");if(asked)toast(R.string.update_none);return;}
                android.util.Log.i("Sonora","update check: "+release.name()+" is published, this is "+Updates.installedName(this,release));
                String later=kept.getString("later","");
                if(!asked&&(release.key().equals(later)||release.version.equals(later)))return;
                // What is new goes under the offer, where the release says.
                String offer=getString(R.string.update_available,release.name(),Updates.installedName(this,release));
                if(!release.notes.isEmpty())offer+="\n\n"+getString(R.string.update_whats_new)+"\n"+release.notes;
                dialog().setTitle(R.string.updates).setMessage(offer)
                    .setPositiveButton(R.string.update_install,(d,which)->installUpdate(release))
                    .setNegativeButton(R.string.update_later,(d,which)->kept.edit().putString("later",release.key()).apply()).show();
            });
        });
    }
    /** Downloads the release, showing how far it has come and a way to stop, and hands it to the system's
     *  installer, which asks before it installs. */
    private void installUpdate(Updates.Release release){
        var cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        LinearLayout body=vertical();body.setPadding(dp(24),dp(12),dp(24),0);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(1000);bar.setIndeterminate(true);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(PRIMARY));bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PRIMARY));
        TextView count=text("",13,MUTED);count.setPadding(0,dp(8),0,0);
        body.addView(bar,new LinearLayout.LayoutParams(-1,-2));body.addView(count);
        AlertDialog shown=dialog().setTitle(R.string.update_downloading).setView(body).setCancelable(false)
            .setNegativeButton(R.string.cancel,(d,which)->cancelled.set(true)).show();
        io.execute(()->{
            try{
                java.io.File apk=Updates.download(this,release,(done,total)->main.post(()->{
                    if(!alive||!shown.isShowing())return;
                    if(total>0){bar.setIndeterminate(false);bar.setProgress((int)Math.min(1000,done*1000/total));}
                    count.setText(total>0?megabytes(done)+" / "+megabytes(total)+" MB":megabytes(done)+" MB");
                }),cancelled);
                main.post(()->{if(shown.isShowing())try{shown.dismiss();}catch(Exception ignored){}});
                Updates.install(this,apk);
            }catch(Exception e){
                android.util.Log.w("Sonora","update not downloaded: "+e);
                main.post(()->{if(shown.isShowing())try{shown.dismiss();}catch(Exception ignored){}if(alive&&!cancelled.get())toast(R.string.update_download_failed);});
            }
        });
    }
    private static String megabytes(long bytes){return String.format(Locale.ROOT,"%.1f",bytes/1048576.0);}
    /** The phone's own language, the six Sonora carries, the packs installed, and a way to more. */
    private void languageActions(){
        List<String> names=new ArrayList<>(),tags=new ArrayList<>();
        names.add(getString(R.string.language_system));tags.add("");
        for(int i=1;i<LANGUAGE_TAGS.length;i++){names.add(LANGUAGE_NAMES[i]);tags.add(LANGUAGE_TAGS[i]);}
        List<String[]> packs=Languages.installed(this);
        for(String[] pack:packs){names.add(pack[1]);tags.add(pack[0]);}
        names.add(getString(R.string.language_more));tags.add(null);
        // The six Sonora carries are part of it; only a downloaded one can go.
        if(!packs.isEmpty()){names.add(getString(R.string.language_delete));tags.add("-");}
        dialog().setTitle(R.string.language).setItems(names.toArray(new String[0]),(d,which)->{String tag=tags.get(which);if(tag==null)moreLanguages();else if(tag.equals("-"))deleteLanguages();else setLanguage(tag);})
            .setNegativeButton(R.string.cancel,null).show();
    }
    /** The downloaded languages, to delete one of them. */
    private void deleteLanguages(){
        List<String[]> packs=Languages.installed(this);if(packs.isEmpty())return;
        String[] names=new String[packs.size()];for(int i=0;i<names.length;i++)names[i]=packs.get(i)[1];
        dialog().setTitle(R.string.language_delete).setItems(names,(d,which)->confirmDelete(packs.get(which)[0],packs.get(which)[1])).setNegativeButton(R.string.cancel,null).show();
    }
    private void confirmDelete(String tag,String name){
        dialog().setTitle(name).setMessage(getString(R.string.language_delete_ask,name)).setPositiveButton(R.string.language_remove,(d,which)->removeLanguage(tag)).setNegativeButton(R.string.cancel,null).show();
    }
    /** The packs published on GitHub: an installed one is marked ✓, one with a newer version on GitHub ↻. */
    private boolean languagesAsked;
    private void moreLanguages(){
        // The list can take a few seconds to come: the page says it is on its way, and a second tap asks for nothing more.
        if(languagesAsked)return;
        languagesAsked=true;notice(getString(R.string.loading));
        io.execute(()->{
            List<Languages.Pack> packs;
            try{packs=Languages.available();}
            catch(Exception e){android.util.Log.w("Sonora","language list failed: "+e);main.post(()->{languagesAsked=false;if(!isDestroyed()){notice("");toast(R.string.language_list_failed);}});return;}
            main.post(()->{
                languagesAsked=false;
                if(isFinishing()||isDestroyed())return;
                notice("");
                String[] names=new String[packs.size()];
                for(int i=0;i<names.length;i++){
                    Languages.Pack pack=packs.get(i);boolean have=Languages.isInstalled(this,pack.tag);
                    names[i]=pack.name+(!have?"":pack.sha256.equalsIgnoreCase(Languages.installedSha(this,pack.tag))?"  ✓":"  ↻");
                }
                dialog().setTitle(R.string.language_more).setItems(names,(d,which)->packActions(packs.get(which))).setNegativeButton(R.string.cancel,null).show();
            });
        });
    }
    /** A pack not installed, or older than GitHub's, is downloaded and used; an installed one can be used or removed. */
    private void packActions(Languages.Pack pack){
        boolean current=Languages.isInstalled(this,pack.tag)&&pack.sha256.equalsIgnoreCase(Languages.installedSha(this,pack.tag));
        if(!current){installLanguage(pack);return;}
        String[] items={getString(R.string.language_use),getString(R.string.language_remove)};
        dialog().setTitle(pack.name).setItems(items,(d,which)->{if(which==0)setLanguage(pack.tag);else confirmDelete(pack.tag,pack.name);}).setNegativeButton(R.string.cancel,null).show();
    }
    private void installLanguage(Languages.Pack pack){
        Toast.makeText(this,getString(R.string.language_installing,pack.name),Toast.LENGTH_SHORT).show();
        io.execute(()->{
            try{Languages.install(this,pack);}
            catch(Exception e){android.util.Log.w("Sonora","language pack "+pack.tag+" failed: "+e);main.post(()->{if(!isDestroyed())toast(R.string.language_install_failed);});return;}
            main.post(()->{
                if(isDestroyed())return;
                // a newer copy of the language on screen shows at once; a new language is switched to
                if(pack.tag.equalsIgnoreCase(language())||pack.tag.equalsIgnoreCase(Languages.tagFor(this,Languages.wanted(this,getResources().getConfiguration()))))recreate();
                else setLanguage(pack.tag);
            });
        });
    }
    /** A pack removed while it is the language chosen sends Sonora back to the phone's own. */
    private void removeLanguage(String tag){
        boolean showing=tag.equalsIgnoreCase(Languages.tagFor(this,Languages.wanted(this,getResources().getConfiguration())));
        Languages.remove(this,tag);
        if(tag.equalsIgnoreCase(language()))setLanguage("");
        else if(showing)recreate();
    }
    /** From Android 13 the system keeps the choice and applies it to the whole app, widget and notification
     *  included; before that it is kept here and applies to this screen. */
    private void setLanguage(String tag){
        if(tag.equalsIgnoreCase(language()))return;
        view().edit().putString("language",tag).apply();
        if(Build.VERSION.SDK_INT>=33)getSystemService(LocaleManager.class).setApplicationLocales(tag.isEmpty()?LocaleList.getEmptyLocaleList():LocaleList.forLanguageTags(tag));
        else recreate();
    }
    /** A downloaded language's words over the app's own; see Languages. */
    private final Languages.Holder words=new Languages.Holder();
    @Override public android.content.res.Resources getResources(){
        android.content.res.Resources base=super.getResources();
        return words==null?base:words.get(this,base);
    }
    @Override protected void attachBaseContext(Context base){
        String tag=Build.VERSION.SDK_INT>=33?"":base.getSharedPreferences("view",0).getString("language","");
        if(tag.isEmpty()){super.attachBaseContext(base);return;}
        android.content.res.Configuration to=new android.content.res.Configuration(base.getResources().getConfiguration());to.setLocale(Locale.forLanguageTag(tag));
        super.attachBaseContext(base.createConfigurationContext(to));
    }
    private void choose(int title,List<Integer> labels,List<Runnable> actions){
        String[] names=new String[labels.size()];for(int i=0;i<names.length;i++)names[i]=getString(labels.get(i));
        dialog().setTitle(title).setItems(names,(d,which)->actions.get(which).run()).setNegativeButton(R.string.cancel,null).show();
    }
    private void spotifyActions(){
        List<Integer> labels=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
        if(account.ready){
            if(SpotifyWeb.ready(this)){labels.add(R.string.spotify_devices);actions.add(this::spotifyDevices);}
            if(!spotifyBusy&&!account.busy){labels.add(R.string.sync_library);actions.add(this::syncSpotify);labels.add(R.string.spotify_relogin);actions.add(this::loginSpotify);}
            labels.add(R.string.logout);actions.add(()->confirmSignOut(R.string.logout,()->{spotifyRevision++;forgetHome("spotify");if(PlaybackService.current!=null&&PlaybackService.current.source.equals("spotify"))PlaybackService.command(this,"stop");account.logout();if(source.equals("spotify"))source="all";library.synced("spotify",Collections.emptyList());getSharedPreferences("spotify_library",0).edit().clear().apply();loadPlaylists();drawTabs();showRows();}));
        }else if(!account.busy&&account.web()){labels.add(R.string.spotify_web_login);actions.add(this::loginSpotify);}
        if(!account.busy){labels.add(R.string.spotify_client);actions.add(this::spotifyClient);}
        labels.add(R.string.soloist_phone);actions.add(this::soloistPhone);
        if(labels.isEmpty()){toast(account.status);return;}
        choose(R.string.spotify,labels,actions);
    }
    /** Spotify's Soloist player run on this phone (Soloist.java): its API key, its download, and starting it. Experimental. */
    private void soloistPhone(){soloistPhone(false);}
    /** With `download`, the build is downloaded again at once: the reminder of its last days asked for that. */
    private void soloistPhone(boolean download){
        if(!Soloist.supported(this)){toast(R.string.soloist_phone_unsupported);return;}
        // What may go wrong is read and agreed to once, before anything of Soloist is set up; it stays a tap away after.
        if(!getSharedPreferences("soloist",0).getBoolean("warned",false)){soloistWarning(()->{getSharedPreferences("soloist",0).edit().putBoolean("warned",true).apply();soloistPhone(download);});return;}
        LinearLayout form=vertical();form.setPadding(dp(22),dp(6),dp(22),0);
        TextView status=text("",14,TEXT);status.setLineSpacing(0,1.25f);status.setPadding(dp(4),dp(4),dp(4),dp(10));form.addView(status);
        TextView warning=text(getString(R.string.soloist_phone_warning_short),12,TEXT);warning.setTypeface(warning.getTypeface(),android.graphics.Typeface.BOLD);warning.setLineSpacing(0,1.25f);warning.setPadding(dp(4),0,dp(4),dp(8));
        warning.setOnClickListener(v->soloistWarning(null));form.addView(warning);
        TextView about=text(getString(R.string.soloist_phone_detail),12,MUTED);about.setLineSpacing(0,1.25f);about.setPadding(dp(4),0,dp(4),dp(8));form.addView(about);
        EditText key=field(R.string.soloist_phone_key_hint,android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        key.setText(Soloist.key(this));form.addView(key);
        LinearLayout links=new LinearLayout(this);links.setOrientation(LinearLayout.HORIZONTAL);
        Button getKey=new Button(this);getKey.setAllCaps(false);getKey.setText(R.string.soloist_phone_get_key);getKey.setOnClickListener(v->openUrl(Soloist.DASHBOARD));links.addView(getKey);
        Button copy=new Button(this);copy.setAllCaps(false);copy.setText(R.string.soloist_phone_copy_log);
        copy.setOnClickListener(v->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Soloist",Soloist.log()));toast(R.string.soloist_phone_log_copied);});
        links.addView(copy);form.addView(links);
        // Android wants a notification of Soloist while it runs; the listener may hide it there, and only there.
        Button notices=new Button(this);notices.setAllCaps(false);notices.setText(R.string.soloist_phone_notifications);
        notices.setOnClickListener(v->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()).putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,SoloistService.CHANNEL));}
            catch(Exception e){try{startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));}catch(Exception ignored){}}
        });
        // What Soloist plays, whoever started it: a song picked for this phone in a Spotify app shows nowhere else in Sonora.
        Button playing=new Button(this);playing.setAllCaps(false);playing.setText(R.string.soloist_now);
        playing.setOnClickListener(v->SoloistNowScreen.open(this,dialog(),TEXT,MUTED,PRIMARY,io,this::loginSpotify));
        LinearLayout more=new LinearLayout(this);more.setOrientation(LinearLayout.HORIZONTAL);more.addView(notices);more.addView(playing);form.addView(more);
        android.widget.CheckBox idle=new android.widget.CheckBox(this);idle.setText(R.string.soloist_phone_idle_stop);idle.setTextColor(TEXT);idle.setTextSize(13);
        idle.setChecked(SoloistService.idleStop(this));idle.setOnCheckedChangeListener((b,on)->SoloistService.idleStop(this,on));form.addView(idle);
        TextView terms=text(getString(R.string.soloist_phone_terms),11,MUTED);terms.setPadding(dp(4),dp(6),dp(4),0);terms.setOnClickListener(v->openUrl(Soloist.TERMS));form.addView(terms);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        android.app.AlertDialog shown=dialog().setTitle(R.string.soloist_phone).setView(scroll).setNegativeButton(R.string.close,null)
            .setNeutralButton(R.string.soloist_phone_download,null).setPositiveButton(R.string.soloist_phone_start,null).show();
        Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE),fetch=shown.getButton(android.app.AlertDialog.BUTTON_NEUTRAL);
        java.util.concurrent.atomic.AtomicBoolean downloading=new java.util.concurrent.atomic.AtomicBoolean(),cancelled=new java.util.concurrent.atomic.AtomicBoolean();String[] version={null};
        Runnable show=()->{
            if(!alive||!shown.isShowing())return;
            boolean installed=Soloist.installed(this),running=Soloist.running();
            Soloist.State state=Soloist.state();
            String text;
            if(downloading.get())text=status.getText().toString();
            else if(!installed)text=getString(R.string.soloist_phone_state_missing);
            else if(running&&state==Soloist.State.WAITING_LOGIN)text=getString(Soloist.loginText(this));
            else if(running&&state==Soloist.State.RUNNING)text=getString(R.string.soloist_phone_state_running);
            else if(running)text=getString(R.string.soloist_phone_state_starting);
            else if(Soloist.expired())text=getString(R.string.soloist_phone_state_expired);
            else if(Soloist.keyRefused())text=getString(R.string.soloist_phone_key_refused);
            else if(Soloist.exitCode()!=Integer.MIN_VALUE)text=getString(R.string.soloist_phone_state_stopped,Soloist.exitCode());
            else if(version[0]!=null)text=getString(R.string.soloist_phone_state_ready,Soloist.shortVersion(version[0]),Soloist.daysLeft(version[0]));
            else text=getString(R.string.soloist_phone_state_checking);
            if(running&&Soloist.keyRefused())text=text+"\n"+getString(R.string.soloist_phone_key_refused);
            if(installed&&!downloading.get()&&Soloist.newer(this))text=text+"\n"+getString(R.string.soloist_phone_newer);
            status.setText(text);
            go.setText(running?R.string.soloist_phone_stop:R.string.soloist_phone_start);go.setEnabled(installed&&!downloading.get());
            fetch.setText(installed?R.string.soloist_phone_update:R.string.soloist_phone_download);fetch.setEnabled(!downloading.get()&&!running);
        };
        Soloist.Listener listener=()->main.post(show);Soloist.listen(listener);
        shown.setOnDismissListener(d->{Soloist.unlisten(listener);cancelled.set(true);});
        show.run();
        if(Soloist.installed(this))io.execute(()->{version[0]=Soloist.version(this);main.post(show);});
        Runnable again=()->{
            // The reminders of the build's last days are notifications.
            requestNotificationPermission();
            // A Soloist that runs is stopped by the download, and started again with the new build.
            boolean ran=Soloist.running();
            downloading.set(true);cancelled.set(false);status.setText(getString(R.string.soloist_phone_downloading,""));show.run();
            io.execute(()->{
                String failed=null;
                try{Soloist.download(this,(done,total)->main.post(()->{if(alive&&shown.isShowing())status.setText(getString(R.string.soloist_phone_downloading,total>0?(done*100/total)+"%":String.format(Locale.ROOT,"%.1f MB",done/1048576.0)));}),cancelled);}
                catch(Exception e){failed=String.valueOf(e.getMessage());Soloist.note("download failed: "+e);}
                String found=failed==null?Soloist.version(this):null;String problem=failed;
                main.post(()->{
                    downloading.set(false);version[0]=found;if(problem!=null&&alive)Toast.makeText(this,getString(R.string.soloist_phone_failed,problem),Toast.LENGTH_LONG).show();
                    if(ran&&!Soloist.running()&&!Soloist.key(this).isEmpty())try{SoloistService.again(this);}catch(RuntimeException e){Soloist.note("not started again: "+e);}
                    show.run();
                });
            });
        };
        fetch.setOnClickListener(v->again.run());
        if(download&&!downloading.get())again.run();
        go.setOnClickListener(v->{
            if(Soloist.running()){SoloistService.stop(this);return;}
            String typed=key.getText().toString().trim();
            if(typed.isEmpty()){toast(R.string.soloist_phone_need_key);return;}
            try{Soloist.saveKey(this,typed);}catch(Exception e){Toast.makeText(this,getString(R.string.soloist_phone_failed,String.valueOf(e.getMessage())),Toast.LENGTH_LONG).show();return;}
            requestNotificationPermission();
            SoloistService.start(this);status.setText(R.string.soloist_phone_state_starting);
        });
    }
    /** What running Soloist on a phone may cost and where it may fail. With `agreed`, it is asked before going on;
     *  without, it is only read again. */
    private void soloistWarning(Runnable agreed){
        android.app.AlertDialog.Builder asked=dialog().setTitle(R.string.soloist_phone_warning_title).setMessage(R.string.soloist_phone_warning);
        if(agreed==null)asked.setPositiveButton(R.string.close,null);
        else asked.setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.soloist_phone_warning_accept,(d,w)->agreed.run());
        asked.show();
    }
    /** The Client ID of the app the user registered with Spotify, and what that registration has to hold. */
    private void spotifyClient(){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(6),dp(22),0);
        EditText id=field(R.string.spotify_client_hint,android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);id.setText(SpotifyWeb.clientId(this));form.addView(id);
        TextView note=text(getString(R.string.spotify_client_note,getPackageName(),SpotifyWeb.fingerprint(this),SpotifyWeb.REDIRECT),12,MUTED);note.setLineSpacing(0,1.25f);note.setTextIsSelectable(true);note.setPadding(dp(4),dp(10),dp(4),0);form.addView(note);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        android.app.AlertDialog shown=dialog().setTitle(R.string.spotify_client).setView(scroll).setNegativeButton(R.string.cancel,null).setNeutralButton(R.string.spotify_client_page,null).setPositiveButton(R.string.save,null).show();
        shown.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->openUrl("https://developer.spotify.com/dashboard"));
        shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String typed=id.getText().toString().trim().toLowerCase(Locale.ROOT);
            if(!typed.isEmpty()&&!SpotifyWeb.valid(typed)){toast(R.string.spotify_client_invalid);return;}
            if(typed.equals(SpotifyWeb.clientId(this))){shown.dismiss();return;}
            Runnable change=()->{
                spotifyRevision++;spotifyWasReady=false;
                if(PlaybackService.current!=null&&PlaybackService.current.source.equals("spotify"))PlaybackService.command(this,"stop");
                account.useClient(typed);library.synced("spotify",Collections.emptyList());getSharedPreferences("spotify_library",0).edit().clear().apply();loadPlaylists();showRows();
                shown.dismiss();if(!typed.isEmpty())loginSpotify();
            };
            // Changing the app signs the account out, so it is asked first when one is signed in.
            if(account.ready)confirmSignOut(R.string.spotify_client_change,change);else change.run();
        });
    }
    private void youtubeActions(){
        if(!youtube.ready){startActivityForResult(new Intent(this,YouTubeLoginActivity.class),992);return;}
        List<Integer> labels=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
        if(!youtubeBusy){labels.add(R.string.sync_library);actions.add(this::syncYouTube);labels.add(R.string.youtube_select_account);actions.add(this::selectYouTubeAccount);}
        labels.add(R.string.youtube_logout);actions.add(()->confirmSignOut(R.string.youtube_logout,()->{youtubeRevision++;forgetHome("youtube");youtube.logout();if(source.equals("youtube"))source="all";library.synced("youtube",Collections.emptyList());getSharedPreferences("youtube_library",0).edit().clear().apply();loadPlaylists();CookieManager.getInstance().removeAllCookies(null);drawTabs();showRows();}));
        choose(R.string.youtube,labels,actions);
    }
    // ---- The Sonora on the computer, reached over the local network.
    /** On opening, a Sonora found on this network that the phone is not paired with yet is offered once. */
    private void offerDesktop(){
        if(DesktopLink.paired(this)||view().getBoolean("desktop_never",false))return;
        io.execute(()->{
            Map<String,String> found=DesktopLink.find();if(found.isEmpty())return;
            String name=found.values().iterator().next();
            main.post(()->{
                if(!alive||isFinishing()||DesktopLink.paired(this))return;
                dialog().setTitle(R.string.desktop_link).setMessage(getString(R.string.desktop_offer,name))
                    .setPositiveButton(R.string.desktop_offer_yes,(d,w)->pairDesktop())
                    .setNegativeButton(R.string.desktop_offer_later,null)
                    .setNeutralButton(R.string.desktop_offer_never,(d,w)->view().edit().putBoolean("desktop_never",true).apply()).show();
            });
        });
    }
    /** The connection the computer pushes a song over. It is held only while this app is in front. */
    private java.net.Socket[] desktopWait;
    private View barDevice;
    /** The key by the heart that opens the playback device menu shows only while a computer is paired. */
    /** The device keys stay whether a computer is paired or not: unpaired, they are where it is paired again. */
    private void showDeviceKeys(){if(barDevice!=null)barDevice.setVisibility(View.VISIBLE);}
    // ---- Playback sync with the computer: one of the two sounds, the other shows it ------------------------
    /** The song the paired computer plays while this phone is silent. The player shows it, its time and its lyrics
     *  as if it played here, and the player's keys act on the computer; "Play on phone" moves the sound over. Null
     *  while the computer plays nothing, while the phone sounds itself, or with playback sync turned off. */
    private Track follow;
    private boolean followPlaying,followShuffle,followLiked,followBusy,followKnown,computerPlayed,phoneSounded;
    private int followRepeat,followLost,followTicks;
    private long followPosition,followAt,followDuration;
    private boolean followOn(){return view().getBoolean("desktop_follow",true);}
    /** Whether the computer's song was the one shown here last, and not a song of the phone's: kept across a restart,
     *  so that a computer left paused still shows here, and the play key goes on with its song and not the phone's. */
    private boolean followedLast(){return view().getBoolean("desktop_follow_last",false);}
    private boolean sounding(){return PlaybackService.current!=null&&(PlaybackService.playing||PlaybackService.loading);}
    private boolean following(){return follow!=null&&!sounding();}
    private Track nowTrack(){return following()?follow:PlaybackService.current;}
    private boolean nowPlays(){return following()?followPlaying:PlaybackService.playing;}
    private boolean nowLoading(){return !following()&&PlaybackService.loading;}
    private boolean nowShuffle(){return following()?followShuffle:PlaybackService.shuffle;}
    private int nowRepeat(){return following()?followRepeat:PlaybackService.repeat;}
    private long nowDuration(){return following()?followDuration:PlaybackService.duration;}
    /** The computer says its time in whole seconds, once a second: between its answers the time runs on here. */
    private long nowPosition(){
        if(!following())return PlaybackService.position;
        long at=followPosition+(followPlaying?SystemClock.elapsedRealtime()-followAt:0);
        return followDuration>0?Math.min(at,followDuration):at;
    }
    /** A key of the player: it acts on the computer while the computer's song shows here, else on this phone. */
    private void control(String action){
        // A key pressed before the computer has answered since this window opened: it is asked first, so the key
        // lands on its paused song when that is the one to go on with.
        if(!following()&&!followKnown&&!sounding()&&followedLast()&&followOn()&&DesktopLink.paired(this)){
            io.execute(()->{
                JSONObject now=null;try{now=DesktopLink.current(this);}catch(Exception ignored){}
                JSONObject current=now;main.post(()->{if(!alive)return;if(current!=null)followed(current,false);act(action);});
            });
            return;
        }
        act(action);
    }
    private void act(String action){
        if(!following()){PlaybackService.command(this,action);return;}
        int loop=followRepeat;
        io.execute(()->{
            try{
                switch(action){
                    case "shuffle"->DesktopLink.shuffle(this);
                    case "repeat"->DesktopLink.repeat(this,loop==0?"all":loop==1?"one":"off");
                    default->DesktopLink.playback(this,action);
                }
            }catch(Exception e){later(desktopTrouble(e));}
            main.post(this::askComputer);
        });
    }
    private void seekNow(long to){
        if(!following()){PlaybackService.seek(to);return;}
        followPosition=to;followAt=SystemClock.elapsedRealtime();
        io.execute(()->{try{DesktopLink.seek(this,to/1000);}catch(Exception e){later(desktopTrouble(e));}main.post(this::askComputer);});
    }
    /** Twice a second while the window is in front: the computer is asked what it plays every second while it or
     *  its song matters here, every three otherwise, and a song followed is drawn as its time runs on. */
    private final Runnable followTick=new Runnable(){@Override public void run(){
        if(!alive||!foreground||!followOn()||!DesktopLink.paired(MainActivity.this))return;
        // A computer that has stopped answering is asked every ten seconds: each try opens a connection and waits
        // up to three seconds for it, which kept the phone's radio awake for a computer that was switched off.
        // A computer that says itself when its song changes is only asked now and then, to be sure: asking opens a
        // connection each time, once a second while its song showed here.
        boolean tells=DesktopLink.tells();
        if(followTicks++%(follow!=null||computerPlayed?(tells?10:2):followLost>=3?20:tells?30:6)==0)askComputer();
        else if(following()&&followPlaying)updatePlayer();
        main.postDelayed(this,500);
    }};
    private void startFollowing(){main.removeCallbacks(followTick);followTicks=0;followKnown=false;if(followOn()&&DesktopLink.paired(this))main.post(followTick);}
    private void stopFollowing(){main.removeCallbacks(followTick);}
    private void switchFollowing(){
        boolean on=!followOn();view().edit().putBoolean("desktop_follow",on).apply();toast(on?R.string.desktop_follow_started:R.string.desktop_follow_stopped);
        if(on)startFollowing();else{stopFollowing();boolean was=follow!=null;follow=null;computerPlayed=false;if(was)updatePlayer();}
    }
    private boolean followAgain;
    private void askComputer(){
        if(!alive||!foreground||!followOn()||!DesktopLink.paired(this))return;
        // Told of a change while an answer is on its way: that answer may be from before it, so it is asked again.
        if(followBusy){followAgain=true;return;}
        followBusy=true;followAgain=false;
        io.execute(()->{
            JSONObject now=null;boolean failed=false;try{now=DesktopLink.current(this);}catch(Exception e){failed=true;}
            JSONObject current=now;boolean lost=failed;
            main.post(()->{followBusy=false;if(alive&&followOn())followed(current,lost);if(followAgain&&!lost)askComputer();});
        });
    }
    /** Takes in what the computer said it plays. One of the two sounds: when one starts while the other plays, the
     *  other is paused. Spotify is left to itself, since one account's players already stop each other there and a
     *  pause sent after would land on the wrong one. */
    private void followed(JSONObject current,boolean lost){
        // A computer that does not answer for a moment keeps its song here; after three tries it is let go.
        if(lost&&++followLost<3)return;
        if(!lost)followLost=0;
        boolean was=follow!=null;String wasKey=was?follow.key():"";
        Track song=current==null?null:DesktopLink.shown(current);String state=current==null?"":current.optString("state");
        boolean plays=song!=null&&(state.equals("playing")||state.equals("loading")),here=sounding();
        Track mine=PlaybackService.current;
        boolean spotify=(current!=null&&"spotify".equals(current.optString("provider")))||(mine!=null&&mine.source.equals("spotify"));
        // Only a start seen here counts: what both were doing before this window came to the front is left alone.
        if(plays&&here&&!spotify&&followKnown){
            if(!computerPlayed&&phoneSounded)PlaybackService.command(this,"pause");
            else if(!phoneSounded)io.execute(()->{try{DesktopLink.playback(this,"pause");}catch(Exception ignored){}});
        }
        computerPlayed=plays;phoneSounded=here;followKnown=true;
        // A paused computer shows here only when its song was the one shown last: after the phone has sounded, the
        // phone's own song stays.
        boolean last=followedLast();
        if(here&&last){view().edit().putBoolean("desktop_follow_last",false).apply();last=false;}
        if(!here&&song!=null&&(plays||was||last)){
            if(!last)view().edit().putBoolean("desktop_follow_last",true).apply();
            boolean fresh=!wasKey.equals(song.key());if(fresh)follow=song;
            long said=current.optLong("position")*1000,guess=followPosition+(followPlaying?SystemClock.elapsedRealtime()-followAt:0);
            // Its whole seconds are not let pull the time back and forth: the time here is put right only when it is off.
            if(fresh||!plays||!followPlaying||Math.abs(said-guess)>1500){followPosition=said;followAt=SystemClock.elapsedRealtime();}
            followDuration=song.duration;followPlaying=plays;followShuffle=current.optBoolean("shuffle");followLiked=current.optBoolean("liked");
            String loop=current.optString("repeat","off").toLowerCase(Locale.ROOT);followRepeat=loop.equals("one")?2:loop.equals("off")?0:1;
        }else follow=null;
        if(was||follow!=null)updatePlayer();
    }
    private void awaitDesktop(){
        startFollowing();
        if(desktopWait!=null||!DesktopLink.paired(this))return;
        java.net.Socket[] open={new java.net.Socket()};desktopWait=open;
        new Thread(()->DesktopLink.await(getApplicationContext(),open,()->main.post(()->{if(alive&&foreground&&desktopWait==open)takeFromDesktop();}),()->FavoriteLink.sync(getApplicationContext(),library,this::favoritesMoved),()->FavoriteLink.sync(getApplicationContext(),library,this::favoritesMoved),()->main.post(()->{if(desktopWait==open)askComputer();})),"desktop-link").start();
    }
    /** Favorites changed on the computer and were taken over here. */
    private void favoritesMoved(){main.post(()->{if(!alive)return;showRows();updatePlayer();});}
    private void leaveDesktop(){
        stopFollowing();
        java.net.Socket[] open=desktopWait;desktopWait=null;if(open==null)return;
        java.net.Socket socket;synchronized(open){socket=open[0];open[0]=null;}
        io.execute(()->{try{if(socket!=null)socket.close();}catch(Exception ignored){}});
    }
    private boolean desktopSyncing;
    /** Brings favorites and history in step with the computer, for the service the computer is on: its liked songs
     *  become favorites here, favorites of that service here are liked there, and what played there joins the
     *  history after this phone's own plays. Nothing is ever taken away on either side. */
    private void syncDesktop(){
        if(desktopSyncing)return;desktopSyncing=true;toast(R.string.desktop_syncing);
        io.execute(()->{
            try{
                String[] source={null};
                List<Track> liked=DesktopLink.listed(this,"favorites",source);
                if(source[0]==null){later(R.string.desktop_sync_service);return;}
                String service=source[0];
                Set<String> there=new HashSet<>();for(Track t:liked)there.add(t.key());
                List<Track> missing=new ArrayList<>();for(Track t:library.favorites(service))if(!there.contains(t.key()))missing.add(t);
                int here=library.addFavorites(liked),sent=0,refused=0;
                for(Track t:missing){
                    String link=DesktopLink.link(t);if(link==null)continue;
                    try{DesktopLink.likeThere(this,link);sent++;}
                    catch(DesktopLink.Refused e){if(e.why.equals("unreachable")||e.why.equals("refused")||e.why.equals("locked"))throw e;refused++;}
                }
                int plays=library.addHistory(DesktopLink.listed(this,"history",source));
                int a=here,b=sent,c=plays,d=refused;
                main.post(()->{if(!alive)return;showRows();Toast.makeText(this,getString(R.string.desktop_synced,getString(sourceLabel(service)),a,b,c)+(d>0?getString(R.string.desktop_sync_refused,d):""),Toast.LENGTH_LONG).show();});
            }catch(Exception e){later(desktopTrouble(e));}
            finally{main.post(()->desktopSyncing=false);}
        });
    }
    private void desktopActions(){
        if(!DesktopLink.paired(this)){pairDesktop();return;}
        choose(R.string.desktop_link,Arrays.asList(followOn()?R.string.desktop_follow_stop:R.string.desktop_follow_start,R.string.desktop_sync,R.string.desktop_unpair),Arrays.<Runnable>asList(this::switchFollowing,this::syncDesktop,()->{leaveDesktop();DesktopLink.forget(this);FavoriteLink.forget(this);toast(R.string.desktop_unpaired);showDeviceKeys();showRows();}));
    }
    private static int desktopTrouble(Exception e){
        String why=e instanceof DesktopLink.Refused refused?refused.why:"";
        return switch(why){case "refused"->R.string.desktop_wrong_code;case "locked"->R.string.desktop_locked;case "unreachable","unpaired"->R.string.desktop_unreachable;case "version"->R.string.desktop_version;case "signed-out"->R.string.desktop_signed_out;default->R.string.desktop_failed;};
    }
    private static String desktopWhy(Exception e){return e instanceof DesktopLink.Refused refused?refused.why:e.getClass().getSimpleName();}
    private void later(int message){main.post(()->{if(alive)toast(message);});}
    /** Asks for the computer's address and the code `sonora link` printed there. The address is filled in when a
     *  Sonora answers on this network; the code is only ever typed. */
    private void pairDesktop(){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(6),dp(22),0);
        EditText host=field(R.string.desktop_address_hint,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);form.addView(host);
        EditText code=field(R.string.desktop_code_hint,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);form.addView(code);
        TextView note=text(getString(R.string.desktop_pair_note),12,MUTED);note.setLineSpacing(0,1.25f);note.setPadding(dp(4),dp(10),dp(4),0);form.addView(note);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        String[] found={""};
        io.execute(()->{Map<String,String> all=DesktopLink.find();main.post(()->{
            if(!alive||all.isEmpty())return;Map.Entry<String,String> first=all.entrySet().iterator().next();found[0]=first.getValue();
            if(host.getText().length()==0)host.setText(first.getKey());
            note.setText(getString(R.string.desktop_found,first.getValue())+"\n\n"+getString(R.string.desktop_pair_note));
        });});
        android.app.AlertDialog shown=dialog().setTitle(R.string.desktop_pair).setView(scroll).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.desktop_pair_now,null).show();
        shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String at=host.getText().toString().trim(),typed=code.getText().toString().trim().toUpperCase(Locale.ROOT);
            if(at.isEmpty()||typed.isEmpty()){toast(R.string.desktop_pair_missing);return;}
            v.setEnabled(false);
            io.execute(()->{
                try{
                    DesktopLink.ask(at,typed,new JSONObject().put("playback","current-track"));
                    DesktopLink.keep(this,at,found[0].isEmpty()?at:found[0],typed);
                    main.post(()->{if(!alive)return;shown.dismiss();toast(R.string.desktop_paired);showDeviceKeys();showRows();if(foreground)awaitDesktop();});
                }catch(Exception e){main.post(()->{if(!alive)return;v.setEnabled(true);toast(desktopTrouble(e));});}
            });
        });
    }
    /** Where the music plays, as the computer's device button offers it: this phone or the paired computer, each
     *  with what it plays and ticked while it sounds. Picking the other one moves the song there from where it is;
     *  the player itself shows and steers the computer while it plays. Casting and the link's own actions follow. */
    private void deviceMenu(View anchor){
        LinearLayout list=vertical();android.widget.PopupWindow window=menuWindow(list);window.setWidth(dp(272));
        TextView heading=text(getString(R.string.playback_device),12,MUTED);heading.setPadding(dp(10),dp(6),dp(10),dp(4));list.addView(heading);
        Track here=PlaybackService.current;boolean sounding=here!=null&&(PlaybackService.playing||PlaybackService.loading);
        // With no computer paired the menu shows this phone, casting, and a way to pair one again.
        if(!DesktopLink.paired(this)){
            list.addView(deviceRow(R.drawable.up_smartphone,getString(R.string.desktop_take),here==null?getString(R.string.device_idle):here.title+(here.artist.isEmpty()?"":" · "+here.artist),sounding,window::dismiss));
            list.addView(menuRule());
            if(here!=null&&Casting.can(this,here))list.addView(menuRow(R.drawable.up_external,MUTED,getString(R.string.cast_to),false,()->{window.dismiss();cast(here);}));
            list.addView(menuRow(R.drawable.up_monitor,MUTED,getString(R.string.desktop_link)+" · "+getString(R.string.desktop_pair),false,()->{window.dismiss();pairDesktop();}));
            dropMenu(window,anchor);
            return;
        }
        boolean[] computerSounds={false};
        list.addView(deviceRow(R.drawable.up_smartphone,getString(R.string.desktop_take),here==null?getString(R.string.device_idle):here.title+(here.artist.isEmpty()?"":" · "+here.artist),sounding,
            ()->{window.dismiss();if(sounding)return;if(computerSounds[0]||here==null)takeFromDesktop();else PlaybackService.command(this,"toggle");}));
        LinearLayout computer=deviceRow(R.drawable.up_monitor,getString(R.string.desktop_send),getString(R.string.desktop_asking),false,
            ()->{window.dismiss();if(!computerSounds[0]&&here!=null)sendToDesktop();});
        list.addView(computer);
        // A Spotify song can also start on Soloist, the Spotify player desktop Sonora runs, through the Web API.
        LinearLayout soloist=here!=null&&here.source.equals("spotify")&&SpotifyWeb.ready(this)?deviceRow(R.drawable.up_spotify,getString(R.string.soloist_play),getString(R.string.soloist_asking),false,()->{window.dismiss();playOnSoloist(null);}):null;
        if(soloist!=null)list.addView(soloist);
        list.addView(menuRule());
        if(here!=null&&Casting.can(this,here))list.addView(menuRow(R.drawable.up_external,MUTED,getString(R.string.cast_to),false,()->{window.dismiss();cast(here);}));
        list.addView(menuRow(R.drawable.up_settings,MUTED,getString(R.string.desktop_link),false,()->{window.dismiss();desktopActions();}));
        dropMenu(window,anchor);
        // The computer is asked once what it plays; the row says so as soon as it answers.
        io.execute(()->{
            JSONObject now=null;Exception trouble=null;try{now=DesktopLink.current(this);}catch(Exception e){trouble=e;}
            JSONObject current=now;Exception failed=trouble;
            main.post(()->{
                if(!alive||!window.isShowing())return;
                TextView detail=(TextView)computer.getTag();
                if(failed!=null){detail.setText(desktopTrouble(failed));return;}
                Track song=current==null?null:DesktopLink.shown(current);
                String state=current==null?"":current.optString("state");
                computerSounds[0]=song!=null&&(state.equals("playing")||state.equals("loading"));
                detail.setText(song==null?getString(R.string.device_idle):song.title+(song.artist.isEmpty()?"":" · "+song.artist)+(computerSounds[0]?"":" · "+getString(R.string.remote_paused)));
                if(computerSounds[0])chosen(computer);
            });
        });
        // Spotify is asked whether it lists Soloist, and whether it plays there.
        if(soloist!=null)io.execute(()->{
            JSONObject found=null;boolean failed=false;try{found=SpotifyWeb.soloist(SpotifyWeb.devices(this));}catch(Exception e){failed=true;android.util.Log.w("Sonora","spotify devices "+why(e));}
            JSONObject device=found;boolean trouble=failed;
            main.post(()->{
                if(!alive||!window.isShowing())return;
                boolean active=device!=null&&device.optBoolean("is_active");
                ((TextView)soloist.getTag()).setText(trouble?getString(R.string.soloist_unreachable):device==null?getString(R.string.soloist_missing):getString(active?R.string.in_use:R.string.device_idle));
                if(active)chosen(soloist);
            });
        });
    }
    /** A device in the playback device menu: its mark, its name, and under the name what it plays. */
    private LinearLayout deviceRow(int mark,String label,String detail,boolean chosen,Runnable action){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(10),dp(8),dp(10),dp(8));row.setMinimumHeight(dp(52));
        ImageView icon=new ImageView(this);icon.setImageDrawable(tinted(mark,TEXT,19));row.addView(icon,new LinearLayout.LayoutParams(dp(19),dp(19)));
        LinearLayout words=vertical();words.setPadding(dp(12),0,dp(8),0);
        TextView name=text(label,14,TEXT);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);words.addView(name);
        TextView under=text(detail,12,MUTED);under.setMaxLines(2);under.setEllipsize(TextUtils.TruncateAt.END);under.setPadding(0,dp(2),0,0);words.addView(under);
        row.addView(words,new LinearLayout.LayoutParams(0,-2,1));row.setTag(under);
        row.setClipToOutline(true);row.setOutlineProvider(new android.view.ViewOutlineProvider(){@Override public void getOutline(View v,android.graphics.Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(8));}});
        row.setClickable(true);row.setFocusable(true);row.setContentDescription(label);row.setOnClickListener(v->action.run());
        row.setBackground(selectable());if(chosen)chosen(row);
        return row;
    }
    /** Marks a device row as the one that sounds: bold, shaded and ticked, as the menus mark the one chosen. */
    private void chosen(LinearLayout row){
        if(row.getChildCount()>2)return;
        TextView name=(TextView)((LinearLayout)row.getChildAt(1)).getChildAt(0);name.setTypeface(interBold);
        ImageView tick=new ImageView(this);tick.setImageDrawable(tinted(R.drawable.up_check,TEXT,15));row.addView(tick,new LinearLayout.LayoutParams(dp(15),dp(15)));
        row.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{round(ROW_ACTIVE,8),selectable()}));
    }
    /** Goes on here with the song the computer plays, from where it is there, in the queue it stands in there, and
     *  pauses the computer. */
    private void takeFromDesktop(){
        io.execute(()->{
            try{
                JSONObject now=DesktopLink.current(this);
                if(now==null){later(R.string.desktop_idle);return;}
                Track song=DesktopLink.track(now);long at=now.optLong("position")*1000;
                // Its queue comes with the song: what played before it and what is to come. Without it the song is still taken.
                List<Track> before=new ArrayList<>(),after=new ArrayList<>();
                if(song!=null&&signedIn(song.source))try{after=DesktopLink.queued(this,song.source,before);}catch(Exception e){android.util.Log.w("Sonora","desktop queue not read: "+desktopWhy(e));}
                JSONArray lined=new JSONArray();for(Track t:before)lined.put(t.json());if(song!=null)lined.put(song.json());for(Track t:after)lined.put(t.json());
                int stands=before.size();
                android.util.Log.i("Sonora","takes the computer's song with "+before.size()+" before it and "+after.size()+" to come");
                main.post(()->{
                    if(!alive)return;
                    if(song==null||!signedIn(song.source)){toast(R.string.desktop_cannot_take);return;}
                    // The computer is paused first and the song started here only once it has answered: on Spotify
                    // both are one account's players, and a pause that lands late would stop this phone instead.
                    io.execute(()->{
                        try{DesktopLink.playback(this,"pause");}catch(Exception ignored){}
                        main.postDelayed(()->{
                            if(!alive)return;
                            startForegroundService(new Intent(this,PlaybackService.class).setAction("widget_recent").putExtra("tracks",lined.toString()).putExtra("index",stands).putExtra("at",at));
                            toast(R.string.desktop_taken);
                        },song.source.equals("spotify")?700:0);
                    });
                });
            }catch(Exception e){later(desktopTrouble(e));}
        });
    }
    /** Has the computer go on with the song this phone plays, from where it is here, with what the phone had lined
     *  up after it, and pauses the phone. */
    private void sendToDesktop(){
        Track song=PlaybackService.current;if(song==null){toast(R.string.desktop_nothing);return;}
        String link=DesktopLink.link(song);if(link==null){toast(R.string.desktop_cannot_send);return;}
        long at=PlaybackService.position/1000;boolean sounding=PlaybackService.playing||PlaybackService.loading;
        List<Track> queue=PlaybackService.queue();int stands=PlaybackService.index();
        // The phone stops first: on Spotify both are one account's players, and the computer is to be the one
        // left playing. It starts again here if the computer does not take the song.
        io.execute(()->{
            boolean stopped=false;
            try{
                DesktopLink.onService(this,song.source);
                if(sounding){startService(new Intent(this,PlaybackService.class).setAction("widget_pause"));stopped=true;}
                if(song.source.equals("spotify")){if(sounding)Thread.sleep(700);PlaybackService.yielded=true;}
                boolean taken=DesktopLink.play(this,link,at);
                // The song is already there: a queue that does not follow it is no reason to bring the song back.
                if(!taken&&stands>=0)try{
                    // The computer keeps the songs it only suggested when its queue is cleared, and plays them after
                    // whatever it is sent. The queue here ends with those same songs when it was taken from the
                    // computer: that end is left to the computer and not sent as well, or it would play there
                    // twice, and what the phone has played of it is taken out there.
                    List<String[]> theirs=DesktopLink.suggestions(this,song.source);
                    java.util.Set<String> suggested=new java.util.HashSet<>();for(String[] row:theirs)suggested.add(row[0]);
                    int end=queue.size();while(end>0&&queue.size()-end<theirs.size()&&suggested.contains(queue.get(end-1).key()))end--;
                    for(int i=end;i<=stands&&i<queue.size();i++){
                        String key=queue.get(i).key();
                        for(java.util.Iterator<String[]> rows=theirs.iterator();rows.hasNext();){String[] row=rows.next();if(row[0].equals(key)){DesktopLink.unline(this,row[1]);rows.remove();break;}}
                    }
                    List<String> next=new ArrayList<>();int more=0;
                    for(int i=stands+1;i<queue.size();i++){
                        Track t=queue.get(i);String l=t.source.equals(song.source)?DesktopLink.link(t):null;if(l==null)continue;
                        more++;if(i<end&&next.size()<DesktopLink.QUEUE_LIMIT)next.add(l);
                    }
                    if(more>0){int went=DesktopLink.line(this,next);android.util.Log.i("Sonora","the computer lined up "+went+" of "+next.size()+" songs after it, "+Math.max(0,queue.size()-Math.max(end,stands+1))+" left to its own suggestions");}
                }catch(Exception e){android.util.Log.w("Sonora","desktop queue not sent: "+desktopWhy(e));}
                later(R.string.desktop_sent);
            }catch(Exception e){
                boolean resume=stopped;PlaybackService.yielded=false;
                main.post(()->{if(!alive)return;if(resume)PlaybackService.command(this,"toggle");toast(desktopTrouble(e));});
            }
        });
    }
    /** Has Soloist, the Spotify player desktop Sonora runs on the computer, play the Spotify song this phone plays,
     *  from where it is here, with the Spotify songs lined up after it, and pauses the phone, which then only steers
     *  it. `device` is Soloist's id when it is known, or null to look it up. The phone plays on if Soloist does not. */
    private void playOnSoloist(String device){playOnSoloist(device,R.string.soloist_started);}
    private void playOnSoloist(String device,int started){
        Track song=PlaybackService.current;String first=SpotifyWeb.uri(song);if(first==null){toast(R.string.desktop_nothing);return;}
        long at=PlaybackService.position;boolean sounding=PlaybackService.playing||PlaybackService.loading;
        List<Track> queue=PlaybackService.queue();int stands=PlaybackService.index();
        List<String> uris=new ArrayList<>();uris.add(first);
        for(int i=stands+1;stands>=0&&i<queue.size()&&uris.size()<SpotifyWeb.PLAY_LIMIT;i++){String uri=SpotifyWeb.uri(queue.get(i));if(uri!=null)uris.add(uri);}
        // The phone stops first: both are one account's players, and Soloist is to be the one left playing.
        io.execute(()->{
            boolean stopped=false;
            try{
                String id=device;
                if(id==null){JSONObject found=SpotifyWeb.soloist(SpotifyWeb.devices(this));if(found==null){later(R.string.soloist_missing);return;}id=found.optString("id");}
                if(sounding){startService(new Intent(this,PlaybackService.class).setAction("widget_pause"));stopped=true;Thread.sleep(700);}
                PlaybackService.yielded=true;
                SpotifyWeb.play(this,id,uris,0,at);
                android.util.Log.i("Sonora","soloist plays "+uris.size()+" songs from the phone's queue");
                later(started);
            }catch(Exception e){
                int code=SpotifyWeb.status(e);android.util.Log.w("Sonora","soloist play failed: "+(code>0?"HTTP "+code:why(e)));
                boolean resume=stopped;PlaybackService.yielded=false;
                main.post(()->{
                    // The phone goes on with the song, Sonora's window open or not.
                    if(resume)PlaybackService.command(getApplicationContext(),"toggle");
                    if(alive)toast(code==401||code==403?R.string.soloist_refused:code==404?R.string.soloist_missing:R.string.soloist_failed);
                });
            }
        });
    }

    private void localActions(){
        List<Integer> labels=new ArrayList<>(Arrays.asList(R.string.scan_music,R.string.import_music,R.string.import_folder));List<Runnable> actions=new ArrayList<>(Arrays.<Runnable>asList(this::scan,this::importMusic,this::importFolder));
        if(!library.read().isEmpty()){
            labels.add(R.string.m3u_import);actions.add(this::importM3u);
            labels.add(R.string.duplicates_find);actions.add(this::duplicates);
            labels.add(R.string.local_remove_all);actions.add(this::removeLocal);
        }
        choose(R.string.local,labels,actions);
    }
    /** Takes every song of the phone's own out of the library. The files themselves stay where they are. */
    private void removeLocal(){
        dialog().setTitle(R.string.local_remove_all).setMessage(R.string.local_remove_all_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.local_clear,(d,w)->{
            if(PlaybackService.current!=null&&PlaybackService.current.source.equals("local"))PlaybackService.command(this,"stop");
            library.save(new ArrayList<>());if(source.equals("local"))source="all";drawTabs();showRows();toast(R.string.local_removed);
        }).show();
    }
    /** The first time the app is used with no songs of the phone's own, it asks once whether to look for them. */
    private void askLocalMusic(){
        var view=getSharedPreferences("view",0);if(view.getBoolean("local_asked",false))return;
        view.edit().putBoolean("local_asked",true).apply();
        if(!library.read().isEmpty())return;
        main.postDelayed(()->{if(!alive||!foreground)return;
            dialog().setTitle(R.string.local_ask).setMessage(R.string.local_ask_detail).setNegativeButton(R.string.local_ask_later,null).setPositiveButton(R.string.scan_music,(d,w)->scan()).show();},700);
    }
    // ---- The user's own servers: Jellyfin, Plex, Subsonic ------------------------------------------------
    private final java.util.Set<String> serverBusy=new java.util.HashSet<>();
    private void serverActions(String kind){
        // Deezer and Apple Music sign in on the service's own website, as the desktop's sign-in window does.
        if(!MediaServer.ready(this,kind)){if(WebAccount.is(kind))startActivityForResult(new Intent(this,WebLoginActivity.class).putExtra(WebLoginActivity.KIND,kind),993);else if(kind.equals("tidal"))tidalLogin();else serverLogin(kind);return;}
        List<Integer> labels=new ArrayList<>(Arrays.asList(R.string.server_use,R.string.server_sync));
        List<Runnable> actions=new ArrayList<>(Arrays.<Runnable>asList(()->{selectSource(kind);open("home");},()->syncServer(kind)));
        if(MediaServer.own(kind)){labels.add(R.string.server_libraries);actions.add(()->chooseLibraries(kind));}
        if(kind.equals("jellyfin")){labels.add(R.string.remote_players);actions.add(()->pickPlayer(null));}
        if(kind.equals("deezer")){labels.add(R.string.deezer_profiles);actions.add(this::deezerProfiles);}
        labels.add(R.string.server_logout);actions.add(
            ()->confirmSignOut(R.string.server_logout,()->{
                if(PlaybackService.current!=null&&PlaybackService.current.source.equals(kind))PlaybackService.command(this,"stop");
                MediaServer.forget(this,kind);Offline.drop(this,kind);if(WebAccount.is(kind))forgetHome(kind);if(kind.equals("deezer"))getSharedPreferences("deezer",0).edit().clear().apply();library.synced(kind,Collections.emptyList());getSharedPreferences(kind+"_library",0).edit().clear().apply();loadPlaylists();
                if(source.equals(kind))source="all";drawTabs();showRows();}));
        choose(MediaServer.label(kind),labels,actions);
    }
    /** A Deezer family plan's profiles: each has its own songs and playlists, so the library is read again after a switch. */
    private void deezerProfiles(){
        notice(getString(R.string.loading));
        io.execute(()->{
            JSONArray found=null;try{found=WebMusic.deezerProfiles(this);}catch(Exception e){android.util.Log.w("Sonora","deezer profiles "+why(e));}
            JSONArray all=found;
            main.post(()->{
                if(!alive)return;notice("");
                if(all==null){toast(R.string.server_failed);return;}
                if(all.length()<2){toast(R.string.deezer_profiles_none);return;}
                String[] names=new String[all.length()];int current=-1;
                for(int i=0;i<all.length();i++){JSONObject one=all.optJSONObject(i);names[i]=one.optString("name")+(one.optString("detail").isEmpty()?"":" · "+one.optString("detail"));if(one.optBoolean("current"))current=i;}
                int on=current;
                dialog().setTitle(R.string.deezer_profiles).setSingleChoiceItems(names,current,(d,which)->{
                    d.dismiss();if(which==on)return;String id=all.optJSONObject(which).optString("id");
                    notice(getString(R.string.loading));
                    io.execute(()->{
                        boolean moved=true;try{WebMusic.deezerSwitch(this,id);}catch(Exception e){moved=false;android.util.Log.w("Sonora","deezer switch "+why(e));}
                        boolean done=moved;
                        main.post(()->{
                            if(!alive)return;notice("");
                            if(!done){toast(R.string.deezer_profile_failed);return;}
                            library.synced("deezer",Collections.emptyList());getSharedPreferences("deezer_library",0).edit().clear().apply();loadPlaylists();
                            forgetHome("deezer");deezerFollowed=null;deezerFollowedAsked=false;toast(R.string.deezer_profile_switched);showRows();syncServer("deezer");
                        });
                    });
                }).setNegativeButton(R.string.cancel,null).show();
            });
        });
    }
    /** Which of a server's music libraries are read. The server is read again once the choice changes. */
    private void chooseLibraries(String kind){
        notice(getString(R.string.loading));
        io.execute(()->{
            JSONArray found=null;try{found=MediaServer.libraries(this,kind);}catch(Exception e){android.util.Log.w("Sonora","server libraries "+why(e));}
            JSONArray all=found;List<String> chosen=MediaServer.chosen(this,kind);
            main.post(()->{
                if(!alive)return;notice("");
                if(all==null||all.length()==0){toast(R.string.server_failed);return;}
                String[] names=new String[all.length()];boolean[] on=new boolean[all.length()];
                for(int i=0;i<names.length;i++){JSONObject o=all.optJSONObject(i);names[i]=o.optString("name");on[i]=chosen.isEmpty()||chosen.contains(o.optString("id"));}
                dialog().setTitle(R.string.server_libraries).setMultiChoiceItems(names,on,(d,which,checked)->on[which]=checked).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
                    List<String> picked=new ArrayList<>();for(int i=0;i<on.length;i++)if(on[i])picked.add(all.optJSONObject(i).optString("id"));
                    if(picked.isEmpty()){toast(R.string.server_libraries_none);return;}
                    try{MediaServer.choose(this,kind,picked.size()==on.length?new ArrayList<>():picked);}catch(Exception e){toast(R.string.server_failed);return;}
                    syncServer(kind);
                }).show();
            });
        });
    }
    /** Plex signs in at plex.tv in the browser, as Tidal does on its own site; the account's servers are then found. */
    private void plexLogin(){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(10),dp(22),0);
        TextView state=text(getString(R.string.plex_wait),14,MUTED);state.setPadding(dp(4),dp(8),dp(4),dp(8));form.addView(state);
        TextView note=text(getString(R.string.plex_note),12,MUTED);note.setLineSpacing(0,1.2f);note.setPadding(dp(4),dp(6),dp(4),0);form.addView(note);
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        android.app.AlertDialog shown=dialog().setTitle(R.string.plex).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.plex_open,null).show();
        shown.setOnDismissListener(d->cancelled.set(true));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);go.setEnabled(false);
        new Thread(()->{
            String failure=null;JSONArray servers=null;
            try{
                JSONObject pin=MediaServer.plexBegin();String link=MediaServer.plexLink(pin);
                main.post(()->{if(!alive||cancelled.get())return;state.setText(R.string.plex_ready);go.setEnabled(true);go.setOnClickListener(v->openUrl(link));});
                servers=MediaServer.plexFinish(pin,cancelled);
            }catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","plex sign in failed: "+e.getClass().getSimpleName()+" "+(failure.startsWith("HTTP ")||failure.equals("expired")||failure.equals("rejected")?failure:""));}
            String failed=failure;JSONArray found=servers;
            main.post(()->{
                if(!alive||"cancelled".equals(failed))return;
                shown.dismiss();
                if(failed!=null||found==null){toast("expired".equals(failed)?R.string.plex_expired:R.string.plex_failed);return;}
                if(found.length()==0){toast(R.string.plex_no_server);return;}
                if(found.length()==1){plexUse(found.optJSONObject(0));return;}
                String[] names=new String[found.length()];for(int i=0;i<names.length;i++)names[i]=found.optJSONObject(i).optString("name");
                dialog().setTitle(R.string.plex_pick).setItems(names,(d,which)->plexUse(found.optJSONObject(which))).setNegativeButton(R.string.cancel,null).show();
            });
        },"sonora-plex-sign-in").start();
    }
    private void plexUse(JSONObject server){
        notice(getString(R.string.server_connecting));
        io.execute(()->{
            String failure=null;try{MediaServer.plexUse(this,server);}catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","plex server "+e.getClass().getSimpleName());}
            String failed=failure;
            main.post(()->{if(!alive)return;notice("");if(failed!=null){toast(R.string.plex_unreachable);return;}showRows();syncServer("plex");});
        });
    }
    private EditText field(int hint,int type){
        EditText box=new EditText(this);box.setSingleLine(true);box.setTextSize(15);box.setHint(hint);box.setInputType(type);box.setTextColor(TEXT);box.setHintTextColor(MUTED);box.setBackgroundTintList(android.content.res.ColorStateList.valueOf(MUTED));return box;
    }
    /** The server's address and the account on it. The password goes to the server once, for its token, and is not kept. */
    private void serverLogin(String kind){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(6),dp(22),0);
        int text=android.text.InputType.TYPE_CLASS_TEXT;
        EditText address=field(R.string.server_address_hint,text|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        EditText user=field(kind.equals("plex")?R.string.server_plex_user:R.string.server_user,text|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText password=field(kind.equals("plex")?R.string.server_plex_password:R.string.server_password,text|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(address);form.addView(user);form.addView(password);
        TextView note=text(getString(kind.equals("plex")?R.string.server_plex_note:R.string.server_note),12,MUTED);note.setLineSpacing(0,1.2f);note.setPadding(dp(4),dp(10),dp(4),0);form.addView(note);
        AlertDialog.Builder asking=dialog().setTitle(MediaServer.label(kind)).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.server_connect,null);
        // Plex can also be signed in to on its own site, which finds the account's servers without an address.
        if(kind.equals("plex"))asking.setNeutralButton(R.string.plex_account,(d,w)->plexLogin());
        android.app.AlertDialog shown=asking.show();
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        go.setOnClickListener(v->{
            String where=address.getText().toString().trim(),who=user.getText().toString(),secret=password.getText().toString();
            if(where.isEmpty()||(secret.isEmpty()&&!kind.equals("jellyfin"))){toast(R.string.server_missing);return;}
            go.setEnabled(false);go.setText(R.string.server_connecting);
            io.execute(()->{
                String failure=null;
                try{MediaServer.connect(this,kind,where,who,secret);}catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","server sign in failed: "+e.getClass().getSimpleName());}
                String failed=failure;
                main.post(()->{
                    if(!alive)return;
                    if(failed!=null){go.setEnabled(true);go.setText(R.string.server_connect);toast(failed.equals("rejected")?R.string.server_rejected:R.string.server_failed);return;}
                    shown.dismiss();showRows();syncServer(kind);
                });
            });
        });
    }
    /** Tidal signs in with a short code approved on its own site, as the desktop does; no password is typed here. */
    private void tidalLogin(){
        LinearLayout form=vertical();form.setPadding(dp(22),dp(10),dp(22),0);form.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView code=text(getString(R.string.tidal_code_wait),15,MUTED);code.setGravity(Gravity.CENTER);code.setPadding(0,dp(8),0,dp(8));form.addView(code,new LinearLayout.LayoutParams(-1,-2));
        TextView note=text(getString(R.string.tidal_note),12,MUTED);note.setLineSpacing(0,1.2f);note.setPadding(dp(4),dp(6),dp(4),0);form.addView(note);
        java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
        android.app.AlertDialog shown=dialog().setTitle(R.string.tidal).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.tidal_open,null).show();
        shown.setOnDismissListener(d->cancelled.set(true));
        android.widget.Button go=shown.getButton(android.app.AlertDialog.BUTTON_POSITIVE);go.setEnabled(false);
        new Thread(()->{
            String failure=null;
            try{
                JSONObject device=MediaServer.tidalBegin();String link=MediaServer.tidalLink(device);
                main.post(()->{if(!alive||cancelled.get())return;code.setText(device.optString("userCode"));code.setTextSize(30);code.setTextColor(TEXT);code.setTypeface(interBold);code.setLetterSpacing(0.12f);go.setEnabled(true);go.setOnClickListener(v->openUrl(link));});
                MediaServer.tidalFinish(this,device,cancelled);
            }catch(Exception e){failure=String.valueOf(e.getMessage());android.util.Log.w("Sonora","tidal sign in failed: "+e.getClass().getSimpleName()+" "+(failure.startsWith("HTTP ")||failure.equals("expired")||failure.equals("rejected")?failure:""));}
            String failed=failure;
            main.post(()->{
                if(!alive||"cancelled".equals(failed))return;
                shown.dismiss();
                if(failed!=null){toast(failed.equals("expired")?R.string.tidal_expired:failed.equals("rejected")?R.string.tidal_refused:R.string.tidal_failed);return;}
                showRows();syncServer("tidal");
            });
        },"sonora-tidal-sign-in").start();
    }
    /** Reads every song and playlist on the server into the library, as the other services' sync does. */
    private void syncServer(String kind){
        if(!MediaServer.ready(this,kind)||!serverBusy.add(kind))return;
        notice(getString(R.string.syncing_library));
        io.execute(()->{
            List<Track> songs=null;JSONArray lists=null;boolean[] refused={false};
            try{songs=MediaServer.songs(this,kind);lists=MediaServer.playlists(this,kind);}catch(Exception e){refused[0]="rejected".equals(e.getMessage());android.util.Log.w("Sonora","server sync failed: "+e.getClass().getSimpleName()+" "+(e.getMessage()!=null&&e.getMessage().startsWith("HTTP ")?e.getMessage():""));}
            List<Track> gotSongs=songs;JSONArray gotLists=lists;
            main.post(()->{
                serverBusy.remove(kind);if(!alive)return;notice("");
                if(gotSongs==null||gotLists==null){toast(refused[0]&&WebAccount.is(kind)?R.string.web_login_expired:R.string.server_failed);return;}
                library.synced(kind,gotSongs);getSharedPreferences(kind+"_library",0).edit().putString("playlists",gotLists.toString()).apply();loadPlaylists();
                Toast.makeText(this,getString(R.string.server_synced,getString(MediaServer.label(kind)),gotSongs.size(),gotLists.length()),Toast.LENGTH_LONG).show();
                drawTabs();showRows();
            });
        });
    }
    private void confirmSignOut(int label,Runnable action){dialog().setTitle(label).setMessage(R.string.sign_out_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(label,(d,w)->action.run()).show();}

    // ---- Settings ------------------------------------------------------------------------------------
    private static final String[] SETTING_TABS={"general","appearance","lyrics","playback"};
    private static final int[] SETTING_TAB_LABELS={R.string.settings_general,R.string.settings_appearance,R.string.lyrics,R.string.settings_playback};
    private static final String[] SETTING_TAB_GLYPHS={"settings","album","lyrics","play"};
    private String settingsTab="general";
    private SharedPreferences view(){return getSharedPreferences("view",0);}
    /** The desktop's settings: a tab for each part, with groups of rows, a name on the left and a control on the right. */
    private void settingsPage(){
        pageTitle(R.string.settings);
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs=horizontal();tabs.setPadding(dp(3),dp(3),dp(3),dp(3));GradientDrawable ring=round(BG,10);ring.setStroke(dp(1),BORDER);tabs.setBackground(ring);
        for(int i=0;i<SETTING_TABS.length;i++){String tab=SETTING_TABS[i];boolean on=tab.equals(settingsTab);
            TextView t=text(getString(SETTING_TAB_LABELS[i]),13,on?TEXT:MUTED);t.setGravity(Gravity.CENTER);t.setPadding(dp(10),0,dp(12),0);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(tinted(glyphResource(SETTING_TAB_GLYPHS[i]),on?TEXT:MUTED,14),null,null,null);t.setCompoundDrawablePadding(dp(6));
            t.setBackground(on?round(ACTIVE,8):selectable());t.setClickable(true);t.setOnClickListener(v->{settingsTab=tab;showRows();toTop();});
            tabs.addView(t,new LinearLayout.LayoutParams(-2,dp(34)));}
        strip.addView(tabs);LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(-2,-2);at.topMargin=dp(4);at.bottomMargin=dp(6);rows.addView(strip,at);
        switch(settingsTab){
            case "appearance"->appearanceSettings();
            case "lyrics"->lyricSettings();
            case "playback"->playbackSettings();
            default->generalSettings();
        }
    }
    private void generalSettings(){
        settingSection(R.string.service_providers);
        settingGroup(R.string.library);
        List<String> signed=new ArrayList<>();if(youtube.ready)signed.add(getString(R.string.youtube));if(account.ready)signed.add(getString(R.string.spotify));for(String kind:MediaServer.KINDS)if(MediaServer.ready(this,kind))signed.add(getString(MediaServer.label(kind)));
        settingRow(getString(R.string.streaming_services),null,serviceMarks(),()->open("accounts"));
        int local=0;for(Track t:library.all())if(t.source.equals("local"))local++;
        settingRow(getString(R.string.music_folder),getString(R.string.music_folder_detail),valueChevron(getString(R.string.song_count,local)),this::localActions);
        List<String> scrobbled=new ArrayList<>();for(String service:Scrobbler.SERVICES)if(Scrobbler.linked(this,service))scrobbled.add(scrobbleName(service));
        settingRow(getString(R.string.scrobbling),null,valueChevron(scrobbled.isEmpty()?getString(R.string.scrobble_not_connected):TextUtils.join(" · ",scrobbled)),()->open("scrobbling"));
        settingSection(R.string.settings_general);
        settingGroup(R.string.language);
        settingRow(getString(R.string.language),null,valueChevron(languageName(language())),this::languageActions);
        settingGroup(R.string.startup);
        settingRow(getString(R.string.open_on_start),null,segmented(new int[]{R.string.home,R.string.start_last},view().getString("start_page","home").equals("last")?1:0,
            pick->view().edit().putString("start_page",pick==1?"last":"home").apply()),null);
        settingGroup(R.string.now_playing);
        settingRow(getString(R.string.wave_live),getString(R.string.wave_live_detail),toggleSwitch(waveLive(),this::setWaveLive),null);
        settingSection(R.string.about_title);
        LinearLayout brand=horizontal();brand.setGravity(Gravity.CENTER_VERTICAL);brand.setPadding(0,dp(6),0,dp(10));
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.ic_sonora);
        brand.addView(mark,new LinearLayout.LayoutParams(dp(60),dp(60)));
        TextView name=text("Sonora",22,TEXT);name.setTypeface(interBold);name.setPadding(dp(16),0,0,0);brand.addView(name);rows.addView(brand);
        String version="";try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}
        settingGroup(R.string.updates);
        settingRow("Sonora "+version,getString(R.string.update_check),valueChevron(""),()->checkUpdate(true));
        settingRow(getString(R.string.update_auto),null,toggleSwitch(updatesAuto(),on->view().edit().putBoolean("update_auto",on).apply()),null);
        settingRow(getString(R.string.update_preview),getString(R.string.update_preview_detail),toggleSwitch(updatePreviews(),on->view().edit().putBoolean("update_preview",on).apply()),null);
        settingGroup(R.string.project);
        settingRow(getString(R.string.license),null,valueLink(getString(R.string.license_value)),()->openUrl(LICENSE_URL));
        // Sonora itself, then this Android port of it, each under its address.
        settingRow(getString(R.string.source_code),"github.com/sonorahq/sonora",valueIcon(R.drawable.up_external),()->openUrl(SOURCE_URL));
        settingRow(getString(R.string.source_code_port),"github.com/77KiD/sonora-android-port",valueIcon(R.drawable.up_external),()->openUrl(PORT_URL));
        settingRow(getString(R.string.copy_sync_diagnostics),null,valueChevron(""),()->SyncDiagnostics.copy(this));
        settingGroup(R.string.team);
        LinearLayout team=horizontal();team.setPadding(0,dp(10),0,dp(6));
        for(String login:TEAM){
            LinearLayout member=vertical();member.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView face=new ImageView(this);face.setScaleType(ImageView.ScaleType.CENTER_CROP);face.setBackground(round(MUTED_BG,999));face.setClipToOutline(true);
            Artwork.url(this,face,"https://avatars.githubusercontent.com/"+login+"?s=128",io);member.addView(face,new LinearLayout.LayoutParams(dp(44),dp(44)));
            TextView who=text(login,11,TEXT);who.setSingleLine(true);who.setEllipsize(TextUtils.TruncateAt.END);who.setGravity(Gravity.CENTER);who.setPadding(0,dp(6),0,0);member.addView(who,new LinearLayout.LayoutParams(-1,-2));
            member.setClickable(true);member.setBackground(selectable());member.setContentDescription(login);member.setOnClickListener(v->openUrl("https://github.com/"+login));
            team.addView(member,new LinearLayout.LayoutParams(0,-2,1));
        }
        rows.addView(team);
        TextView others=text(getString(R.string.other_contributors),12,MUTED);others.setGravity(Gravity.CENTER);others.setPadding(0,dp(10),0,dp(4));others.setOnClickListener(v->openUrl(CONTRIBUTORS_URL));rows.addView(others,new LinearLayout.LayoutParams(-1,-2));
        TextView ai=text(getString(R.string.ai_notice),12,MUTED);ai.setGravity(Gravity.CENTER);ai.setPadding(0,dp(8),0,dp(12));ai.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,tinted(R.drawable.up_external,MUTED,13),null);ai.setCompoundDrawablePadding(dp(6));ai.setOnClickListener(v->openUrl(AI_URL));
        LinearLayout aiLine=horizontal();aiLine.setGravity(Gravity.CENTER);aiLine.addView(ai);rows.addView(aiLine,new LinearLayout.LayoutParams(-1,-2));
        rows.addView(rule(ROW_BORDER));
        TextView copyright=text(getString(R.string.copyright),11,MUTED);copyright.setLineSpacing(0,1.3f);copyright.setPadding(dp(2),dp(12),dp(2),dp(12));rows.addView(copyright);
    }
    private static final String LICENSE_URL="https://www.gnu.org/licenses/gpl-3.0.html",SOURCE_URL="https://github.com/sonorahq/sonora",PORT_URL="https://github.com/77KiD/sonora-android-port",
        CONTRIBUTORS_URL="https://github.com/sonorahq/sonora/graphs/contributors",AI_URL="https://sonorahq.org/docs/ai",THEMES_URL="https://sonorahq.org/themes";
    private static final String[] TEAM={"nolight132","zxsleebu","fx-got","Makakashan","imizgun"};
    private void openUrl(String url){try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}catch(Exception e){toast(R.string.open_link_failed);}}
    private TextView valueIcon(int icon){TextView t=valueText("");t.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,tinted(icon,MUTED,16),null);return t;}
    private TextView valueLink(String value){TextView t=valueText(value);t.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,tinted(R.drawable.up_external,MUTED,16),null);t.setCompoundDrawablePadding(dp(8));return t;}

    // ---- Themes ---------------------------------------------------------------------------------------
    private String themeId(){return view().getString("theme",Themes.SYSTEM);}
    /** Reads the chosen theme's colours into the fields every view is drawn with, and paints the window and its bars. */
    private void applyPalette(){
        palette=Themes.palette(this,themeId());
        BG=themeColor("background");CARD=themeColor("secondary");TEXT=themeColor("foreground");MUTED=themeColor("muted_foreground");PRIMARY=themeColor("primary");ON_PRIMARY=themeColor("primary_foreground");
        BORDER=themeColor("title_bar_border");ACTIVE=themeColor("sidebar_accent");SIDEBAR=themeColor("sidebar");ROW_ACTIVE=themeColor("table_active");ROW_BORDER=themeColor("table_row_border");MUTED_BG=themeColor("muted");PROGRESS=themeColor("progress_bar");
        lightTheme=Themes.light(BG);
        Window w=getWindow();w.getDecorView();w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));w.setStatusBarColor(BG);w.setNavigationBarColor(BG);
        if(Build.VERSION.SDK_INT>=30){WindowInsetsController bars=w.getInsetsController();if(bars!=null){int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;bars.setSystemBarsAppearance(lightTheme?flags:0,flags);}}
        else{int flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;View decor=w.getDecorView();decor.setSystemUiVisibility(lightTheme?decor.getSystemUiVisibility()|flags:decor.getSystemUiVisibility()&~flags);}
    }
    private int themeColor(String key){Integer v=palette.get(key);return v==null?Color.GRAY:v;}
    private AlertDialog.Builder dialog(){return new AlertDialog.Builder(this,lightTheme?android.R.style.Theme_DeviceDefault_Light_Dialog_Alert:android.R.style.Theme_DeviceDefault_Dialog_Alert){
        @Override public AlertDialog show(){AlertDialog shown=super.show();evenButtons(shown);return shown;}};}
    /** A window's buttons, laid out evenly: they share the width side by side, the way out on the left and the
     *  main one on the right. The system puts one on the left and two on the right. */
    private void evenButtons(AlertDialog shown){
        try{
            Button yes=shown.getButton(AlertDialog.BUTTON_POSITIVE),other=shown.getButton(AlertDialog.BUTTON_NEUTRAL),no=shown.getButton(AlertDialog.BUTTON_NEGATIVE);
            List<Button> buttons=new ArrayList<>();
            for(Button b:new Button[]{yes,other,no})if(b!=null&&b.getVisibility()==View.VISIBLE&&b.getText().length()>0)buttons.add(b);
            if(buttons.isEmpty()||!(buttons.get(0).getParent() instanceof LinearLayout bar))return;
            for(Button b:buttons)if(b.getParent()!=bar)return;
            Collections.reverse(buttons);
            // The system's own bar lays its buttons out its own way whatever it is told, so a plain row takes its place.
            if(!(bar.getParent() instanceof ViewGroup holder))return;
            int place=holder.indexOfChild(bar);ViewGroup.LayoutParams barAt=bar.getLayoutParams();
            LinearLayout even=horizontal();even.setGravity(Gravity.CENTER);even.setPadding(bar.getPaddingLeft(),bar.getPaddingTop(),bar.getPaddingRight(),bar.getPaddingBottom());
            bar.removeAllViews();holder.removeView(bar);
            for(Button b:buttons){
                b.setGravity(Gravity.CENTER);b.setSingleLine(false);b.setMaxLines(2);b.setEllipsize(TextUtils.TruncateAt.END);
                even.addView(b,new LinearLayout.LayoutParams(0,-2,1));
            }
            holder.addView(even,place,barAt);
        }catch(Exception e){android.util.Log.w("Sonora","dialog buttons left as the system laid them out: "+e.getClass().getSimpleName());}
    }
    private Context themed(){return new ContextThemeWrapper(this,lightTheme?android.R.style.Theme_DeviceDefault_Light:android.R.style.Theme_DeviceDefault);}
    /** Builds the window again, as for a turn of the phone, keeping the page and where it was scrolled to. */
    private void rebuild(){
        int y=scroll==null?0:scroll.getScrollY();
        highlighted="";buildLayout();systemBars(!landscape);root.requestApplyInsets();
        drawTabs();drawActions();showRows();updatePlayer();scroll.post(()->scroll.scrollTo(0,y));
    }
    /** Switches to a theme, the way choosing its card does, and paints everything again with it. */
    private void chooseTheme(String id){
        if(nowPlaying!=null){Dialog upright=nowPlaying;nowPlaying=null;clearPlayer();upright.dismiss();}
        else if(wide!=null){frame.removeView(wide);clearPlayer();}
        view().edit().putString("theme",id).apply();applyPalette();rebuild();
    }
    /** The variant of a family to choose: the one in use, else the one matching the phone's light or dark look. */
    private Themes.Variant preferred(Themes.Family family){
        Themes.Variant current=family.variant(themeId());if(current!=null)return current;
        boolean dark=Themes.systemDark(this);
        for(Themes.Variant v:family.variants)if(v.light(this)!=dark)return v;
        return family.variants.get(0);
    }
    /** The desktop's theme cards: System, Dark and Light, the bundled themes, the installed ones, then a way to more. */
    private void themeStrip(){
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);strip.setClipToPadding(false);
        LinearLayout line=horizontal();line.setPadding(0,dp(8),dp(8),dp(4));strip.addView(line);
        String current=themeId();View[] chosen={null};
        Map<String,Integer> dark=Themes.base(this,true),light=Themes.base(this,false);
        boolean systemDark=Themes.systemDark(this);
        chosen[0]=themeCard(line,getString(R.string.theme_system),systemDark?Arrays.asList(dark,light):Arrays.asList(light,dark),current.equals(Themes.SYSTEM),()->chooseTheme(Themes.SYSTEM),null,null,chosen[0]);
        chosen[0]=themeCard(line,getString(R.string.theme_dark),Collections.singletonList(dark),current.equals(Themes.DARK),()->chooseTheme(Themes.DARK),null,null,chosen[0]);
        chosen[0]=themeCard(line,getString(R.string.theme_light),Collections.singletonList(light),current.equals(Themes.LIGHT),()->chooseTheme(Themes.LIGHT),null,null,chosen[0]);
        for(Themes.Family family:Themes.catalog(Themes.all(this))){
            List<Map<String,Integer>> palettes=new ArrayList<>();for(Themes.Variant v:family.variants.subList(0,Math.min(4,family.variants.size())))palettes.add(Themes.palette(this,v));
            Themes.Variant shown=preferred(family);boolean selected=family.variant(current)!=null;
            Runnable pickVariant=family.variants.size()>1?()->chooseVariant(family,line):null;
            Runnable remove=family.bundled?null:()->deleteTheme(family);
            String label=shown.title+(family.variants.size()>1?"  ⌄":"");
            chosen[0]=themeCard(line,label,palettes,selected,()->{if(selected&&pickVariant!=null)pickVariant.run();else chooseTheme(shown.id);},pickVariant,remove,chosen[0]);
        }
        // The last card opens the community themes, where the desktop's opens its themes folder.
        LinearLayout more=vertical();more.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView plus=text("+",26,MUTED);plus.setGravity(Gravity.CENTER);GradientDrawable dashed=round(CARD,10);dashed.setStroke(dp(1),BORDER,dp(4),dp(3));plus.setBackground(dashed);
        more.addView(plus,new LinearLayout.LayoutParams(dp(132),dp(84)));
        TextView label=text(getString(R.string.explore_themes),12,MUTED);label.setGravity(Gravity.CENTER);label.setPadding(0,dp(8),0,0);more.addView(label,new LinearLayout.LayoutParams(dp(132),-2));
        more.setClickable(true);more.setOnClickListener(v->exploreThemes());line.addView(more);
        rows.addView(strip,new LinearLayout.LayoutParams(-1,-2));
        View target=chosen[0];if(target!=null)strip.post(()->strip.scrollTo(Math.max(0,target.getLeft()-dp(40)),0));
    }
    /** Adds one card and returns it when it is the chosen theme, else what was chosen before. */
    private View themeCard(LinearLayout line,String label,List<Map<String,Integer>> palettes,boolean selected,Runnable pick,Runnable variants,Runnable remove,View chosen){
        LinearLayout card=vertical();card.setGravity(Gravity.CENTER_HORIZONTAL);
        ThemeMini mini=new ThemeMini(palettes,selected);card.addView(mini,new LinearLayout.LayoutParams(dp(132),dp(84)));
        TextView name=text(label,12,selected?TEXT:MUTED);name.setGravity(Gravity.CENTER);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);name.setPadding(0,dp(8),0,0);if(selected)name.setTypeface(interBold);
        card.addView(name,new LinearLayout.LayoutParams(dp(132),-2));
        card.setClickable(true);card.setFocusable(true);card.setContentDescription(label);card.setOnClickListener(v->pick.run());
        if(variants!=null)name.setOnClickListener(v->variants.run());
        if(remove!=null)card.setOnLongClickListener(v->{remove.run();return true;});
        LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(-2,-2);at.rightMargin=dp(12);line.addView(card,at);
        return selected?card:chosen;
    }
    /** A family's variants in a menu under its card, as the desktop's arrow opens them. */
    private void chooseVariant(Themes.Family family,View anchor){
        View card=null;for(int i=0;i<((ViewGroup)anchor).getChildCount();i++){View c=((ViewGroup)anchor).getChildAt(i);if(family.variants.get(0).title.length()>0&&c.getContentDescription()!=null&&c.getContentDescription().toString().startsWith(preferred(family).title))card=c;}
        PopupMenu popup=new PopupMenu(themed(),card==null?anchor:card);
        for(int i=0;i<family.variants.size();i++)popup.getMenu().add(0,i,i,family.variants.get(i).title).setCheckable(true).setChecked(family.variants.get(i).id.equals(themeId()));
        popup.setOnMenuItemClickListener(item->{chooseTheme(family.variants.get(item.getItemId()).id);return true;});popup.show();
    }
    private void deleteTheme(Themes.Family family){
        dialog().setTitle(R.string.theme_delete).setMessage(getString(R.string.theme_delete_detail,family.name)).setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.theme_delete,(d,w)->{boolean inUse=family.variant(themeId())!=null;Themes.remove(this,family);if(inUse)chooseTheme(Themes.SYSTEM);else showRows();}).show();
    }
    /** A miniature of the app in a theme's colours: sidebar, title, covers and the player bar. A family shows one slice per variant. */
    private final class ThemeMini extends View{
        final List<Map<String,Integer>> palettes;final boolean selected;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final Path clip=new Path();final RectF box=new RectF();
        ThemeMini(List<Map<String,Integer>> palettes,boolean selected){super(MainActivity.this);this.palettes=palettes;this.selected=selected;setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),radius=dp(10);clip.reset();clip.addRoundRect(0,0,w,h,radius,radius,Path.Direction.CW);
            c.save();c.clipPath(clip);int n=palettes.size();
            for(int i=0;i<n;i++){c.save();c.clipRect(w*i/n,0,w*(i+1)/n,h);mock(c,palettes.get(i),w,h);c.restore();}
            c.restore();
            paint.setStyle(Paint.Style.STROKE);float stroke=selected?dp(2):dp(1);paint.setStrokeWidth(stroke);paint.setColor(selected?TEXT:BORDER);
            box.set(stroke/2,stroke/2,w-stroke/2,h-stroke/2);c.drawRoundRect(box,radius,radius,paint);paint.setStyle(Paint.Style.FILL);
        }
        private int get(Map<String,Integer> m,String key){Integer v=m.get(key);return v==null?Color.GRAY:v;}
        private void bar(Canvas c,float x,float y,float width,float height,int color){paint.setColor(color);box.set(x,y,x+width,y+height);c.drawRoundRect(box,height/2,height/2,paint);}
        private void mock(Canvas c,Map<String,Integer> m,float w,float h){
            c.drawColor(get(m,"background"));
            paint.setColor(get(m,"sidebar"));c.drawRect(0,0,w*0.26f,h,paint);
            int lines=(get(m,"muted_foreground")&0xFFFFFF)|0x99000000;
            bar(c,w*0.05f,h*0.14f,w*0.14f,dp(3),lines);bar(c,w*0.05f,h*0.25f,w*0.1f,dp(3),lines);bar(c,w*0.05f,h*0.36f,w*0.1f,dp(3),lines);
            float x=w*0.32f;bar(c,x,h*0.14f,w*0.22f,dp(3),get(m,"muted_foreground"));
            float size=h*0.3f,gap=dp(5);int[] tiles={get(m,"primary"),get(m,"muted"),get(m,"muted")};
            for(int i=0;i<3;i++){paint.setColor(tiles[i]);box.set(x+i*(size+gap),h*0.3f,x+i*(size+gap)+size,h*0.3f+size);c.drawRoundRect(box,dp(3),dp(3),paint);}
            float pill=h*0.14f;bar(c,x,h*0.72f,w-x-w*0.05f,pill,get(m,"secondary"));
            paint.setColor(get(m,"primary"));c.drawCircle(x+pill/2+dp(3),h*0.72f+pill/2,pill*0.22f,paint);
        }
    }
    /** The community themes page inside Sonora; its install buttons are theme links, which Sonora takes itself. */
    private Dialog themeBrowser;
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void exploreThemes(){
        if(themeBrowser!=null)return;
        Dialog browser=new Dialog(this,lightTheme?android.R.style.Theme_DeviceDefault_Light_NoActionBar:android.R.style.Theme_DeviceDefault_NoActionBar);themeBrowser=browser;
        LinearLayout box=vertical();box.setBackgroundColor(BG);
        box.setOnApplyWindowInsetsListener((v,insets)->{
            if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);}
            else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets;});
        LinearLayout top=horizontal();top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(6),0,dp(6),0);
        top.addView(icon("close",R.string.close_video,browser::dismiss));
        TextView title=text(getString(R.string.community_themes),15,TEXT);title.setTypeface(interBold);title.setPadding(dp(6),0,0,0);top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Glyph outside=icon("external",R.string.open_in_browser,()->openUrl(THEMES_URL));top.addView(outside);
        box.addView(top,new LinearLayout.LayoutParams(-1,dp(52)));box.addView(rule(BORDER));
        ProgressBar loading=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);loading.setIndeterminate(true);loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PRIMARY));
        box.addView(loading,new LinearLayout.LayoutParams(-1,dp(3)));
        WebView web=new WebView(this);web.getSettings().setJavaScriptEnabled(true);web.getSettings().setDomStorageEnabled(true);web.setBackgroundColor(BG);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return route(request.getUrl());}
            @Override public void onPageFinished(WebView view,String url){loading.setVisibility(View.GONE);}
        });
        box.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        browser.setContentView(box);
        browser.setOnDismissListener(d->{web.stopLoading();web.destroy();if(themeBrowser==browser)themeBrowser=null;});
        browser.show();Window w=browser.getWindow();if(w!=null){w.setLayout(-1,-1);w.setStatusBarColor(BG);w.setNavigationBarColor(BG);if(Build.VERSION.SDK_INT>=30){WindowInsetsController bars=w.getInsetsController();if(bars!=null){int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;bars.setSystemBarsAppearance(lightTheme?flags:0,flags);}}}
        web.loadUrl(THEMES_URL);
    }
    /** Theme links install here; the site's own pages stay in the panel; anything else opens in the browser. */
    private boolean route(Uri address){
        String text=address.toString();
        if(Themes.isLink(text)){offerTheme(text);return true;}
        String host=address.getHost()==null?"":address.getHost().toLowerCase(Locale.ROOT);
        if("https".equals(address.getScheme())&&(host.equals("sonorahq.org")||host.endsWith(".sonorahq.org")))return false;
        openUrl(text);return true;
    }
    /** Shows what a theme link carries, with a preview, and installs and applies it on a yes, as the desktop asks. */
    private void offerTheme(String link){
        Themes.Offer offer;
        try{offer=Themes.readLink(link);}catch(Exception e){android.util.Log.w("Sonora","theme link refused: "+e.getMessage());toast(R.string.theme_link_invalid);return;}
        LinearLayout panel=vertical();panel.setPadding(dp(22),dp(12),dp(22),dp(4));
        List<Map<String,Integer>> palettes=new ArrayList<>();for(Themes.Variant v:offer.family.variants.subList(0,Math.min(4,offer.family.variants.size())))palettes.add(Themes.palette(this,v));
        panel.addView(new ThemeMini(palettes,false),new LinearLayout.LayoutParams(-1,dp(120)));
        TextView by=text(getString(R.string.theme_by,offer.family.variants.get(0).author),13,MUTED);by.setPadding(0,dp(12),0,0);panel.addView(by);
        if(offer.family.variants.size()>1){List<String> names=new ArrayList<>();for(Themes.Variant v:offer.family.variants)names.add(v.name);
            TextView kinds=text(getString(R.string.theme_variants,offer.family.variants.size(),String.join("、",names)),13,MUTED);kinds.setPadding(0,dp(6),0,0);panel.addView(kinds);}
        String name=offer.family.variants.size()>1?offer.family.name:offer.family.variants.get(0).title;
        dialog().setTitle(getString(R.string.theme_install_title,name)).setView(panel).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.theme_install,(d,w)->{
            try{String id=Themes.install(this,offer,!Themes.systemDark(this));if(themeBrowser!=null)themeBrowser.dismiss();chooseTheme(id);
                Toast.makeText(this,getString(R.string.theme_installed,name),Toast.LENGTH_SHORT).show();}
            catch(Exception e){android.util.Log.w("Sonora","theme install failed: "+e.getMessage());toast(R.string.theme_install_failed);}
        }).show();
    }
    private void appearanceSettings(){
        settingSection(R.string.settings_appearance);
        settingGroup(R.string.theme);
        themeStrip();
        settingRow(getString(R.string.explore_themes),getString(R.string.explore_themes_detail),valueIcon(R.drawable.up_external),this::exploreThemes);
        settingGroup(R.string.landscape_layout);
        settingRow(getString(R.string.show_sidebar),getString(R.string.landscape_only),toggleSwitch(sideOpen(),on->{view().edit().putBoolean("side_open",on).apply();if(sideScroll!=null)sideScroll.setVisibility(on?View.VISIBLE:View.GONE);}),null);
        settingRow(getString(R.string.show_queue_panel),getString(R.string.landscape_only),toggleSwitch(queueOpen(),on->{if(on!=queueOpen())main.post(this::toggleQueue);}),null);
        settingSection(R.string.now_playing);
        settingGroup(R.string.backdrop);
        settingRow(getString(R.string.backdrop_ambient),getString(R.string.backdrop_detail),toggleSwitch(backdropOn(),on->view().edit().putBoolean("backdrop",on).apply()),null);
        settingRow(getString(R.string.visualizer),null,segmented(new int[]{R.string.wave,R.string.off},waveOn()?0:1,pick->{view().edit().putBoolean("wave",pick==0).apply();main.post(this::showRows);}),null);
        settingGroup(R.string.controls);
        settingRow(getString(R.string.hide_controls),getString(R.string.hide_controls_detail),segmented(new int[]{R.string.hide_auto,R.string.hide_never},idleHide()?0:1,pick->view().edit().putBoolean("idle_hide",pick==0).apply()),null);
        settingRow(getString(R.string.default_view),null,segmented(new int[]{R.string.cover_view,R.string.lyrics,R.string.queue},Arrays.asList(WIDE_MODES).indexOf(wideMode()),pick->view().edit().putString("wide_mode",WIDE_MODES[pick]).apply()),null);
    }
    private void lyricSettings(){
        settingSection(R.string.lyrics);
        settingGroup(R.string.display);
        settingRow(getString(R.string.lyric_follow),null,toggleSwitch(view().getBoolean("lyric_follow",true),on->view().edit().putBoolean("lyric_follow",on).apply()),null);
        settingRow(getString(R.string.lyric_tap),null,toggleSwitch(view().getBoolean("lyric_tap",true),on->view().edit().putBoolean("lyric_tap",on).apply()),null);
        settingRow(getString(R.string.karaoke_lyrics),getString(R.string.karaoke_lyrics_detail),toggleSwitch(karaokeOn(),on->{view().edit().putBoolean("karaoke_lyrics",on).apply();lyricsChanged();}),null);
        settingRow(getString(R.string.lyric_catalogues),getString(R.string.lyric_catalogues_detail),valueChevron(lyricServiceSummary()),this::chooseLyricServices);
        int scale=lyricScale();
        settingRow(getString(R.string.lyric_size),null,stepper(scale+"%",()->setLyricScale(scale-10),()->setLyricScale(scale+10)),null);
        settingRow(getString(R.string.romanized_lyrics),getString(R.string.romanized_lyrics_detail),toggleSwitch(romanizedOn(),on->{view().edit().putBoolean("romanized_lyrics",on).apply();lyricsChanged();main.post(this::showRows);}),null);
        if(romanizedOn())settingRow(getString(R.string.romanization_scripts),null,valueChevron(scriptSummary()),this::chooseScripts);
        settingRow(getString(R.string.traditional_lyrics),null,toggleSwitch(traditionalLyrics(),on->{view().edit().putBoolean("traditional_lyrics",on).apply();lyricsChanged();}),null);
        settingGroup(R.string.source_label);
        settingRow(getString(R.string.lyric_source),getString(R.string.lyric_source_detail),null,null);
    }
    /** The desktop's romanized lyrics: a song in one of these scripts shows each line's pronunciation in Latin letters
     *  under it, made on the phone. Japanese, Chinese and Korean are read so unless the listener says otherwise. */
    private static final String[] SCRIPTS={"japanese","chinese","korean","cyrillic","greek","arabic","other"};
    private static final int[] SCRIPT_NAMES={R.string.script_japanese,R.string.script_chinese,R.string.script_korean,R.string.script_cyrillic,R.string.script_greek,R.string.script_arabic,R.string.script_other};
    private boolean romanizedOn(){return view().getBoolean("romanized_lyrics",true);}
    /** Whether a Chinese song's lyrics in Simplified characters show in Traditional ones; so by default for a listener
     *  whose Sonora is in Traditional Chinese. */
    private boolean traditionalLyrics(){
        java.util.Locale shown=getResources().getConfiguration().getLocales().get(0);
        boolean hant="Hant".equals(shown.getScript())||Arrays.asList("TW","HK","MO").contains(shown.getCountry());
        return view().getBoolean("traditional_lyrics","zh".equals(shown.getLanguage())&&hant);
    }
    private java.util.Set<String> romanizedScripts(){return new java.util.HashSet<>(view().getStringSet("romanized_scripts",new java.util.HashSet<>(Arrays.asList("japanese","chinese","korean"))));}
    private String scriptSummary(){
        java.util.Set<String> on=romanizedScripts();List<String> names=new ArrayList<>();
        for(int i=0;i<SCRIPTS.length;i++)if(on.contains(SCRIPTS[i]))names.add(getString(SCRIPT_NAMES[i]));
        return names.isEmpty()?getString(R.string.off):TextUtils.join(", ",names);
    }
    private void chooseScripts(){
        java.util.Set<String> chosen=romanizedScripts();String[] names=new String[SCRIPTS.length];boolean[] on=new boolean[SCRIPTS.length];
        for(int i=0;i<SCRIPTS.length;i++){names[i]=getString(SCRIPT_NAMES[i]);on[i]=chosen.contains(SCRIPTS[i]);}
        dialog().setTitle(R.string.romanization_scripts).setMultiChoiceItems(names,on,(d,which,checked)->on[which]=checked).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
            java.util.Set<String> picked=new java.util.HashSet<>();for(int i=0;i<on.length;i++)if(on[i])picked.add(SCRIPTS[i]);
            view().edit().putStringSet("romanized_scripts",picked).apply();lyricsChanged();if(page.equals("settings"))showRows();
        }).show();
    }
    /** Lyrics already read were romanized as the settings then said: they are read again the next time they show. */
    private void lyricsChanged(){lyricHeld.clear();lyricKey="";}
    /** Puts a Chinese song's Simplified lines in Traditional characters when the listener reads those, and adds each
     *  line's romanization when the song is in a script the listener reads so; the lines stay as they were when this
     *  cannot be done. */
    private JSONObject romanized(JSONObject found){
        JSONArray lines=found.optJSONArray("lines");java.util.Set<String> scripts=romanizedOn()?romanizedScripts():new java.util.HashSet<>();
        boolean traditional=traditionalLyrics();
        if(lines==null||lines.length()==0||(scripts.isEmpty()&&!traditional))return found;
        try{
            JSONArray done=NativeBridge.INSTANCE.call("romanize",new JSONObject().put("lines",lines).put("scripts",new JSONArray(scripts)).put("traditional",traditional)).optJSONArray("lines");
            if(done!=null&&done.length()==lines.length())found.put("lines",done);
        }catch(Exception e){android.util.Log.w("Sonora","romanize failed: "+e.getMessage());}
        return found;
    }
    /** The romanization under a lyric line: smaller, and lighter than whatever colour the line is lit in. */
    private static final class Faded extends android.text.style.CharacterStyle{
        @Override public void updateDrawState(TextPaint paint){paint.setAlpha(Math.round(paint.getAlpha()*0.7f));}
    }
    private void playbackSettings(){
        settingSection(R.string.settings_playback);
        settingGroup(R.string.settings_playback);
        long left=PlaybackService.sleepAt==0?0:Math.max(1,(PlaybackService.sleepAt-SystemClock.elapsedRealtime()+59_999)/60_000);
        settingRow(getString(R.string.sleep_timer),getString(R.string.sleep_timer_detail),valueChevron(left==0?getString(R.string.off):getString(R.string.sleep_left,(int)left)),this::chooseSleep);
        settingRow(getString(R.string.keep_awake),getString(R.string.keep_awake_detail),toggleSwitch(keepAwake(),on->view().edit().putBoolean("keep_awake",on).apply()),null);
        settingRow(getString(R.string.stream_quality),getString(R.string.stream_quality_detail),valueChevron(getString(QUALITY_LABELS[Math.max(0,Arrays.asList(QUALITIES).indexOf(MediaServer.hiRes(this)?"hires":YouTubeAudio.quality(this)))])),this::chooseQuality);
        if(MediaServer.ready(this,"jellyfin")||MediaServer.ready(this,"subsonic"))
            settingRow(getString(R.string.server_format),getString(R.string.server_format_detail),valueChevron(formatNames()[Math.max(0,Arrays.asList(FORMATS).indexOf(MediaServer.format(this)))]),this::chooseFormat);
        if(Tuning.available()){int shaped=Tuning.presetOf(Tuning.gains(this));
            settingRow(getString(R.string.equalizer),getString(R.string.equalizer_detail),valueChevron(getString(!Tuning.on(this)?R.string.off:shaped<0?R.string.equalizer_custom:EQ_PRESETS[shaped])),this::chooseEqualizer);}
        settingRow(getString(R.string.show_video),getString(R.string.show_video_detail),toggleSwitch(videoShown(),on->{view().edit().putBoolean("show_video",on).apply();PlaybackService.videoMode();showVideo();}),null);
        settingRow(getString(R.string.sponsorblock),getString(R.string.sponsorblock_detail),toggleSwitch(SponsorBlock.on(this),on->view().edit().putBoolean("sponsorblock",on).apply()),null);
        settingGroup(R.string.settings_storage);
        settingRow(getString(R.string.downloads),getString(R.string.downloads_detail),valueChevron(Offline.size(Offline.bytes(this))),()->open("downloads"));
        settingRow(getString(R.string.download_wifi),getString(R.string.download_wifi_detail),toggleSwitch(view().getBoolean("download_wifi",false),on->view().edit().putBoolean("download_wifi",on).apply()),null);
        settingRow(getString(R.string.cache_limit),getString(R.string.cache_limit_detail),valueChevron(Offline.size(YouTubeAudio.limit(this)*1048576L)),this::chooseCacheLimit);
        settingRow(getString(R.string.cache_clear),getString(R.string.cache_clear_detail),valueChevron(Offline.size(YouTubeAudio.cached(this))),this::clearCache);
    }
    private static final String[] FORMATS={"auto","original","mp3","aac","opus"};
    private String[] formatNames(){return new String[]{getString(R.string.format_auto),getString(R.string.format_original),"MP3","AAC","Opus"};}
    private void chooseFormat(){
        dialog().setTitle(R.string.server_format).setSingleChoiceItems(formatNames(),Math.max(0,Arrays.asList(FORMATS).indexOf(MediaServer.format(this))),(d,which)->{
            view().edit().putString("server_format",FORMATS[which]).apply();d.dismiss();if(page.equals("settings"))showRows();
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private static final String[] QUALITIES={"hires","lossless","high","normal","low"};
    private static final int[] QUALITY_LABELS={R.string.quality_hires,R.string.quality_lossless,R.string.quality_high,R.string.quality_normal,R.string.quality_low};
    private void chooseQuality(){
        String[] names=new String[QUALITIES.length];for(int i=0;i<names.length;i++)names[i]=getString(QUALITY_LABELS[i]);
        dialog().setTitle(R.string.stream_quality).setSingleChoiceItems(names,Math.max(0,Arrays.asList(QUALITIES).indexOf(MediaServer.hiRes(this)?"hires":YouTubeAudio.quality(this))),(d,which)->{
            view().edit().putString("stream_quality",QUALITIES[which]).apply();d.dismiss();if(page.equals("settings"))showRows();
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private static final int[] EQ_PRESETS={R.string.eq_flat,R.string.eq_bass_boost,R.string.eq_bass_reducer,R.string.eq_treble_boost,R.string.eq_vocal,R.string.eq_rock,R.string.eq_pop,
        R.string.eq_jazz,R.string.eq_classical,R.string.eq_electronic,R.string.eq_acoustic,R.string.eq_loudness};
    private static String decibels(float gain){return String.format(Locale.ROOT,"%+.1f dB",gain==0?0f:gain);}
    /** The equalizer: the desktop's presets and its ten bands, heard as they are moved. */
    private void chooseEqualizer(){
        AlertDialog.Builder builder=dialog();Context themed=builder.getContext();
        float[] gains=Tuning.gains(this);boolean[] on={Tuning.on(this)};
        LinearLayout box=new LinearLayout(themed);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(22),dp(8),dp(22),0);
        Switch toggle=new Switch(themed);toggle.setText(R.string.equalizer_on);toggle.setTextSize(16);toggle.setChecked(on[0]);box.addView(toggle,new LinearLayout.LayoutParams(-1,dp(48)));
        Button preset=new Button(themed);preset.setAllCaps(false);box.addView(preset,new LinearLayout.LayoutParams(-1,-2));
        SeekBar[] bars=new SeekBar[gains.length];TextView[] levels=new TextView[gains.length];
        Runnable named=()->{int which=Tuning.presetOf(gains);preset.setText(getString(R.string.equalizer_preset,getString(which<0?R.string.equalizer_custom:EQ_PRESETS[which])));};
        named.run();
        for(int i=0;i<gains.length;i++){
            int band=i;float hz=Tuning.BANDS[i];
            LinearLayout row=new LinearLayout(themed);row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name=new TextView(themed);name.setText(hz>=1000?Math.round(hz/1000)+"k":String.valueOf(Math.round(hz)));row.addView(name,new LinearLayout.LayoutParams(dp(34),-2));
            SeekBar bar=new SeekBar(themed);bar.setMax(Math.round(Tuning.RANGE*4));bar.setProgress(Math.round((gains[i]+Tuning.RANGE)*2));bars[i]=bar;row.addView(bar,new LinearLayout.LayoutParams(0,-2,1));
            TextView level=new TextView(themed);level.setGravity(Gravity.END);level.setText(decibels(gains[i]));levels[i]=level;row.addView(level,new LinearLayout.LayoutParams(dp(62),-2));
            bar.setContentDescription(name.getText()+" Hz");
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                @Override public void onProgressChanged(SeekBar b,int progress,boolean user){
                    if(!user)return;gains[band]=progress/2f-Tuning.RANGE;level.setText(decibels(gains[band]));named.run();Tuning.set(MainActivity.this,on[0],gains);}
                @Override public void onStartTrackingTouch(SeekBar b){}
                @Override public void onStopTrackingTouch(SeekBar b){}
            });
            box.addView(row,new LinearLayout.LayoutParams(-1,dp(40)));
        }
        TextView note=new TextView(themed);note.setText(R.string.equalizer_note);note.setTextSize(12);note.setAlpha(0.7f);note.setPadding(0,dp(8),0,dp(4));box.addView(note);
        toggle.setOnCheckedChangeListener((b,value)->{on[0]=value;Tuning.set(this,value,gains);});
        preset.setOnClickListener(v->{
            String[] names=new String[EQ_PRESETS.length];for(int i=0;i<names.length;i++)names[i]=getString(EQ_PRESETS[i]);
            dialog().setTitle(R.string.equalizer).setItems(names,(d,which)->{
                float[] curve=Tuning.preset(which);
                for(int i=0;i<gains.length;i++){gains[i]=curve[i];bars[i].setProgress(Math.round((gains[i]+Tuning.RANGE)*2));levels[i].setText(decibels(gains[i]));}
                named.run();Tuning.set(this,on[0],gains);
            }).setNegativeButton(R.string.cancel,null).show();
        });
        ScrollView scroll=new ScrollView(themed);scroll.addView(box);
        builder.setTitle(R.string.equalizer).setView(scroll).setPositiveButton(R.string.close,null).setOnDismissListener(d->{if(alive&&page.equals("settings"))showRows();}).show();
    }
    private void chooseSleep(){
        int[] minutes={0,15,30,45,60,90};String[] names=new String[minutes.length];
        for(int i=0;i<minutes.length;i++)names[i]=minutes[i]==0?getString(R.string.off):getString(R.string.minutes_n,minutes[i]);
        dialog().setTitle(R.string.sleep_timer).setItems(names,(d,which)->{
            if(minutes[which]>0&&PlaybackService.current==null){toast(R.string.sleep_nothing);return;}
            PlaybackService.sleep(minutes[which]);main.postDelayed(()->{if(alive&&page.equals("settings"))showRows();},200);
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private boolean backdropOn(){return view().getBoolean("backdrop",true);}
    private boolean waveOn(){return view().getBoolean("wave",true);}
    private boolean idleHide(){return view().getBoolean("idle_hide",true);}
    private boolean keepAwake(){return view().getBoolean("keep_awake",false);}
    private int lyricScale(){return Math.max(70,Math.min(150,view().getInt("lyric_scale",100)));}
    private void setLyricScale(int value){view().edit().putInt("lyric_scale",Math.max(70,Math.min(150,value))).apply();showRows();}
    private void setWaveLive(boolean on){
        if(on&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MICROPHONE);return;}
        view().edit().putBoolean("wave_live",on).apply();waveFailedShown=false;applyWaveLive();
    }
    private void settingSection(int title){TextView t=text(getString(title),20,TEXT);t.setTypeface(interBold);t.setPadding(dp(2),dp(22),0,dp(4));rows.addView(t);}
    private void settingGroup(int label){TextView t=text(getString(label),11,MUTED);t.setTypeface(interBold);t.setPadding(dp(2),dp(14),0,dp(2));rows.addView(t);}
    /** A row: the name, and a line about it, on the left; the control on the right. A tap runs `tap`, if any. */
    private void settingRow(String title,String detail,View control,Runnable tap){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(2),dp(10),dp(2),dp(10));row.setMinimumHeight(dp(52));
        LinearLayout names=vertical();
        TextView name=text(title,14,TEXT);names.addView(name);
        if(detail!=null&&!detail.isEmpty()){TextView d=text(detail,12,MUTED);d.setLineSpacing(0,1.2f);d.setPadding(0,dp(4),dp(10),0);names.addView(d);}
        row.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        if(control!=null)row.addView(control);
        if(tap!=null){row.setClickable(true);row.setFocusable(true);row.setBackground(selectable());row.setOnClickListener(v->tap.run());}
        rows.addView(row,new LinearLayout.LayoutParams(-1,-2));
        rows.addView(rule(ROW_BORDER));
    }
    /** A row's value, beside its name. It is kept to under half the narrow side of the screen and two lines: a long
     *  one took the whole row, the name beside it wrapped a letter to the line, and the row grew a screen tall. */
    private TextView valueText(String value){
        TextView t=text(value,13,MUTED);t.setPadding(dp(8),0,0,0);
        android.util.DisplayMetrics screen=getResources().getDisplayMetrics();
        t.setMaxWidth(Math.min(screen.widthPixels,screen.heightPixels)*45/100);t.setMaxLines(2);t.setEllipsize(TextUtils.TruncateAt.END);t.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        return t;
    }
    private TextView valueChevron(String value){TextView t=valueText(value);t.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,tinted(R.drawable.up_forward,MUTED,14),null);t.setCompoundDrawablePadding(dp(6));return t;}
    private Switch toggleSwitch(boolean on,java.util.function.Consumer<Boolean> change){
        Switch toggle=new Switch(this);toggle.setChecked(on);
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{PRIMARY,MUTED}));
        toggle.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{(PRIMARY&0xFFFFFF)|0x66000000,MUTED_BG}));
        toggle.setOnCheckedChangeListener((b,value)->change.accept(value));return toggle;
    }
    /** The desktop's segmented choice: a few words side by side, the chosen one lit. */
    private View segmented(int[] labels,int selected,java.util.function.IntConsumer pick){
        LinearLayout box=horizontal();box.setPadding(dp(2),dp(2),dp(2),dp(2));GradientDrawable ring=round(BG,8);ring.setStroke(dp(1),BORDER);box.setBackground(ring);
        TextView[] parts=new TextView[labels.length];
        for(int i=0;i<labels.length;i++){int index=i;
            TextView t=text(getString(labels[i]),12,i==selected?TEXT:MUTED);t.setGravity(Gravity.CENTER);t.setPadding(dp(9),0,dp(9),0);t.setBackground(i==selected?round(ACTIVE,6):null);t.setClickable(true);
            t.setOnClickListener(v->{for(int k=0;k<parts.length;k++){parts[k].setTextColor(k==index?TEXT:MUTED);parts[k].setBackground(k==index?round(ACTIVE,6):null);}pick.accept(index);});
            parts[i]=t;box.addView(t,new LinearLayout.LayoutParams(-2,dp(28)));}
        return box;
    }
    private View stepper(String value,Runnable less,Runnable more){
        LinearLayout box=horizontal();box.setGravity(Gravity.CENTER_VERTICAL);
        for(int i=0;i<3;i++){
            if(i==1){TextView t=text(value,13,TEXT);t.setGravity(Gravity.CENTER);box.addView(t,new LinearLayout.LayoutParams(dp(52),-2));continue;}
            Runnable action=i==0?less:more;TextView b=text(i==0?"−":"+",14,TEXT);b.setGravity(Gravity.CENTER);GradientDrawable ring=round(BG,999);ring.setStroke(dp(1),BORDER);b.setBackground(ring);b.setClickable(true);b.setOnClickListener(v->action.run());
            box.addView(b,new LinearLayout.LayoutParams(dp(28),dp(28)));}
        return box;
    }
    private void restoreYouTube(){
        if(youtubeBusy)return;youtubeBusy=true;
        loadPlaylists();
        io.execute(()->{boolean success=false;try{youtube.restore();success=youtube.ready;}catch(Exception e){SyncDiagnostics.record(this,"youtube","restore",SyncDiagnostics.code(e),-1);}boolean restored=success;
            main.post(()->{youtubeBusy=false;if(alive){drawActions();if(restored&&!syncedLately("youtube"))syncYouTube();}});
        });
    }
    private void loadPlaylists(){
        playlists=new JSONArray();
        for(String provider:new String[]{"spotify","youtube","applemusic","tidal","deezer","jellyfin","plex","subsonic","local"})try{JSONArray lists=new JSONArray(getSharedPreferences(provider+"_library",0).getString("playlists","[]"));for(int i=0;i<lists.length();i++)playlists.put(lists.getJSONObject(i));}catch(Exception ignored){}
    }
    /** Whether a service's library was read in full a short while ago, so that opening the app again does not read it all once more. */
    private boolean syncedLately(String provider){
        long at=getSharedPreferences(provider+"_library",0).getLong("synced_at",0),now=System.currentTimeMillis();
        boolean lately=at>0&&now>=at&&now-at<15*60*1000L;
        if(lately)android.util.Log.d("Sonora",provider+" library read "+(now-at)/60000+" minutes ago, not read again");
        return lately;
    }
    private void syncSpotify(){if(spotifyBusy||!account.ready||account.busy)return;spotifyBusy=true;syncProvider(true);}
    private void syncYouTube(){if(youtubeBusy||!youtube.ready)return;youtubeBusy=true;syncProvider(false);}
    private void syncProvider(boolean spotify){
        String provider=spotify?"spotify":"youtube";notice(getString(R.string.syncing_library));
        final int revision=spotify?spotifyRevision:youtubeRevision;
        final int[] remaining={2};final boolean[] partFailed={false};final String[] outcome={getString(R.string.youtube_loading_playlists),getString(R.string.youtube_loading_liked)};
        for(int part=0;part<2;part++){final boolean listsPart=part==0;final int slot=part;
            io.execute(()->{JSONArray lists=null;List<Track> songs=null;String failure=null,failureStage="android";
                try{if(listsPart)lists=spotify?SpotifyLibrary.playlists(this):youtube.playlists();else songs=spotify?SpotifyLibrary.liked(this):youtube.liked();}catch(Exception e){failure=SyncDiagnostics.code(e);if(e instanceof NativeBridge.RequestException request)failureStage=request.stage;}
                // What was read is written out, compared with what is kept and saved here, behind: a library is
                // megabytes of text, and the window stood still while all of that was done in front.
                boolean[] kept={true,true};
                if(failure==null&&alive&&revision==(spotify?spotifyRevision:youtubeRevision)&&(spotify?account.ready:youtube.ready)){
                    if(listsPart){String now=lists.toString();var stored=getSharedPreferences(provider+"_library",0);kept[1]=!now.equals(stored.getString("playlists",""));kept[0]=!kept[1]||stored.edit().putString("playlists",now).commit();}
                    else synchronized(library){kept[0]=library.synced(provider,songs);kept[1]=library.syncChanged;}
                }
                JSONArray gotLists=lists;List<Track> gotSongs=songs;String failed=failure,stage=failureStage;
                main.post(()->{remaining[0]--;if(remaining[0]==0){if(spotify)spotifyBusy=false;else youtubeBusy=false;}
                    if(!alive||revision!=(spotify?spotifyRevision:youtubeRevision)||!(spotify?account.ready:youtube.ready))return;
                    String code=failed;int count=-1;boolean fresh=true;
                    if(code==null){boolean saved;
                        saved=kept[0];fresh=kept[1];
                        if(listsPart){count=gotLists.length();if(saved&&fresh)loadPlaylists();}
                        else count=gotSongs.size();
                        if(!saved)code="storage_failed";
                    }
                    SyncDiagnostics.record(this,provider,listsPart?"playlists":"liked",code==null?"ok":code,count,code==null?"complete":stage);
                    outcome[slot]=code==null?getString(listsPart?R.string.youtube_playlists_synced:R.string.youtube_liked_synced,count):getString(R.string.sync_part_failed,getString(listsPart?R.string.playlists:R.string.liked_songs),getString(SyncDiagnostics.message(code)));
                    if(code!=null)partFailed[0]=true;
                    String status=String.join("\n",outcome);getSharedPreferences(provider+"_library",0).edit().putString("sync_status",status).apply();
                    // Successful syncs stay quiet, like the desktop; only failures stay on screen.
                    searchNotice=!partFailed[0]?"":getString(sourceLabel(provider))+"\n"+status;
                    if(remaining[0]==0&&!partFailed[0])getSharedPreferences(provider+"_library",0).edit().putLong("synced_at",System.currentTimeMillis()).apply();
                    if(remaining[0]==0||!searchNotice.isEmpty())drawActions();
                    // A sync that brought nothing new leaves the page as it is, unless it was drawn before the account was back.
                    boolean stale=fresh||code!=null||drawnSpotify!=account.ready||drawnYouTube!=youtube.ready||page.equals("accounts")||page.equals("settings")||playlists.length()==0;
                    if(stale&&!page.equals("detail")&&!page.equals("search")){int y=scroll.getScrollY();showRows();scroll.post(()->scroll.scrollTo(0,y));}
                });
            });
        }
    }
    private void selectYouTubeAccount(){
        if(youtubeBusy)return;youtubeBusy=true;notice(getString(R.string.loading));
        io.execute(()->{try{JSONArray identities=youtube.identities();main.post(()->{youtubeBusy=false;if(!alive)return;drawActions();
            String[] labels=new String[identities.length()];for(int i=0;i<labels.length;i++)labels[i]=identities.optJSONObject(i).optString("name");
            dialog().setTitle(R.string.youtube_select_account).setItems(labels,(dialog,which)->{
                youtubeBusy=true;youtubeRevision++;io.execute(()->{try{youtube.selectPage(identities.optJSONObject(which).optString("page_id"));main.post(()->{
                    youtubeBusy=false;if(!alive)return;library.synced("youtube",Collections.emptyList());getSharedPreferences("youtube_library",0).edit().clear().apply();loadPlaylists();syncYouTube();
                });}catch(Exception e){SyncDiagnostics.record(this,"youtube","select_channel",SyncDiagnostics.code(e),-1,e instanceof NativeBridge.RequestException r?r.stage:"android");main.post(()->{youtubeBusy=false;if(alive)toast(R.string.youtube_login_failed);});}});
            }).setNegativeButton(R.string.cancel,null).show();
        });}catch(Exception e){main.post(()->{youtubeBusy=false;if(alive){drawActions();toast(R.string.youtube_read_failed);}});}});
    }
    private void loadPlaylist(JSONObject playlist){
        String kind=playlist.optString("source");boolean spotify=kind.equals("spotify"),server=MediaServer.is(kind);
        if(kind.equals("local")){
            openDetail(getString(R.string.playlist_label),playlist.optString("title"),getString(R.string.local),null,"",localList(playlist));
            shownList=playlist;return;
        }
        if(server?!MediaServer.ready(this,kind):spotify?!account.ready:!youtube.ready){accounts();return;}
        String owner=playlist.optString("owner");
        openDetail(getString(Catalog.album(playlist)?R.string.album_label:R.string.playlist_label),playlist.optString("title"),(owner.isEmpty()?"":owner+" · ")+getString(sourceLabel(playlist.optString("source"))),null,playlist.optString("artwork"),new ArrayList<>());
        shownList=Catalog.album(playlist)?null:playlist;
        int token=request;notice(getString(R.string.loading));
        io.execute(()->{try{List<Track> tracks=server?MediaServer.playlist(this,kind,playlist.getString("id")):spotify?SpotifyLibrary.playlist(this,playlist.getString("id")):youtube.playlist(playlist.getString("id"));main.post(()->{if(alive&&token==request){results=tracks;drawActions();showRows();}});}
            catch(Exception e){main.post(()->{if(alive&&token==request){searchNotice=getString(R.string.network_error);drawActions();}});}});
    }

    // ---- Sidebar ---------------------------------------------------------------------------------
    private void navigation(){
        Dialog drawer=new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar_TranslucentDecor);
        int width=Math.min(dp(300),Math.round(getResources().getDisplayMetrics().widthPixels*0.82f));
        LinearLayout menu=vertical();menu.setPadding(dp(12),dp(18),dp(12),dp(18));menu.setBackgroundColor(SIDEBAR);
        ScrollView holder=new ScrollView(this);holder.setFillViewport(true);holder.setBackgroundColor(SIDEBAR);holder.addView(menu);holder.setClickable(true);
        holder.setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(bars.left,bars.top,0,bars.bottom);}return insets;});
        SlideDrawer root=new SlideDrawer(holder,width,drawer::dismiss);
        fillMenu(menu,root::close);
        drawer.setContentView(root);
        drawer.setOnKeyListener((d,code,event)->{if(code==KeyEvent.KEYCODE_BACK){if(event.getAction()==KeyEvent.ACTION_UP)root.close();return true;}return false;});
        Window w=drawer.getWindow();if(w!=null)w.setFormat(PixelFormat.TRANSLUCENT);drawer.show();
        if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.setLayout(-1,-1);w.setWindowAnimations(0);w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            if(Build.VERSION.SDK_INT>=30)w.setDecorFitsSystemWindows(false);w.setStatusBarColor(Color.TRANSPARENT);w.setNavigationBarColor(Color.TRANSPARENT);}
        root.open();
    }
    /** The upright sidebar: it slides in from the left over a dimmed page; a tap on the page or a swipe to the left puts it away. */
    private final class SlideDrawer extends FrameLayout{
        final View panel;final int width,side;final Runnable gone;final int slop;float downX,downY,startShift;boolean dragging,closing;
        android.view.VelocityTracker velocity;
        SlideDrawer(View panel,int width,Runnable gone){this(panel,width,false,gone);}
        /** From the right edge it slides in leftwards and a swipe to the right puts it away. */
        SlideDrawer(View panel,int width,boolean right,Runnable gone){
            super(MainActivity.this);this.panel=panel;this.width=width;this.side=right?1:-1;this.gone=gone;slop=android.view.ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
            setBackgroundColor(0x80000000);getBackground().setAlpha(0);
            addView(panel,new LayoutParams(width,-1,right?Gravity.END:Gravity.START));panel.setTranslationX(side*width);panel.setElevation(dp(12));
            setOnClickListener(v->close());
        }
        void shift(float x){x=Math.max(Math.min(0,side*width),Math.min(Math.max(0,side*width),x));panel.setTranslationX(x);getBackground().setAlpha(Math.round(255*(1-Math.abs(x)/width)));}
        void settle(float to,Runnable after){
            android.animation.ValueAnimator a=android.animation.ValueAnimator.ofFloat(panel.getTranslationX(),to);
            a.setDuration(Math.max(90,Math.round(240*Math.abs(to-panel.getTranslationX())/width)));
            a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            a.addUpdateListener(v->shift((float)v.getAnimatedValue()));
            if(after!=null)a.addListener(new android.animation.AnimatorListenerAdapter(){@Override public void onAnimationEnd(android.animation.Animator x){after.run();}});
            a.start();
        }
        void open(){post(()->settle(0,null));}
        void close(){if(closing)return;closing=true;settle(side*width,gone);}
        @Override public boolean onInterceptTouchEvent(MotionEvent e){
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN->{downX=e.getRawX();downY=e.getRawY();startShift=panel.getTranslationX();dragging=false;
                    if(velocity!=null)velocity.recycle();velocity=android.view.VelocityTracker.obtain();velocity.addMovement(e);}
                case MotionEvent.ACTION_MOVE->{if(velocity!=null)velocity.addMovement(e);float dx=e.getRawX()-downX,dy=e.getRawY()-downY;
                    if(dx*side>slop&&Math.abs(dx)>Math.abs(dy)*1.2f){dragging=true;downX=e.getRawX();return true;}}
                default->{}
            }
            return false;
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(velocity!=null)velocity.addMovement(e);
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN->{downX=e.getRawX();downY=e.getRawY();startShift=panel.getTranslationX();dragging=false;if(velocity!=null)velocity.recycle();velocity=android.view.VelocityTracker.obtain();velocity.addMovement(e);return true;}
                case MotionEvent.ACTION_MOVE->{float dx=e.getRawX()-downX;if(!dragging&&dx*side>slop){dragging=true;downX=e.getRawX();startShift=panel.getTranslationX();dx=0;}
                    if(dragging)shift(startShift+(dx*side>0?dx:0));return true;}
                case MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                    if(dragging){float speed=0;if(velocity!=null){velocity.computeCurrentVelocity(1000);speed=velocity.getXVelocity();}
                        if(Math.abs(panel.getTranslationX())>width/3f||speed*side>dp(600))close();else settle(0,null);dragging=false;return true;}
                    float left=side<0?panel.getTranslationX():getWidth()-width+panel.getTranslationX();
                    if(e.getActionMasked()==MotionEvent.ACTION_UP&&(e.getX()<left||e.getX()>left+width))performClick();
                    return true;}
                default->{return true;}
            }
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
    /** Sideways the sidebar stays open beside the page; it is drawn again when the page or the playlists change. */
    private void drawSide(){
        if(sideMenu==null)return;
        StringBuilder drawn=new StringBuilder(page);drawn.append('|').append(view().getString("pins",""));
        if(drawn.toString().equals(sideDrawn))return;sideDrawn=drawn.toString();
        sideMenu.removeAllViews();fillMenu(sideMenu,()->{});
    }
    /** The desktop's sidebar: the pages, the library, then what the listener pinned. Accounts and settings live in the account menu. */
    private void fillMenu(LinearLayout menu,Runnable close){
        if(!landscape){
            LinearLayout logo=horizontal();logo.setGravity(Gravity.CENTER_VERTICAL);logo.setPadding(dp(8),0,0,dp(14));ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.ic_sonora);logo.addView(mark,new LinearLayout.LayoutParams(dp(26),dp(26)));
            TextView title=text("Sonora",17,TEXT);title.setTypeface(interBold);title.setPadding(dp(10),0,0,0);logo.addView(title);menu.addView(logo);
        }
        navItem(menu,"home",R.string.home,"home",close);
        navItem(menu,"search",R.string.search,"search",close);
        navItem(menu,"history",R.string.history,"history",close);
        navItem(menu,"heart",R.string.favorites,"favorites",close);
        navLabel(menu,R.string.library);
        navItem(menu,"music",R.string.songs,"songs",close);
        navItem(menu,"album",R.string.albums,"albums",close);
        navItem(menu,"artist",R.string.artists,"artists",close);
        navItem(menu,"queue",R.string.playlists,"playlists",close);
        navItem(menu,"play",R.string.radio,"radio",close);
        navItem(menu,"download",R.string.downloads,"downloads",close);
        navLabel(menu,R.string.pinned);
        List<JSONObject> pins=pins();
        if(pins.isEmpty()){TextView hint=text(getString(R.string.pin_hint),12,MUTED);hint.setLineSpacing(0,1.2f);hint.setPadding(dp(10),dp(2),dp(10),dp(6));menu.addView(hint);}
        for(JSONObject pin:pins){String kind=pin.optString("kind");
            LinearLayout row=navRow(menu,pinTitle(pin),kind.equals("favorites")?"heart":kind.equals("album")?"album":kind.equals("artist")?"artist":"queue");
            if(kind.equals("favorites")&&page.equals("favorites"))row.setBackground(round(ACTIVE,7));
            row.setOnClickListener(v->{close.run();openPin(pin);});
            row.setOnLongClickListener(v->{pinMenu(v,pin);return true;});}
    }
    // ---- Pins ------------------------------------------------------------------------------------
    /** What the listener pinned to the sidebar, in the order pinned. Favorites have a row of their own under the
     *  recently played songs, so a pin of them from an earlier build is passed over. */
    private List<JSONObject> pins(){
        List<JSONObject> out=new ArrayList<>();
        String stored=view().getString("pins",null);
        if(stored==null)return out;
        try{JSONArray a=new JSONArray(stored);for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o!=null&&!o.optString("kind").equals("favorites"))out.add(o);}}catch(JSONException ignored){}
        return out;
    }
    private boolean pinned(String kind,String key){for(JSONObject p:pins())if(p.optString("kind").equals(kind)&&p.optString("key").equals(key))return true;return false;}
    private void togglePin(JSONObject pin){
        String kind=pin.optString("kind"),key=pin.optString("key");List<JSONObject> pins=pins();boolean removed=pins.removeIf(p->p.optString("kind").equals(kind)&&p.optString("key").equals(key));
        if(!removed)pins.add(pin);JSONArray a=new JSONArray();for(JSONObject p:pins)a.put(p);view().edit().putString("pins",a.toString()).apply();
        Toast.makeText(this,getString(removed?R.string.unpinned_toast:R.string.pinned_toast,pinTitle(pin)),Toast.LENGTH_SHORT).show();
        sideDrawn=null;drawSide();
    }
    private String pinTitle(JSONObject pin){return pin.optString("kind").equals("favorites")?getString(R.string.favorites):pin.optString("title");}
    /** A pin for a card: a playlist by its provider id, an album by its title and artist, an artist by name. */
    private JSONObject pinFor(String kind,String key,String title,JSONObject playlist){
        JSONObject pin=new JSONObject();
        try{pin.put("kind",kind).put("key",key).put("title",title);if(playlist!=null)pin.put("playlist",playlist);}catch(JSONException ignored){}
        return pin;
    }
    private void pinMenu(View anchor,JSONObject pin){
        PopupMenu popup=new PopupMenu(themed(),anchor);
        popup.getMenu().add(0,1,0,pinned(pin.optString("kind"),pin.optString("key"))?R.string.unpin:R.string.pin);
        // A playlist its service lets be changed can be renamed or deleted from here.
        JSONObject list=pin.optString("kind").equals("playlist")?pin.optJSONObject("playlist"):null;
        if(list!=null&&Playlists.editable(this,list.optString("source"))){popup.getMenu().add(0,2,0,R.string.playlist_rename);popup.getMenu().add(0,3,0,R.string.playlist_delete);}
        if(list!=null&&list.optString("source").equals("local"))popup.getMenu().add(0,4,0,R.string.m3u_export);
        popup.setOnMenuItemClickListener(item->{
            if(item.getItemId()==4)exportM3u(list);
            else if(item.getItemId()==2)askName(R.string.playlist_rename,list.optString("title"),name->playlistJob(()->Playlists.rename(this,list,name),R.string.playlist_renamed,this::showRows));
            else if(item.getItemId()==3)dialog().setTitle(R.string.playlist_delete).setMessage(getString(R.string.playlist_delete_detail,list.optString("title"))).setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.playlist_delete,(d,w)->playlistJob(()->Playlists.delete(this,list),R.string.playlist_deleted,this::showRows)).show();
            else togglePin(pin);
            return true;});popup.show();
    }
    private void openPin(JSONObject pin){
        String kind=pin.optString("kind"),key=pin.optString("key");
        switch(kind){
            case "favorites"->open("favorites");
            case "playlist"->{JSONObject found=pin.optJSONObject("playlist");
                for(int i=0;i<playlists.length();i++){JSONObject p=playlists.optJSONObject(i);if(p!=null&&(p.optString("source")+":"+p.optString("id")).equals(key)){found=p;break;}}
                if(found!=null)loadPlaylist(found);}
            case "album"->{List<Track> tracks=new ArrayList<>();for(Track t:library.all())if(signedIn(t.source)&&(t.album.trim()+"\u0000"+firstArtist(t)).equals(key))tracks.add(t);
                if(tracks.isEmpty()){toast(R.string.pin_missing);return;}Track first=tracks.get(0);openDetail(getString(R.string.album_label),first.album,firstArtist(first),first,"",tracks);}
            case "artist"->{List<Track> tracks=new ArrayList<>();for(Track t:library.all())if(signedIn(t.source)&&firstArtist(t).equalsIgnoreCase(key))tracks.add(t);
                if(tracks.isEmpty()){toast(R.string.pin_missing);return;}openDetail(getString(R.string.artist_label),key,"",tracks.get(0),"",tracks);}
            default->{}
        }
    }
    private void navLabel(LinearLayout menu,int label){TextView t=text(getString(label),11,MUTED);t.setPadding(dp(10),dp(18),0,dp(6));menu.addView(t);}
    private LinearLayout navRow(LinearLayout menu,String label,String kind){
        LinearLayout row=horizontal();row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(10),0,dp(10),0);
        ImageView glyph=new ImageView(this);glyph.setImageDrawable(tinted(glyphResource(kind),TEXT,17));row.addView(glyph,new LinearLayout.LayoutParams(dp(17),dp(17)));
        TextView title=text(label,14,TEXT);title.setPadding(dp(12),0,0,0);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        row.setClickable(true);row.setFocusable(true);row.setBackground(selectable());row.setContentDescription(label);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(40));lp.bottomMargin=dp(2);menu.addView(row,lp);return row;
    }
    private void navItem(LinearLayout menu,String kind,int label,String target,Runnable close){
        LinearLayout row=navRow(menu,getString(label),kind);
        if(page.equals(target))row.setBackground(round(ACTIVE,7));
        row.setOnClickListener(v->{close.run();if(target.equals("search"))openSearch();else open(target);});
    }
    /** Upright the queue is the same list as the sideways panel, sliding in from the right over the page. */
    private void showQueue(){
        if(sheetQueue!=null)return;
        Dialog sheet=new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar_TranslucentDecor);
        int width=Math.min(dp(380),Math.round(getResources().getDisplayMetrics().widthPixels*0.88f));
        LinearLayout panel=vertical();panel.setBackgroundColor(BG);panel.setClickable(true);
        panel.setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(0,bars.top,bars.right,bars.bottom);}return insets;});
        LinearLayout top=horizontal();top.setGravity(Gravity.CENTER_VERTICAL);top.setPadding(dp(16),dp(8),dp(6),dp(4));
        TextView heading=text(getString(R.string.queue),17,TEXT);heading.setTypeface(interBold);top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout box=vertical();box.setPadding(dp(8),0,dp(8),dp(16));
        ScrollView holder=new ScrollView(this);holder.setVerticalScrollBarEnabled(false);holder.addView(box);
        SlideDrawer root=new SlideDrawer(panel,width,true,sheet::dismiss);
        top.addView(icon("close",R.string.close_video,root::close));
        panel.addView(top);panel.addView(holder,new LinearLayout.LayoutParams(-1,0,1));
        sheetQueue=box;sheetQueueScroll=holder;sheetQueueDrawn="";sheetQueueDrawn=drawQueue(box,holder,"",TEXT);
        sheet.setContentView(root);
        sheet.setOnKeyListener((d,code,event)->{if(code==KeyEvent.KEYCODE_BACK){if(event.getAction()==KeyEvent.ACTION_UP)root.close();return true;}return false;});
        sheet.setOnDismissListener(d->{sheetQueue=null;sheetQueueScroll=null;sheetQueueDrawn="";});
        Window w=sheet.getWindow();if(w!=null)w.setFormat(PixelFormat.TRANSLUCENT);sheet.show();
        if(w!=null){w.setBackgroundDrawableResource(android.R.color.transparent);w.setLayout(-1,-1);w.setWindowAnimations(0);w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            if(Build.VERSION.SDK_INT>=30)w.setDecorFitsSystemWindows(false);w.setStatusBarColor(Color.TRANSPARENT);w.setNavigationBarColor(Color.TRANSPARENT);
            if(Build.VERSION.SDK_INT>=30){WindowInsetsController bars=w.getInsetsController();if(bars!=null){int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;bars.setSystemBarsAppearance(lightTheme?flags:0,flags);}}}
        root.open();
    }
    private LinearLayout sheetQueue;private ScrollView sheetQueueScroll;private String sheetQueueDrawn="";
    /** The full screen player over the upright window: the same player as sideways, stacked to fit. */
    private void openNowPlaying(){
        Track track=nowTrack();if(track==null||wide!=null)return;
        if(landscape){showWide();return;}
        Dialog dialog=new Dialog(this,android.R.style.Theme_Material_NoActionBar);nowPlaying=dialog;
        buildPlayer(true);dialog.setContentView(wide);
        Window w=dialog.getWindow();w.setLayout(-1,-1);w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));
        // The picture runs under the status and navigation bars; the player keeps clear of them.
        if(Build.VERSION.SDK_INT>=30)w.setDecorFitsSystemWindows(false);w.setStatusBarColor(Color.TRANSPARENT);w.setNavigationBarColor(Color.TRANSPARENT);
        dialog.setOnDismissListener(d->{if(nowPlaying==d){nowPlaying=null;clearPlayer();}});
        dialog.show();startPlayer();
    }
    /** The desktop's lyrics: Spotify's own for its songs; LRCLIB, then Kugou and NetEase, then YouTube Music's lyrics
     *  page, for the rest. */
    private final java.util.LinkedHashMap<String,JSONObject> lyricHeld=new java.util.LinkedHashMap<>(8,0.75f,true){
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,JSONObject> eldest){return size()>8;}};
    private final java.util.Set<String> lyricAsked=new java.util.HashSet<>();
    /** Until when lines just drawn are put in place at once, without a glide. */
    private long lyricSettle;
    /** Where lyrics without times were scrolled to when the player was last taken down, as a part of their height. */
    private String lyricLeftKey="";private float lyricLeft;
    private void loadLyrics(Track track){
        String key=track.key();if(key.equals(lyricKey)||lyricBox==null)return;lyricKey=key;lyricStarts=new long[0];lyricWords=null;lyricSynced=false;lyricAt=-1;lyricBreakFrom=new long[0];lyricBreak=-1;
        // Lyrics already read show at once and are not asked for again: the player is built anew each time the phone
        // is turned, and its lyrics would otherwise be fetched again every time.
        JSONObject held=lyricHeld.get(key);if(held!=null){android.util.Log.i("Sonora","lyrics shown again, not read again");showLyricLines(held);return;}
        lyricMessage(R.string.lyrics_loading);
        // A song from a feed may not say how long it is; the player knows once it plays.
        long length=track.duration>0?track.duration:nowTrack()==track?nowDuration():0;
        String directory=new java.io.File(getNoBackupFilesDir(),"spotify").getAbsolutePath();
        if(track.source.equals("radio")){lyricMessage(R.string.lyrics_not_found);return;}
        // Lyrics already on their way are not asked for twice; they show when they come.
        if(!lyricAsked.add(key))return;
        long asked=SystemClock.elapsedRealtime();
        io.execute(()->{
            JSONObject found=null;
            // A song from the listener's own server shows the lyrics the server keeps for it, when it keeps any.
            if(MediaServer.own(track.source)&&MediaServer.ready(this,track.source))found=MediaServer.lyrics(this,track);
            // A file on the phone shows the lyrics written inside it before any are looked for elsewhere.
            if(track.source.equals("local"))found=LocalMusic.lyrics(this,track);
            // A lyric service that is asked learns the song is played: what it answered is kept, and it is asked
            // once and not each time the song plays. Only the services the listener left on are asked.
            if(found==null){
                java.util.Set<String> on=lyricServices();JSONArray sources=new JSONArray();StringBuilder named=new StringBuilder();
                for(String service:LYRIC_SERVICES)if(on.contains(service)){sources.put(service);named.append(service).append(' ');}
                String song=key+(karaokeOn()?"|words":"|lines"),services=named.toString();
                found=LyricCache.read(this,song,services);
                if(found!=null)android.util.Log.i("Sonora","lyrics kept on the phone, nobody asked");
                else try{
                    found=NativeBridge.INSTANCE.call("lyrics",new JSONObject().put("source",track.source).put("id",track.id).put("title",track.title).put("artist",track.artist).put("duration",length).put("words",karaokeOn()).put("sources",sources));
                    LyricCache.write(this,song,services,found);
                }catch(Exception e){android.util.Log.w("Sonora","lyrics failed: "+e.getMessage());}
            }
            if(found!=null)found=romanized(found);
            JSONObject result=found;
            android.util.Log.i("Sonora","lyrics read in "+(SystemClock.elapsedRealtime()-asked)+"ms");
            main.post(()->{lyricAsked.remove(key);if(result!=null)lyricHeld.put(key,result);if(!alive||!key.equals(lyricKey)||lyricBox==null)return;showLyricLines(result);});
        });
    }
    private void lyricMessage(int message){
        if(lyricBox==null)return;lyricBox.removeAllViews();lyricStarts=new long[0];lyricWords=null;lyricBreakFrom=new long[0];lyricBreak=-1;
        TextView note=text(getString(message),16,wide!=null?NIGHT_MUTED:MUTED);note.setGravity(Gravity.CENTER);lyricBox.addView(note,new LinearLayout.LayoutParams(-1,-2));
    }
    private void showLyricLines(JSONObject result){
        JSONArray lines=result==null?null:result.optJSONArray("lines");
        if(result==null){lyricMessage(R.string.lyrics_failed);return;}
        if(lines==null||lines.length()==0){lyricMessage(R.string.lyrics_not_found);return;}
        lyricBox.removeAllViews();lyricSynced=result.optBoolean("synced");lyricStarts=new long[lines.length()];lyricAt=-1;
        lyricBreakFrom=new long[lines.length()];lyricBreak=-1;boolean still=android.provider.Settings.Global.getFloat(getContentResolver(),android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f;long sungTo=0;
        boolean karaoke=lyricSynced&&karaokeOn();lyricWords=karaoke?new long[lines.length()][]:null;lyricFilled=-1;sungSpan=null;romanSpan=null;
        lyricSettle=SystemClock.elapsedRealtime()+900;
        for(int i=0;i<lines.length();i++){
            JSONObject line=lines.optJSONObject(i);long start=line.optLong("start");lyricStarts[i]=start;
            // An instrumental break: five seconds or more from where the line before was sung to, as the desktop has it.
            lyricBreakFrom[i]=lyricSynced&&start-sungTo>=LyricRow.BREAK?sungTo:-1;sungTo=sungEnd(line,start);
            LyricRow row=new LyricRow(this,dp(9),still);row.setText(line.optString("text"));row.setTextSize(Math.round((wide!=null?22:20)*lyricScale()/100f));
            row.setTextColor(lyricSynced?lyricDim():wide!=null?Color.WHITE:TEXT);row.setGravity(Gravity.CENTER_VERTICAL);row.setIncludeFontPadding(false);row.setTypeface(interBold);
            String roman=line.optString("romanized","");
            if(!roman.isEmpty()){
                SpannableStringBuilder both=new SpannableStringBuilder(line.optString("text")).append('\n');int from=both.length();both.append(roman);
                both.setSpan(new android.text.style.RelativeSizeSpan(0.7f),from,both.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                both.setSpan(new Faded(),from,both.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);row.setText(both);
            }row.setLineSpacing(0,1.15f);row.setPadding(0,dp(9),0,dp(9));
            // A line whose words are timed is kept as text that can be lit a letter at a time.
            if(karaoke&&(lyricWords[i]=wordTimes(line))!=null)row.setText(row.getText(),TextView.BufferType.SPANNABLE);
            // A timed line plays from its start when tapped, as on the desktop.
            if(lyricSynced&&view().getBoolean("lyric_tap",true))row.setOnClickListener(v->{seekNow(start);lastPosition=start;lastPositionAt=SystemClock.elapsedRealtime();});
            lyricBox.addView(row,new LinearLayout.LayoutParams(-1,-2));
        }
        int worded=0;if(lyricWords!=null)for(long[] times:lyricWords)if(times!=null)worded++;
        android.util.Log.i("Sonora","lyrics shown: "+lines.length()+" lines, "+(lyricSynced?"timed, "+worded+" word by word":"not timed, rolled with the song"));
        // A sheet from lrc.red names it under the last line, with a link back, as its terms ask and the desktop does.
        JSONObject credit=result.optJSONObject("credit");
        if(credit!=null&&!credit.optString("name").isEmpty()){
            String address=credit.optString("url");TextView named=text(credit.optString("name"),13,wide!=null?NIGHT_MUTED:MUTED);
            named.setPaintFlags(named.getPaintFlags()|Paint.UNDERLINE_TEXT_FLAG);named.setPadding(0,dp(18),0,dp(9));
            if(address.startsWith("https://"))named.setOnClickListener(v->openUrl(address));
            lyricBox.addView(named,new LinearLayout.LayoutParams(-2,-2));
        }
        followLyrics();
        // Lyrics without times go back to where they were read to, once the lines have their places.
        if(!lyricSynced&&lyricKey.equals(lyricLeftKey)&&lyricLeft>0){
            float part=lyricLeft;ScrollView scroll=lyricScroll;LinearLayout box=lyricBox;
            box.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){@Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob){
                if(scroll!=lyricScroll||SystemClock.elapsedRealtime()>=lyricSettle){v.removeOnLayoutChangeListener(this);return;}
                scroll.post(()->{if(scroll==lyricScroll)scroll.scrollTo(0,Math.round(part*box.getHeight()));});
            }});
        }
        lyricLeftKey="";
    }
    /** Puts a line in the middle. Lines just drawn, as after the phone is turned, have no place until they are laid
     *  out, and the box's padding then moves them once more: for that moment the scroll goes to the line at once and
     *  follows it, where otherwise it glides. */
    private void centreLyric(TextView row){
        ScrollView scroll=lyricScroll;if(scroll==null)return;
        boolean settling=SystemClock.elapsedRealtime()<lyricSettle;
        scroll.post(()->{
            if(scroll!=lyricScroll)return;int y=Math.max(0,row.getTop()+row.getHeight()/2-scroll.getHeight()/2);
            if(settling)scroll.scrollTo(0,y);else scroll.smoothScrollTo(0,y);
        });
        if(settling)row.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){@Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob){
            if(scroll!=lyricScroll||SystemClock.elapsedRealtime()>=lyricSettle||lyricBox==null||lyricAt<0||lyricBox.getChildAt(lyricAt)!=v){v.removeOnLayoutChangeListener(this);return;}
            scroll.post(()->{if(scroll==lyricScroll)scroll.scrollTo(0,Math.max(0,v.getTop()+v.getHeight()/2-scroll.getHeight()/2));});
        }});
    }
    /** Lines not being sung; sideways they fade further back, as on the desktop. */
    /** The full-screen player lies over a darkened cover whatever the theme, so what is on it is drawn light. */
    private static final int NIGHT_MUTED=0xB3FFFFFF;
    private int lyricDim(){return wide!=null?0x55FFFFFF:MUTED;}
    /** Lights the line being sung and keeps it in the middle; between status updates the time runs on. */
    private void followLyrics(){
        if(lyricBox==null||!lyricSynced||lyricStarts.length==0||lyricBox.getChildCount()<lyricStarts.length)return;
        long now=SystemClock.elapsedRealtime(),reported=nowPosition();
        if(reported!=lastPosition){lastPosition=reported;lastPositionAt=now;}
        long at=lastPosition+(nowPlays()&&!nowLoading()?Math.min(now-lastPositionAt,3000):0);
        lyricNow=at;
        int line=-1;for(int i=0;i<lyricStarts.length;i++){if(lyricStarts[i]<=at+LIT_EARLY)line=i;else break;}
        if(line!=lyricAt){
            if(lyricAt>=0&&lyricAt<lyricBox.getChildCount()){TextView left=(TextView)lyricBox.getChildAt(lyricAt);unsweep(left);left.setTextColor(lyricDim());}
            lyricAt=line;lyricFilled=-1;lyricSwept=0;if(line<0){lyricScroll.smoothScrollTo(0,0);return;}
            TextView row=(TextView)lyricBox.getChildAt(line);row.setTextColor(wide!=null?Color.WHITE:TEXT);
            if(wide!=null&&view().getBoolean("lyric_follow",true))centreLyric(row);
        }
        if(line>=0)sweep(line,at);
        breakDots(line+1,at);
    }
    /** For each line, where the instrumental break before it starts, or -1 when none leads up to it; and the line
     *  whose break plays, or -1. */
    private long[] lyricBreakFrom=new long[0];private int lyricBreak=-1;
    /** How long before its start a line is lit. */
    private static final long LIT_EARLY=150;
    /** Where the song was when the lyrics were last followed. */
    private long lyricNow;
    /** Where a line's singing ends: its last sung word's end, or the end it was given. A line timed only by its
     *  start says nothing of when it ends, and then counts as sung up to the next line, unless it is empty: an empty
     *  line marks where the singing stopped. */
    private static long sungEnd(JSONObject line,long start){
        JSONArray words=line.optJSONArray("words");
        if(words!=null)for(int i=words.length()-1;i>=0;i--){JSONObject word=words.optJSONObject(i);if(word!=null&&!word.optString("text").trim().isEmpty())return Math.max(start,Math.max(word.optLong("start"),word.optLong("end")));}
        long end=line.optLong("end");if(end>start)return end;
        return line.optString("text").trim().isEmpty()?start:Long.MAX_VALUE;
    }
    /** Shows the break before line `next` while the song is in it, as springy dots above that line, and puts that
     *  line in the middle as the break starts, the way the desktop moves on to its break. */
    private void breakDots(int next,long at){
        // The line is lit LIT_EARLY before it starts, so the break ends there and its room has closed by then.
        int playing=next>=0&&next<lyricBreakFrom.length&&lyricBreakFrom[next]>=0&&at>=lyricBreakFrom[next]&&at+LIT_EARLY<lyricStarts[next]?next:-1;
        if(lyricBreak>=0&&lyricBreak!=playing&&lyricBreak<lyricBox.getChildCount()&&lyricBox.getChildAt(lyricBreak) instanceof LyricRow left)left.breakAt(-1,0,0,0);
        if(playing<0){lyricBreak=-1;return;}
        if(!(lyricBox.getChildAt(playing) instanceof LyricRow row))return;
        row.breakAt(at-lyricBreakFrom[playing],lyricStarts[playing]-LIT_EARLY-lyricBreakFrom[playing],lyricDim(),wide!=null?Color.WHITE:TEXT);
        if(lyricBreak!=playing&&wide!=null&&view().getBoolean("lyric_follow",true))centreLyric(row);
        lyricBreak=playing;
    }
    /** When a hand was last on the lyrics: those that roll with the song wait a moment before they go on. */
    private long lyricTouched;
    private static final long ROLL_HOLD=4000;
    /** Lyrics without times cannot follow the singing line by line, so with the song playing they roll with it: the
     *  first line is in the middle when the singing is taken to begin, a little into the song, and the last when it
     *  is taken to end, a little before the song does. Whether they are rolling, held by a hand or not. */
    private boolean rollLyrics(){
        if(wide==null||lyricBox==null||lyricScroll==null||lyricSynced||lyricStarts.length==0||!nowPlays()||nowLoading()||!view().getBoolean("lyric_follow",true))return false;
        long now=SystemClock.elapsedRealtime(),length=nowDuration();int room=lyricBox.getHeight()-lyricScroll.getHeight();
        if(length<=0||room<=0||now<lyricSettle)return false;
        long reported=nowPosition();if(reported!=lastPosition){lastPosition=reported;lastPositionAt=now;}
        if(now-lyricTouched<ROLL_HOLD)return true;
        long at=lastPosition+Math.min(now-lastPositionAt,3000);
        float part=Math.max(0f,Math.min(1f,(at-length*0.06f)/(length*0.86f)));
        int from=lyricScroll.getScrollY(),gap=Math.round(room*part)-from;
        // Far from its place, as after the song is moved or a hand lets go, it glides there; near, it keeps step.
        if(Math.abs(gap)>dp(6))gap=gap>0?Math.max(1,Math.round(gap*0.12f)):Math.min(-1,Math.round(gap*0.12f));
        if(gap!=0)lyricScroll.scrollTo(0,from+gap);
        return true;
    }
    // ---- The desktop's karaoke: the line being sung fills with light as its words are sung ---------------
    private boolean karaokeOn(){return view().getBoolean("karaoke_lyrics",true);}
    /** The services a song's lyrics may be looked up with, as the native side names them, and as they are shown. */
    private static final String[] LYRIC_SERVICES={"lrclib","lrcred","kugou","netease","youtube"},LYRIC_SERVICE_NAMES={"LRCLIB","lrc.red","Kugou 酷狗","NetEase 網易雲","YouTube Music"};
    /** The lyric services the listener left on: all of them until some are turned off. Each one that is asked
     *  learns of the song; with none on, lyrics come only from the file itself, the listener's own server, or
     *  YouTube for a song of its own. */
    private java.util.Set<String> lyricServices(){
        java.util.Set<String> kept=view().getStringSet("lyric_services",null);
        return kept!=null?kept:new java.util.HashSet<>(Arrays.asList(LYRIC_SERVICES));
    }
    private String lyricServiceSummary(){
        java.util.Set<String> on=lyricServices();List<String> names=new ArrayList<>();
        for(int i=0;i<LYRIC_SERVICES.length;i++)if(on.contains(LYRIC_SERVICES[i]))names.add(LYRIC_SERVICE_NAMES[i]);
        return names.isEmpty()?getString(R.string.off):TextUtils.join(", ",names);
    }
    private void chooseLyricServices(){
        java.util.Set<String> chosen=lyricServices();boolean[] on=new boolean[LYRIC_SERVICES.length];
        for(int i=0;i<on.length;i++)on[i]=chosen.contains(LYRIC_SERVICES[i]);
        dialog().setTitle(R.string.lyric_catalogues).setMultiChoiceItems(LYRIC_SERVICE_NAMES,on,(d,which,checked)->on[which]=checked).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
            java.util.Set<String> picked=new java.util.HashSet<>();for(int i=0;i<on.length;i++)if(on[i])picked.add(LYRIC_SERVICES[i]);
            view().edit().putStringSet("lyric_services",picked).apply();lyricsChanged();if(page.equals("settings"))showRows();
        }).show();
    }
    /** For each line whose words are timed: every word's start, its end, and where in the line's text it ends. */
    private long[][] lyricWords;
    /** How many letters of the line being sung are lit (-1 before it is first drawn), and the time they were lit for. */
    private int lyricFilled=-1;private long lyricSwept;
    private android.text.style.ForegroundColorSpan sungSpan,romanSpan;
    /** A line's word times, or null when it has none or its words do not spell the text shown: a line put into
     *  Traditional characters keeps its words only while each still stands where it stood. */
    private static long[] wordTimes(JSONObject line){
        JSONArray words=line.optJSONArray("words");if(words==null||words.length()==0)return null;
        long[] times=new long[words.length()*3];int at=0;
        for(int i=0;i<words.length();i++){
            JSONObject word=words.optJSONObject(i);if(word==null)return null;
            at+=word.optString("text").length();times[i*3]=word.optLong("start");times[i*3+1]=word.optLong("end");times[i*3+2]=at;
        }
        return at==line.optString("text").length()?times:null;
    }
    /** Lights the line being sung up to where the song is: whole words that were sung, and as much of the one
     *  being sung as its time has run. */
    private void sweep(int line,long at){
        long[] words=lyricWords==null||line>=lyricWords.length?null:lyricWords[line];if(words==null)return;
        TextView row=(TextView)lyricBox.getChildAt(line);if(!(row.getText() instanceof Spannable shown))return;
        // The time runs on between the player's reports and is put right by each: a small step back is not drawn.
        if(at<lyricSwept&&lyricSwept-at<600)at=lyricSwept;lyricSwept=at;
        int filled=0,from=0,length=(int)words[words.length-1];
        for(int i=0;i<words.length;i+=3){
            int to=(int)words[i+2];
            if(at>=words[i+1]){filled=to;from=to;continue;}
            filled=at>words[i]?from+Math.round((to-from)*(float)(at-words[i])/Math.max(1,words[i+1]-words[i])):from;break;
        }
        // A letter written as a pair is lit whole.
        if(filled>0&&filled<length&&Character.isHighSurrogate(shown.charAt(filled-1)))filled++;
        if(filled==lyricFilled||length>shown.length())return;
        int lit=wide!=null?Color.WHITE:TEXT;
        if(lyricFilled<0){
            // The line's own colour becomes that of the letters still to come; its pronunciation stays lit, a shade lighter.
            row.setTextColor(wide!=null?0x80FFFFFF:MUTED);sungSpan=new android.text.style.ForegroundColorSpan(lit);
            if(shown.length()>length+1){romanSpan=new android.text.style.ForegroundColorSpan((lit&0xFFFFFF)|(Math.round(Color.alpha(lit)*0.7f)<<24));shown.setSpan(romanSpan,length+1,shown.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);}
        }
        lyricFilled=filled;
        if(filled==0)shown.removeSpan(sungSpan);else shown.setSpan(sungSpan,0,filled,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    private void unsweep(TextView row){
        if(row.getText() instanceof Spannable shown){if(sungSpan!=null)shown.removeSpan(sungSpan);if(romanSpan!=null)shown.removeSpan(romanSpan);}
        sungSpan=null;romanSpan=null;
    }
    // ---- Turned sideways: the desktop's full screen player ---------------------------------------------
    /** Sideways, Sonora shows the desktop's full screen player: the cover and its controls on the left, the queue or
     *  the lyrics on the right, or the cover alone. The portrait window waits underneath for the phone to turn back. */
    private FrameLayout wide;
    private ImageView wideBackdrop,wideCover;
    private TextView wideTitle,wideArtist,wideFrom,wideTo;
    private SeekBar wideSeek;
    private Glyph wideHeart,wideToggle,wideShuffle,wideRepeat,wideShrink;
    private LinearLayout wideControls,wideSwitch,wideQueue;
    /** The button whose menu moves the song to the phone or the computer, or null with no computer paired. */
    private Glyph wideDevice;
    private FrameLayout wideRight;
    private ScrollView wideQueueScroll;
    private WaveView wideWave;
    private LinearLayout wideGroup,head;
    private ImageView headCover;
    private TextView headTitle,headArtist;
    private final Glyph[] wideModes=new Glyph[3];
    private String wideKey="",wideQueueDrawn="";
    /** A light colour taken from the cover, for the progress, the heart and what is switched on. */
    private int accent;
    private static final String[] WIDE_MODES={"cover","lyrics","queue"};
    private final Runnable wideIdle=()->setWideIdle(true);
    private static final float IDLE_GROW=1.12f;
    /** Whether the cover view has put its controls away. */
    private boolean wideHidden;
    /** The cover view puts its controls away five seconds after they were last used. */
    private void awaitIdle(){main.removeCallbacks(wideIdle);if(wide!=null&&wideMode().equals("cover")&&idleHide())main.postDelayed(wideIdle,5000);}
    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);
        boolean sideways=config.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        if(sideways==landscape)return;
        // The window is built again for the new shape; a full screen player that was open opens again in it.
        boolean open=wide!=null;
        if(nowPlaying!=null){Dialog upright=nowPlaying;nowPlaying=null;clearPlayer();upright.dismiss();}
        else if(wide!=null){frame.removeView(wide);clearPlayer();}
        rebuild();
        if(open)openNowPlaying();
    }
    private String wideMode(){String v=getSharedPreferences("view",0).getString("wide_mode","queue");return Arrays.asList(WIDE_MODES).contains(v)?v:"queue";}
    private void showWide(){
        // The upright player closes first; its dismissal, which comes later, then leaves the new player alone.
        if(nowPlaying!=null){Dialog upright=nowPlaying;nowPlaying=null;clearPlayer();upright.dismiss();}
        buildPlayer(false);frame.addView(wide,new FrameLayout.LayoutParams(-1,-1));systemBars(false);startPlayer();
    }
    private void hideWide(){if(wide!=null)frame.removeView(wide);clearPlayer();systemBars(!landscape);root.requestApplyInsets();updatePlayer();}
    private void clearPlayer(){
        // Lyrics without times roll with the song or are scrolled by hand: where they were read to is kept for the
        // player built next.
        if(lyricScroll!=null&&lyricBox!=null&&!lyricSynced&&lyricStarts.length>0&&lyricBox.getHeight()>0){lyricLeftKey=lyricKey;lyricLeft=lyricScroll.getScrollY()/(float)lyricBox.getHeight();}
        else lyricLeftKey="";
        main.removeCallbacks(wideIdle);wideHidden=false;wide=null;head=null;wideShrink=null;lyricBox=null;lyricScroll=null;lyricKey="";seenVideo();
    }
    /** A name too long for its place runs past, round and round, in place of being cut short. */
    private void marquee(TextView view){
        view.setSingleLine(true);view.setEllipsize(TextUtils.TruncateAt.MARQUEE);view.setMarqueeRepeatLimit(-1);
        view.setHorizontalFadingEdgeEnabled(true);view.setFadingEdgeLength(dp(14));view.setSelected(true);
    }
    private void startPlayer(){drawWideMode();updatePlayer();main.removeCallbacks(lyricTick);main.post(lyricTick);seenVideo();}
    /** Builds the full screen player into `wide`. Sideways the cover and controls sit left of the lyrics or queue;
     *  upright they stack, and the lyrics or queue take the cover's place under a small heading. */
    private void buildPlayer(boolean upright){
        accent=Color.WHITE;wideKey="";wideQueueDrawn="";lyricKey="";
        // Using the controls keeps them up; a tap on the cover view's picture shows or puts away the controls.
        wide=new FrameLayout(this){@Override public boolean onInterceptTouchEvent(MotionEvent e){if(e.getActionMasked()==MotionEvent.ACTION_DOWN&&!wideHidden)awaitIdle();return false;}};
        wide.setOnClickListener(v->{if(wideMode().equals("cover"))setWideIdle(!wideHidden,true);});wide.setSoundEffectsEnabled(false);
        wide.setBackgroundColor(Color.BLACK);
        // The cover, blurred and darkened, fills the background as on the desktop.
        wideBackdrop=new ImageView(this);wideBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wide.addView(wideBackdrop,new FrameLayout.LayoutParams(-1,-1));
        View shade=new View(this);shade.setBackground(new GradientDrawable(upright?GradientDrawable.Orientation.TOP_BOTTOM:GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0x99000000,0xC0000000}));wide.addView(shade,new FrameLayout.LayoutParams(-1,-1));
        // The desktop's wave runs along the bottom, behind everything else.
        wideWave=new WaveView(this);wideWave.setOnFailure(this::waveFailed);wideWave.setLive(waveLive());wide.addView(wideWave,new FrameLayout.LayoutParams(-1,dp(90),Gravity.BOTTOM));
        LinearLayout body=upright?vertical():horizontal();body.setPadding(dp(20),dp(10),dp(20),dp(10));wide.addView(body,new FrameLayout.LayoutParams(-1,-1));
        // The cover grows past the body's margins when the controls step aside; it is not cut off at them.
        body.setClipChildren(false);body.setClipToPadding(false);
        // The background runs under the bars and the camera; what is on it stays clear of them.
        body.setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){var bars=insets.getInsets(WindowInsets.Type.displayCutout()|(upright?WindowInsets.Type.systemBars():0));v.setPadding(dp(20)+bars.left,dp(10)+bars.top,dp(20)+bars.right,dp(10)+bars.bottom);}return insets;});
        var metrics=getResources().getDisplayMetrics();
        int cover=upright?Math.min(metrics.widthPixels-dp(64),Math.round(metrics.heightPixels*0.42f)):Math.max(dp(110),Math.min(metrics.widthPixels,metrics.heightPixels)-dp(165));
        // The cover with its title: the part that moves to the middle and grows when the controls step aside.
        wideGroup=vertical();wideGroup.setGravity(Gravity.CENTER);
        wideCover=artwork(null);wideCover.setBackground(round(0x22FFFFFF,14));wideGroup.addView(wideCover,new LinearLayout.LayoutParams(cover,cover));
        LinearLayout titleRow=horizontal();titleRow.setGravity(Gravity.CENTER);titleRow.setPadding(dp(36),dp(12),0,0);
        wideTitle=text("",upright?21:19,Color.WHITE);wideTitle.setTypeface(interBold);marquee(wideTitle);wideTitle.setMaxWidth(upright?cover-dp(48):cover);titleRow.addView(wideTitle);
        wideHeart=icon("heart",R.string.favorite,this::toggleFavoriteNow);titleRow.addView(wideHeart,new LinearLayout.LayoutParams(dp(36),dp(36)));
        wideGroup.addView(titleRow);
        wideArtist=text("",13,NIGHT_MUTED);wideArtist.setSingleLine(true);wideArtist.setEllipsize(TextUtils.TruncateAt.END);wideArtist.setGravity(Gravity.CENTER);wideArtist.setMaxWidth(cover+dp(40));wideGroup.addView(wideArtist);
        wideControls=vertical();wideControls.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout seekRow=horizontal();seekRow.setGravity(Gravity.CENTER);seekRow.setPadding(0,dp(6),0,0);
        wideFrom=text("0:00",11,NIGHT_MUTED);wideFrom.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);seekRow.addView(wideFrom,new LinearLayout.LayoutParams(dp(38),-2));
        wideSeek=new SeekBar(this);wideSeek.setMax(1000);wideSeek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x55FFFFFF));wideSeek.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));wideSeek.setContentDescription(getString(R.string.seek));
        wideSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar b){seeking=true;}public void onStopTrackingTouch(SeekBar b){seekNow(nowDuration()*b.getProgress()/1000);seeking=false;}public void onProgressChanged(SeekBar b,int value,boolean user){if(user)wideFrom.setText(clock(nowDuration()*value/1000));}});
        seekRow.addView(wideSeek,upright?new LinearLayout.LayoutParams(0,dp(28),1):new LinearLayout.LayoutParams(cover+dp(40),dp(28)));
        wideTo=text("0:00",11,NIGHT_MUTED);seekRow.addView(wideTo,new LinearLayout.LayoutParams(dp(38),-2));wideControls.addView(seekRow,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout buttons=horizontal();buttons.setGravity(Gravity.CENTER);int size=upright?48:40;
        wideShuffle=icon("shuffle",R.string.shuffle,()->control("shuffle"));buttons.addView(wideShuffle,new LinearLayout.LayoutParams(dp(48),dp(size)));
        buttons.addView(icon("previous",R.string.previous,()->control("previous")),new LinearLayout.LayoutParams(dp(48),dp(size)));
        wideToggle=icon("play",R.string.play,()->{requestNotificationPermission();control("toggle");});buttons.addView(wideToggle,new LinearLayout.LayoutParams(dp(56),dp(size)));
        buttons.addView(icon("next",R.string.next,()->control("next")),new LinearLayout.LayoutParams(dp(48),dp(size)));
        wideRepeat=icon("repeat",R.string.repeat,()->control("repeat"));buttons.addView(wideRepeat,new LinearLayout.LayoutParams(dp(48),dp(size)));
        wideControls.addView(buttons);
        // With a computer paired, the song moves between the two from here.
        // One button beside the view switch opens the two as a menu, as the computer's device button does.
        // With no computer paired the button stays: it is where one is paired again.
        wideDevice=icon("monitor",R.string.playback_device,()->{});wideDevice.tint=Color.WHITE;
        GradientDrawable around=round(0x40000000,12);around.setStroke(dp(1),0x30FFFFFF);wideDevice.setBackground(around);
        wideDevice.setOnClickListener(this::deviceMenu);
        wideRight=new FrameLayout(this);
        wideQueueScroll=new ScrollView(this);wideQueueScroll.setVerticalScrollBarEnabled(false);wideQueue=vertical();wideQueue.setPadding(0,dp(6),0,upright?dp(12):dp(56));wideQueueScroll.addView(wideQueue);
        wideRight.addView(wideQueueScroll,new FrameLayout.LayoutParams(-1,-1));
        lyricScroll=new ScrollView(this){@Override public boolean dispatchTouchEvent(MotionEvent touch){lyricTouched=SystemClock.elapsedRealtime();return super.dispatchTouchEvent(touch);}};
        lyricScroll.setVerticalScrollBarEnabled(false);lyricBox=vertical();lyricScroll.addView(lyricBox);
        // The line being sung sits in the middle, so the lyrics pad half their own height above and below.
        lyricScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{int h=b-t;if(h!=ob-ot&&lyricBox!=null)lyricBox.setPadding(dp(4),h/2-dp(20),dp(12),h/2);});
        wideRight.addView(lyricScroll,new FrameLayout.LayoutParams(-1,-1));
        // The view switch: the cover alone, the lyrics or the queue.
        wideSwitch=horizontal();wideSwitch.setPadding(dp(3),dp(3),dp(3),dp(3));GradientDrawable ring=round(0x40000000,12);ring.setStroke(dp(1),0x30FFFFFF);wideSwitch.setBackground(ring);
        int[] labels={R.string.cover_view,R.string.lyrics,R.string.queue};String[] glyphs={"album","lyrics","queue"};
        for(int i=0;i<3;i++){String mode=WIDE_MODES[i];wideModes[i]=icon(glyphs[i],labels[i],()->{getSharedPreferences("view",0).edit().putString("wide_mode",mode).apply();drawWideMode();});wideSwitch.addView(wideModes[i],new LinearLayout.LayoutParams(dp(42),dp(34)));}
        if(upright){
            LinearLayout top=horizontal();top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(icon("close",R.string.close_video,()->{if(nowPlaying!=null)nowPlaying.dismiss();}));
            TextView label=text(getString(R.string.now_playing),13,NIGHT_MUTED);label.setGravity(Gravity.CENTER);top.addView(label,new LinearLayout.LayoutParams(0,dp(44),1));
            top.addView(new View(this),new LinearLayout.LayoutParams(dp(44),dp(44)));body.addView(top);
            // With the lyrics or the queue up, the song shows as a small heading instead of the big cover.
            head=horizontal();head.setGravity(Gravity.CENTER_VERTICAL);head.setPadding(0,dp(8),0,dp(8));
            headCover=artwork(null);head.addView(headCover,new LinearLayout.LayoutParams(dp(52),dp(52)));
            LinearLayout names=vertical();names.setPadding(dp(14),0,0,0);
            headTitle=text("",16,Color.WHITE);headTitle.setTypeface(interBold);marquee(headTitle);names.addView(headTitle);
            headArtist=text("",13,NIGHT_MUTED);headArtist.setSingleLine(true);headArtist.setEllipsize(TextUtils.TruncateAt.END);headArtist.setPadding(0,dp(4),0,0);names.addView(headArtist);
            head.addView(names,new LinearLayout.LayoutParams(0,-2,1));body.addView(head);
            FrameLayout middle=new FrameLayout(this);middle.addView(wideGroup,new FrameLayout.LayoutParams(-1,-1));middle.addView(wideRight,new FrameLayout.LayoutParams(-1,-1));
            body.addView(middle,new LinearLayout.LayoutParams(-1,0,1));
            body.addView(wideControls,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout foot=horizontal();foot.setGravity(Gravity.CENTER);
            foot.addView(wideSwitch);
            if(wideDevice!=null){LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(40),dp(40));at.leftMargin=dp(10);foot.addView(wideDevice,at);}
            LinearLayout.LayoutParams switchAt=new LinearLayout.LayoutParams(-1,-2);switchAt.topMargin=dp(10);body.addView(foot,switchAt);
        }else{
            LinearLayout left=vertical();left.setGravity(Gravity.CENTER);left.addView(wideGroup);left.addView(wideControls);
            body.addView(left,new LinearLayout.LayoutParams(0,-1,1));
            LinearLayout.LayoutParams rightParams=new LinearLayout.LayoutParams(0,-1,1);rightParams.leftMargin=dp(16);body.addView(wideRight,rightParams);
            // The view switch, then the button back to the library, in the bottom right corner as on the desktop.
            LinearLayout corner=horizontal();corner.setGravity(Gravity.CENTER_VERTICAL);
            if(wideDevice!=null){LinearLayout.LayoutParams at=new LinearLayout.LayoutParams(dp(40),dp(40));at.rightMargin=dp(10);corner.addView(wideDevice,at);}
            corner.addView(wideSwitch);
            wideShrink=icon("minimize",R.string.exit_full_screen,this::hideWide);wideShrink.tint=Color.WHITE;
            LinearLayout.LayoutParams shrinkAt=new LinearLayout.LayoutParams(dp(40),dp(40));shrinkAt.leftMargin=dp(10);corner.addView(wideShrink,shrinkAt);
            FrameLayout.LayoutParams cornerAt=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.END);cornerAt.setMargins(0,0,dp(14),dp(10));wide.addView(corner,cornerAt);
        }
    }
    private void toggleFavoriteNow(){
        // The computer's song is liked there, on the service it plays it from.
        if(following()){io.execute(()->{try{DesktopLink.like(this);}catch(Exception e){later(desktopTrouble(e));}main.post(this::askComputer);});return;}
        Track t=PlaybackService.current;if(t!=null){library.toggleFavorite(t);showRows();updatePlayer();}
    }
    private void systemBars(boolean show){
        if(Build.VERSION.SDK_INT<30)return;
        // Sideways the picture reaches under the camera too, as it does with the phone upright.
        WindowManager.LayoutParams attributes=getWindow().getAttributes();attributes.layoutInDisplayCutoutMode=show?WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT:WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;getWindow().setAttributes(attributes);
        WindowInsetsController bars=getWindow().getInsetsController();if(bars==null)return;
        if(show)bars.show(WindowInsets.Type.systemBars());
        else{bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);bars.hide(WindowInsets.Type.systemBars());}
    }
    private void drawWideMode(){
        if(wide==null)return;String mode=wideMode();
        for(int i=0;i<3;i++){boolean on=mode.equals(WIDE_MODES[i]);wideModes[i].active=on;wideModes[i].setBackground(on?round(0x33FFFFFF,9):selectable());wideModes[i].invalidate();}
        wideRight.setVisibility(mode.equals("cover")?View.GONE:View.VISIBLE);
        if(head!=null){head.setVisibility(mode.equals("cover")?View.GONE:View.VISIBLE);wideGroup.setVisibility(mode.equals("cover")?View.VISIBLE:View.GONE);}
        wideQueueScroll.setVisibility(mode.equals("queue")?View.VISIBLE:View.GONE);lyricScroll.setVisibility(mode.equals("lyrics")?View.VISIBLE:View.GONE);
        if(mode.equals("lyrics")){lyricAt=-1;lyricSettle=SystemClock.elapsedRealtime()+900;followLyrics();}
        wideWave.setPlaying(nowPlays()&&mode.equals("cover")&&waveOn());
        setWideIdle(false);
    }
    /** The cover view puts its controls away a few seconds into a song, leaving the cover alone, as the desktop does. */
    private void setWideIdle(boolean idle){setWideIdle(idle,false);}
    /** A tap puts the controls away (`asked`) even with the song paused; on their own they go only while it plays. */
    private void setWideIdle(boolean idle,boolean asked){
        if(wide==null)return;main.removeCallbacks(wideIdle);
        boolean hide=idle&&wideMode().equals("cover")&&(asked||nowPlays());wideHidden=hide;
        List<View> fading=new ArrayList<>();fading.add(wideControls);fading.add(wideSwitch);if(wideShrink!=null)fading.add(wideShrink);
        if(wideDevice!=null)fading.add(wideDevice);
        for(View v:fading){
            v.animate().cancel();
            if(hide)v.animate().alpha(0).setDuration(400).withEndAction(()->v.setVisibility(View.INVISIBLE));
            else{v.setVisibility(View.VISIBLE);v.animate().alpha(1).setDuration(200);}
        }
        // With the controls away the cover and its title move to the middle of the screen and grow a little, as on
        // the desktop; they go back when the controls return.
        wideGroup.animate().cancel();
        if(hide){int[] at=new int[2],frame=new int[2];wideGroup.getLocationInWindow(at);wide.getLocationInWindow(frame);
            float top=at[1]-frame[1]-wideGroup.getTranslationY()+wideGroup.getHeight()*(1-wideGroup.getScaleY())/2;
            float shift=wide.getHeight()/2f-(top+wideGroup.getHeight()/2f);
            wideGroup.animate().translationY(shift).scaleX(IDLE_GROW).scaleY(IDLE_GROW).setDuration(500);}
        else wideGroup.animate().translationY(0).scaleX(1).scaleY(1).setDuration(250);
        if(!hide)awaitIdle();
    }
    private void updateWide(){
        Track track=nowTrack();boolean has=track!=null;
        put(wideTitle,has?track.title:getString(R.string.nothing_playing));put(wideArtist,has?(following()?(track.artist.trim().isEmpty()?"":track.artist+" · ")+getString(R.string.desktop_playing_there,DesktopLink.name(this)):track.artist):"");
        String key=has?track.key():"";
        if(!key.equals(wideKey)){wideKey=key;if(has){Artwork.load(this,wideCover,track,io);if(headCover!=null)Artwork.load(this,headCover,track,io);paintWide(track);loadLyrics(track);}}
        if(head!=null){put(headTitle,wideTitle.getText());put(headArtist,wideArtist.getText());}
        boolean liked=has&&(following()?followLiked:library.favorite(track));wideHeart.kind=liked?"heart_filled":"heart";wideHeart.tint=liked?accent:0;wideHeart.setVisibility(has?View.VISIBLE:View.GONE);((View)wideHeart.getParent()).setPadding(has?dp(36):0,dp(10),0,0);wideHeart.invalidate();
        wideToggle.kind=toggle.kind;wideToggle.setContentDescription(toggle.getContentDescription());wideToggle.invalidate();
        wideShuffle.active=nowShuffle();wideShuffle.tint=nowShuffle()?accent:0;wideShuffle.invalidate();
        wideRepeat.active=nowRepeat()>0;wideRepeat.single=nowRepeat()==2;wideRepeat.tint=nowRepeat()>0?accent:0;wideRepeat.invalidate();
        long duration=nowDuration();wideSeek.setEnabled(has&&duration>0&&!nowLoading());
        if(!seeking){wideSeek.setProgress(duration>0?(int)(nowPosition()*1000/duration):0);put(wideFrom,clock(nowPosition()));put(wideTo,clock(duration));}
        // The wave shows with the cover alone, as on the desktop, and only while a song plays.
        wideWave.setColor(accent);wideWave.setPlaying(nowPlays()&&wideMode().equals("cover")&&waveOn());
        // With the setting on, the screen stays lit while a song plays in the full screen player.
        boolean awake=keepAwake()&&nowPlays();if(wide.getKeepScreenOn()!=awake)wide.setKeepScreenOn(awake);
        drawWideQueue();
    }
    /** Takes the background and the accent from the cover, as the desktop does. */
    private void paintWide(Track track){
        io.execute(()->{
            Bitmap cover=Artwork.bitmap(this,track);if(cover==null)return;
            int average=Bitmap.createScaledBitmap(cover,1,1,true).getPixel(0,0);
            // Shrunk to a few pixels and stretched back, the cover blurs once per song instead of on every frame.
            Bitmap blurred=Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cover,10,10,true),40,40,true),320,320,true);float[] hsv=new float[3];Color.colorToHSV(average,hsv);
            hsv[1]=hsv[1]<0.08f?0:Math.max(0.3f,Math.min(0.55f,hsv[1]));hsv[2]=0.92f;int color=Color.HSVToColor(hsv);
            main.post(()->{if(wide==null||!track.key().equals(wideKey))return;accent=color;wideBackdrop.setImageBitmap(backdropOn()?blurred:null);
                wideSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(color));wideQueueDrawn="";updatePlayer();});
        });
    }
    private void drawWideQueue(){wideQueueDrawn=drawQueue(wideQueue,wideQueueScroll,wideQueueDrawn,accent);}
    /** The desktop's queue: the history, the song playing, then what comes next. It opens with the song before as
     *  the only history row in view; the rest is a scroll up. Returns what it drew, so the same queue is not drawn
     *  twice. */
    private String drawQueue(LinearLayout box,ScrollView holder,String before,int highlight){
        List<Track> queue=PlaybackService.queue();Track now=PlaybackService.current;int at=-1;
        for(int i=0;i<queue.size();i++)if(now!=null&&queue.get(i).key().equals(now.key())){at=i;break;}
        List<Integer> past=PlaybackService.played();
        // Before anything was played the songs ahead of the one picked stand as the history, as on the desktop.
        if(past.isEmpty())for(int i=Math.max(0,at-50);i<at;i++)past.add(i);
        while(past.size()>50)past.remove(0);
        String drawn=queue.size()+"|"+at+"|"+(now==null?"":now.key())+"|"+PlaybackService.shuffle+"|"+highlight+"|"+past.size();
        if(drawn.equals(before))return before;
        if(queue.isEmpty()){box.removeAllViews();TextView t=text(getString(R.string.queue_empty),14,box==wideQueue?NIGHT_MUTED:MUTED);t.setPadding(dp(12),dp(30),0,0);box.addView(t);return drawn;}
        // What the queue should read, row by row. A row that already stands is kept, so a song that ends moves two
        // rows — the one it leaves and the one it comes to — instead of every row being built again.
        List<String> keys=new ArrayList<>();List<int[]> rowsOf=new ArrayList<>();Map<String,Integer> twice=new HashMap<>();
        if(!past.isEmpty()){keys.add("label:"+R.string.queue_history);rowsOf.add(new int[]{-1,R.string.queue_history});
            for(int p:past)if(p<queue.size()){String k="past:"+p+":"+queue.get(p).key();int n=twice.merge(k,1,Integer::sum);keys.add(k+"#"+n);rowsOf.add(new int[]{p,1});}}
        if(at>=0){keys.add("label:"+R.string.now_playing);rowsOf.add(new int[]{-1,R.string.now_playing});keys.add("now:"+at+":"+now.key()+":"+highlight);rowsOf.add(new int[]{at,2});}
        int next=PlaybackService.shuffle?R.string.queue_shuffled:R.string.up_next;keys.add("label:"+next);rowsOf.add(new int[]{-1,next});
        for(int i=at+1;i<Math.min(queue.size(),at+81);i++){keys.add("next:"+i+":"+queue.get(i).key());rowsOf.add(new int[]{i,0});}
        Set<String> wanted=new HashSet<>(keys);Map<String,View> standing=new HashMap<>();
        for(int i=box.getChildCount()-1;i>=0;i--){View row=box.getChildAt(i);Object k=row.getTag();if(!(k instanceof String)||!wanted.contains(k)||standing.containsKey(k))box.removeViewAt(i);else standing.put((String)k,row);}
        boolean fresh=standing.isEmpty();View last=null;
        for(int i=0;i<keys.size();i++){
            String k=keys.get(i);View row=i<box.getChildCount()?box.getChildAt(i):null;
            if(row==null||!k.equals(row.getTag())){
                row=standing.get(k);int[] of=rowsOf.get(i);
                if(row!=null)box.removeView(row);
                else{row=of[0]<0?queueLabel(box,of[1]):queueRow(box,queue.get(of[0]),of[0],of[1]==2,highlight);if(of[1]==1)row.setAlpha(0.55f);row.setTag(k);}
                box.addView(row,i);
            }
            if(rowsOf.get(i)[1]==1&&rowsOf.get(i)[0]>=0)last=row;
        }
        while(box.getChildCount()>keys.size())box.removeViewAt(box.getChildCount()-1);
        // The queue rests with the song before the one playing at its top. It is put there when it opens, and again
        // after a song ends if it was still resting there; once scrolled elsewhere it stays where it was left.
        Object rested=holder.getTag();boolean follow=fresh||!(rested instanceof Integer)||Math.abs(holder.getScrollY()-(Integer)rested)<dp(6);
        // The rows have no place until they are laid out: the queue is put where it rests once they have.
        View pin=last;if(follow)box.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){@Override public void onLayoutChange(View v,int l,int t,int r,int b,int ol,int ot,int or,int ob){
            box.removeOnLayoutChangeListener(this);holder.post(()->{holder.scrollTo(0,pin==null||pin.getParent()!=box?0:pin.getTop());holder.setTag(holder.getScrollY());});}});
        return drawn;
    }
    private View queueLabel(LinearLayout box,int label){TextView t=text(getString(label),11,box==wideQueue?NIGHT_MUTED:MUTED);t.setTypeface(interBold);t.setPadding(dp(8),dp(14),0,dp(6));return t;}
    private View queueRow(LinearLayout box,Track track,int index,boolean current,int highlight){
        // A row of the history is drawn faint. Nothing in a row lies over anything else, and saying so lets the
        // faintness go on each part as it is drawn, instead of the row being drawn aside and blended in every frame.
        LinearLayout row=new LinearLayout(this){@Override public boolean hasOverlappingRendering(){return false;}};row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(8),dp(5),dp(8),dp(5));
        row.addView(artwork(track),new LinearLayout.LayoutParams(dp(38),dp(38)));
        LinearLayout names=vertical();names.setPadding(dp(12),0,0,0);
        TextView title=text(track.title,14,current?highlight:box==wideQueue?Color.WHITE:TEXT);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);if(current)title.setTypeface(interBold);names.addView(title);
        TextView artist=text(track.artist,12,box==wideQueue?NIGHT_MUTED:MUTED);artist.setSingleLine(true);artist.setEllipsize(TextUtils.TruncateAt.END);artist.setPadding(0,dp(3),0,0);names.addView(artist);
        row.addView(names,new LinearLayout.LayoutParams(0,-2,1));
        row.setClickable(true);row.setFocusable(true);row.setBackground(current&&(box==sideQueue||box==sheetQueue)?round(ROW_ACTIVE,6):selectable());row.setContentDescription(track.title+"，"+track.artist);
        // A row outlives the queue it was drawn from, which may have grown since: the song is looked up in the queue as it stands.
        row.setOnClickListener(v->{if(track.source.equals("spotify")&&!account.ready){toast(R.string.login);return;}
            List<Track> live=PlaybackService.queue();int to=index<live.size()&&live.get(index).key().equals(track.key())?index:-1;
            for(int i=0;to<0&&i<live.size();i++)if(live.get(i).key().equals(track.key()))to=i;
            if(to<0)return;
            // A song picked from the queue is one to be shown: the queue goes to it, wherever it had been scrolled to.
            if(box.getParent() instanceof ScrollView)((ScrollView)box.getParent()).setTag(null);
            PlaybackService.play(this,live,to);});
        row.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));return row;
    }
    private void importMusic(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(i,IMPORT);
    }
    /** A folder picked in the system's own chooser: every song in it and in the folders inside it is added. */
    private void importFolder(){
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),IMPORT_FOLDER);}
        catch(Exception e){toast(R.string.import_failed);}
    }
    /** Keeps the access the chooser gave: to read, and to write where it was given, which deleting a file needs. */
    private boolean keepAccess(Uri uri,int given){
        int read=Intent.FLAG_GRANT_READ_URI_PERMISSION,write=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if((given&write)!=0)try{getContentResolver().takePersistableUriPermission(uri,read|write);return true;}catch(SecurityException readOnly){}
        try{getContentResolver().takePersistableUriPermission(uri,read);return true;}catch(SecurityException e){return false;}
    }
    private static final Set<String> AUDIO_ENDINGS=new HashSet<>(Arrays.asList("mp3","m4a","aac","flac","ogg","oga","opus","wav","wma","aiff","aif","mka","3gp","amr","mid","midi"));
    /** The songs under a picked folder, at most a few thousand and a few folders deep. */
    private void gatherFolder(Uri tree,String folder,int depth,List<Uri> into){
        if(depth>8||into.size()>=5000)return;
        List<String> inside=new ArrayList<>();
        try(android.database.Cursor c=getContentResolver().query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder),
            new String[]{android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){
            while(c!=null&&c.moveToNext()&&into.size()<5000){
                String id=c.getString(0),mime=c.getString(1),name=c.getString(2);if(id==null)continue;
                if(android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)){inside.add(id);continue;}
                int dot=name==null?-1:name.lastIndexOf('.');String ending=dot<0?"":name.substring(dot+1).toLowerCase(Locale.ROOT);
                if((mime!=null&&mime.startsWith("audio/"))||AUDIO_ENDINGS.contains(ending))into.add(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,id));
            }
        }catch(Exception unreadable){}
        for(String id:inside)gatherFolder(tree,id,depth+1,into);
    }
    private Track deleting,retagging;private Map<String,String> retagChanges;private JSONObject exporting;
    /** The songs of one of the phone's own playlists that are still in the library, as the library now names them. */
    private List<Track> localList(JSONObject playlist){
        Map<String,Track> now=new HashMap<>();for(Track t:library.read())now.put(t.id,t);
        List<Track> tracks=new ArrayList<>();for(Track t:Playlists.local(this,playlist.optString("id"))){Track have=now.get(t.id);if(have!=null)tracks.add(have);}
        return tracks;
    }
    private void exportM3u(JSONObject list){
        exporting=list;
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/x-mpegurl").putExtra(Intent.EXTRA_TITLE,list.optString("title")+".m3u8"),EXPORT_M3U);}
        catch(Exception e){exporting=null;toast(R.string.m3u_failed);}
    }
    private void importM3u(){
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT_M3U);}
        catch(Exception e){toast(R.string.m3u_failed);}
    }
    /** The phone's songs that are in the library more than once, each set together, so the spare ones can be removed. */
    private void duplicates(){
        List<Track> twice=LocalMusic.duplicates(library.read());
        if(twice.isEmpty()){toast(R.string.duplicates_none);return;}
        openDetail(getString(R.string.local),getString(R.string.duplicates),getString(R.string.local),null,"",twice);
    }
    /** Asks for a song's new title, artist and album. What changed is written into the file where it can be. */
    private void editTags(Track track){
        if(PlaybackService.holding(track)){toast(R.string.tags_playing);return;}
        EditText title=field(R.string.tags_title,InputType.TYPE_CLASS_TEXT),artist=field(R.string.tags_artist,InputType.TYPE_CLASS_TEXT),album=field(R.string.tags_album,InputType.TYPE_CLASS_TEXT);
        title.setText(track.title);artist.setText(track.artist);album.setText(track.album);
        LinearLayout form=vertical();form.setPadding(dp(22),dp(8),dp(22),0);
        for(EditText box:new EditText[]{title,artist,album}){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);form.addView(box,lp);}
        dialog().setTitle(R.string.tags_edit).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
            Map<String,String> changes=new LinkedHashMap<>();
            String t=title.getText().toString().trim(),a=artist.getText().toString().trim(),b=album.getText().toString().trim();
            if(!t.isEmpty()&&!t.equals(track.title))changes.put("title",t);
            if(!a.equals(track.artist))changes.put("artist",a);
            if(!b.equals(track.album))changes.put("album",b);
            if(changes.isEmpty())return;
            Uri uri=Uri.parse(track.id);
            // A scanned file is the system's to guard: from Android 11 it asks the listener before Sonora may write it.
            if("media".equals(uri.getAuthority())&&Build.VERSION.SDK_INT>=30){
                io.execute(()->{
                    String kind=LocalMusic.kind(this,track);
                    main.post(()->{
                        if(!alive)return;
                        if(kind.isEmpty()){applyTags(track,changes,false);return;}
                        try{retagging=track;retagChanges=changes;startIntentSenderForResult(android.provider.MediaStore.createWriteRequest(getContentResolver(),Collections.singletonList(uri)).getIntentSender(),RETAG,null,0,0,0);}
                        catch(Exception e){retagging=null;retagChanges=null;applyTags(track,changes,false);}
                    });
                });
            }else writeTags(track,changes);
        }).show();
    }
    private void writeTags(Track track,Map<String,String> changes){
        if(PlaybackService.holding(track)){toast(R.string.tags_playing);return;}
        io.execute(()->{
            boolean filed=false;String problem=null;
            try{filed=LocalMusic.retag(this,track,changes);}catch(Exception e){problem=String.valueOf(e.getMessage());android.util.Log.w("Sonora","tags "+e.getClass().getSimpleName()+" "+problem);}
            boolean done=filed;String failed=problem;
            main.post(()->{
                if(!alive)return;
                // The file may be cut short: the whole new one was kept, and the listener is told where.
                if("copy".equals(failed)){dialog().setTitle(R.string.tags_edit).setMessage(getString(R.string.tags_broken,LocalMusic.recovered(this))).setPositiveButton(R.string.close,null).show();return;}
                applyTags(track,changes,done);
            });
        });
    }
    private void applyTags(Track track,Map<String,String> changes,boolean filed){
        Track next=library.retag(track,changes.getOrDefault("title",track.title),changes.getOrDefault("artist",track.artist),changes.getOrDefault("album",track.album),filed);
        if(page.equals("detail"))for(int i=0;i<results.size();i++)if(results.get(i).key().equals(next.key()))results.set(i,next);
        toast(filed?R.string.tags_saved:R.string.tags_saved_app);showRows();
    }
    /** Takes a song of the phone's own out of the library and deletes its file too. Android asks the user itself
     *  before a file found by scanning goes; a file that cannot be deleted stays, and so does its song. */
    private void deleteFile(Track track){
        if(PlaybackService.current!=null&&PlaybackService.current.key().equals(track.key()))PlaybackService.command(this,"stop");
        Uri uri=Uri.parse(track.id);
        try{
            if("media".equals(uri.getAuthority())){
                if(Build.VERSION.SDK_INT>=30){deleting=track;startIntentSenderForResult(android.provider.MediaStore.createDeleteRequest(getContentResolver(),Collections.singletonList(uri)).getIntentSender(),DELETE_FILE,null,0,0,0);return;}
                try{if(getContentResolver().delete(uri,null,null)>0){deleted(track);return;}}
                catch(SecurityException held){
                    if(Build.VERSION.SDK_INT>=29&&held instanceof RecoverableSecurityException ask){deleting=track;startIntentSenderForResult(ask.getUserAction().getActionIntent().getIntentSender(),DELETE_FILE,null,0,0,0);return;}
                }
            }else if(android.provider.DocumentsContract.deleteDocument(getContentResolver(),uri)){deleted(track);return;}
        }catch(Exception e){android.util.Log.w("Sonora","cannot delete a file: "+e.getClass().getSimpleName());}
        toast(R.string.delete_file_failed);
    }
    private void deleted(Track track){
        List<Track> all=library.read();all.removeIf(t->t.id.equals(track.id));library.save(all);showRows();toast(R.string.file_deleted);
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==SpotifyRemote.AUTHORIZE){SpotifyRemote.authorized(this,result,data);return;}
        if(code==SCROBBLE){scrobbleApproved(result==RESULT_OK&&data!=null?data.getStringExtra(ScrobbleLoginActivity.TOKEN):null);return;}
        if(code==AVATAR){if(result==RESULT_OK&&data!=null&&data.getData()!=null)avatarPicked(data.getData());return;}
        if(code==SpotifyAccount.AUTH_REQUEST){if(result==RESULT_OK){spotifyRevision++;spotifyWasReady=false;}return;}
        if(code==992){if(result==RESULT_OK){getSharedPreferences("youtube_library",0).edit().remove("synced_at").apply();restoreYouTube();}return;}
        if(code==993){
            forgetHome("applemusic");forgetHome("deezer");
            String kind=result==RESULT_OK&&data!=null?data.getStringExtra(WebLoginActivity.KIND):null;
            if(kind!=null&&WebAccount.is(kind)){showRows();syncServer(kind);}
            return;
        }
        if(code==RETAG){
            Track track=retagging;Map<String,String> changes=retagChanges;retagging=null;retagChanges=null;
            if(track!=null&&changes!=null&&result==RESULT_OK)writeTags(track,changes);
            return;
        }
        if(code==EXPORT_M3U){
            JSONObject list=exporting;exporting=null;Uri to=data==null?null:data.getData();if(list==null||result!=RESULT_OK||to==null)return;
            io.execute(()->{
                int count=-1;
                try{List<Track> tracks=localList(list);try(java.io.OutputStream out=getContentResolver().openOutputStream(to,"wt")){if(out==null)throw new java.io.IOException("unwritable");out.write(LocalMusic.m3u(this,tracks).getBytes(java.nio.charset.StandardCharsets.UTF_8));}count=tracks.size();}
                catch(Exception e){android.util.Log.w("Sonora","m3u export "+e.getClass().getSimpleName());}
                int written=count;main.post(()->{if(alive)Toast.makeText(this,written<0?getString(R.string.m3u_failed):getString(R.string.m3u_exported,written),Toast.LENGTH_SHORT).show();});
            });
            return;
        }
        if(code==IMPORT_M3U){
            Uri from=data==null?null:data.getData();if(result!=RESULT_OK||from==null)return;
            io.execute(()->{
                int[] counted={0};List<Track> found=null;String name="";
                try{
                    try(android.database.Cursor c=getContentResolver().query(from,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst()&&!c.isNull(0))name=c.getString(0);}
                    int dot=name.lastIndexOf('.');if(dot>0)name=name.substring(0,dot);if(name.trim().isEmpty())name=getString(R.string.playlist_label);
                    java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                    try(java.io.InputStream in=getContentResolver().openInputStream(from)){if(in==null)throw new java.io.IOException("unreadable");byte[] buffer=new byte[1<<14];int n;while((n=in.read(buffer))!=-1){bytes.write(buffer,0,n);if(bytes.size()>4<<20)throw new java.io.IOException("too_long");}}
                    found=LocalMusic.fromM3u(this,LocalMusic.decode(bytes.toByteArray()),library.read(),counted);
                    if(!found.isEmpty())Playlists.createLocal(this,name.trim(),found);
                }catch(Exception e){found=null;android.util.Log.w("Sonora","m3u import "+e.getClass().getSimpleName());}
                List<Track> taken=found;
                main.post(()->{
                    if(!alive)return;
                    if(taken==null){toast(R.string.m3u_failed);return;}
                    if(taken.isEmpty()){toast(R.string.m3u_none);return;}
                    loadPlaylists();Toast.makeText(this,getString(R.string.m3u_imported,taken.size(),counted[0]),Toast.LENGTH_LONG).show();open("playlists");
                });
            });
            return;
        }
        if(code==DELETE_FILE){
            Track track=deleting;deleting=null;if(track==null||result!=RESULT_OK)return;
            // From Android 11 the system has deleted the file by now; on Android 10 it only allowed it.
            if(Build.VERSION.SDK_INT>=30){deleted(track);return;}
            try{if(getContentResolver().delete(Uri.parse(track.id),null,null)>0){deleted(track);return;}}catch(Exception ignored){}
            toast(R.string.delete_file_failed);return;
        }
        if(code==IMPORT_FOLDER){
            if(result!=RESULT_OK||data==null||data.getData()==null)return;
            Uri tree=data.getData();if(!keepAccess(tree,data.getFlags())){toast(R.string.import_failed);return;}
            notice(getString(R.string.loading));
            io.execute(()->{
                List<Uri> files=new ArrayList<>();
                try{gatherFolder(tree,android.provider.DocumentsContract.getTreeDocumentId(tree),0,files);}catch(Exception ignored){}
                List<Track> added=new ArrayList<>();for(Uri uri:files)try{added.add(library.document(uri));}catch(Exception ignored){}
                library.add(added);main.post(()->{if(!alive)return;afterImport();Toast.makeText(this,added.isEmpty()?getString(R.string.import_folder_empty):getString(R.string.imported,added.size()),Toast.LENGTH_SHORT).show();});
            });
            return;
        }
        if(code!=IMPORT||result!=RESULT_OK||data==null)return;
        List<Uri> uris=new ArrayList<>();if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());else if(data.getData()!=null)uris.add(data.getData());
        List<Uri> permitted=new ArrayList<>();
        for(Uri uri:uris){if(keepAccess(uri,data.getFlags()))permitted.add(uri);else toast(R.string.import_failed);}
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
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){super.onRequestPermissionsResult(code,permissions,grants);
        boolean granted=grants.length>0&&grants[0]==PackageManager.PERMISSION_GRANTED;
        if(code==PERMISSION){
            if(granted)scan();
            // Refused for good, Android no longer shows its question: only the phone's settings can allow it now.
            else if(permissions.length>0&&!shouldShowRequestPermissionRationale(permissions[0]))dialog().setTitle(R.string.permission_needed).setMessage(R.string.permission_needed_detail).setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.permission_open_settings,(d,w)->{try{startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.fromParts("package",getPackageName(),null)));}catch(Exception e){toast(R.string.permission_denied);}}).show();
            else toast(R.string.permission_denied);
        }
        else if(code==MICROPHONE){
            getSharedPreferences("view",0).edit().putBoolean("wave_live",granted).apply();
            if(!granted)toast(R.string.wave_live_denied);
            applyWaveLive();if(page.equals("settings"))showRows();
        }
    }
    // ---- Settings ------------------------------------------------------------------------------------
    private static final int MICROPHONE=13;
    private boolean waveFailedShown;
    /** Whether the wave follows the sound itself; that needs the microphone permission, which Android asks for to
     *  read what the phone plays. Nothing is recorded or sent anywhere. */
    private boolean waveLive(){return getSharedPreferences("view",0).getBoolean("wave_live",false)&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;}
    private void applyWaveLive(){if(wideWave!=null)wideWave.setLive(waveLive());}
    private void waveFailed(){if(!waveFailedShown){waveFailedShown=true;toast(R.string.wave_live_failed);}}
    /** Shows the service's YouTube player page while a YouTube song plays; the page itself lives in the service. */
    private void showVideo(){
        if(videoPanel==null)return;
        android.view.View page=PlaybackService.playerView();Track track=PlaybackService.current;
        if(page==null||track==null||!track.source.equals("youtube")||!videoShown()){
            if(videoPanel.getVisibility()!=View.GONE)videoPanel.setVisibility(View.GONE);
            if(page!=null&&page.getParent()==videoPanel)videoPanel.removeView(page);
            seenVideo();return;
        }
        if(videoTitle==null){
            LinearLayout heading=horizontal();heading.setGravity(Gravity.CENTER_VERTICAL);videoTitle=text("",13,TEXT);videoTitle.setMaxLines(1);videoTitle.setEllipsize(TextUtils.TruncateAt.END);heading.addView(videoTitle,new LinearLayout.LayoutParams(0,dp(40),1));heading.addView(icon("close",R.string.stop,()->PlaybackService.command(this,"stop")));videoPanel.addView(heading,0);
        }
        if(!track.title.contentEquals(videoTitle.getText()))videoTitle.setText(track.title);
        if(page.getParent()!=videoPanel){
            if(page.getParent() instanceof android.view.ViewGroup parent)parent.removeView(page);
            int width=!landscape?getResources().getDisplayMetrics().widthPixels-dp(32):queueOpen()?dp(QUEUE_WIDTH-24):pageWidth()-dp(32);
            int height=Math.round(width*9f/16f);if(landscape&&!queueOpen())height=Math.min(height,dp(150));
            page.setBackground(round(Color.BLACK,8));page.setClipToOutline(true);
            videoPanel.addView(page,new LinearLayout.LayoutParams(-1,height));
        }
        if(videoPanel.getVisibility()!=View.VISIBLE)videoPanel.setVisibility(View.VISIBLE);
        seenVideo();
    }
    /** Whether the YouTube picture shows in the window; off, YouTube songs play as sound alone. */
    private boolean videoShown(){return view().getBoolean("show_video",true);}
    /** Tells the player whether its picture is on screen now, so it streams a small video while nobody sees it. */
    private void seenVideo(){
        View page=PlaybackService.playerView();
        // The player may have been made after Sonora came back on screen, so it hears both facts again.
        PlaybackService.playerAway(!foreground);
        PlaybackService.playerSeen(foreground&&wide==null&&nowPlaying==null&&videoPanel!=null&&page!=null&&page.getParent()==videoPanel&&videoPanel.getVisibility()==View.VISIBLE);
    }
    /** Gives the page back to the service when Sonora's window goes, so it plays on without it. */
    private void releaseVideo(){
        if(videoPanel==null)return;
        for(int i=videoPanel.getChildCount()-1;i>=0;i--)if(videoPanel.getChildAt(i) instanceof PlayerWebView)videoPanel.removeViewAt(i);
        PlaybackService.playerSeen(false);
    }
    /** Signing in needs the Client ID of an app the user registered; without one, that is asked for first. */
    void loginSpotify(){getSharedPreferences("spotify_library",0).edit().remove("synced_at").apply();if(account.web())account.login(this);else spotifyClient();}
    @Override public void changed(){if(alive){drawActions();if(account.ready&&!spotifyWasReady){spotifyWasReady=true;if(!syncedLately("spotify"))syncSpotify();}else if(!account.ready)spotifyWasReady=false;}}
    @Override public void error(int message){if(alive)toast(message);}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);handleIntent(intent);}
    private void handleIntent(Intent intent){
        // The reminder of a Soloist build's last days opens where it is downloaded again: once, not at every turn of the phone.
        if(intent!=null&&(SoloistReminder.OPEN.equals(intent.getAction())||SoloistReminder.DOWNLOAD.equals(intent.getAction()))){
            boolean download=SoloistReminder.DOWNLOAD.equals(intent.getAction());intent.setAction(Intent.ACTION_MAIN);
            // The button of a notification does not take the notification away by itself.
            getSystemService(NotificationManager.class).cancel(SoloistReminder.NOTIFICATION);
            soloistPhone(download);return;
        }
        handleOtherIntent(intent);
    }
    private void handleOtherIntent(Intent intent){if(intent!=null&&"android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(intent.getAction())){String asked=intent.getStringExtra(android.app.SearchManager.QUERY);AutoService.playSearch(getApplicationContext(),asked==null?"":asked);return;}if(intent!=null&&intent.getData()!=null&&Themes.isLink(intent.getData().toString())){offerTheme(intent.getData().toString());return;}if(intent!=null&&intent.getData()!=null){String id=spotifyId(intent.getData().toString());if(id!=null){source="all";search.setText(intent.getData().toString());open("search");}}}
    @Override protected void onResume(){super.onResume();foreground=true;Offline.changed=this::downloadsChanged;WriteBack.retry(this);Scrobbler.retry(this);awaitDesktop();askLocalMusic();clearMissingSoon();if(spotifyRetry!=null&&!spotifyRetry.isEmpty()){List<Track> again=spotifyRetry;int at=spotifyRetryIndex;spotifyRetry=null;main.postDelayed(()->{if(alive)PlaybackService.play(this,again,at);},2500);}PlaybackService.playerAway(false);if(account!=null)account.attach(this);updatePlayer();seenVideo();askSpotifyRemote();}
    private static boolean remoteAsked;
    /** Once a Spotify account is linked, the Spotify app asks the user once to let Sonora control it directly. */
    private void askSpotifyRemote(){
        // Nothing to ask while this phone's Soloist plays in the Spotify app's place.
        if(remoteAsked||SoloistRemote.chosen()||SpotifyRemote.authorized(this)||!SpotifyWeb.ready(this))return;
        main.postDelayed(()->{if(alive&&foreground&&!remoteAsked){remoteAsked=true;SpotifyRemote.authorize(this);}},1500);
    }
    // Out of sight, nothing is drawn: the service stops telling the window of every half second, the lyrics stop
    // following, and the covers kept for a quick redraw are let go.
    @Override protected void onStart(){super.onStart();PlaybackService.watched=true;updatePlayer();if(wide!=null){main.removeCallbacks(lyricTick);main.post(lyricTick);}}
    @Override protected void onStop(){PlaybackService.watched=false;main.removeCallbacks(lyricTick);super.onStop();}
    @Override public void onTrimMemory(int level){super.onTrimMemory(level);if(level>=TRIM_MEMORY_UI_HIDDEN)Artwork.trim();}
    @Override protected void onPause(){foreground=false;leaveDesktop();PlaybackService.playerAway(true);super.onPause();}
    // Back only moves between pages or leaves the window; the song plays on, as the service owns the player.
    @Override public void onBackPressed(){if(wide!=null&&nowPlaying==null){hideWide();return;}if(page.equals("detail")||page.equals("accounts")||page.equals("scrobbling")){goBack();return;}if(page.equals("genre")){open("search");return;}if(!page.equals("home")){open("home");return;}super.onBackPressed();}
    @Override protected void onDestroy(){Offline.changed=null;PlaybackService.playerAway(true);releaseVideo();alive=false;request++;account.detach(this);unregisterReceiver(updates);main.removeCallbacksAndMessages(null);io.shutdown();super.onDestroy();}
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
    private static int glyphResource(String key){return switch(key){case "monitor"->R.drawable.up_monitor;case "play"->R.drawable.up_play;case "pause"->R.drawable.up_pause;case "previous"->R.drawable.up_previous;case "next"->R.drawable.up_next;case "shuffle"->R.drawable.up_shuffle;case "repeat"->R.drawable.up_repeat;case "repeat_one"->R.drawable.up_repeat_one;case "search"->R.drawable.up_search;case "close"->R.drawable.up_close;case "menu"->R.drawable.up_menu;case "queue"->R.drawable.up_queue;case "user"->R.drawable.up_user;case "heart"->R.drawable.up_heart;case "heart_filled"->R.drawable.up_heart_filled;case "home"->R.drawable.up_home;case "history"->R.drawable.up_history;case "music"->R.drawable.up_music;case "album"->R.drawable.up_album;case "artist"->R.drawable.up_artist;case "sidebar"->R.drawable.up_sidebar;case "back"->R.drawable.up_back;case "forward"->R.drawable.up_forward;case "more"->R.drawable.up_more;case "lyrics"->R.drawable.up_lyrics;case "external"->R.drawable.up_external;case "maximize"->R.drawable.up_maximize;case "minimize"->R.drawable.up_minimize;case "download"->R.drawable.up_download;default->R.drawable.up_settings;};}
    /** A frame as tall as it is wide, for cover cards. */
    private static final class Square extends FrameLayout{Square(Context c){super(c);}@Override protected void onMeasure(int w,int h){super.onMeasure(w,w);}}
    /** Consistent scalable vector controls, with touch targets and announced button names. */
    private final class Glyph extends View {
        String kind;boolean active=false,single=false,filled=false,night=false;int tint=0;String rendered="";Bitmap picture;private Bitmap shaded;private Matrix fit;android.graphics.drawable.Drawable drawable;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Glyph(String kind){super(MainActivity.this);this.kind=kind;}
        @Override public CharSequence getAccessibilityClassName(){return "android.widget.Button";}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();night=false;for(android.view.ViewParent up=getParent();up!=null;up=up.getParent())if(up==wide&&wide!=null){night=true;break;}}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            if(picture!=null){
                // The listener's own picture, as a circle a little larger than the icon it stands for.
                float r=dp(14),cx=getWidth()/2f,cy=getHeight()/2f;
                if(shaded!=picture){shaded=picture;paint.setShader(new BitmapShader(picture,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));}
                if(fit==null)fit=new Matrix();float scale=2*r/Math.max(1,Math.min(picture.getWidth(),picture.getHeight()));fit.setScale(scale,scale);fit.postTranslate(cx-picture.getWidth()*scale/2f,cy-picture.getHeight()*scale/2f);
                paint.getShader().setLocalMatrix(fit);c.drawCircle(cx,cy,r,paint);return;
            }
            if(shaded!=null){shaded=null;paint.setShader(null);}
            String key=single&&kind.equals("repeat")?"repeat_one":kind;
            if(!rendered.equals(key)){drawable=getDrawable(glyphResource(key)).mutate();rendered=key;}
            int size=dp(filled?22:20),left=(getWidth()-size)/2,top=(getHeight()-size)/2;
            if(filled){paint.setColor(PRIMARY);float r=Math.min(getWidth(),getHeight())/2f;c.drawCircle(getWidth()/2f,getHeight()/2f,r,paint);drawable.setTint(ON_PRIMARY);}
            else if(tint!=0)drawable.setTint(tint);
            else drawable.setTint(active||kind.equals("play")||kind.equals("pause")||kind.equals("sidebar")||kind.equals("back")||kind.equals("heart_filled")?(night?Color.WHITE:TEXT):(night?NIGHT_MUTED:MUTED));
            drawable.setBounds(left,top,left+size,top+size);drawable.draw(c);
            if(active&&!filled&&(kind.equals("shuffle")||kind.equals("repeat"))){paint.setColor(tint!=0?tint:night?Color.WHITE:TEXT);c.drawCircle(getWidth()/2f,top+size+dp(4),dp(2),paint);}
        }
    }
}
