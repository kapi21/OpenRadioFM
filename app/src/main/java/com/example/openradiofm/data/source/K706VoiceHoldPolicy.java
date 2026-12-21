package com.example.openradiofm.data.source;

/**
 * Espera tras una pérdida de foco por voz/llamada. En el K706 una llamada Bluetooth no se ve ni en
 * {@code TelephonyManager} ni en {@code AudioManager.getMode()} (se queda en 0 toda la llamada): lo
 * único fiable es que Android nos devuelve el foco (GAIN) cuando la otra app lo suelta. Por eso la
 * espera no caduca: recuperar antes le quita el foco a la llamada y la FM suena encima.
 * Termina con GAIN, con foco concedido o con Play del usuario ({@link #reset()}). Clase pura, sin Android.
 */
public final class K706VoiceHoldPolicy {

    private boolean mHolding;
    private long mSinceMs;

    public void onVoiceLoss(long now) {
        if (!mHolding) {
            mHolding = true;
            mSinceMs = now;
        }
    }

    public boolean canImplicitRecover() {
        return !mHolding;
    }

    public void reset() {
        mHolding = false;
        mSinceMs = 0L;
    }

    /** Tiempo que llevamos esperando (0 si no hay espera). Solo para el registro. */
    public long heldMs(long now) {
        return mHolding ? Math.max(0L, now - mSinceMs) : 0L;
    }
}
