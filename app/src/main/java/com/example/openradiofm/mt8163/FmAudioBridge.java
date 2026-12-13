package com.example.openradiofm.mt8163;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Process;
import android.util.Log;

/**
 * v6: puente de audio FM para HCN/MT8163, igual que hace la app OEM ({@code RadioAudioManager.initAudioRecordSink}).
 *
 * En este HU el sintonizador no llega a los altavoces por una ruta analógica: hay que capturar su PCM con
 * {@code AudioRecord} (fuente 1998 = RADIO_TUNER, el HAL abre AudioALSACaptureHandlerFMRadio) y reproducirlo
 * en {@code STREAM_MUSIC}. Log de referencia: 02_DISPOSITIVOS/Mt8163_RE/framework_2026-12-13/logs/.
 *
 * Solo necesita RECORD_AUDIO (la app OEM no tiene CAPTURE_AUDIO_OUTPUT). Singleton: sigue sonando
 * aunque se cierre el diálogo de ingeniería.
 */
public final class FmAudioBridge {
    private static final String TAG = "FmAudioBridge";

    /** MediaRecorder.AudioSource.RADIO_TUNER (oculto en el SDK). */
    public static final int SOURCE_RADIO_TUNER = 1998;
    private static final int SAMPLE_RATE = 44100;
    /** 20 ms estéreo PCM16, como la app OEM (frameCount 1764 = 40 ms). */
    private static final int CHUNK_BYTES = SAMPLE_RATE / 50 * 2 * 2;

    public interface Listener {
        /** Se llama ~1 vez por segundo desde el hilo de audio. peak en 0..32767. */
        void onLevel(int peak, long bytesPerSecond);
        void onError(String message);
        void onStopped();
    }

    private static final FmAudioBridge INSTANCE = new FmAudioBridge();

    public static FmAudioBridge get() { return INSTANCE; }

    private volatile boolean mRunning;
    private volatile Listener mListener;
    /** Hilo vivo actual; cada hilo comprueba que sigue siendo él (un hilo viejo no puede parar a uno nuevo). */
    private volatile Thread mThread;
    /** Último hilo parado: start() espera a que suelte AudioRecord(1998) antes de abrir otro. */
    private Thread mLastThread;
    private volatile AudioRecord mRec;
    private volatile AudioTrack mTrack;

    private FmAudioBridge() {}

    public boolean isRunning() { return mRunning; }

    public void setListener(Listener l) { mListener = l; }

    public synchronized boolean start() {
        if (mRunning) return true;
        Thread old = mLastThread;
        if (old != null && old.isAlive()) {
            // El hilo anterior aún tiene abierta la fuente 1998: un segundo AudioRecord fallaría.
            try { old.join(600); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        mRunning = true;
        Thread t = new Thread(this::loop, "FmAudioBridge");
        mThread = t;
        t.start();
        return true;
    }

    /**
     * Para el puente. Se llama desde el hilo UI: read()/write() son llamadas nativas que no atienden interrupt(),
     * así que se desbloquean parando el AudioRecord y el AudioTrack desde aquí. El join es corto y sin cerrojo.
     */
    public void stop() {
        Thread t;
        synchronized (this) {
            mRunning = false;
            t = mThread;
            mThread = null;
            if (t != null) mLastThread = t;
        }
        AudioRecord r = mRec;
        if (r != null) {
            try { r.stop(); } catch (Throwable ignored) {}
        }
        AudioTrack tr = mTrack;
        if (tr != null) {
            try { tr.pause(); tr.flush(); } catch (Throwable ignored) {}
        }
        if (t != null && t != Thread.currentThread()) {
            try { t.join(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
    }

    private void loop() {
        final Thread self = Thread.currentThread();
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        AudioRecord rec = null;
        AudioTrack track = null;
        try {
            int minIn = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int minOut = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (minIn <= 0 || minOut <= 0) {
                fail("getMinBufferSize inválido: in=" + minIn + " out=" + minOut);
                return;
            }
            int inBuf = Math.max(minIn * 2, CHUNK_BYTES * 4);
            int outBuf = Math.max(minOut * 2, CHUNK_BYTES * 4);

            rec = new AudioRecord(SOURCE_RADIO_TUNER, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, inBuf);
            mRec = rec;
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                fail("AudioRecord(1998) no inicializa (¿permiso RECORD_AUDIO o HAL sin FM?)");
                return;
            }
            track = buildTrack(outBuf);
            mTrack = track;
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                fail("AudioTrack no inicializa");
                return;
            }

            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                fail("startRecording no arrancó (recordingState=" + rec.getRecordingState() + ")");
                return;
            }
            track.play();
            Log.i(TAG, "puente FM en marcha: in=" + inBuf + " out=" + outBuf);

            byte[] buf = new byte[CHUNK_BYTES];
            long windowStart = System.currentTimeMillis();
            long bytes = 0;
            int peak = 0;
            while (mRunning && mThread == self) {
                int n = rec.read(buf, 0, buf.length);
                if (mThread != self) break; // stop() nos ha desbloqueado
                if (n < 0) {
                    fail("AudioRecord.read error " + n);
                    return;
                }
                if (n == 0) continue;
                track.write(buf, 0, n);
                bytes += n;
                for (int i = 0; i + 1 < n; i += 2) {
                    int s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
                    if (s < 0) s = -s;
                    if (s > peak) peak = s;
                }
                long now = System.currentTimeMillis();
                if (now - windowStart >= 1000) {
                    Listener l = mListener;
                    if (l != null) l.onLevel(Math.min(peak, 32767), bytes * 1000 / (now - windowStart));
                    windowStart = now;
                    bytes = 0;
                    peak = 0;
                }
            }
        } catch (SecurityException e) {
            fail("Sin permiso para capturar FM: " + e.getMessage());
        } catch (Throwable t) {
            Log.e(TAG, "loop", t);
            fail(t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            synchronized (this) {
                // Solo si seguimos siendo el hilo activo (fin por error): no apagar un start() posterior.
                if (mThread == self) {
                    mThread = null;
                    mRunning = false;
                }
            }
            if (mRec == rec) mRec = null;
            if (mTrack == track) mTrack = null;
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) {}
                rec.release();
            }
            if (track != null) {
                try { track.stop(); } catch (Throwable ignored) {}
                track.release();
            }
            Listener l = mListener;
            if (l != null) l.onStopped();
            Log.i(TAG, "puente FM parado");
        }
    }

    @SuppressWarnings("deprecation")
    private static AudioTrack buildTrack(int outBuf) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(outBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        }
        return new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, outBuf, AudioTrack.MODE_STREAM);
    }

    private void fail(String msg) {
        Log.w(TAG, msg);
        Listener l = mListener;
        if (l != null) l.onError(msg);
    }
}
