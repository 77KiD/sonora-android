package org.sonora.personal

import org.json.JSONObject

/** Process-wide bridge to the native YouTube Music and lyrics code. */
class NativeBridge private constructor() {
    @JvmField
    val available: Boolean = try {
        System.loadLibrary("sonora_android")
        nativeInit()
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    private external fun nativeInit()

    private external fun nativeCall(command: String, payload: String): String

    @Throws(Exception::class)
    fun call(command: String, payload: JSONObject): JSONObject {
        check(available) { "native core unavailable" }
        val response = JSONObject(nativeCall(command, payload.toString()))
        if (!response.optBoolean("ok")) {
            throw RequestException(response.optString("error", "sync_source_error"), response.optString("stage", "request"))
        }
        return response.getJSONObject("data")
    }

    @Throws(Exception::class)
    fun call(command: String): JSONObject = call(command, JSONObject())

    class RequestException(@JvmField val code: String, @JvmField val stage: String) : Exception(code) {
        constructor(code: String) : this(code, "android")
    }

    companion object {
        @JvmField
        val INSTANCE = NativeBridge()
    }
}
