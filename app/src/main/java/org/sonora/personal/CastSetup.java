package org.sonora.personal;

import android.content.Context;
import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.OptionsProvider;
import com.google.android.gms.cast.framework.SessionProvider;
import java.util.List;

/** Tells Google's Cast library what Sonora casts to: the receiver every Cast device already has, which plays a
 *  song from its address. The manifest names this class. */
public final class CastSetup implements OptionsProvider {
    @Override public CastOptions getCastOptions(Context context){
        return new CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build();
    }
    @Override public List<SessionProvider> getAdditionalSessionProviders(Context context){return null;}
}
