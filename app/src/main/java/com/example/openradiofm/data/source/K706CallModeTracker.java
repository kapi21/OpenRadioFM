package com.example.openradiofm.data.source;

/**
 * Detecta llamadas (p. ej. por Bluetooth, sin SIM en la pantalla) a partir del modo de audio del
 * sistema ({@code AudioManager.getMode()}), ya que {@code TelephonyManager.getCallState()} da IDLE.
 * Clase pura, sin Android, para poder probarla en la JVM.
 */
public final class K706CallModeTracker {

    public static final int EVENT_NONE = 0;
    public static final int EVENT_CALL_START = 1;
    public static final int EVENT_CALL_END = 2;

    /** Tiempo seguido en modo no-llamada para dar la llamada por terminada (antirrebote). */
    public static final long END_DEBOUNCE_MS = 1000L;
    /** Tiempo máximo de vigilancia si no llega a empezar ninguna llamada. */
    public static final long WATCH_NO_CALL_MS = 15000L;

    // Mismos valores que AudioManager.MODE_RINGTONE / MODE_IN_CALL / MODE_IN_COMMUNICATION
    private static final int MODE_RINGTONE = 1;
    private static final int MODE_IN_CALL = 2;
    private static final int MODE_IN_COMMUNICATION = 3;

    private boolean mInCall;
    private boolean mCallEverStarted;
    private long mNonCallSinceMs = -1L;
    private long mWatchStartMs;

    public static boolean isCallMode(int mode) {
        return mode == MODE_RINGTONE || mode == MODE_IN_CALL || mode == MODE_IN_COMMUNICATION;
    }

    /** Empieza (o reinicia) una vigilancia. */
    public void startWatch(long nowMs) {
        reset();
        mWatchStartMs = nowMs;
    }

    /** Procesa una muestra del modo de audio y devuelve el evento resultante. */
    public int onSample(int mode, long nowMs) {
        if (isCallMode(mode)) {
            mNonCallSinceMs = -1L;
            if (!mInCall) {
                mInCall = true;
                mCallEverStarted = true;
                return EVENT_CALL_START;
            }
            return EVENT_NONE;
        }
        if (mInCall) {
            if (mNonCallSinceMs < 0L) {
                mNonCallSinceMs = nowMs;
            } else if (nowMs - mNonCallSinceMs >= END_DEBOUNCE_MS) {
                mInCall = false;
                mNonCallSinceMs = -1L;
                return EVENT_CALL_END;
            }
        }
        return EVENT_NONE;
    }

    /** Sigue vigilando mientras haya llamada, o hasta 15 s desde startWatch si no ha empezado ninguna. */
    public boolean shouldKeepWatching(long nowMs) {
        if (mInCall) {
            return true;
        }
        return !mCallEverStarted && (nowMs - mWatchStartMs) < WATCH_NO_CALL_MS;
    }

    public boolean isInCall() {
        return mInCall;
    }

    /** Indica si desde startWatch ha habido alguna llamada. */
    public boolean hasCallStarted() {
        return mCallEverStarted;
    }

    public void reset() {
        mInCall = false;
        mCallEverStarted = false;
        mNonCallSinceMs = -1L;
        mWatchStartMs = 0L;
    }
}
