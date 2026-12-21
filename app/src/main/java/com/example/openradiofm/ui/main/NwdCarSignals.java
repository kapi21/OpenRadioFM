package com.example.openradiofm.ui.main;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import com.example.openradiofm.utils.RadioActivityFileLogger;

/**
 * Señales del coche en equipos NWD: com.nwd.kernel copia en Settings.System lo que informa el MCU
 * (tramas tipo 00: dt 04 freno de mano, 05 marcha atrás, 06 luces). Visto en un G5 el 21-dic-2026.
 *
 * Solo las luces hacen algo (modo noche). La marcha atrás y el freno solo se registran: el propio
 * equipo ya baja y restaura el volumen en marcha atrás (NewOsAudioManager) y no hay que pisarlo.
 */
public class NwdCarSignals {
    private static final String TAG = "NwdCarSignals";
    private static final String KEY_LIGHT = "mcu_light_state";
    private static final String KEY_REVERSE = "mcu_backcar_state";
    private static final String KEY_BRAKE = "mcu_hand_break";
    /** Las ráfagas y los destellos cortos no deben cambiar el tema. */
    private static final long LIGHT_SETTLE_MS = 1500L;

    public interface LightsListener {
        void onCarLights(boolean on);
    }

    private final Context mContext;
    private final LightsListener mListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mLightRunnable = this::deliverLights;
    private ContentObserver mObserver;

    public NwdCarSignals(Context context, LightsListener listener) {
        mContext = context;
        mListener = listener;
    }

    /** Solo el servicio del MCU de NWD escribe esta clave. */
    public static boolean isAvailable(Context context) {
        return read(context, KEY_LIGHT) != null;
    }

    public void start() {
        if (mObserver != null || !isAvailable(mContext)) return;
        mObserver = new ContentObserver(mHandler) {
            @Override
            public void onChange(boolean selfChange, Uri uri) {
                final String key = uri != null ? uri.getLastPathSegment() : null;
                if (key == null) return;
                RadioActivityFileLogger.logBasic(mContext, "NWD_CAR", key + "=" + read(mContext, key));
                if (KEY_LIGHT.equals(key)) refreshLights();
            }
        };
        final ContentResolver cr = mContext.getContentResolver();
        for (String key : new String[] {KEY_LIGHT, KEY_REVERSE, KEY_BRAKE}) {
            try {
                cr.registerContentObserver(Settings.System.getUriFor(key), false, mObserver);
            } catch (Exception e) {
                Log.w(TAG, "No se puede observar " + key, e);
            }
        }
        refreshLights(); // estado al abrir la app
    }

    public void stop() {
        mHandler.removeCallbacks(mLightRunnable);
        if (mObserver == null) return;
        try {
            mContext.getContentResolver().unregisterContentObserver(mObserver);
        } catch (Exception ignored) {
        }
        mObserver = null;
    }

    /** Vuelve a leer las luces y avisa cuando llevan un momento estables. */
    public void refreshLights() {
        mHandler.removeCallbacks(mLightRunnable);
        mHandler.postDelayed(mLightRunnable, LIGHT_SETTLE_MS);
    }

    private void deliverLights() {
        if (mObserver == null) return;
        final boolean on = "1".equals(read(mContext, KEY_LIGHT));
        Log.i(TAG, "Luces del coche: " + (on ? "encendidas" : "apagadas"));
        mListener.onCarLights(on);
    }

    private static String read(Context context, String key) {
        try {
            return Settings.System.getString(context.getContentResolver(), key);
        } catch (Exception e) {
            return null;
        }
    }
}
