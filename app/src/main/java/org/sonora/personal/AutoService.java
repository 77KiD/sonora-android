package org.sonora.personal;

import android.content.*;
import android.media.MediaDescription;
import android.media.browse.MediaBrowser.MediaItem;
import android.net.Uri;
import android.os.*;
import android.service.media.MediaBrowserService;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Sonora in a car. Android Auto draws a media app itself, so what carries over from the sideways layout is its
 * order: the sidebar's pages become the tabs, the player bar and the queue panel are the car's own player and queue.
 * The songs are played by {@link PlaybackService}, which this service keeps alive for as long as the car is bound.
 */
public final class AutoService extends MediaBrowserService {
    private static final String ROOT="root",HOME="home",HISTORY="history",LIBRARY="library",PLAYLISTS="playlists",
        FAVORITES="favorites",SONGS="songs",ALBUMS="albums",ARTISTS="artists";
    /** A car shows a list a driver can take in at a glance; longer ones are cut here. */
    private static final int LIMIT=300,HOME_SONGS=12;
    /** The apps that may read the library: the car and the assistant that speaks for it. */
    private static final Set<String> CALLERS=new HashSet<>(Arrays.asList("com.google.android.projection.gearhead","com.google.android.carassistant",
        "com.google.android.googlequicksearchbox","com.google.android.apps.automotive.templates.host","com.android.systemui"));
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    /** The songs of the lists last shown, by the list's id, so a song picked in one plays that list from it. */
    private static final Map<String,List<Track>> shown=Collections.synchronizedMap(new LinkedHashMap<>(8,0.75f,true){
        @Override protected boolean removeEldestEntry(Map.Entry<String,List<Track>> eldest){return size()>12;}});
    private final ServiceConnection player=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            PlaybackService service=PlaybackService.active;
            if(service!=null&&getSessionToken()==null)setSessionToken(service.token());
        }
        @Override public void onServiceDisconnected(ComponentName name){}
    };
    private boolean bound;

    @Override public void onCreate(){
        super.onCreate();
        bound=bindService(new Intent(this,PlaybackService.class),player,BIND_AUTO_CREATE);
    }
    @Override public void onDestroy(){if(bound)unbindService(player);bound=false;if(live==this)live=null;super.onDestroy();}

    @Override public BrowserRoot onGetRoot(String caller,int uid,Bundle hints){
        if(uid!=android.os.Process.myUid()&&uid!=android.os.Process.SYSTEM_UID&&!CALLERS.contains(caller))return null;
        Bundle extras=new Bundle();
        // Searching is by voice: the platform's own browser service has no typed search to answer.
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED",true);
        extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT",1);
        extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT",1);
        return new BrowserRoot(ROOT,extras);
    }
    @Override public void onLoadChildren(String parent,Result<List<MediaItem>> result){
        result.detach();
        io.execute(()->{List<MediaItem> items;try{items=children(parent);}catch(Exception e){android.util.Log.w("Sonora","car list "+parent+" "+e.getClass().getSimpleName());items=new ArrayList<>();}result.sendResult(items);});
    }

    private List<MediaItem> children(String parent)throws Exception{
        Library library=new Library(this);
        switch(parent){
            // The tabs carry the sidebar's icons; the home page and the songs played lately are laid out as covers.
            case ROOT:return Arrays.asList(folder(HOME,getString(R.string.home),null,drawn(R.drawable.up_home),true),folder(HISTORY,getString(R.string.history),null,drawn(R.drawable.up_history),true),
                folder(LIBRARY,getString(R.string.library),null,drawn(R.drawable.up_music),false),folder(PLAYLISTS,getString(R.string.playlists),null,drawn(R.drawable.up_queue),true));
            case HOME:{
                // The home page: the quick picks, then the listener's playlists.
                List<Track> recent=library.history("all");if(recent.isEmpty())recent=library.favorites("all");
                recent=new ArrayList<>(recent.subList(0,Math.min(HOME_SONGS,recent.size())));
                List<MediaItem> out=new ArrayList<>(songs(HOME,recent,getString(R.string.quick_picks)));
                for(MediaItem list:playlists(getString(R.string.your_playlists)))out.add(list);
                return out;
            }
            case HISTORY:return songs(HISTORY,library.history("all"));
            case LIBRARY:return Arrays.asList(folder(FAVORITES,getString(R.string.favorites),null,drawn(R.drawable.up_heart),false),folder(SONGS,getString(R.string.songs),null,drawn(R.drawable.up_music),false),
                folder(ALBUMS,getString(R.string.albums),null,drawn(R.drawable.up_album),true),folder(ARTISTS,getString(R.string.artists),null,drawn(R.drawable.up_artist),false));
            case FAVORITES:return songs(FAVORITES,library.favorites("all"));
            case SONGS:{List<Track> all=library.all();all.sort((a,b)->a.title.compareToIgnoreCase(b.title));return songs(SONGS,all);}
            case ALBUMS:return groups(library.all(),true);
            case ARTISTS:return groups(library.all(),false);
            case PLAYLISTS:return playlists(null);
        }
        if(parent.startsWith("album:")||parent.startsWith("artist:")){
            boolean album=parent.startsWith("album:");String name=Uri.decode(parent.substring(parent.indexOf(':')+1));
            List<Track> of=new ArrayList<>();for(Track t:library.all())if((album?t.album:t.artist).equalsIgnoreCase(name))of.add(t);
            return songs(parent,of);
        }
        if(parent.startsWith("playlist:"))return songs(parent,playlist(parent));
        return new ArrayList<>();
    }
    /** The songs of the playlist `id` names, read from its service. */
    private List<Track> playlist(String id)throws Exception{
        String[] part=id.split(":",3);if(part.length<3)return new ArrayList<>();
        String kind=part[1],list=part[2];
        if(MediaServer.is(kind))return MediaServer.playlist(this,kind,list);
        if(kind.equals("spotify"))return SpotifyLibrary.playlist(this,list);
        YouTubeAccount youtube=new YouTubeAccount(this);youtube.restore();
        return youtube.ready?youtube.playlist(list):new ArrayList<>();
    }
    private List<MediaItem> playlists(String group){
        List<MediaItem> out=new ArrayList<>();
        for(String provider:new String[]{"spotify","youtube","tidal","jellyfin","plex","subsonic"})try{
            JSONArray lists=new JSONArray(getSharedPreferences(provider+"_library",0).getString("playlists","[]"));
            for(int i=0;i<lists.length()&&out.size()<LIMIT;i++){JSONObject p=lists.getJSONObject(i);
                String source=p.optString("source",provider),owner=p.optString("owner");
                out.add(folder("playlist:"+source+":"+p.optString("id"),p.optString("title"),owner.isEmpty()?label(source):owner+" · "+label(source),p.optString("artwork"),false,group));}
        }catch(Exception ignored){}
        return out;
    }
    private String label(String source){
        switch(source){case "spotify":return getString(R.string.spotify);case "youtube":return getString(R.string.youtube);case "tidal":return getString(R.string.tidal);
            case "jellyfin":return getString(R.string.jellyfin);case "plex":return getString(R.string.plex);case "subsonic":return getString(R.string.subsonic);default:return getString(R.string.local);}
    }
    /** The albums or the artists of `tracks`, by name, each with one of its covers. */
    private List<MediaItem> groups(List<Track> tracks,boolean album){
        Map<String,Track> first=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);Map<String,Integer> count=new HashMap<>();
        for(Track t:tracks){String name=album?t.album:t.artist;if(name.isEmpty())continue;first.putIfAbsent(name,t);count.merge(name.toLowerCase(Locale.ROOT),1,Integer::sum);}
        List<MediaItem> out=new ArrayList<>();
        for(Map.Entry<String,Track> e:first.entrySet()){if(out.size()>=LIMIT)break;
            String name=e.getKey();int songs=count.getOrDefault(name.toLowerCase(Locale.ROOT),1);
            String detail=album?e.getValue().artist:getString(R.string.song_count,songs);
            out.add(folder((album?"album:":"artist:")+Uri.encode(name),name,detail,e.getValue().artwork,false));}
        return out;
    }
    private MediaItem folder(String id,String title,String detail,String artwork,boolean grid){return folder(id,title,detail,artwork,grid,null);}
    private MediaItem folder(String id,String title,String detail,String artwork,boolean grid,String group){
        MediaDescription.Builder d=new MediaDescription.Builder().setMediaId(id).setTitle(title);
        if(detail!=null&&!detail.isEmpty())d.setSubtitle(detail);
        Uri icon=picture(artwork);if(icon!=null)d.setIconUri(icon);
        Bundle extras=new Bundle();
        if(grid){extras.putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT",2);extras.putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT",2);}
        if(group!=null)extras.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT",group);
        if(!extras.isEmpty())d.setExtras(extras);
        return new MediaItem(d.build(),MediaItem.FLAG_BROWSABLE);
    }
    private List<MediaItem> songs(String list,List<Track> tracks){return songs(list,tracks,null);}
    private List<MediaItem> songs(String list,List<Track> tracks,String group){
        List<Track> kept=new ArrayList<>(tracks.subList(0,Math.min(LIMIT,tracks.size())));shown.put(list,kept);
        List<MediaItem> out=new ArrayList<>();
        for(int i=0;i<kept.size();i++){Track t=kept.get(i);
            MediaDescription.Builder d=new MediaDescription.Builder().setMediaId("song|"+i+"|"+list).setTitle(t.title.isEmpty()?getString(R.string.unknown_title):t.title)
                .setSubtitle(t.artist.isEmpty()?getString(R.string.unknown_artist):t.artist);
            Uri icon=picture(t.artwork);d.setIconUri(icon!=null?icon:Uri.parse(drawn(R.drawable.up_music)));
            if(group!=null){Bundle extras=new Bundle();extras.putString("android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT",group);d.setExtras(extras);}
            out.add(new MediaItem(d.build(),MediaItem.FLAG_PLAYABLE));}
        return out;
    }
    /** A cover the car can fetch by itself; covers kept inside Sonora or behind a server's sign-in are left out. */
    private static Uri picture(String artwork){return artwork!=null&&(artwork.startsWith("https://")||artwork.startsWith("http://")||artwork.startsWith("android.resource://"))?Uri.parse(artwork):null;}
    /** One of Sonora's own icons, as an address a car can read. */
    private String drawn(int icon){return "android.resource://"+getPackageName()+"/"+icon;}

    /** Plays the song a car picked: the list it was shown in, from that song on. Runs off the main thread. */
    static void play(Context context,String id){
        if(id==null||!id.startsWith("song|"))return;
        String[] part=id.split("\\|",3);if(part.length<3)return;
        io.execute(()->{
            try{
                int index=Integer.parseInt(part[1]);List<Track> list=shown.get(part[2]);
                if(list==null){
                    // The list was shown before Sonora was last closed: it is read again.
                    AutoService reader=live;if(reader==null)return;reader.children(part[2]);list=shown.get(part[2]);
                }
                if(list==null||list.isEmpty())return;
                PlaybackService.play(context,list,Math.max(0,Math.min(index,list.size()-1)));
            }catch(Exception e){android.util.Log.w("Sonora","car play "+e.getClass().getSimpleName());}
        });
    }
    /** Plays what was asked for by voice: the songs that match, or the songs played last when nothing was named. */
    static void playSearch(Context context,String query){
        io.execute(()->{
            try{
                List<Track> found=search(context,query);
                if(found.isEmpty())found=Library.anySongs(context);
                if(!found.isEmpty())PlaybackService.play(context,found,0);
            }catch(Exception e){android.util.Log.w("Sonora","car search "+e.getClass().getSimpleName());}
        });
    }
    /** The library's songs whose title, artist or album holds every word of `query`, titles first. */
    private static List<Track> search(Context context,String query){
        List<Track> out=new ArrayList<>();if(query==null||query.trim().isEmpty())return out;
        String[] words=query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        List<Track> titled=new ArrayList<>(),other=new ArrayList<>();Set<String> seen=new HashSet<>();
        Library library=new Library(context);List<Track> every=new ArrayList<>(library.all());every.addAll(library.favorites("all"));every.addAll(library.history("all"));
        for(Track t:every){
            if(!seen.add(t.key()))continue;
            String title=t.title.toLowerCase(Locale.ROOT),rest=(t.artist+" "+t.album).toLowerCase(Locale.ROOT);
            boolean all=true,inTitle=true;for(String w:words){if(!title.contains(w)){inTitle=false;if(!rest.contains(w)){all=false;break;}}}
            if(inTitle)titled.add(t);else if(all)other.add(t);
        }
        out.addAll(titled);out.addAll(other);return new ArrayList<>(out.subList(0,Math.min(LIMIT,out.size())));
    }
    private static volatile AutoService live;
    { live=this; }
}
