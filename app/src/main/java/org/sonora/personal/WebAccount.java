package org.sonora.personal;

import android.content.Context;
import android.webkit.CookieManager;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONObject;

/**
 * The sign-in of a service the desktop signs in to through the service's own website: Deezer and
 * Apple Music. What is kept is what the desktop keeps, the one cookie that proves the account,
 * encrypted. {@link WebMusic} is what reads the service with it.
 */
final class WebAccount {
    private WebAccount(){}
    private static final Map<String,Boolean> kept=new ConcurrentHashMap<>();
    static boolean is(String kind){return kind.equals("deezer")||kind.equals("applemusic");}
    static String name(String kind){return kind.equals("deezer")?"Deezer":"Apple Music";}
    /** The page the desktop's sign-in window opens first. */
    static String start(String kind){return kind.equals("deezer")?"https://www.deezer.com/login":"https://music.apple.com/login";}
    /** The site whose cookies carry the account. */
    static String site(String kind){return kind.equals("deezer")?"https://www.deezer.com/":"https://music.apple.com/";}
    /** The cookie that proves a signed-in session: Deezer's `arl`, Apple Music's `media-user-token`. */
    static String proof(String kind){return kind.equals("deezer")?"arl":"media-user-token";}
    /** The account's token out of a Cookie header, or "" while the cookies carry none that looks like one. */
    static String token(String kind,String cookies){
        if(cookies==null)return "";
        String value=YouTubeAccount.cookie(cookies,proof(kind)).trim();
        if(value.isEmpty())return "";
        // An arl is a hex token in either case, around 192 characters.
        if(kind.equals("deezer")&&(value.length()<32||!value.matches("[0-9a-fA-F]+")))return "";
        return value;
    }
    /** Whether an account is kept on this phone. Reading the store decrypts it, so the answer is kept. */
    static boolean signedIn(Context context,String kind){
        Boolean known=kept.get(kind);if(known!=null)return known;
        boolean found;try{found=new SecureStore(context,kind+"_account").read()!=null;}catch(Exception unreadable){found=false;}
        kept.put(kind,found);return found;
    }
    /** The account's token as it is kept, or null when there is none. */
    static String kept(Context context,String kind){
        try{String text=new SecureStore(context,kind+"_account").read();if(text==null)return null;String token=new JSONObject(text).optString(kind.equals("deezer")?"arl":"media_user_token");return token.isEmpty()?null:token;}
        catch(Exception unreadable){return null;}
    }
    static void keep(Context context,String kind,String token)throws Exception{
        new SecureStore(context,kind+"_account").save(new JSONObject().put(kind.equals("deezer")?"arl":"media_user_token",token).toString());
        kept.put(kind,true);
    }
    /** Lets the account go, here and in the sign-in page's own cookies, so the next sign-in starts from the form. */
    static void forget(Context context,String kind){
        new SecureStore(context,kind+"_account").clear();kept.put(kind,false);WebMusic.reset(kind);
        CookieManager cookies=CookieManager.getInstance();String gone=proof(kind)+"=; Max-Age=0; Path=/";
        cookies.setCookie(site(kind),gone);
        for(String domain:kind.equals("deezer")?new String[]{".deezer.com","www.deezer.com"}:new String[]{".apple.com",".music.apple.com","music.apple.com"})cookies.setCookie(site(kind),gone+"; Domain="+domain);
        cookies.flush();
    }
}
