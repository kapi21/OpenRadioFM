package com.example.openradiofm.data.source;

/**
 * Decide si el PS/RT que manda el MCU de NWD es ya de la emisora sintonizada.
 * <p>
 * Al cambiar de emisora el MCU puede repetir el PS de la anterior; después reinicia el RDS (máscara
 * 0x80, TA 0, PTY 0 y una trama 0x03 con el PS a ceros) y a partir de ahí todo es de la nueva
 * (captura kprobe_nwd_2026-12-14). El bit 0x08 de la máscara es TP (emisora con avisos de tráfico),
 * no «RDS enganchado»: muchas emisoras con RDS no lo llevan. Clase pura, sin Android.
 */
final class NwdRdsGate {

    private boolean mOpen;
    /** Último PS con texto que mandó el MCU, publicado o no. */
    private String mLastRaw = "";
    /** Último PS con texto visto en frecuencias anteriores: el que el MCU podría estar repitiendo. */
    private String mStale = "";
    private String mPending = "";
    private String mShown = "";

    void onFrequencyChanged() {
        if (!mLastRaw.isEmpty()) mStale = mLastRaw;
        mOpen = false;
        mPending = "";
        mShown = "";
    }

    /** PS de una trama 0x03 (vacío si venía a ceros). Devuelve el nombre a publicar o null. */
    String onPs(String ps) {
        if (ps.isEmpty()) {
            // Reinicio del RDS: lo que llegue desde ahora es de esta emisora. El nombre ya mostrado se queda.
            mOpen = true;
            mPending = "";
            return null;
        }
        mLastRaw = ps;
        if (!mOpen) {
            // Sin PS anterior conocido (arranque) no se sabe si es viejo: esperar a onSettled/onTp.
            if (mStale.isEmpty() || ps.equals(mStale)) {
                mPending = ps;
                return null;
            }
            mOpen = true;
        }
        return publish(ps);
    }

    /** La emisora lleva TP: su RDS ya se está decodificando. Devuelve el nombre a publicar o null. */
    String onTp() {
        return mOpen ? null : openWithPending();
    }

    /** Un rato en la misma frecuencia sin reinicio. Devuelve el nombre a publicar o null. */
    String onSettled() {
        if (mOpen || (!mPending.isEmpty() && mPending.equals(mStale))) return null;
        return openWithPending();
    }

    /** true si PS y RT son de la emisora actual. */
    boolean isOpen() {
        return mOpen;
    }

    private String openWithPending() {
        mOpen = true;
        final String ps = mPending;
        mPending = "";
        return (ps.isEmpty() || ps.equals(mStale)) ? null : publish(ps);
    }

    private String publish(String ps) {
        if (ps.equals(mShown)) return null;
        mShown = ps;
        return ps;
    }
}
