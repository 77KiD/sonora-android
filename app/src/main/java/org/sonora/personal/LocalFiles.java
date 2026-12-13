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
 * Music from the phone's own storage: adding files and folders, the phone's own playlists as M3U, editing a file's tags and deleting a file. Moved out of MainActivity as it was; `act` is the activity (editTags has a local named a), whose onActivityResult hands the answers back here.
 */
final class LocalFiles {
    final MainActivity act;
    LocalFiles(MainActivity act){this.act=act;}

    void localActions(){
        List<Integer> labels=new ArrayList<>(Arrays.asList(R.string.scan_music,R.string.import_music,R.string.import_folder));List<Runnable> actions=new ArrayList<>(Arrays.<Runnable>asList(act::scan,this::importMusic,this::importFolder));
        if(!act.library.read().isEmpty()){
            labels.add(R.string.m3u_import);actions.add(this::importM3u);
            labels.add(R.string.duplicates_find);actions.add(this::duplicates);
            labels.add(R.string.local_remove_all);actions.add(this::removeLocal);
        }
        act.choose(R.string.local,labels,actions);
    }
    /** Takes every song of the phone's own out of the library. The files themselves stay where they are. */
    private void removeLocal(){
        act.dialog().setTitle(R.string.local_remove_all).setMessage(R.string.local_remove_all_detail).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.local_clear,(d,w)->{
            if(PlaybackService.current!=null&&PlaybackService.current.source.equals("local"))PlaybackService.command(act,"stop");
            act.library.save(new ArrayList<>());if(act.source.equals("local"))act.source="all";act.drawTabs();act.showRows();act.toast(R.string.local_removed);
        }).show();
    }
    /** The first time the app is used with no songs of the phone's own, it asks once whether to look for them. */
    void askLocalMusic(){
        var view=act.getSharedPreferences("view",0);if(view.getBoolean("local_asked",false))return;
        view.edit().putBoolean("local_asked",true).apply();
        if(!act.library.read().isEmpty())return;
        act.main.postDelayed(()->{if(!act.alive||!act.foreground)return;
            act.dialog().setTitle(R.string.local_ask).setMessage(R.string.local_ask_detail).setNegativeButton(R.string.local_ask_later,null).setPositiveButton(R.string.scan_music,(d,w)->act.scan()).show();},700);
    }
    private void importMusic(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);act.startActivityForResult(i,MainActivity.IMPORT);
    }
    /** A folder picked in the system's own chooser: every song in it and in the folders inside it is added. */
    private void importFolder(){
        try{act.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),MainActivity.IMPORT_FOLDER);}
        catch(Exception e){act.toast(R.string.import_failed);}
    }
    /** Keeps the access the chooser gave: to read, and to write where it was given, which deleting a file needs. */
    boolean keepAccess(Uri uri,int given){
        int read=Intent.FLAG_GRANT_READ_URI_PERMISSION,write=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if((given&write)!=0)try{act.getContentResolver().takePersistableUriPermission(uri,read|write);return true;}catch(SecurityException readOnly){}
        try{act.getContentResolver().takePersistableUriPermission(uri,read);return true;}catch(SecurityException e){return false;}
    }
    private static final Set<String> AUDIO_ENDINGS=new HashSet<>(Arrays.asList("mp3","m4a","aac","flac","ogg","oga","opus","wav","wma","aiff","aif","mka","3gp","amr","mid","midi"));
    /** The songs under a picked folder, at most a few thousand and a few folders deep. */
    void gatherFolder(Uri tree,String folder,int depth,List<Uri> into){
        if(depth>8||into.size()>=5000)return;
        List<String> inside=new ArrayList<>();
        try(android.database.Cursor c=act.getContentResolver().query(android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder),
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
    Track deleting,retagging;Map<String,String> retagChanges;JSONObject exporting;
    /** The songs of one of the phone's own playlists that are still in the library, as the library now names them. */
    List<Track> localList(JSONObject playlist){
        Map<String,Track> now=new HashMap<>();for(Track t:act.library.read())now.put(t.id,t);
        List<Track> tracks=new ArrayList<>();for(Track t:Playlists.local(act,playlist.optString("id"))){Track have=now.get(t.id);if(have!=null)tracks.add(have);}
        return tracks;
    }
    void exportM3u(JSONObject list){
        exporting=list;
        try{act.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/x-mpegurl").putExtra(Intent.EXTRA_TITLE,list.optString("title")+".m3u8"),MainActivity.EXPORT_M3U);}
        catch(Exception e){exporting=null;act.toast(R.string.m3u_failed);}
    }
    private void importM3u(){
        try{act.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),MainActivity.IMPORT_M3U);}
        catch(Exception e){act.toast(R.string.m3u_failed);}
    }
    /** The phone's songs that are in the library more than once, each set together, so the spare ones can be removed. */
    private void duplicates(){
        List<Track> twice=LocalMusic.duplicates(act.library.read());
        if(twice.isEmpty()){act.toast(R.string.duplicates_none);return;}
        act.openDetail(act.getString(R.string.local),act.getString(R.string.duplicates),act.getString(R.string.local),null,"",twice);
    }
    /** Asks for a song's new title, artist and album. What changed is written into the file where it can be. */
    void editTags(Track track){
        if(PlaybackService.holding(track)){act.toast(R.string.tags_playing);return;}
        EditText title=act.field(R.string.tags_title,InputType.TYPE_CLASS_TEXT),artist=act.field(R.string.tags_artist,InputType.TYPE_CLASS_TEXT),album=act.field(R.string.tags_album,InputType.TYPE_CLASS_TEXT);
        title.setText(track.title);artist.setText(track.artist);album.setText(track.album);
        LinearLayout form=act.vertical();form.setPadding(act.dp(22),act.dp(8),act.dp(22),0);
        for(EditText box:new EditText[]{title,artist,album}){LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=act.dp(8);form.addView(box,lp);}
        act.dialog().setTitle(R.string.tags_edit).setView(form).setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.save,(d,w)->{
            Map<String,String> changes=new LinkedHashMap<>();
            String t=title.getText().toString().trim(),a=artist.getText().toString().trim(),b=album.getText().toString().trim();
            if(!t.isEmpty()&&!t.equals(track.title))changes.put("title",t);
            if(!a.equals(track.artist))changes.put("artist",a);
            if(!b.equals(track.album))changes.put("album",b);
            if(changes.isEmpty())return;
            Uri uri=Uri.parse(track.id);
            // A scanned file is the system's to guard: from Android 11 it asks the listener before Sonora may write it.
            if("media".equals(uri.getAuthority())&&Build.VERSION.SDK_INT>=30){
                act.io.execute(()->{
                    String kind=LocalMusic.kind(act,track);
                    act.main.post(()->{
                        if(!act.alive)return;
                        if(kind.isEmpty()){applyTags(track,changes,false);return;}
                        try{retagging=track;retagChanges=changes;act.startIntentSenderForResult(android.provider.MediaStore.createWriteRequest(act.getContentResolver(),Collections.singletonList(uri)).getIntentSender(),MainActivity.RETAG,null,0,0,0);}
                        catch(Exception e){retagging=null;retagChanges=null;applyTags(track,changes,false);}
                    });
                });
            }else writeTags(track,changes);
        }).show();
    }
    void writeTags(Track track,Map<String,String> changes){
        if(PlaybackService.holding(track)){act.toast(R.string.tags_playing);return;}
        act.io.execute(()->{
            boolean filed=false;String problem=null;
            try{filed=LocalMusic.retag(act,track,changes);}catch(Exception e){problem=String.valueOf(e.getMessage());android.util.Log.w("Sonora","tags "+e.getClass().getSimpleName()+" "+problem);}
            boolean done=filed;String failed=problem;
            act.main.post(()->{
                if(!act.alive)return;
                // The file may be cut short: the whole new one was kept, and the listener is told where.
                if("copy".equals(failed)){act.dialog().setTitle(R.string.tags_edit).setMessage(act.getString(R.string.tags_broken,LocalMusic.recovered(act))).setPositiveButton(R.string.close,null).show();return;}
                applyTags(track,changes,done);
            });
        });
    }
    private void applyTags(Track track,Map<String,String> changes,boolean filed){
        Track next=act.library.retag(track,changes.getOrDefault("title",track.title),changes.getOrDefault("artist",track.artist),changes.getOrDefault("album",track.album),filed);
        if(act.page.equals("detail"))for(int i=0;i<act.results.size();i++)if(act.results.get(i).key().equals(next.key()))act.results.set(i,next);
        act.toast(filed?R.string.tags_saved:R.string.tags_saved_app);act.showRows();
    }
    /** Takes a song of the phone's own out of the library and deletes its file too. Android asks the user itself
     *  before a file found by scanning goes; a file that cannot be deleted stays, and so does its song. */
    void deleteFile(Track track){
        if(PlaybackService.current!=null&&PlaybackService.current.key().equals(track.key()))PlaybackService.command(act,"stop");
        Uri uri=Uri.parse(track.id);
        try{
            if("media".equals(uri.getAuthority())){
                if(Build.VERSION.SDK_INT>=30){deleting=track;act.startIntentSenderForResult(android.provider.MediaStore.createDeleteRequest(act.getContentResolver(),Collections.singletonList(uri)).getIntentSender(),MainActivity.DELETE_FILE,null,0,0,0);return;}
                try{if(act.getContentResolver().delete(uri,null,null)>0){deleted(track);return;}}
                catch(SecurityException held){
                    if(Build.VERSION.SDK_INT>=29&&held instanceof RecoverableSecurityException ask){deleting=track;act.startIntentSenderForResult(ask.getUserAction().getActionIntent().getIntentSender(),MainActivity.DELETE_FILE,null,0,0,0);return;}
                }
            }else if(android.provider.DocumentsContract.deleteDocument(act.getContentResolver(),uri)){deleted(track);return;}
        }catch(Exception e){android.util.Log.w("Sonora","cannot delete a file: "+e.getClass().getSimpleName());}
        act.toast(R.string.delete_file_failed);
    }
    void deleted(Track track){
        List<Track> all=act.library.read();all.removeIf(t->t.id.equals(track.id));act.library.save(all);act.showRows();act.toast(R.string.file_deleted);
    }
}
