package org.sonora.personal

import android.content.Context
import android.webkit.CookieManager
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

/**
 * The sign-in of a service the desktop signs in to through the service's own website: Deezer and
 * Apple Music. What is kept is what the desktop keeps, the one cookie that proves the account,
 * encrypted. [WebMusic] is what reads the service with it.
 */
object WebAccount {
    private val kept: MutableMap<String, Boolean> = ConcurrentHashMap()

    @JvmStatic
    fun `is`(kind: String): Boolean = kind == "deezer" || kind == "applemusic"

    @JvmStatic
    fun name(kind: String): String = if (kind == "deezer") "Deezer" else "Apple Music"

    /** The page the desktop's sign-in window opens first. */
    @JvmStatic
    fun start(kind: String): String =
        if (kind == "deezer") "https://www.deezer.com/login" else "https://music.apple.com/login"

    /** The site whose cookies carry the account. */
    @JvmStatic
    fun site(kind: String): String = if (kind == "deezer") "https://www.deezer.com/" else "https://music.apple.com/"

    /** The cookie that proves a signed-in session: Deezer's `arl`, Apple Music's `media-user-token`. */
    @JvmStatic
    fun proof(kind: String): String = if (kind == "deezer") "arl" else "media-user-token"

    /** The account's token out of a Cookie header, or "" while the cookies carry none that looks like one. */
    @JvmStatic
    fun token(kind: String, cookies: String?): String {
        if (cookies == null) return ""
        val value = YouTubeAccount.cookie(cookies, proof(kind)).trim { it <= ' ' }
        if (value.isEmpty()) return ""
        // An arl is a hex token in either case, around 192 characters.
        if (kind == "deezer" && (value.length < 32 || !value.matches(Regex("[0-9a-fA-F]+")))) return ""
        return value
    }

    /** Whether an account is kept on this phone. Reading the store decrypts it, so the answer is kept. */
    @JvmStatic
    fun signedIn(context: Context, kind: String): Boolean {
        val known = kept[kind]
        if (known != null) return known
        val found = try {
            SecureStore(context, "${kind}_account").read() != null
        } catch (unreadable: Exception) {
            false
        }
        kept[kind] = found
        return found
    }

    /** The account's token as it is kept, or null when there is none. */
    @JvmStatic
    fun kept(context: Context, kind: String): String? =
        try {
            val text = SecureStore(context, "${kind}_account").read()
            if (text == null) {
                null
            } else {
                val token = JSONObject(text).optString(if (kind == "deezer") "arl" else "media_user_token")
                if (token.isEmpty()) null else token
            }
        } catch (unreadable: Exception) {
            null
        }

    @JvmStatic
    @Throws(Exception::class)
    fun keep(context: Context, kind: String, token: String) {
        SecureStore(context, "${kind}_account")
            .save(JSONObject().put(if (kind == "deezer") "arl" else "media_user_token", token).toString())
        kept[kind] = true
    }

    /** Lets the account go, here and in the sign-in page's own cookies, so the next sign-in starts from the form. */
    @JvmStatic
    fun forget(context: Context, kind: String) {
        SecureStore(context, "${kind}_account").clear()
        kept[kind] = false
        WebMusic.reset(kind)
        val cookies = CookieManager.getInstance()
        val gone = proof(kind) + "=; Max-Age=0; Path=/"
        cookies.setCookie(site(kind), gone)
        val domains =
            if (kind == "deezer") arrayOf(".deezer.com", "www.deezer.com")
            else arrayOf(".apple.com", ".music.apple.com", "music.apple.com")
        for (domain in domains) cookies.setCookie(site(kind), "$gone; Domain=$domain")
        cookies.flush()
    }
}
