package com.example.openradiofm.ui.main;

/**
 * Estado del modo online continuo (sin Android). Lo comparten la Activity y el servicio, que van
 * en el mismo proceso: un cambio de frecuencia marcado como «de memoria» sigue online; el resto
 * sale a FM.
 */
public final class OnlineModeState {

    /** Tiempo que vale la marca de cambio de memoria. */
    public static final long PRESET_WINDOW_MS = 2500L;

    public enum Action { NONE, KEEP, SWITCH, WAIT, EXIT }

    private static final OnlineModeState INSTANCE = new OnlineModeState();

    private boolean mActive;
    private int mStreamFreq;
    private boolean mHasNote;
    private int mNoteFreq;
    private long mNoteMs;

    OnlineModeState() {}

    public static OnlineModeState get() {
        return INSTANCE;
    }

    public synchronized void activate(int freqKhz) {
        mActive = true;
        mStreamFreq = freqKhz;
    }

    public synchronized void deactivate() {
        mActive = false;
        mHasNote = false;
    }

    public synchronized boolean isActive() {
        return mActive;
    }

    public synchronized int streamFreq() {
        return mStreamFreq;
    }

    /** Llamar justo antes de sintonizar una memoria. */
    public synchronized void notePresetTune(int freqKhz, long nowMs) {
        if (!mActive) return;
        mHasNote = true;
        mNoteFreq = freqKhz;
        mNoteMs = nowMs;
    }

    public synchronized Action onFrequencyChanged(int freqKhz, long nowMs) {
        if (!mActive) return Action.NONE;
        if (inPresetWindow(nowMs)) {
            // Frecuencia de paso (p. ej. el salto propio de la radio NWD antes del nuestro).
            if (freqKhz != mNoteFreq) return Action.WAIT;
            if (freqKhz == mStreamFreq) return Action.KEEP;
            mStreamFreq = freqKhz;
            return Action.SWITCH;
        }
        return freqKhz == mStreamFreq ? Action.KEEP : Action.EXIT;
    }

    public synchronized boolean inPresetWindow(long nowMs) {
        return mHasNote && nowMs - mNoteMs <= PRESET_WINDOW_MS;
    }

    public synchronized boolean shouldExitOnRecheck(int currentFreqKhz, long nowMs) {
        return mActive && !inPresetWindow(nowMs) && currentFreqKhz != mStreamFreq;
    }
}
