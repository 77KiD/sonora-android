package org.sonorahq.sonora.model

import android.content.Context

/** What the official core asks of Android before it starts. The core finds this method by this very name and
 *  package (sonora-core, crates/mobile/src/android.rs), which is why it does not sit with the app's own classes. */
object NativeHost {
    /** Points the core at its folders and hands it the app's context, which its sound output asks the system
     *  through. Called once, after the library is loaded and before the core starts. */
    @JvmStatic
    external fun attach(context: Context, files: String, caches: String)
}
