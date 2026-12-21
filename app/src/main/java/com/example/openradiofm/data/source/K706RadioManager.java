package com.example.openradiofm.data.source;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Bundle;
import android.os.Parcel;
import android.content.Intent;
import android.os.RemoteException;
import android.util.Log;
import com.hcn.autoradio.IRadioCallBack;
import com.hcn.autoradio.IRadioServiceAPI;
import com.example.openradiofm.engine.QFTunerAdapter;
import com.example.openradiofm.utils.RadioActivityFileLogger;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import android.media.AudioManager;
import android.media.AudioManager.OnAudioFocusChangeListener;
import android.media.AudioFocusRequest;
import android.media.AudioAttributes;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.Manifest;
import androidx.core.content.ContextCompat;

/**
 * V7.1: Implementación de la interfaz de radio para K706 (MT8163).
 * 
 * Correcciones:
 * - Sub-comandos MCU corregidos según TunerCmdFactory.smali
 * - DX/Local toggle con estado real
 * - Frecuencia se actualiza vía callback MCU (no solo RPC_GetChannel)
 * - AutoScan usa sub-comando correcto (0x08)
 * - Logging detallado para diagnóstico
 */
public class K706RadioManager extends IRadioServiceAPI.Stub {

    private static final String TAG = "K706RadioManager";
    private static final String SERVICE_NAME = "mcu_service";

    // Broadcast interno para sincronizar MediaSession/Android Auto con el AudioFocus real del SoC
    public static final String ACTION_OEM_AUDIO_FOCUS = "com.example.openradiofm.OEM_AUDIO_FOCUS";
    public static final String EXTRA_FOCUS_EVENT = "event";
    public static final String EVENT_LOSS = "LOSS";
    public static final String EVENT_LOSS_TRANSIENT = "LOSS_TRANSIENT";
    public static final String EVENT_GAIN = "GAIN";

    /** Último {@code focusChange} del framework (p. ej. -2, -3, +1). Diagnóstico sin logcat → menú ingeniería K706. */
    public static final String PREF_OEM_LAST_AUDIOFOCUS_RAW = "oem_last_audiofocus_raw";
    /** Wall clock ms asociado a {@link #PREF_OEM_LAST_AUDIOFOCUS_RAW}. */
    public static final String PREF_OEM_LAST_AUDIOFOCUS_WALL_MS = "oem_last_audiofocus_wall_ms";
    
    // === Sub-comandos MCU (V9.6: Oficiales extraídos de TunerCmdFactory.smali) ===
    private static final int CMD_TUNER = 0xA0; // Comando base tuner
    private static final byte SUB_TUNE_FREQUENCY = 0x00;
    private static final byte SUB_SEEK_UP        = 0x01;
    private static final byte SUB_SEEK_DOWN      = 0x02;
    private static final byte SUB_FINE_UP        = 0x03;
    private static final byte SUB_FINE_DOWN      = 0x04;
    private static final byte SUB_AUTO_SCAN_BGN  = 0x05;
    private static final byte SUB_SWITCH_BAND    = 0x06;
    private static final byte SUB_SWITCH_LOC     = 0x07;
    private static final byte SUB_TUNE_AS        = 0x08;
    private static final byte SUB_TUNE_PS        = 0x09;
    private static final byte SUB_TUNE_AREA      = 0x0A;
    private static final byte SUB_PRESET_SAVE    = 0x0B;
    private static final byte SUB_AUTO_SCAN_STOP = 0x0C; // Stop Scan
    private static final byte SUB_PRESET_SELECT  = 0x0D;
    private static final byte SUB_TUNE_NEXT      = 0x0E;
    private static final byte SUB_TUNE_PREV      = 0x0F;
    private static final byte SUB_TUNE_ST        = 0x10;
    private static final byte SUB_RDS_AF         = 0x11;
    private static final byte SUB_RDS_TA         = 0x12;
    private static final byte SUB_RDS_REG        = 0x13;
    private static final byte SUB_RDS_EON        = 0x14;
    private static final byte SUB_RDS_PTY        = 0x15;

    // Bandas K706
    private static final byte BAND_FM1 = 0;
    private static final byte BAND_FM2 = 1;
    private static final byte BAND_FM3 = 2;
    private static final byte BAND_AM1 = 3;
    private static final byte BAND_AM2 = 4;

    private Context mContext;
    private Object mMcuManager;
    /** Último IMcuListener registrado; se quita antes de volver a registrar (evita acumular Binders). */
    private Object mRegisteredMcuListener;
    private Method mSendMcuMsgData;
    private Method mSendMcuCmdData; // V9.7: Canal de comandos (prefijo 0x40)
    private Method mSetMute; // RPC_SetVolumeMute
    private Method mGetChannel; // RPC_GetChannel (audio channel, NOT frequency)
    private Method mSetChannel; // RPC_SetChannel (Audio routing MCU)

    // --- Broadcom FmReceiverService Reflection (V9.9: RDS Silencioso) ---
    private Object mFmReceiverService;
    private Method mBroadcomSetRdsMode;
    // Si esta ROM no trae Broadcom FmProxy/ReceiverService, no reintentar en cada recovery.
    private boolean mBroadcomRdsUnsupported = false;
    private boolean mBroadcomRdsUnsupportedLogged = false;

    // V9.6: QFTunerManager - Canal de alto nivel para seek/scan/RDS
    private QFTunerAdapter mQfAdapter;

    private IRadioCallBack mCallback;
    /** Cache en unidades OpenRadioFM (×1000 kHz, ej. 87500 = 87.50 MHz). Debe coincidir con {@link #updateFrequency}. */
    private int mCurrentFreq = 87500;
    public int mLastFreq = -1;
    public boolean mIsStereo = false; // V12.3: Estado real de Stereo
    public boolean mHasRdsLock = false;
    private int mCurrentBand = BAND_FM1;
    private boolean mIsDxLocal = false; // V7.1: Estado DX/Local real
    private boolean mIsScanning = false; // V7.1: Estado de scan
    private boolean mIsSeeking = false; // V7.1: Estado de seek
    private boolean mIsTaEnabled = false; // V9.6: Estado TA habilitado
    private boolean mIsTpEnabled = false; // V9.6: Estado TP disponible
    private boolean mIsAfEnabled = false; // V9.6: Estado AF habilitado
    private boolean mIsRdsEnabled = true; // V7.2e: Estado RDS Global
    private byte[] mLastSignalData = null; // Ya no se rellena (0x41 es CANBUS): getLastSignalData() devuelve null
    private int mCanbusLogCount = 0; // Tramas 0x41 registradas (máx. 20)
    private AudioManager mAudioManager;
    private OnAudioFocusChangeListener mAudioFocusChangeListener;
    private AudioFocusRequest mAudioFocusRequest;
    private boolean mIsAudioFocusHeld = false;
    private boolean mIsOnlineStreamingActive = false; // V18.3: Evita mutes en AudioFocusChange si el stream está OK
    private boolean mIsRadioActive = false;
    private boolean mIsInCall = false; // V11.5: Flag para estado de llamada telefónica
    private boolean mIsTransientFocusLoss = false; // V17.0: Spotify/Android Auto

    // OEM parity: si perdimos foco de forma transitoria, la radio nativa “powerDown” y luego “powerUp” en GAIN.
    // En OpenRadioFM lo modelamos como una suspensión temporal de FM (sin olvidar que el usuario quiere FM).
    private boolean mPausedByTransientLossOfFocus = false;
    // OEM parity: DUCK solo mutea, y al GAIN restaura sin re-rutear.
    private boolean mMutedByDuck = false;
    
    // V24.3: RAW DATA LISTENERS (Engineering)
    public interface RawMcuListener {
        void onRawData(byte[] data);
    }
    private final java.util.List<RawMcuListener> mRawListeners = new java.util.ArrayList<>();
    public void addRawMcuListener(RawMcuListener l) { synchronized(mRawListeners) { mRawListeners.add(l); } }
    public void removeRawMcuListener(RawMcuListener l) { synchronized(mRawListeners) { mRawListeners.remove(l); } }

    // === MCU LISTENER WATCHDOG (V24.9) ===
    // Objetivo: si la app OEM vuelve a registrar su listener o el servicio deja de enviar callbacks,
    // re-ejecutar handshake 1001 + registerMcuListener() automáticamente.
    private static final long MCU_WATCHDOG_PERIOD_MS = 2500L;
    private static final long MCU_CALLBACK_TIMEOUT_MS = 7000L;
    private static final long MCU_MIN_REASSERT_INTERVAL_MS = 12000L;

    private volatile long mLastMcuCallbackUptimeMs = 0L;
    private volatile long mLastMcuReassertUptimeMs = 0L;
    private volatile int mMcuReassertCount = 0;
    private volatile boolean mMcuWatchdogArmed = false;

    private final Runnable mMcuWatchdogRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                if (!mMcuWatchdogArmed) return;
                // Solo tiene sentido vigilar cuando la radio está en uso o el usuario quiere FM.
                if (mMcuManager != null && (mIsRadioActive || mUserWantsFmAudio)) {
                    long now = android.os.SystemClock.uptimeMillis();
                    long last = mLastMcuCallbackUptimeMs;
                    long silenceMs = (last > 0L) ? (now - last) : Long.MAX_VALUE;
                    boolean timedOut = silenceMs >= MCU_CALLBACK_TIMEOUT_MS;
                    boolean canReassert = (now - mLastMcuReassertUptimeMs) >= MCU_MIN_REASSERT_INTERVAL_MS;

                    if (timedOut && canReassert) {
                        mLastMcuReassertUptimeMs = now;
                        mMcuReassertCount++;
                        Log.w(TAG, "MCU watchdog: sin callbacks " + silenceMs + "ms -> reassertMcuInfoListener() (count=" + mMcuReassertCount + ")");
                        reassertMcuInfoListener();
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "MCU watchdog error", t);
            } finally {
                if (mMcuWatchdogArmed) {
                    mAudioRecoveryHandler.postDelayed(this, MCU_WATCHDOG_PERIOD_MS);
                }
            }
        }
    };

    private void armMcuWatchdog() {
        if (mMcuWatchdogArmed) return;
        mMcuWatchdogArmed = true;
        mLastMcuCallbackUptimeMs = android.os.SystemClock.uptimeMillis(); // evitar reassert inmediato al arrancar
        try { mAudioRecoveryHandler.removeCallbacks(mMcuWatchdogRunnable); } catch (Exception ignored) {}
        mAudioRecoveryHandler.postDelayed(mMcuWatchdogRunnable, MCU_WATCHDOG_PERIOD_MS);
        Log.d(TAG, "MCU watchdog armed");
    }

    private void disarmMcuWatchdog() {
        mMcuWatchdogArmed = false;
        try { mAudioRecoveryHandler.removeCallbacks(mMcuWatchdogRunnable); } catch (Exception ignored) {}
        Log.d(TAG, "MCU watchdog disarmed");
    }

    // === CIERRE / REAPERTURA Y RECONEXIÓN DEL SERVICIO MCU ===
    private static final long MCU_RECONNECT_DELAY_MS = 2000L;
    private static final int MCU_RECONNECT_MAX_ATTEMPTS = 60;

    /** true tras closeDevice(): se ignoran las tramas hasta que se vuelva a usar la radio. */
    private volatile boolean mClosed = false;
    private IBinder mMcuBinder;
    private int mMcuReconnectAttempts = 0;

    private final IBinder.DeathRecipient mMcuDeathRecipient = new IBinder.DeathRecipient() {
        @Override
        public void binderDied() {
            // Llega en un hilo Binder: pasar al hilo principal.
            mAudioRecoveryHandler.post(new Runnable() {
                @Override
                public void run() {
                    if (mClosed) return;
                    RadioActivityFileLogger.logBasic(mContext, "K706_MCU", "binderDied: servicio MCU caído, reconectando");
                    mMcuManager = null;
                    mMcuBinder = null;
                    mRegisteredMcuListener = null;
                    disarmMcuWatchdog();
                    mMcuReconnectAttempts = 0;
                    scheduleMcuReconnect();
                }
            });
        }
    };

    private final Runnable mMcuReconnectRunnable = new Runnable() {
        @Override
        public void run() {
            if (mClosed || mMcuManager != null) return;
            mMcuReconnectAttempts++;
            final int attempt = mMcuReconnectAttempts;
            if (attempt == 1) {
                RadioActivityFileLogger.logBasic(mContext, "K706_MCU", "reconexión: intento 1");
            }
            initMcuConnection();
            if (mMcuManager != null) {
                RadioActivityFileLogger.logBasic(mContext, "K706_MCU", "conexión recuperada tras " + attempt + " intento(s)");
                if (mUserWantsFmAudio && !mIsOnlineStreamingActive && !mIsInCall) {
                    enforceAudioChannelRecovery();
                }
            }
        }
    };

    private void scheduleMcuReconnect() {
        if (mClosed) return;
        if (mMcuReconnectAttempts >= MCU_RECONNECT_MAX_ATTEMPTS) {
            Log.w(TAG, "scheduleMcuReconnect: máximo de intentos alcanzado (" + MCU_RECONNECT_MAX_ATTEMPTS + ")");
            return;
        }
        mAudioRecoveryHandler.removeCallbacks(mMcuReconnectRunnable);
        mAudioRecoveryHandler.postDelayed(mMcuReconnectRunnable, MCU_RECONNECT_DELAY_MS);
    }

    /** Si estábamos cerrados, reabre (enlace de muerte + listener); si no hay servicio, programa reconexión. */
    private void ensureMcuLink() {
        if (mClosed) {
            mClosed = false;
            mMcuReconnectAttempts = 0;
            if (mMcuManager != null) {
                IBinder b = mMcuBinder;
                if (b != null) {
                    try {
                        b.linkToDeath(mMcuDeathRecipient, 0);
                    } catch (RemoteException e) {
                        // El servicio ya murió: tratarlo como caída
                        mMcuManager = null;
                        mMcuBinder = null;
                        mRegisteredMcuListener = null;
                    }
                }
                if (mMcuManager != null) {
                    reassertMcuInfoListener();
                }
            }
            RadioActivityFileLogger.logBasic(mContext, "K706_MCU", "ensureMcuLink: reabierto tras closeDevice");
        }
        if (mMcuManager == null) {
            if (mMcuReconnectAttempts >= MCU_RECONNECT_MAX_ATTEMPTS) mMcuReconnectAttempts = 0; // nuevo uso, nuevos intentos
            scheduleMcuReconnect();
        } else {
            armMcuWatchdog(); // no-op si ya está armado
        }
    }

    /** Diagnóstico: útil en EngineeringDialog sin logcat. */
    public String getMcuWatchdogDebug() {
        long now = android.os.SystemClock.uptimeMillis();
        long silence = (mLastMcuCallbackUptimeMs > 0L) ? (now - mLastMcuCallbackUptimeMs) : -1L;
        return "armed=" + mMcuWatchdogArmed
                + " active=" + (mIsRadioActive ? 1 : 0)
                + " wants=" + (mUserWantsFmAudio ? 1 : 0)
                + " silenceMs=" + silence
                + " reasserts=" + mMcuReassertCount;
    }
    
    /** V24.8: Enviar comando RAW a la MCU (canal 0x40). */
    public void sendRawMcuCommand(byte[] data) {
        if (data == null || data.length == 0 || mMcuManager == null) return;
        try {
            if (mSendMcuCmdData != null) {
                mSendMcuCmdData.invoke(mMcuManager, (Object) data);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error sending raw MCU command", e);
        }
    }

    /** V24.8: Ajustar sensibilidad del sintonizador (0-15). */
    public void setTunerSensitivity(int level) {
        // Por ahora lo dejamos como log, hasta confirmar sub-comando exacto.
        Log.d(TAG, "setTunerSensitivity: " + level);
    }
    
    // OEM fix: evitar "mute inicial" por pérdidas espurias de AudioFocus (Zlink/Auto al enganchar)
    private long mIgnoreFocusLossUntilUptimeMs = 0L;
    private boolean mWasRadioActiveBeforeFocusLoss = false;

    /** {@link AudioPlaybackConfiguration#PLAYER_STATE_STARTED} (API 29+). */
    private static final int APC_PLAYER_STATE_STARTED = 2;

    private static int getApcPlayerState(AudioPlaybackConfiguration apc) {
        if (apc == null) {
            return -1;
        }
        try {
            Object st = apc.getClass().getMethod("getPlayerState").invoke(apc);
            if (st instanceof Integer) {
                return (Integer) st;
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * UID del cliente de la pista. En algunas ROM (p. ej. Spreadtrum con AA) {@code getClientUid()}
     * falla por reflexión o devuelve valores no fiables; se intenta campo {@code mClientUid}.
     */
    private static int getApcClientUidResolved(AudioPlaybackConfiguration apc) {
        if (apc == null) {
            return -1;
        }
        try {
            Object u = apc.getClass().getMethod("getClientUid").invoke(apc);
            if (u instanceof Integer) {
                int v = (Integer) u;
                if (v >= 0) {
                    return v;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            java.lang.reflect.Field f = apc.getClass().getDeclaredField("mClientUid");
            f.setAccessible(true);
            Object o = f.get(apc);
            if (o instanceof Integer) {
                int v = (Integer) o;
                if (v >= 0) {
                    return v;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * API 31+: paquete creador / {@link AudioAttributes#getPackageName()} (reflexión: stubs de compilación
     * antiguos no exponen el método).
     */
    private String getPlaybackCreatorOrAttrPackage(AudioPlaybackConfiguration apc) {
        if (apc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return null;
        }
        try {
            Object c = apc.getClass().getMethod("getCreatorPackageName").invoke(apc);
            if (c instanceof String && !((String) c).isEmpty()) {
                return (String) c;
            }
        } catch (Throwable ignored) {
        }
        try {
            AudioAttributes attr = apc.getAudioAttributes();
            if (attr != null) {
                Object p = attr.getClass().getMethod("getPackageName").invoke(attr);
                if (p instanceof String && !((String) p).isEmpty()) {
                    return (String) p;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Pista STARTED que no pertenece a esta app. Si el UID no se obtiene (p. ej. -1 en el log),
     * no se asume “externa” salvo que {@link #getPlaybackCreatorOrAttrPackage} indique otro paquete;
     * evita NAV/competes perpetuos fantasma.
     */
    private boolean isPlaybackForeignStarted(AudioPlaybackConfiguration apc) {
        if (apc == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false;
        }
        if (getApcPlayerState(apc) != APC_PLAYER_STATE_STARTED) {
            return false;
        }
        final int myUid = Process.myUid();
        int uid = getApcClientUidResolved(apc);
        if (uid >= 0) {
            return uid != myUid;
        }
        String pkg = getPlaybackCreatorOrAttrPackage(apc);
        if (pkg != null && mContext != null && !pkg.isEmpty()) {
            return !pkg.equals(mContext.getPackageName());
        }
        return false;
    }

    /** Throttle solo para ráfagas de {@code AudioPlaybackCallback} (perfil MEDIO/COMPLETO). */
    private long mLastDevApSnapshotWallMs;

    private String devPackageNamesForUid(int uid) {
        if (mContext == null || uid < 0) {
            return "?";
        }
        try {
            String[] pkgs = mContext.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null && pkgs.length > 0) {
                StringBuilder sb = new StringBuilder();
                int n = Math.min(pkgs.length, 4);
                for (int i = 0; i < n; i++) {
                    if (i > 0) {
                        sb.append('+');
                    }
                    sb.append(pkgs[i]);
                }
                if (pkgs.length > 4) {
                    sb.append("+…");
                }
                return sb.toString();
            }
        } catch (Throwable ignored) {
        }
        return "uid:" + uid;
    }

    private static String devUsageShort(int usage) {
        switch (usage) {
            case AudioAttributes.USAGE_MEDIA:
                return "MEDIA";
            case AudioAttributes.USAGE_GAME:
                return "GAME";
            case AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE:
                return "NAV_GUIDANCE";
            case AudioAttributes.USAGE_ASSISTANCE_SONIFICATION:
                return "SONIFICATION";
            case AudioAttributes.USAGE_VOICE_COMMUNICATION:
                return "VOICE_COMM";
            case AudioAttributes.USAGE_ASSISTANT:
                return "ASSISTANT";
            case AudioAttributes.USAGE_UNKNOWN:
                return "UNKNOWN";
            default:
                return "u" + usage;
        }
    }

    /**
     * Volcado para log a fichero (perfil MEDIO/COMPLETO): reproducciones externas, NAV, foco app.
     * No sustituye logcat de Z-Link; sirve para ver si el framework sigue reportando NAV/SONIF u otros UIDs.
     */
    private void logDevAudioPlaybackSnapshot(String reason) {
        if (mContext == null || mAudioManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        if (!RadioActivityFileLogger.isEnabled(mContext)) {
            return;
        }
        int profile = RadioActivityFileLogger.getProfile(mContext);
        if (profile < RadioActivityFileLogger.PROFILE_MEDIUM) {
            return;
        }
        long wall = System.currentTimeMillis();
        if ("PLAYBACK_EV".equals(reason) && wall - mLastDevApSnapshotWallMs < 350L) {
            return;
        }
        mLastDevApSnapshotWallMs = wall;

        try {
            final int myUid = Process.myUid();
            boolean navExt = hasExternalNavOrSonificationPlaybackFromOtherUid();
            boolean competes = isOtherAudioCompetingForMux();
            boolean music = mAudioManager.isMusicActive();
            StringBuilder ext = new StringBuilder(256);
            java.util.List<AudioPlaybackConfiguration> list = mAudioManager.getActivePlaybackConfigurations();
            for (AudioPlaybackConfiguration apc : list) {
                int st = getApcPlayerState(apc);
                int uid = getApcClientUidResolved(apc);
                if (st != APC_PLAYER_STATE_STARTED || !isPlaybackForeignStarted(apc)) {
                    continue;
                }
                AudioAttributes attr = apc.getAudioAttributes();
                int usage = attr != null ? attr.getUsage() : AudioAttributes.USAGE_UNKNOWN;
                if (ext.length() > 0) {
                    ext.append('|');
                }
                String who = uid >= 0 ? devPackageNamesForUid(uid) : "?";
                String cp = getPlaybackCreatorOrAttrPackage(apc);
                if (cp != null && !cp.isEmpty()) {
                    who = who + "@" + cp;
                }
                ext.append(devUsageShort(usage)).append(':').append(who);
            }
            if (ext.length() == 0) {
                ext.append("(ninguna_STARTED_otro_uid)");
            }
            RadioActivityFileLogger.logMedium(mContext, "APLAY_SUM",
                    "reason=" + reason
                            + " navExt=" + (navExt ? "1" : "0")
                            + " competes=" + (competes ? "1" : "0")
                            + " music=" + (music ? "1" : "0")
                            + " muxAaNavOnly=" + (mMuxSuspendedForAaNavPlaybackOnly ? "1" : "0")
                            + " latchNav=" + (mAaNavGuidanceActiveLatched ? "1" : "0")
                            + " focusHeld=" + (mIsAudioFocusHeld ? "1" : "0")
                            + " radioAct=" + (mIsRadioActive ? "1" : "0")
                            + " ext=" + ext);

            if (profile < RadioActivityFileLogger.PROFILE_FULL) {
                return;
            }
            for (AudioPlaybackConfiguration apc : list) {
                int st = getApcPlayerState(apc);
                int uid = getApcClientUidResolved(apc);
                if (!isPlaybackForeignStarted(apc)) {
                    continue;
                }
                AudioAttributes attr = apc.getAudioAttributes();
                int usage = attr != null ? attr.getUsage() : AudioAttributes.USAGE_UNKNOWN;
                int ct = attr != null ? attr.getContentType() : 0;
                String cp = getPlaybackCreatorOrAttrPackage(apc);
                RadioActivityFileLogger.logFull(mContext, "APLAY_ROW",
                        "state=" + st + " uid=" + uid + " pkg=" + devPackageNamesForUid(uid)
                                + (cp != null ? " creator=" + cp : "")
                                + " usage=" + devUsageShort(usage) + "(" + usage + ") contentType=" + ct);
            }
        } catch (Throwable e) {
            RadioActivityFileLogger.logMedium(mContext, "APLAY_SUM", "reason=" + reason + " err=" + e.getMessage());
        }
    }

    /**
     * Spotify suele marcar {@link AudioManager#isMusicActive()}; la voz de Maps por Android Auto
     * muchas veces usa {@link AudioAttributes#USAGE_ASSISTANCE_NAVIGATION_GUIDANCE} y no activa
     * “music active” — hay que mirar también {@link AudioManager#getActivePlaybackConfigurations()}.
     */
    private boolean isOtherAudioCompetingForMux() {
        try {
            if (mAudioManager != null && mAudioManager.isMusicActive()) {
                return true;
            }
            // API 29+: voz de Maps / proyección suele usar USAGE_ASSISTANCE_NAVIGATION_GUIDANCE sin isMusicActive().
            // Reflexión: algunos entornos de compilación no exponen getPlayerState/getClientUid en stubs.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && mAudioManager != null) {
                for (AudioPlaybackConfiguration apc : mAudioManager.getActivePlaybackConfigurations()) {
                    if (!isPlaybackForeignStarted(apc)) {
                        continue;
                    }
                    AudioAttributes attr = apc.getAudioAttributes();
                    if (attr == null) {
                        continue;
                    }
                    int usage = attr.getUsage();
                    if (usage == AudioAttributes.USAGE_MEDIA
                            || usage == AudioAttributes.USAGE_GAME
                            || usage == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
                            || usage == AudioAttributes.USAGE_ASSISTANCE_SONIFICATION
                            || usage == AudioAttributes.USAGE_VOICE_COMMUNICATION
                            || usage == AudioAttributes.USAGE_ASSISTANT) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Guía / avisos por Android Auto sin pasar por {@link OnAudioFocusChangeListener}: el stack suele
     * exponer {@code USAGE_ASSISTANCE_NAVIGATION_GUIDANCE} (o SONIFICATION) en {@link AudioPlaybackConfiguration}.
     * No incluimos {@link AudioAttributes#USAGE_MEDIA} aquí: Spotify ya dispara LOSS (-1) vía foco.
     */
    private boolean hasExternalNavOrSonificationPlaybackFromOtherUid() {
        if (mAudioManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false;
        }
        try {
            for (AudioPlaybackConfiguration apc : mAudioManager.getActivePlaybackConfigurations()) {
                if (!isPlaybackForeignStarted(apc)) {
                    continue;
                }
                AudioAttributes attr = apc.getAudioAttributes();
                if (attr == null) {
                    continue;
                }
                int u = attr.getUsage();
                if (u == AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
                        || u == AudioAttributes.USAGE_ASSISTANCE_SONIFICATION) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private AudioManager.AudioPlaybackCallback mPlaybackConfigCallback;
    private boolean mPlaybackCallbackRegistered;
    private long mLastPlaybackCbMuxUptimeMs;
    /** True si cedimos mux solo vía {@link #handlePlaybackConfigChangedForAaNavMux} (sin GAIN de AudioFocus). */
    private boolean mMuxSuspendedForAaNavPlaybackOnly;
    private long mAaNavMuxSuspendUptimeMs;
    /**
     * Tras un gap real de guía ({@code !navPlaying}) o tras recover, false → el próximo NAV cuenta como nuevo burst.
     * Si el recover es forzado con “fantasma” NAV en el framework, queda true hasta {@code !navPlaying}.
     */
    private boolean mAaNavGuidanceActiveLatched;
    /** Tras recover: no volver a suspendFm al instante (fantasma NAV / mismo callback). */
    private long mAaNavPostRecoverIgnoreSuspendUntilUptimeMs;
    private Runnable mRecoverAfterAaNavPlaybackRunnable;

    private void ensurePlaybackConfigCallbackRegistered() {
        // getActivePlaybackConfigurations() es API 28; sin P el callback no tendría datos útiles.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || mAudioManager == null) {
            return;
        }
        if (mPlaybackCallbackRegistered) {
            return;
        }
        try {
            if (mPlaybackConfigCallback == null) {
                mPlaybackConfigCallback = new AudioManager.AudioPlaybackCallback() {
                    @Override
                    public void onPlaybackConfigChanged(java.util.List<AudioPlaybackConfiguration> configs) {
                        handlePlaybackConfigChangedForAaNavMux();
                    }
                };
            }
            mAudioManager.registerAudioPlaybackCallback(
                    mPlaybackConfigCallback, new Handler(Looper.getMainLooper()));
            mPlaybackCallbackRegistered = true;
            Log.i(TAG, "registerAudioPlaybackCallback: detección NAV/AA sin onAudioFocusChange");
        } catch (Throwable e) {
            Log.w(TAG, "registerAudioPlaybackCallback falló", e);
        }
    }

    private void unregisterPlaybackConfigCallback() {
        if (!mPlaybackCallbackRegistered || mAudioManager == null || mPlaybackConfigCallback == null) {
            return;
        }
        try {
            mAudioManager.unregisterAudioPlaybackCallback(mPlaybackConfigCallback);
        } catch (Throwable e) {
            Log.w(TAG, "unregisterAudioPlaybackCallback falló", e);
        } finally {
            mPlaybackCallbackRegistered = false;
        }
        cancelRecoverAfterAaNavPlayback();
    }

    private void cancelRecoverAfterAaNavPlayback() {
        try {
            if (mRecoverAfterAaNavPlaybackRunnable != null) {
                mAudioRecoveryHandler.removeCallbacks(mRecoverAfterAaNavPlaybackRunnable);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Tras la guía a menudo no hay {@code onPlaybackConfigChanged} con lista limpia ni {@code AUDIOFOCUS_GAIN}.
     * Sondeo en bucle mientras {@link #mMuxSuspendedForAaNavPlaybackOnly}: si sigue NAV/sonificación, reprogramar;
     * si ya no, recuperar FM (sin usar {@link #isOtherAudioCompetingForMux()} — AA deja sesiones MEDIA fantasma).
     */
    private void scheduleAaNavMuxRecoverPoll() {
        if (!mMuxSuspendedForAaNavPlaybackOnly) {
            return;
        }
        if (mRecoverAfterAaNavPlaybackRunnable == null) {
            mRecoverAfterAaNavPlaybackRunnable = new Runnable() {
                @Override
                public void run() {
                    if (!mMuxSuspendedForAaNavPlaybackOnly) {
                        return;
                    }
                    if (mIsOnlineStreamingActive) {
                        mAudioRecoveryHandler.postDelayed(this, 500L);
                        return;
                    }
                    if (!mUserWantsFmAudio) {
                        mMuxSuspendedForAaNavPlaybackOnly = false;
                        mAaNavMuxSuspendUptimeMs = 0L;
                        mAaNavGuidanceActiveLatched = false;
                        return;
                    }
                    if (mFmYieldedToOtherApp) {
                        // Otra app se quedó el audio: no devolver la FM sola
                        mMuxSuspendedForAaNavPlaybackOnly = false;
                        mAaNavMuxSuspendUptimeMs = 0L;
                        mAaNavGuidanceActiveLatched = false;
                        return;
                    }
                    boolean forcedStaleRecover = false;
                    if (hasExternalNavOrSonificationPlaybackFromOtherUid()) {
                        long now = android.os.SystemClock.uptimeMillis();
                        if (mAaNavMuxSuspendUptimeMs > 0L
                                && now - mAaNavMuxSuspendUptimeMs > 20000L) {
                            RadioActivityFileLogger.logBasic(mContext, "PLAYBACK_CB",
                                    "NAV usage stale (>20s) → forcing FM recover");
                            forcedStaleRecover = true;
                        } else {
                            mAudioRecoveryHandler.postDelayed(this, 500L);
                            return;
                        }
                    }
                    mMuxSuspendedForAaNavPlaybackOnly = false;
                    mAaNavMuxSuspendUptimeMs = 0L;
                    mPausedByTransientLossOfFocus = false;
                    mIsTransientFocusLoss = false;
                    logDevAudioPlaybackSnapshot("RECOVER_PRE");
                    try {
                        requestAudioFocus(false);
                        startFmAudioSequence(/*fast*/ true);
                        setMute(false);
                        mIsRadioActive = true;
                    } catch (Throwable e) {
                        Log.w(TAG, "recover after AA NAV playback", e);
                        try {
                            enforceAudioChannelRecovery();
                        } catch (Throwable ignored) {}
                    }
                    logDevAudioPlaybackSnapshot("RECOVER_POST");
                    long nowRecover = android.os.SystemClock.uptimeMillis();
                    boolean ghostNav = hasExternalNavOrSonificationPlaybackFromOtherUid();
                    if (forcedStaleRecover) {
                        // El UID sigue marcando NAV STARTED: no bloquear el siguiente aviso con el latch “fantasma”.
                        mAaNavGuidanceActiveLatched = false;
                        mAaNavPostRecoverIgnoreSuspendUntilUptimeMs = nowRecover + 1200L;
                    } else {
                        mAaNavGuidanceActiveLatched = ghostNav;
                        mAaNavPostRecoverIgnoreSuspendUntilUptimeMs = nowRecover + (ghostNav ? 2500L : 600L);
                    }
                    RadioActivityFileLogger.logBasic(mContext, "PLAYBACK_CB", "NAV ended → recover FM");
                }
            };
        }
        mAudioRecoveryHandler.removeCallbacks(mRecoverAfterAaNavPlaybackRunnable);
        mAudioRecoveryHandler.postDelayed(mRecoverAfterAaNavPlaybackRunnable, 500L);
    }

    /**
     * Android Auto + Maps: a veces no hay {@code onAudioFocusChange}; cedemos mux al detectar reproducción
     * de guía/sonificación en otro UID. Throttle para no martillar el MCU.
     */
    private void handlePlaybackConfigChangedForAaNavMux() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || mAudioManager == null || mContext == null) {
            return;
        }
        logDevAudioPlaybackSnapshot("PLAYBACK_EV");
        if (mIsOnlineStreamingActive) {
            return;
        }

        boolean navPlaying = hasExternalNavOrSonificationPlaybackFromOtherUid();
        if (!navPlaying) {
            mAaNavGuidanceActiveLatched = false;
            scheduleAaNavMuxRecoverPoll();
            return;
        }

        if (!mUserWantsFmAudio && !mIsRadioActive) {
            return;
        }
        // Tras recover forzado el framework puede seguir reportando NAV: no re-suspend hasta gap !navPlaying.
        if (mAaNavGuidanceActiveLatched && !mMuxSuspendedForAaNavPlaybackOnly) {
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (now < mAaNavPostRecoverIgnoreSuspendUntilUptimeMs) {
            if (mMuxSuspendedForAaNavPlaybackOnly) {
                scheduleAaNavMuxRecoverPoll();
            }
            return;
        }
        boolean newGuidanceBurst = !mAaNavGuidanceActiveLatched;
        if (!newGuidanceBurst) {
            if (mMuxSuspendedForAaNavPlaybackOnly) {
                scheduleAaNavMuxRecoverPoll();
            }
            return;
        }
        mLastPlaybackCbMuxUptimeMs = now;
        mAaNavGuidanceActiveLatched = true;
        try {
            mMuxSuspendedForAaNavPlaybackOnly = true;
            mAaNavMuxSuspendUptimeMs = now;
            mIsTransientFocusLoss = true;
            mIsInCall = false;
            mWasRadioActiveBeforeFocusLoss = mIsRadioActive;
            mPausedByTransientLossOfFocus = true;
            RadioActivityFileLogger.logBasic(mContext, "PLAYBACK_CB",
                    "NAV/GUIDANCE externo → suspendFm (sin onAudioFocusChange)");
            suspendFmForTransientFocusLoss();
            scheduleAaNavMuxRecoverPoll();
        } catch (Throwable e) {
            Log.w(TAG, "handlePlaybackConfigChangedForAaNavMux", e);
        }
    }
    
    // OEM fix: recuperar audio sin depender de recreación de layout.
    // En K706 el sistema puede forzar MUTE_EQ + SetChannel(4) tras un LOSS.
    // La app debe reintentar recuperar canal FM si el usuario "quiere FM".
    private boolean mUserWantsFmAudio = false;
    /** El usuario ha silenciado la radio (botón de mute de la app). */
    private volatile boolean mUserMuted = false;
    // Llamadas: ¿sonaba la FM antes de la llamada? Se captura una sola vez por llamada.
    private volatile boolean mFmWasOnBeforeCall = false;
    private volatile boolean mCallCaptured = false;
    /** Quién abrió la llamada actual: "TELEFONIA" (listener) o "MODO_AUDIO" (vigilante). */
    private volatile String mCallOrigin = null;
    /** Otra app se quedó el audio (AUDIOFOCUS_LOSS permanente): la FM no vuelve sola hasta acción del usuario. */
    private volatile boolean mFmYieldedToOtherApp = false;
    /** Para no inundar el log del heartbeat: un aviso por cesión. */
    private volatile boolean mFmYieldBlockLogged = false;
    /** Tras perder el foco por voz/llamada, la FM no vuelve sola hasta que Android lo devuelve. */
    private final K706VoiceHoldPolicy mVoiceHold = new K706VoiceHoldPolicy();
    /** Un aviso de log por cada onVoiceLoss. */
    private volatile boolean mVoiceHoldLogged = false;
    private final K706CallModeTracker mCallModeTracker = new K706CallModeTracker();
    private boolean mCallModeWatching = false;
    private static final long CALL_MODE_POLL_MS = 500L;
    private final Runnable mCallModeWatchRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mCallModeWatching) return;
            if (mClosed || mAudioManager == null) {
                mCallModeWatching = false;
                return;
            }
            final int mode = mAudioManager.getMode();
            final int ev = mCallModeTracker.onSample(mode, android.os.SystemClock.uptimeMillis());
            if (ev == K706CallModeTracker.EVENT_CALL_START) {
                if (!mCallCaptured) {
                    onCallStarted("MODO_AUDIO", mode);
                }
            } else if (ev == K706CallModeTracker.EVENT_CALL_END) {
                // Si la abrió la telefonía, la cierra el listener
                if ("MODO_AUDIO".equals(mCallOrigin)) {
                    onCallEnded("MODO_AUDIO");
                }
            }
            if (!mCallModeTracker.shouldKeepWatching(android.os.SystemClock.uptimeMillis())) {
                mCallModeWatching = false;
                if (!mCallModeTracker.hasCallStarted()) {
                    RadioActivityFileLogger.logBasic(mContext, "K706_CALL", "fin vigilancia sin llamada");
                }
                return;
            }
            mAudioRecoveryHandler.postDelayed(this, CALL_MODE_POLL_MS);
        }
    };

    /** Vigila el modo de audio (hilo principal) para detectar llamadas sin SIM (Bluetooth). */
    private void startCallModeWatch(final String motivo) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mAudioRecoveryHandler.post(() -> startCallModeWatch(motivo));
            return;
        }
        if (mClosed || mAudioManager == null || mCallModeWatching) return;
        mCallModeWatching = true;
        mCallModeTracker.startWatch(android.os.SystemClock.uptimeMillis());
        RadioActivityFileLogger.logBasic(mContext, "K706_CALL",
                "vigilando modo de audio (" + motivo + ") modo=" + mAudioManager.getMode());
        mAudioRecoveryHandler.removeCallbacks(mCallModeWatchRunnable);
        mAudioRecoveryHandler.postDelayed(mCallModeWatchRunnable, CALL_MODE_POLL_MS);
    }

    private void stopCallModeWatch() {
        mCallModeWatching = false;
        mAudioRecoveryHandler.removeCallbacks(mCallModeWatchRunnable);
        mCallModeTracker.reset();
    }
    private volatile boolean mFmOnAtLastFocusLoss = false;
    private volatile long mLastFocusLossUptimeMs = 0L;

    /** La FM está sonando de verdad ahora mismo (activa, sin mute de usuario y sin streaming). */
    private boolean isFmAudibleNow() {
        return mIsRadioActive && !mUserMuted && !mIsOnlineStreamingActive;
    }
    /**
     * Indicador legado / diagnóstico (TICK). La agresividad real la frenan {@code isMusicActive()},
     * {@link #isOtherAudioCompetingForMux()} y canal 4 + media en {@link #checkAndRecoverAudio()}.
     */
    private boolean mAllowImplicitFmRecoverFromPoll = true;
    /** Antispam para recuperación implícita vía {@link #getCurrentFreq()} / {@link #checkAndRecoverAudio()}. */
    private long mLastImplicitFmRecoverUptimeMs = 0L;
    private static final long IMPLICIT_FM_RECOVER_MIN_INTERVAL_MS = 1500L;
    private final android.os.Handler mAudioRecoveryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int mAutoRecoveryAttempts = 0;
    private final Runnable mAutoRecoveryRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mUserWantsFmAudio) return;
            if (mIsOnlineStreamingActive) return;
            if (mIsInCall) return;
            // Llamada/voz con el foco: no reintentar; al soltarlo, GAIN recupera la FM
            if (!mVoiceHold.canImplicitRecover()) return;
            
            // Si ya estamos activos, no martilleamos el MCU.
            if (mIsRadioActive) return;
            
            // Backoff simple: 1.5s, 3s, 6s, 10s (máx 4 intentos)
            if (mAutoRecoveryAttempts >= 4) return;
            mAutoRecoveryAttempts++;
            long delayMs;
            switch (mAutoRecoveryAttempts) {
                case 1: delayMs = 1500L; break;
                case 2: delayMs = 3000L; break;
                case 3: delayMs = 6000L; break;
                default: delayMs = 10000L; break;
            }
            
            try {
                // En algunas ROMs (Android Auto / Zlink) el callback de GAIN puede no llegar.
                // Recuperación proactiva: intentar pedir AudioFocus; si no se concede, reintentar con backoff.
                if (!mIsAudioFocusHeld) {
                    try {
                        requestAudioFocus(false);
                    } catch (Exception ignored) {}
                    if (!mIsAudioFocusHeld) {
                        Log.d(TAG, "OEM AutoRecovery: sin AudioFocus todavía (reintentando más tarde)");
                        // Programar siguiente intento (sin tocar MCU mientras no tengamos el foco)
                        if (mAutoRecoveryAttempts < 4) {
                            mAudioRecoveryHandler.postDelayed(this, delayMs);
                        }
                        return;
                    }
                }

                Log.d(TAG, "OEM AutoRecovery: intento " + mAutoRecoveryAttempts + " (recuperando canal FM)");
                // Forza SetChannel(2) + setAudioParams(true) + setMute(false) internamente
                enforceAudioChannelRecovery();
                try { setMute(false); } catch (Exception ignored) {}
                mIsRadioActive = true;
            } catch (Exception e) {
                Log.w(TAG, "OEM AutoRecovery falló (intento " + mAutoRecoveryAttempts + ")", e);
            }
            
            // Programar siguiente intento por si el sistema nos vuelve a tumbar (máximo 4 intentos total)
            if (mAutoRecoveryAttempts < 4) {
                mAudioRecoveryHandler.postDelayed(this, delayMs);
            }
        }
    };
    
    // V13.1: Estabilización de Dial / Debouncing
    private long mLastFreqUpdateTime = 0;
    private int mPendingFreq = -1;
    private final android.os.Handler mFreqHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mFreqDebounceRunnable = () -> {
        if (mPendingFreq != -1) {
            updateFrequencyDelayed(mPendingFreq);
            mPendingFreq = -1;
        }
    };

    /** Requiere {@link Manifest.permission#READ_PHONE_STATE} concedido en Android 6+. */
    private android.telephony.PhoneStateListener mPhoneStateListener;
    private volatile boolean mPhoneListenerRegistered;
    private android.telephony.TelephonyManager mTelephonyManager;

    // Broadcom fallback binding: evitar fugas si se llega a hacer bind.
    private ServiceConnection mBroadcomFmReceiverConnection;
    private boolean mBroadcomFmReceiverBound;

    /** Para {@link com.example.openradiofm.utils.RadioActivityFileLogger} TICK sin depender de la Activity al frente. */
    private static java.lang.ref.WeakReference<K706RadioManager> sWeakRadioManagerDiag;

    public K706RadioManager(Context context) {
        this.mContext = context;
        mAudioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        mAudioFocusChangeListener = new OnAudioFocusChangeListener() {
            @Override
            public void onAudioFocusChange(int focusChange) {
                Log.d(TAG, "onAudioFocusChange: " + focusChange);
                persistLastFrameworkFocusChange(focusChange);
                if (!mIsInCall && (focusChange == AudioManager.AUDIOFOCUS_LOSS
                        || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                        || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)) {
                    final long nowLoss = android.os.SystemClock.uptimeMillis();
                    // Dos pérdidas seguidas (DUCK + TRANSIENT): la segunda no debe borrar que la FM sonaba
                    final boolean burst = mFmOnAtLastFocusLoss && (nowLoss - mLastFocusLossUptimeMs) < 3000L;
                    mFmOnAtLastFocusLoss = burst || isFmAudibleNow();
                    mLastFocusLossUptimeMs = nowLoss;
                }
                switch (focusChange) {
                    case AudioManager.AUDIOFOCUS_LOSS:
                        Log.d(TAG, "--->>onAudioFocusChange()  ----AUDIOFOCUS_LOSS----");
                        startCallModeWatch("LOSS");
                        broadcastOemFocus(EVENT_LOSS);
                        if (mIsOnlineStreamingActive) {
                            Log.d(TAG, "onAudioFocusChange(LOSS): Ignorando mute porque el Streaming Online está activo");
                            break;
                        }
                        // K706 OEM FIX (V18.5): Solo ignorar LOSS si es extremadamente reciente tras pedir foco (ventana de 2.5s)
                        // y el usuario quiere FM. Esto evita que la app "muera" al arrancar en algunos firmwares chinos,
                        // pero permite que Spotify/Música tomen el control después.
                        if (mUserWantsFmAudio && android.os.SystemClock.uptimeMillis() < mIgnoreFocusLossUntilUptimeMs
                                && !isOtherAudioCompetingForMux()) {
                            Log.d(TAG, "AUDIOFOCUS_LOSS (Glitch Protect): mUserWantsFmAudio=true -> manteniendo FM, forzando recovery");
                            mAllowImplicitFmRecoverFromPoll = true;
                            mIsRadioActive = true;
                            mWasRadioActiveBeforeFocusLoss = true;
                            mAudioRecoveryHandler.removeCallbacks(mAutoRecoveryRunnable);
                            mAutoRecoveryAttempts = 0;
                            mAudioRecoveryHandler.postDelayed(mAutoRecoveryRunnable, 500L);
                            break;
                        }
                        // Ignorar pérdidas inmediatas tras pedir foco si todavía no estábamos activos
                        if (android.os.SystemClock.uptimeMillis() < mIgnoreFocusLossUntilUptimeMs && !mIsRadioActive) {
                            Log.d(TAG, "onAudioFocusChange(LOSS): Ignorado (startup/espurio). mIsRadioActive=false");
                            break;
                        }
                        // Otra app se queda el audio: la FM no vuelve sola hasta que el usuario lo pida
                        mFmYieldedToOtherApp = true;
                        mFmYieldBlockLogged = false;
                        RadioActivityFileLogger.logBasic(mContext, "K706_CHAN",
                                "foco perdido para otra app: la FM no vuelve sola");
                        try {
                            // Secuencia de salida segura
                            mWasRadioActiveBeforeFocusLoss = mIsRadioActive;
                            // Antes del MCU: getCurrentFreq() corre en otro hilo Binder; si mIsAudioFocusHeld
                            // sigue true unos ms, checkAndRecoverAudio() forzaba SetChannel(2) y tapaba AA/Spotify.
                            mIsAudioFocusHeld = false;
                            mAllowImplicitFmRecoverFromPoll = false;
                            mIsRadioActive = false; // Detener Heartbeat inmediatamente
                            // Solo silenciar si realmente estaba sonando/activo
                            if (mWasRadioActiveBeforeFocusLoss) {
                                setMute(true);
                            } else {
                                Log.d(TAG, "AUDIOFOCUS_LOSS: Skip setMute(true) (radio no activa)");
                            }
                            if (mSetChannel != null && mMcuManager != null) {
                                mSetChannel.invoke(mMcuManager, (byte) 4); // Devolver contexto
                            }
                            setAudioParams(false); // Apagar flag radio
                            
                            // V18.4: ¡IMPORTANTE! Desmutear para que la nueva app que tomó el foco (Spotify/YouTube) se oiga.
                            setMute(false);
                        } catch (Exception e) {
                            Log.e(TAG, "Error on AUDIOFOCUS_LOSS", e);
                        }
                        // OEM parity: LOSS es “permanente” → no autorecuperar inmediata (a diferencia de TRANSIENT).
                        mPausedByTransientLossOfFocus = false;
                        mMutedByDuck = false;
                        // No abandonamos AudioFocus aquí para permitir que el sistema nos notifique GAIN;
                        // mIsAudioFocusHeld / mAllowImplicitFmRecoverFromPoll ya false al inicio del try.
                        mAudioRecoveryHandler.removeCallbacks(mAutoRecoveryRunnable);
                        mAutoRecoveryAttempts = 0;
                        break;
                    case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                    case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                        Log.d(TAG, "--->>onAudioFocusChange()  ----AUDIOFOCUS_LOSS_TRANSIENT (" + focusChange + ")----");
                        startCallModeWatch("LOSS_T");
                        // OEM parity: distinguir DUCK (-3) de TRANSIENT (-2).
                        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                            // DUCK: mute OEM; además abandon si aún creíamos tener foco (Zlink/Maps a veces solo mandan -3).
                            try {
                                mMutedByDuck = true;
                                setMute(true);
                            } catch (Exception e) {
                                Log.w(TAG, "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: setMute(true) falló", e);
                            }
                            try {
                                abandonAudioFocus();
                            } catch (Exception e) {
                                Log.w(TAG, "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: abandonAudioFocus falló", e);
                            }
                            mIsAudioFocusHeld = false;
                            broadcastOemFocus(EVENT_LOSS_TRANSIENT);
                            break;
                        }

                        broadcastOemFocus(EVENT_LOSS_TRANSIENT);
                        if (mIsOnlineStreamingActive) {
                            Log.d(TAG, "onAudioFocusChange(LOSS_T): Ignorando mute porque el Streaming Online está activo");
                            break;
                        }
                        // Maps / TTS de navegación suele NO marcar isMusicActive(); el “Glitch Protect” aquí
                        // devolvía la FM y tapaba la voz. Solo ignoramos transitorios de arranque si aún no hay radio activa.
                        if (android.os.SystemClock.uptimeMillis() < mIgnoreFocusLossUntilUptimeMs && !mIsRadioActive) {
                            Log.d(TAG, "onAudioFocusChange(LOSS_T): Ignorado (startup/espurio). mIsRadioActive=false");
                            break;
                        }
                        // V17.0: Música/NAV por APLAY vs llamada GSM vs sesión de voz AA (sin IDLE telefónico).
                        // AA a menudo imita llamada en LOSS_T; si marcamos mIsInCall sin GSM, el heartbeat y
                        // AutoRecovery no recuperan FM al terminar la indicación (mIsInCall bloqueaba).
                        final String lossTBranch;
                        final int lossTAudioMode = mAudioManager.getMode();
                        if (K706CallModeTracker.isCallMode(lossTAudioMode)) {
                            // Llamada por Bluetooth (sin SIM): el modo de audio del sistema es de llamada
                            mIsInCall = true;
                            mIsTransientFocusLoss = false;
                            lossTBranch = "CALL_AUDIO_MODE";
                        } else if (mAudioManager.isMusicActive() || isOtherAudioCompetingForMux()) {
                            mIsTransientFocusLoss = true;
                            mIsInCall = false;
                            lossTBranch = "TRANSIENT_MEDIA";
                        } else if (isRealTelephonyCallActive()) {
                            mIsInCall = true;
                            mIsTransientFocusLoss = false;
                            lossTBranch = "TELEPHONY_GSM";
                        } else {
                            mIsTransientFocusLoss = true;
                            mIsInCall = false;
                            lossTBranch = "VOICE_SESSION_AA_OR_TTS";
                        }
                        String lossTExtra = "";
                        if ("TRANSIENT_MEDIA".equals(lossTBranch)) {
                            // Música: comportamiento antiguo. Soltar registro de foco mientras el flag sigue true.
                            try {
                                abandonAudioFocus();
                            } catch (Exception e) {
                                Log.w(TAG, "LOSS_T: abandonAudioFocus falló", e);
                            }
                        } else {
                            // Llamada/voz: NO abandonar el foco, así Android nos manda GAIN cuando lo suelten
                            final long nowVoice = android.os.SystemClock.uptimeMillis();
                            mVoiceHold.onVoiceLoss(nowVoice);
                            mVoiceHoldLogged = false;
                            lossTExtra = " espera=hasta GAIN";
                        }
                        mIsAudioFocusHeld = false;
                        RadioActivityFileLogger.logMedium(mContext, "LOSS_T",
                                lossTBranch + " modoAudio=" + lossTAudioMode + lossTExtra);

                        try {
                            mWasRadioActiveBeforeFocusLoss = mIsRadioActive;
                            // OEM parity: powerDown temporal (cede canal a Android)
                            mPausedByTransientLossOfFocus = (mWasRadioActiveBeforeFocusLoss || mUserWantsFmAudio);
                            suspendFmForTransientFocusLoss();
                        } catch (Exception e) {
                            Log.e(TAG, "Error on AUDIOFOCUS_LOSS_TRANSIENT", e);
                        }
                        break;
                    case AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK:
                        // OEM parity (FmService$2): ante MAY_DUCK la radio OEM solo vuelve a pedir foco GAIN.
                        // Sin este case el evento +3 quedaba sin manejar (Maps/Zlink en algunas ROMs).
                        Log.d(TAG, "--->>onAudioFocusChange()  ----AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK----");
                        try {
                            requestAudioFocus(false);
                        } catch (Exception e) {
                            Log.w(TAG, "AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK: requestAudioFocus falló", e);
                        }
                        break;
                    case AudioManager.AUDIOFOCUS_GAIN:
                        Log.d(TAG, "--->>onAudioFocusChange()  ----AUDIOFOCUS_GAIN----");
                        mAllowImplicitFmRecoverFromPoll = true;
                        mFmYieldedToOtherApp = false;
                        mFmYieldBlockLogged = false;
                        mVoiceHold.reset();
                        cancelRecoverAfterAaNavPlayback();
                        mMuxSuspendedForAaNavPlaybackOnly = false;
                        mAaNavMuxSuspendUptimeMs = 0L;
                        mAaNavGuidanceActiveLatched = false;
                        mAaNavPostRecoverIgnoreSuspendUntilUptimeMs = 0L;
                        broadcastOemFocus(EVENT_GAIN);
                        mIsAudioFocusHeld = true;
                        mIsInCall = false;
                        mIsTransientFocusLoss = false;
                        // Rehabilitar heartbeat solo si veníamos de una radio activa
                        if (mWasRadioActiveBeforeFocusLoss) {
                            mIsRadioActive = true;
                            mWasRadioActiveBeforeFocusLoss = false;
                        }
                        // Al recuperar foco, cancelamos backoff y forzamos recuperación inmediata.
                        mAudioRecoveryHandler.removeCallbacks(mAutoRecoveryRunnable);
                        mAutoRecoveryAttempts = 0;
                        // OEM parity: si veníamos de DUCK, solo desmutear.
                        if (mMutedByDuck) {
                            mMutedByDuck = false;
                            try { setMute(false); } catch (Exception ignored) {}
                            try {
                                requestAudioFocus(false);
                            } catch (Exception e) {
                                Log.w(TAG, "AUDIOFOCUS_GAIN tras DUCK: requestAudioFocus falló", e);
                            }
                            break;
                        }

                        // OEM parity: si veníamos de TRANSIENT, “powerUp” + unmute.
                        if (mPausedByTransientLossOfFocus && mUserWantsFmAudio && !mIsOnlineStreamingActive) {
                            mPausedByTransientLossOfFocus = false;
                            try {
                                // Recuperación rápida: evitar sleep dentro de la secuencia.
                                startFmAudioSequence(/*fast*/ true);
                            } catch (Exception e) {
                                Log.w(TAG, "AUDIOFOCUS_GAIN: startFmAudioSequence(fast) falló, fallback enforceAudioChannelRecovery()", e);
                                enforceAudioChannelRecovery();
                            }
                            try { setMute(false); } catch (Exception ignored) {}
                            break;
                        }

                        // Sin FM previa (p. ej. foco pedido solo para los mandos) no hay nada que recuperar:
                        // antes, al colgar una llamada por Bluetooth, la FM arrancaba aunque estuviera parada.
                        if (!mUserWantsFmAudio && !mIsRadioActive) {
                            RadioActivityFileLogger.logBasic(mContext, "K706_CHAN", "GAIN sin FM previa: no se recupera");
                            break;
                        }
                        // Fallback: recuperación inmediata de canal (BT/edge cases)
                        enforceAudioChannelRecovery();
                        break;
                }
            }
        };
        initMcuConnection();

        // V11.5 + runtime: READ_PHONE_STATE — ver registerPhoneStateListenerIfPermitted()
        registerPhoneStateListenerIfPermitted();
        ensurePlaybackConfigCallbackRegistered();
        sWeakRadioManagerDiag = new java.lang.ref.WeakReference<>(this);
    }

    /** @see #sWeakRadioManagerDiag */
    public static K706RadioManager peekWeakRadioManagerForDevLog() {
        java.lang.ref.WeakReference<K706RadioManager> w = sWeakRadioManagerDiag;
        return w != null ? w.get() : null;
    }

    /** Una línea compacta para el heartbeat de log a fichero (AA sin logcat). */
    public String buildDevFileLogTickLine() {
        StringBuilder sb = new StringBuilder(200);
        try {
            sb.append("focus=").append(mIsAudioFocusHeld);
            sb.append(" inCall=").append(mIsInCall);
            sb.append(" transFL=").append(mIsTransientFocusLoss);
            sb.append(" duck=").append(mMutedByDuck);
            sb.append(" pauseT=").append(mPausedByTransientLossOfFocus);
            sb.append(" radio=").append(mIsRadioActive);
            sb.append(" wantFm=").append(mUserWantsFmAudio);
            sb.append(" yielded=").append(mFmYieldedToOtherApp);
            sb.append(" hold=").append(mVoiceHold.heldMs(android.os.SystemClock.uptimeMillis()));
            sb.append(" muxAa=").append(mMuxSuspendedForAaNavPlaybackOnly);
            sb.append(" implRec=").append(mAllowImplicitFmRecoverFromPoll);
            sb.append(" stream=").append(mIsOnlineStreamingActive);
            if (mAudioManager != null) {
                sb.append(" music=").append(mAudioManager.isMusicActive());
            }
            if (mGetChannel != null && mMcuManager != null) {
                try {
                    Object ch = mGetChannel.invoke(mMcuManager);
                    sb.append(" mcuCh=").append(ch);
                } catch (Throwable ignored) {
                    sb.append(" mcuCh=?");
                }
            }
        } catch (Throwable t) {
            sb.append(" tickErr=").append(t.getMessage());
        }
        return sb.toString();
    }

    /**
     * Solo llamada telefónica real (GSM/VoLTE). Las indicaciones por Android Auto suelen generar
     * {@link AudioManager#AUDIOFOCUS_LOSS_TRANSIENT} “tipo llamada” pero {@link TelephonyManager#getCallState()}
     * sigue en IDLE: no deben bloquear recuperación vía {@link #mIsTransientFocusLoss} / heartbeat.
     */
    private boolean isRealTelephonyCallActive() {
        if (mContext == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(mContext, Manifest.permission.READ_PHONE_STATE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        try {
            if (mTelephonyManager == null) {
                mTelephonyManager =
                        (android.telephony.TelephonyManager) mContext.getSystemService(Context.TELEPHONY_SERVICE);
            }
            if (mTelephonyManager == null) {
                return false;
            }
            int s = mTelephonyManager.getCallState();
            return s == android.telephony.TelephonyManager.CALL_STATE_RINGING
                    || s == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Silencia FM durante llamadas y restaura al colgar. Requiere permiso en Android 6+.
     * Llamar de nuevo tras {@link android.app.Activity#onRequestPermissionsResult} si se concede.
     */
    public void registerPhoneStateListenerIfPermitted() {
        if (mContext == null) return;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(mContext, Manifest.permission.READ_PHONE_STATE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "READ_PHONE_STATE no concedido: concede permiso para silenciar FM en llamadas");
                return;
            }
        }
        if (mPhoneListenerRegistered) return;
        try {
            if (mTelephonyManager == null) {
                mTelephonyManager =
                        (android.telephony.TelephonyManager) mContext.getSystemService(Context.TELEPHONY_SERVICE);
            }
            if (mTelephonyManager == null) return;

            if (mPhoneStateListener == null) {
                mPhoneStateListener = new android.telephony.PhoneStateListener() {
                    @Override
                    public void onCallStateChanged(int state, String phoneNumber) {
                        switch (state) {
                            case android.telephony.TelephonyManager.CALL_STATE_RINGING:
                            case android.telephony.TelephonyManager.CALL_STATE_OFFHOOK:
                                onCallStarted("TELEFONIA", state);
                                break;
                            case android.telephony.TelephonyManager.CALL_STATE_IDLE:
                                onCallEnded("TELEFONIA");
                                break;
                            default:
                                break;
                        }
                    }
                };
            }
            mTelephonyManager.listen(mPhoneStateListener, android.telephony.PhoneStateListener.LISTEN_CALL_STATE);
            mPhoneListenerRegistered = true;
            Log.d(TAG, "PhoneStateListener registrado (silencio FM en llamadas)");
        } catch (Exception e) {
            Log.e(TAG, "registerPhoneStateListenerIfPermitted", e);
        }
    }

    /** Inicio de llamada (listener de telefonía o vigilante del modo de audio). Siempre en el hilo principal. */
    private void onCallStarted(final String origen, final int state) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mAudioRecoveryHandler.post(() -> onCallStarted(origen, state));
            return;
        }
        // Captura única por llamada (el foco puede haber puesto ya mIsInCall)
        if (!mCallCaptured) {
            mCallCaptured = true;
            mCallOrigin = origen;
            boolean recentLoss = mFmOnAtLastFocusLoss
                    && (android.os.SystemClock.uptimeMillis() - mLastFocusLossUptimeMs) < 3000L;
            mFmWasOnBeforeCall = !mIsOnlineStreamingActive && !mFmYieldedToOtherApp
                    && (isFmAudibleNow() || recentLoss);
            RadioActivityFileLogger.logBasic(mContext, "K706_CALL",
                    "inicio state=" + state + " fmAudible=" + isFmAudibleNow()
                            + " perdidaFocusReciente=" + recentLoss
                            + " streaming=" + mIsOnlineStreamingActive
                            + " -> restaurarAlColgar=" + mFmWasOnBeforeCall
                            + " origen=" + origen
                            + " modoAudio=" + (mAudioManager != null ? mAudioManager.getMode() : -1));
        }
        if (!mIsInCall) {
            mIsInCall = true;
            mIsTransientFocusLoss = false;
            mIsRadioActive = false;
            Log.d(TAG, "📞 Llamada detectada - silenciando radio FM");
            // Con streaming activo la app de llamadas ya gestiona el foco: no tocar mute/canal
            if (!mIsOnlineStreamingActive) {
                try {
                    setMute(true);
                    if (mSetChannel != null && mMcuManager != null) {
                        mSetChannel.invoke(mMcuManager, (byte) 4);
                        Log.d(TAG, "📞 RPC_SetChannel(4) - canal FM liberado");
                    }
                    setMute(false);
                } catch (Exception e) {
                    Log.e(TAG, "Error silenciando radio en llamada", e);
                }
            }
        }
    }

    /** Fin de llamada (listener de telefonía o vigilante del modo de audio). Siempre en el hilo principal. */
    private void onCallEnded(final String origen) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mAudioRecoveryHandler.post(() -> onCallEnded(origen));
            return;
        }
        // Android llama a IDLE al registrar el listener: entonces no se hace nada
        if (mCallCaptured || mIsInCall) {
            final boolean restore = mFmWasOnBeforeCall;
            mCallCaptured = false;
            mIsInCall = false;
            mFmWasOnBeforeCall = false;
            mCallOrigin = null;
            mVoiceHold.reset();
            RadioActivityFileLogger.logBasic(mContext, "K706_CALL",
                    "fin -> " + (restore ? "restaurar FM" : "no tocar nada") + " origen=" + origen);
            if (restore) {
                Log.d(TAG, "📞 Llamada finalizada - restaurando radio FM");
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    if (mClosed || mIsOnlineStreamingActive || mIsInCall) return;
                    // Se evalúa al restaurar: si otra app tiene el audio, la FM no se impone
                    final String motivo;
                    if (mFmYieldedToOtherApp) {
                        motivo = "FM cedida a otra app";
                    } else if (mAudioManager != null && mAudioManager.isMusicActive()) {
                        motivo = "hay música activa";
                    } else if (isOtherAudioCompetingForMux()) {
                        motivo = "otro audio compite por el mux";
                    } else {
                        motivo = null;
                    }
                    if (motivo != null) {
                        RadioActivityFileLogger.logBasic(mContext, "K706_CALL",
                                "fin -> no restaurar FM (motivo=" + motivo + ")");
                        return;
                    }
                    try {
                        if (mSetChannel != null && mMcuManager != null) {
                            mSetChannel.invoke(mMcuManager, (byte) 2);
                            Log.d(TAG, "📞 RPC_SetChannel(2) - canal FM recuperado");
                        }
                        setAudioParams(true);
                        setMute(false);
                        mUserWantsFmAudio = true;
                        try {
                            requestPlayAudio();
                        } catch (RemoteException ignored) {
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error restaurando radio tras llamada", e);
                    }
                }, 800);
            }
        }
    }

    private void unregisterPhoneStateListener() {
        if (!mPhoneListenerRegistered) return;
        try {
            if (mTelephonyManager == null && mContext != null) {
                mTelephonyManager =
                        (android.telephony.TelephonyManager) mContext.getSystemService(Context.TELEPHONY_SERVICE);
            }
            if (mTelephonyManager != null && mPhoneStateListener != null) {
                mTelephonyManager.listen(mPhoneStateListener, android.telephony.PhoneStateListener.LISTEN_NONE);
            }
        } catch (Exception e) {
            Log.w(TAG, "unregisterPhoneStateListener falló", e);
        } finally {
            mPhoneListenerRegistered = false;
        }
    }

    private void broadcastOemFocus(String event) {
        try {
            if (mContext == null) return;
            Intent i = new Intent(ACTION_OEM_AUDIO_FOCUS);
            i.setPackage(mContext.getPackageName()); // solo nuestra app
            i.putExtra(EXTRA_FOCUS_EVENT, event);
            mContext.sendBroadcast(i);
        } catch (Exception e) {
            Log.w(TAG, "broadcastOemFocus falló: " + event, e);
        }
    }

    /** Guarda el último código de {@link OnAudioFocusChangeListener} para verlo en ingeniería K706 sin logcat. */
    private void persistLastFrameworkFocusChange(int focusChange) {
        try {
            if (mContext == null) return;
            mContext.getSharedPreferences("RadioPresets", Context.MODE_PRIVATE).edit()
                    .putInt(PREF_OEM_LAST_AUDIOFOCUS_RAW, focusChange)
                    .putLong(PREF_OEM_LAST_AUDIOFOCUS_WALL_MS, System.currentTimeMillis())
                    .apply();
            boolean music = mAudioManager != null && mAudioManager.isMusicActive();
            boolean competes = isOtherAudioCompetingForMux();
            RadioActivityFileLogger.logBasic(mContext, "AUDIO_FOCUS",
                    "raw=" + focusChange + " held=" + mIsAudioFocusHeld + " radioActive=" + mIsRadioActive
                            + " duck=" + mMutedByDuck + " pauseTransient=" + mPausedByTransientLossOfFocus
                            + " inCall=" + mIsInCall + " transFL=" + mIsTransientFocusLoss
                            + " music=" + music + " competes=" + competes);
            logDevAudioPlaybackSnapshot("AFTER_FOCUS_" + focusChange);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Transact 1001: permiso de paquete para recibir {@code onMcuInfoChanged} (RDS, telemetría, etc.).
     */
    private void requestMcuPermissionHandshake(IBinder mcuServiceBinder) {
        if (mcuServiceBinder == null || mContext == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("android.qf.mcu.IMcuManager");
            data.writeString(mContext.getPackageName());
            mcuServiceBinder.transact(1001, data, reply, 0);
            reply.readException();
            Log.d(TAG, "Mcu permission handshake (1001) OK");
        } catch (Exception e) {
            Log.e(TAG, "Mcu permission handshake failed", e);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /**
     * La radio OEM suele volver a registrar su {@code IMcuListener} y deja de entregar RDS a OpenRadioFM.
     * Vuelve a ejecutar el handshake 1001 y {@link #registerMcuListener()} sin recrear todo el manager.
     */
    public void reassertMcuInfoListener() {
        if (mMcuManager == null) {
            Log.w(TAG, "reassertMcuInfoListener: mMcuManager null (motor no inicializado)");
            return;
        }
        try {
            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getService = serviceManagerClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, SERVICE_NAME);
            if (binder != null) {
                requestMcuPermissionHandshake(binder);
            }
        } catch (Exception e) {
            Log.w(TAG, "reassertMcuInfoListener: handshake opcional falló", e);
        }
        registerMcuListener();
        Log.i(TAG, "reassertMcuInfoListener: listener re-registrado");
    }

    private void initMcuConnection() {
        try {
            // 1. Get ServiceManager -> mcu_service
            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getService = serviceManagerClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, SERVICE_NAME);

            if (binder == null) {
                Log.e(TAG, "Failed to get mcu_service binder");
                scheduleMcuReconnect();
                return;
            }
            // Enlace de muerte (si el servicio ya murió lanza RemoteException)
            try {
                if (mMcuBinder != null && mMcuBinder != binder) {
                    try { mMcuBinder.unlinkToDeath(mMcuDeathRecipient, 0); } catch (Exception ignored) {}
                }
                binder.linkToDeath(mMcuDeathRecipient, 0);
                mMcuBinder = binder;
            } catch (RemoteException re) {
                Log.w(TAG, "initMcuConnection: servicio MCU ya muerto, se reintenta", re);
                mMcuBinder = null;
                scheduleMcuReconnect();
                return;
            }
            // 2. Get IMcuManager Interface
            Class<?> stubClass = Class.forName("android.qf.mcu.IMcuManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            mMcuManager = asInterface.invoke(null, binder);
            
            Log.d(TAG, "Got IMcuManager instance: " + mMcuManager);

            // 3. Send "Request Permission" Transaction (1001) - Critical for receiving events
            requestMcuPermissionHandshake(binder);

            // 4. Register McuListener via Proxy to receive callbacks
            registerMcuListener();

            // 5. Reflect RPC methods for control
            Class<?> mcuManagerClass = mMcuManager.getClass();
            try {
                mSendMcuMsgData = mcuManagerClass.getMethod("RPC_SendMcuMsgData", byte.class, byte[].class, int.class);
                Log.d(TAG, "RPC_SendMcuMsgData: OK");
            } catch (NoSuchMethodException e) {
                Log.e(TAG, "RPC_SendMcuMsgData not found");
            }

            try {
                mSendMcuCmdData = mcuManagerClass.getMethod("RPC_SendMcuCmdData", byte.class, byte[].class, int.class);
                Log.d(TAG, "RPC_SendMcuCmdData: OK");
            } catch (NoSuchMethodException e) {
                Log.e(TAG, "RPC_SendMcuCmdData not found");
            }

            try {
                mSetMute = mcuManagerClass.getMethod("RPC_SetVolumeMute", int.class);
                Log.d(TAG, "RPC_SetVolumeMute(int): OK");
            } catch (NoSuchMethodException e) {
                 try {
                     mSetMute = mcuManagerClass.getMethod("RPC_SetVolumeMute", boolean.class);
                     Log.d(TAG, "RPC_SetVolumeMute(boolean): OK");
                 } catch (Exception ex) {
                     Log.w(TAG, "RPC_SetVolumeMute not found");
                 }
            }

            try {
                mGetChannel = mcuManagerClass.getMethod("RPC_GetChannel"); 
                Log.d(TAG, "RPC_GetChannel: OK");
            } catch (NoSuchMethodException e) {
                Log.w(TAG, "RPC_GetChannel not found, will rely on listener events");
            }

            // V7.0: Reflect RPC_SetChannel (critical for audio routing)
            // V7.2: CONFIRMADO por logcat: la firma real es RPC_SetChannel(byte), NO int
            try {
                mSetChannel = mcuManagerClass.getMethod("RPC_SetChannel", byte.class);
                Log.d(TAG, "RPC_SetChannel(byte): OK");
            } catch (NoSuchMethodException e) {
                // Fallback a int si byte no funciona
                try {
                    mSetChannel = mcuManagerClass.getMethod("RPC_SetChannel", int.class);
                    Log.d(TAG, "RPC_SetChannel(int): OK (fallback)");
                } catch (NoSuchMethodException e2) {
                    Log.e(TAG, "RPC_SetChannel not found!");
                }
            }

            // V9.6: Reflect QFTunerManager (canal de alto nivel para seek/scan/RDS)
            initQFTunerManager();
            
            // V9.9: Broadcom FmReceiverService (RDS silente / alternativo a QFTuner)
            initBroadcomFmReceiverService();

            // V7.1: Log ALL available methods for debugging
            Log.d(TAG, "=== Métodos disponibles en IMcuManager ===");
            for (Method m : mcuManagerClass.getMethods()) {
                if (m.getName().startsWith("RPC_")) {
                    StringBuilder params = new StringBuilder();
                    for (Class<?> p : m.getParameterTypes()) {
                        if (params.length() > 0) params.append(", ");
                        params.append(p.getSimpleName());
                    }
                    Log.d(TAG, "  " + m.getName() + "(" + params + ") -> " + m.getReturnType().getSimpleName());
                }
            }

            Log.d(TAG, "K706RadioManager initialized and connected.");

            // V24.9: activar watchdog tras una conexión MCU válida
            armMcuWatchdog();
            mMcuReconnectAttempts = 0;

        } catch (Exception e) {
            Log.e(TAG, "Error initializing McuManager", e);
            if (mMcuManager == null) scheduleMcuReconnect();
        }
    }

    /**
     * Quita el IMcuListener anterior con RPC_RemoveMcuInfoChangedListener (firma confirmada en
     * framework_decompiled/android/qf/mcu/IMcuManager.smali). Best-effort: si falla, queda como antes.
     */
    private void unregisterPreviousMcuListener() {
        Object old = mRegisteredMcuListener;
        mRegisteredMcuListener = null;
        if (old == null || mMcuManager == null) return;
        try {
            Class<?> listenerInterface = Class.forName("android.qf.mcu.IMcuListener");
            Method remove = mMcuManager.getClass().getMethod(
                "RPC_RemoveMcuInfoChangedListener", listenerInterface, String.class);
            String pkg = (mContext != null) ? mContext.getPackageName() : "com.example.openradiofm";
            remove.invoke(mMcuManager, old, pkg);
            Log.d(TAG, "IMcuListener anterior quitado");
        } catch (Throwable t) {
            Log.w(TAG, "No se pudo quitar el IMcuListener anterior (se sigue registrando)", t);
        }
    }

    private void registerMcuListener() {
        unregisterPreviousMcuListener();
        // V7.2c: SOLUCIÓN DEFINITIVA
        // El Proxy.newProxyInstance NO funciona con AIDL porque no genera un IBinder válido.
        // IMcuListener es una interfaz AIDL, así que necesitamos un IMcuListener.Stub real.
        // Error anterior: "need eiter listener" = el servicio rechaza el proxy porque
        // no es un Binder válido.
        
        // Estrategia: Crear instancia de IMcuListener.Stub (clase abstracta) via bytecode proxy
        // usando android.os.Binder directamente.
        
        try {
            // Paso 1: Obtener la clase IMcuListener.Stub
            Class<?> stubClass = Class.forName("android.qf.mcu.IMcuListener$Stub");
            Log.d(TAG, "IMcuListener.Stub class found: " + stubClass.getName());
            
            // Paso 2: Listar métodos abstractos para debug
            for (Method m : stubClass.getDeclaredMethods()) {
                Log.d(TAG, "  Stub method: " + m.getName() + " modifiers=" + m.getModifiers());
            }
            
            // Paso 3: Crear una subclase dinámica no es posible en Android sin dex-gen.
            // Alternativa: Usar Binder directamente con el descriptor AIDL correcto.
            // Creamos un Binder que responda a la transacción onMcuInfoChanged.
            
            // El descriptor AIDL de IMcuListener
            String descriptor = "android.qf.mcu.IMcuListener";
            
            android.os.Binder listenerBinder = new android.os.Binder() {
                @Override
                protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws RemoteException {
                    Log.d(TAG, "IMcuListener.onTransact: code=" + code + " flags=" + flags);
                    
                    switch (code) {
                        case android.os.IBinder.INTERFACE_TRANSACTION:
                            reply.writeString(descriptor);
                            return true;
                        case 1: // TRANSACTION_onMcuInfoChanged (primer método AIDL = code 1)
                            data.enforceInterface(descriptor);
                            byte[] mcuData = data.createByteArray();
                            Log.d(TAG, ">>> IMcuListener.onMcuInfoChanged received! data=" + 
                                (mcuData != null ? bytesToHex(mcuData) : "null"));
                            if (mcuData != null) {
                                handleMcuData(mcuData);
                            }
                            if (reply != null) {
                                reply.writeNoException();
                            }
                            return true;
                        default:
                            Log.d(TAG, "IMcuListener.onTransact: unhandled code=" + code);
                            return super.onTransact(code, data, reply, flags);
                    }
                }
            };
            listenerBinder.attachInterface(null, descriptor);
            
            // Paso 4: Registrar el Binder. El stub proxy del otro lado hará
            // IMcuListener.Stub.asInterface(binder) que aceptará nuestro Binder real.
            Class<?> listenerInterface = Class.forName("android.qf.mcu.IMcuListener");
            Method requestListener = mMcuManager.getClass().getMethod(
                "RPC_RequestMcuInfoChangedListener", listenerInterface, String.class);
            
            // Necesitamos pasar un objeto que implemente IMcuListener.
            // Usamos IMcuListener.Stub.asInterface(listenerBinder) para envolver nuestro Binder.
            Method asInterface = stubClass.getMethod("asInterface", android.os.IBinder.class);
            Object listenerObj = asInterface.invoke(null, listenerBinder);
            Log.d(TAG, "IMcuListener proxy created via Stub.asInterface: " + listenerObj.getClass().getName());
            
            // Important: el servicio usa este packageName para permisos/ruteo interno (ver logs mcu_services).
            // Debe coincidir con el package real de la app, no un literal.
            String pkg = (mContext != null) ? mContext.getPackageName() : "com.example.openradiofm";
            requestListener.invoke(mMcuManager, listenerObj, pkg);
            mRegisteredMcuListener = listenerObj;
            Log.d(TAG, "✓ Registered IMcuListener (AIDL Binder) successfully!");
            
        } catch (Exception e) {
            Log.e(TAG, "Error registering IMcuListener (Binder approach)", e);
            // Último recurso: intentar con Binder directo sin asInterface
            try {
                registerMcuListenerDirect();
            } catch (Exception e2) {
                Log.e(TAG, "Direct Binder approach also failed", e2);
            }
        }
    }
    
    private void registerMcuListenerDirect() throws Exception {
        // Enfoque alternativo: pasar el Binder directamente sin Stub.asInterface
        String descriptor = "android.qf.mcu.IMcuListener";
        
        android.os.Binder listenerBinder = new android.os.Binder() {
            @Override
            protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws RemoteException {
                Log.d(TAG, "IMcuListener(direct).onTransact: code=" + code);
                if (code == 1) { // onMcuInfoChanged
                    data.enforceInterface(descriptor);
                    byte[] mcuData = data.createByteArray();
                    if (mcuData != null) {
                        Log.d(TAG, ">>> Direct: onMcuInfoChanged data=" + bytesToHex(mcuData));
                        handleMcuData(mcuData);
                    }
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                return super.onTransact(code, data, reply, flags);
            }
        };
        listenerBinder.attachInterface(null, descriptor);
        
        // Intentar envolver en IMcuListener via Stub.asInterface
        Class<?> stubClass = Class.forName("android.qf.mcu.IMcuListener$Stub");
        Method asInterface = stubClass.getMethod("asInterface", android.os.IBinder.class);
        Object listenerObj = asInterface.invoke(null, listenerBinder);
        
        Class<?> listenerInterface = Class.forName("android.qf.mcu.IMcuListener");
        Method requestListener = mMcuManager.getClass().getMethod(
            "RPC_RequestMcuInfoChangedListener", listenerInterface, String.class);
        String pkg = (mContext != null) ? mContext.getPackageName() : "com.example.openradiofm";
        requestListener.invoke(mMcuManager, listenerObj, pkg);
        mRegisteredMcuListener = listenerObj;
        Log.d(TAG, "✓ Registered IMcuListener (direct Binder) successfully!");
    }

    // ==========================================
    // MCU DATA HANDLING (0xB0, 0xB1, 0xB6, etc.)
    // ==========================================

    private void handleMcuData(byte[] data) {
        if (mClosed) return;
        if (data == null || data.length == 0) return;

        // V24.9: si llegan callbacks, el listener está vivo.
        mLastMcuCallbackUptimeMs = android.os.SystemClock.uptimeMillis();
        
        int packetType = data[0] & 0xFF;
        
        // V7.1: Log TODOS los paquetes MCU para diagnóstico
        StringBuilder hexDump = new StringBuilder();
        for (byte b : data) hexDump.append(String.format("%02X ", b));
        
        String researchPrefix = "";
        if (packetType == 0xB0 || packetType == 0xB5 || packetType == 0xB6 || packetType == 0xB7 || packetType == 0xBC) {
            researchPrefix = "🔬 [RESEARCH] ";
        }
        Log.d(TAG, researchPrefix + "MCU[0x" + String.format("%02X", packetType) + "] len=" + data.length + " : " + hexDump.toString());

        try {
            switch (packetType) {
                case 0xB0: // Tuner Info (Flags + Frequency)
                    handleTunerInfo(data);
                    break;
                case 0xB1: // Preset List / Current Station
                    handlePresetList(data);
                    break;
                case 0xB3: // RDS RT Info (algunos firmwares) o flags AF/TA (otros firmwares)
                    // PROTOCOLO_MCU_K706.md: 0xB3 = RDS RT (Radio Text).
                    // Observación de campo: en ciertos K706/QF, 0xB3 se usa como flags AF/TA.
                    // Estrategia: si el paquete parece texto, parsear RT; si no, tratarlo como flags.
                    if (data.length > 2 && looksLikeAsciiTextPayload(data, 1)) {
                        fireEvent(110, "B3 RT?: " + bytesToHex(data));
                        handleRdsRt(data);
                        break;
                    }
                    if (data.length > 1) {
                        int rdsFlagsB3 = data[1] & 0xFF;
                        Log.d(TAG, "RDS B3 Flags: 0x" + String.format("%02X", rdsFlagsB3));
                        
                        // V9.9: Según TunerManagerForExt$UITunerObserver.onTuneRdsInfo:
                        // bit 0: AF Switch
                        // bit 1: TA Switch
                        boolean afState = (rdsFlagsB3 & 0x01) != 0;
                        boolean taState = (rdsFlagsB3 & 0x02) != 0;

                        if (mIsAfEnabled != afState) {
                            mIsAfEnabled = afState;
                            fireEvent(111, "AF:" + (afState ? 1 : 0));
                        }
                        if (mIsTaEnabled != taState) {
                            mIsTaEnabled = taState;
                            fireEvent(112, "TA_SWITCH:" + (taState ? 1 : 0));
                            Log.d(TAG, "TA Switch state updated from MCU B3: " + taState);
                        }
                    }
                    fireEvent(110, "B3: " + bytesToHex(data));
                    break;
                case 0xB4: // RDS Indicate Info (solo TP, NO TA - TA se controla desde 0xB3)
                    if (data.length > 1) {
                        int rdsFlagsB4 = data[1] & 0xFF;
                        Log.d(TAG, "RDS B4 Flags: 0x" + String.format("%02X", rdsFlagsB4));
                        
                        // V4.6.1: Solo TP desde B4. TA se maneja exclusivamente en B3.
                        boolean tpState = (rdsFlagsB4 & 0x10) != 0 || (rdsFlagsB4 & 0x01) != 0;
                        
                        if (mIsTpEnabled != tpState) {
                            mIsTpEnabled = tpState;
                            fireEvent(111, "TP:" + (tpState ? 1 : 0));
                        }
                    }
                    fireEvent(110, "B4: " + bytesToHex(data));
                    break;
                case 0xB5: // RDS PTY Type
                    fireEvent(110, "B5 PTY: " + bytesToHex(data));
                    if (data.length > 2) {
                        int pty = data[2] & 0xFF;
                        fireEvent(105, String.valueOf(pty)); // PTY = 105
                    }
                    break;
                case 0xB6: // RDS PS
                    fireEvent(110, "B6 PS:  " + bytesToHex(data));
                    handleRdsPs(data);
                    break;
                case 0xB7: // RDS RT Info
                    Log.d(TAG, "MCU[0xB7] RT RAW: " + bytesToHex(data));
                    fireEvent(110, "B7 RT:  " + bytesToHex(data));
                    handleRdsRt(data);
                    break;
                case 0xB8: // RDS PS Preset List (Research)
                    Log.d(TAG, "MCU[0xB8] PS Preset List RAW: " + bytesToHex(data));
                    break;
                case 0x41: // En la radio original es CANBUS (no señal): solo registro de diagnóstico
                    if (mCanbusLogCount < 20) {
                        mCanbusLogCount++;
                        RadioActivityFileLogger.logMedium(mContext, "K706_CAR", "0x41 " + bytesToHex(data));
                    }
                    break;
                case 0x22: // 🚗 Luces: en la radio OEM 00=ON, 01=OFF (se invierte en MainActivity)
                    if (data.length > 1) {
                        int lights = data[1] & 0xFF;
                        fireEvent(122, String.valueOf(lights));
                        Log.d(TAG, "🚗 MCU[0x22] LIGHTS raw=" + lights + " (OEM: 0=ON, 1=OFF)");
                        RadioActivityFileLogger.logBasic(mContext, "K706_CAR", "0x22 raw=" + lights);
                    }
                    break;
                case 0x23: // 🚗 Freno de mano en la radio original (1 = puesto), NO marcha atrás
                    if (data.length > 1) {
                        int handbrake = data[1] & 0xFF;
                        fireEvent(124, String.valueOf(handbrake));
                        Log.d(TAG, "🚗 MCU[0x23] HANDBRAKE: " + (handbrake == 1 ? "PUESTO" : "QUITADO"));
                        RadioActivityFileLogger.logBasic(mContext, "K706_CAR", "0x23 raw=" + handbrake);
                    }
                    break;
                case 0x24: // 🚗 V24.5: ACC status (01=ON, 00=OFF)
                    if (data.length > 1) {
                        int acc = data[1] & 0xFF;
                        fireEvent(125, String.valueOf(acc));
                        Log.d(TAG, "🚗 MCU[0x24] ACC: " + (acc == 1 ? "ON" : "OFF"));
                        RadioActivityFileLogger.logBasic(mContext, "K706_CAR", "0x24 raw=" + acc);
                    }
                    break;
                case 0x29: // V13.1: Heartbeat silencioso del MCU (29 6D)
                    // Ignoramos para evitar que se interprete como frecuencia
                    break; 
                default:
                    // Log unknown packets for research
                    if (packetType >= 0xB0 && packetType <= 0xBF) {
                        Log.d(TAG, "🔬 [RESEARCH] NEW RDS/TUNER PACKET FOUND: 0x" + String.format("%02X", packetType) + " -> " + bytesToHex(data));
                    }
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error parsing MCU data", e);
        }

        // V24.3: Notify raw data listeners
        synchronized(mRawListeners) {
            for (RawMcuListener l : mRawListeners) {
                l.onRawData(data);
            }
        }
    }

    private void handleTunerInfo(byte[] data) {
        // V9.9: Mapeo CORREGIDO según TunerManagerForExt.smali ($UITunerObserver.onTunerInfoChanged)
        // Paquete 0xB0 [B0, flags]
        // Flags (byte[1]):
        //   bit 0: asFlag (AutoScan) -> 0x01
        //   bit 1: scanFlag          -> 0x02
        //   bit 2: psFlag            -> 0x04
        //   bit 3: seekFlag          -> 0x08
        //   bit 4: stFlag (Stereo)   -> 0x10
        //   bit 5: locFlag (Local)    -> 0x20
        //   bit 6: searching         -> 0x40
        //   bit 7: tempSearching     -> 0x80
        
        if (data.length < 2) return;
        
        int flags = data[1] & 0xFF;
        
        boolean asFlag     = (flags & 0x01) != 0; 
        boolean scanFlag   = (flags & 0x02) != 0;
        boolean flagsSeek   = (flags & 0x08) != 0;
        boolean stFlag     = (flags & 0x10) != 0; // V9.9: Bit 4 es Stereo
        boolean locFlag    = (flags & 0x20) != 0; // V9.9: Bit 5 es Local (1=Local, 0=DX)
        
        // V12.4: El estado de escaneo real para la UI solo debe ser AutoStore o Scan.
        // NO incluimos flagsSeek aquí para evitar que PresetManager oculte los nombres RDS.
        boolean newScanState = asFlag || scanFlag;
        if (mIsScanning != newScanState) {
            mIsScanning = newScanState;
            fireEvent(108, String.valueOf(mIsScanning ? 1 : 0));
        }
        mIsSeeking = flagsSeek;
        
        // V9.9: Solo actualizamos si cambia para evitar spam de eventos
        if (mIsDxLocal != locFlag) {
            mIsDxLocal = locFlag;
            Log.d(TAG, "DX/Local State Changed: " + (locFlag ? "LOCAL" : "DX"));
        }
        
        mIsStereo = stFlag; // V12.3: Actualizar estado real
        
        Log.d(TAG, "TunerInfo: flags=0x" + String.format("%02X", flags) + 
                    " AS=" + asFlag + " Scan=" + scanFlag + " Seek=" + flagsSeek +
                    " ST=" + stFlag + " LOC=" + locFlag);
        
        // V15.5 Research: Log extra bytes for Signal Quality (RSSI/SNR)
        if (data.length > 2) {
            StringBuilder extra = new StringBuilder();
            for (int i=2; i<data.length; i++) extra.append(String.format("[%d]=%02X ", i, data[i]));
            Log.d(TAG, "RESEARCH: MCU[0xB0] Extra Bytes (Potential RSSI/SNR): " + extra.toString());
        }
        
        // Notificar UI
        fireEvent(102, String.valueOf(stFlag ? 1 : 0)); // Stereo = 102
        fireEvent(106, String.valueOf(locFlag ? 1 : 0)); // DX/Local = 106
    }

    private void handlePresetList(byte[] data) {
        // Formato 0xB1: [B1, banda, idxMemoria, frecActualHi, frecActualLo, 6 memorias x 2 bytes]
        // Ejemplo real: [B1 00 05 24 04 22 38 22 CE 23 32 23 AA 24 04 24 68]
        //   bytes 3-4 = frecuencia ACTUAL (0x2404 = 9220 = 92.20 MHz, big-endian ×100);
        //   las 6 memorias van después (idxMemoria solo indica cuál está seleccionada).
        int currentFreq = K706Frames.presetListFreq(data);
        if (currentFreq < 0) return;

        int band = data[1] & 0xFF;
        int presetIdx = data[2] & 0xFF;

        Log.d(TAG, "PresetList: band=" + band + " presetIdx=" + presetIdx + " currentFreq=" + currentFreq);

        // V9.4d: NO actualizar mCurrentBand desde 0xB1.
        // La MCU siempre reporta band=0 (FM1) en el preset list,
        // lo que causaba el reset a FM1 al hacer Seek.
        // La banda solo debe cambiar por acción explícita del usuario (onBandEvent).
        Log.d(TAG, "PresetList: band reportada=" + band + " (ignorada, mCurrentBand=" + mCurrentBand + ")");
        
        // Actualizar frecuencia (normalizar de ×100 a ×1000 para OpenRadioFM)
        if (isValidFreqMcu(currentFreq)) {
            updateFrequency(currentFreq);
        }
    }

    private void handleRdsPs(byte[] data) {
        try {
            String psName = K706Frames.ps(data);
            RadioActivityFileLogger.logMedium(mContext, "K706_RDS", "B6 " + bytesToHex(data) + " -> " + psName);
            if (!psName.isEmpty()) {
                Log.d(TAG, "RDS PS: '" + psName + "'");
                fireEvent(103, psName); // PS Name = 103
            }
        } catch (Exception e) {
            Log.e(TAG, "Error parsing RDS PS", e);
        }
    }

    private void handleRdsRt(byte[] data) {
        try {
            String rtText = K706Frames.rt(data);
            RadioActivityFileLogger.logMedium(mContext, "K706_RDS", "B7 " + bytesToHex(data) + " -> " + rtText);
            if (!rtText.isEmpty()) {
                Log.d(TAG, "RDS RT Extracted: '" + rtText + "'");
                fireEvent(104, rtText); // RT Text = 104
            }
        } catch (Exception e) {
            Log.e(TAG, "Error parsing RDS RT", e);
        }
    }

    /**
     * Heurística: muchos paquetes de RT vienen como ASCII/Latin1 legible con pocos bytes de control.
     */
    private static boolean looksLikeAsciiTextPayload(byte[] data, int offset) {
        if (data == null || data.length <= offset) return false;
        int printable = 0;
        int checked = 0;
        for (int i = offset; i < data.length && checked < 18; i++, checked++) {
            int b = data[i] & 0xFF;
            if (b == 0x00) break;
            if (b == 0x09 || b == 0x0A || b == 0x0D) { printable++; continue; }
            if (b >= 0x20 && b <= 0x7E) { printable++; continue; }
            // Latin1 printable range (áéíóúñ etc.)
            if (b >= 0xA0 && b <= 0xFF) { printable++; continue; }
        }
        return checked >= 6 && printable >= (checked * 3) / 4;
    }
    
    // V7.1: Helper para enviar eventos al callback de forma segura
    private void fireEvent(int code, String data) {
        if (mCallback != null) {
            try {
                mCallback.onEvent(code, data);
            } catch (RemoteException e) {
                Log.e(TAG, "Error firing event " + code, e);
            }
        }
    }

    /**
     * Valida frecuencia en formato MCU (×100).
     * Ejemplo: 8750 = 87.50 MHz, 9220 = 92.20 MHz
     */
    private boolean isValidFreqMcu(int freq) {
        // FM: 8750-10800 (87.5 - 108.0 MHz en ×100)
        // AM: 522-1710 kHz
        return (freq >= 8750 && freq <= 10800) || // FM
               (freq >= 522 && freq <= 1710);     // AM kHz
    }

    /**
     * V7.2: Recibe frecuencia en formato MCU (×100, ej: 9220=92.20MHz)
     * y la convierte al formato OpenRadioFM (×1000, ej: 92200)
     * para que la UI la muestre correctamente como 92.20
     */
    private void updateFrequency(int mcuFreq) {
        // Convertir de MCU×100 a OpenRadioFM×1000 
        int freqForUI;
        if (mcuFreq >= 8750 && mcuFreq <= 10800) {
            // V12.4: Redondear al múltiplo de 100 kHz (10 en MCU units) más cercano
            mcuFreq = ((mcuFreq + 5) / 10) * 10;
            freqForUI = mcuFreq * 10;
        } else if (mcuFreq >= 522 && mcuFreq <= 1710) {
            freqForUI = mcuFreq;
        } else {
            return;
        }
        
        if (freqForUI == mCurrentFreq) {
            mPendingFreq = -1;
            mFreqHandler.removeCallbacks(mFreqDebounceRunnable);
            return;
        }

        long now = android.os.SystemClock.elapsedRealtime();
        int diff = Math.abs(freqForUI - mCurrentFreq);
        
        // V13.1: Lógica de Suavizado (Histeresis/Debounce)
        // Si el cambio es el mínimo (100 kHz en OpenRadioFM units) y estamos en sintonía fina
        // o jitter de hardware, esperamos un poco para confirmar que se asienta.
        if (diff <= 100 && !mIsScanning && !mIsSeeking && (now - mLastFreqUpdateTime < 500)) {
            mPendingFreq = freqForUI;
            mFreqHandler.removeCallbacks(mFreqDebounceRunnable);
            mFreqHandler.postDelayed(mFreqDebounceRunnable, 150); // 150ms para estabilizar
            return;
        }

        // Si es un cambio mayor o el tiempo de gracia pasó, actualizamos inmediatamente
        updateFrequencyDelayed(freqForUI);
    }

    private void updateFrequencyDelayed(int freqForUI) {
        mFreqHandler.removeCallbacks(mFreqDebounceRunnable);
        int oldFreq = mCurrentFreq;
        mCurrentFreq = freqForUI;
        mLastFreqUpdateTime = android.os.SystemClock.elapsedRealtime();
        
        Log.d(TAG, ">>> FREQ STABLE: " + oldFreq + " -> " + freqForUI);
        notifyFreqUpdate();
    }
    
    private void notifyFreqUpdate() {
        fireEvent(100, String.valueOf(mCurrentFreq)); // Frequency = 100
        fireEvent(101, String.valueOf(mCurrentBand)); // Band = 101
    }
    
    private void sendMcuCmd(byte cmdId, byte[] data) {
        if (mMcuManager == null || mSendMcuCmdData == null) return;
        try {
            mSendMcuCmdData.invoke(mMcuManager, cmdId, data, data.length);
        } catch (Exception e) {
            Log.e(TAG, "Error in sendMcuCmd", e);
        }
    }

    public String bytesToHex(byte[] bytes) {
        if (bytes == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02X ", b));
        }
        return sb.toString();
    }

    // V15.7: Getter para el Diálogo de Ingeniería.
    // 0x41 en la radio original es CANBUS, no señal: ya no se guarda y devuelve siempre null.
    public byte[] getLastSignalData() {
        return mLastSignalData;
    }

    // ==========================================
    // V9.6: QFTunerManager INIT (Alto nivel)
    // ==========================================

    /**
     * V9.6: Conecta con QFTunerManager del QF SDK via reflection.
     * Este es el canal que la app nativa usa para seek, scan y RDS.
     * sendCmd() vía RPC_SendMcuMsgData solo funciona fiable para tune/band/fine.
     */
    private void initQFTunerManager() {
        mQfAdapter = QFTunerAdapter.getInstance(mContext);
        if (mQfAdapter == null) {
            Log.w(TAG, "QFTunerManager SDK not available - hardware control will use raw MCU commands.");
            return;
        }

        Log.d(TAG, "QFTunerAdapter initialized successfully.");

        // V7.2c+: Registrar ITunerTool (QFTunerManager callbacks).
        try {
            Class<?> itunerToolClass = Class.forName("com.qf.clientsdk.ITunerTool");
            Object proxyTunerTool = Proxy.newProxyInstance(
                itunerToolClass.getClassLoader(),
                new Class<?>[] { itunerToolClass },
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        final String name = method.getName();
                        
                        // Log call for research
                        StringBuilder argStr = new StringBuilder();
                        if (args != null) {
                            for (Object arg : args) argStr.append(arg != null ? arg.toString() : "null").append(" ");
                        }
                        Log.v(TAG, "🔬 ITunerTool: " + name + "(" + argStr.toString().trim() + ")");

                        // PI Code
                        if ("onCurrentFrequencyPICodeChange".equals(name)) {
                            if (args != null && args.length > 0 && args[0] instanceof Integer) {
                                int pi = (Integer) args[0];
                                fireEvent(107, String.valueOf(pi));
                            }
                        }
                        // PS
                        else if ("onTuneRdsPSInfo".equals(name)) {
                            if (args != null && args.length > 0 && args[0] instanceof byte[]) {
                                String ps = safeDecodeRdsBytes((byte[]) args[0], 1);
                                if (ps != null && !ps.isEmpty()) fireEvent(103, ps);
                            }
                        }
                        // RT
                        else if ("onTuneRdsRTInfo".equals(name) || "rds_stationRawTextChange".equals(name)) {
                            if (args != null && args.length > 0) {
                                String rt = null;
                                if (args[0] instanceof byte[]) rt = safeDecodeRdsBytes((byte[]) args[0], 1);
                                else if (args[0] instanceof String) rt = (String) args[0];
                                if (rt != null && !rt.isEmpty()) fireEvent(104, rt);
                            }
                        }
                        // PTY
                        else if ("onTuneRdsPtyTypeInfo".equals(name)) {
                            if (args != null && args.length > 0 && args[0] instanceof byte[]) {
                                byte[] b = (byte[]) args[0];
                                if (b.length > 2) fireEvent(105, String.valueOf(b[2] & 0xFF));
                            }
                        }
                        return null;
                    }
                });
            
            // mQfAdapter.setTunerTool(proxyTunerTool);
            Log.d(TAG, "V7.2e: ITunerTool Proxy DISABLED (Centralized RDS via handleMcuData)");
        } catch (Exception e) {
            Log.w(TAG, "Failed to register ITunerTool: " + e.getMessage());
        }
    }

    /**
     * Decodifica payloads RDS de QF/MCU intentando conservar caracteres (evitar filtro ASCII agresivo).
     * RDS clásico suele estar en ISO-8859-1; algunos firmwares empaquetan un byte de estado/len al inicio.
     */
    private String safeDecodeRdsBytes(byte[] data, int defaultStartOffset) {
        if (data == null || data.length <= defaultStartOffset) return null;
        try {
            int startOffset = Math.max(0, Math.min(defaultStartOffset, data.length - 1));

            // Heurística OEM: si el primer byte tras el header parece "len/status" pequeño, saltamos uno más.
            if (data.length > startOffset + 1) {
                int b = data[startOffset] & 0xFF;
                if (b < 10 && data.length > startOffset + 2) {
                    startOffset += 1;
                }
            }

            int len = data.length - startOffset;
            if (len <= 0) return null;

            String s;
            try {
                s = new String(data, startOffset, len, "ISO-8859-1");
            } catch (Exception e) {
                s = new String(data, startOffset, len, "UTF-8");
            }

            // Limpiar NULs y control chars, pero mantener caracteres extendidos.
            s = s.replace('\u0000', ' ').trim();
            s = s.replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "");
            return s.trim();
        } catch (Exception e) {
            return null;
        }
    }
    
    /**
     * Helper to initialize android.broadcom.IFmReceiverService via reflection for silent RDS setting.
     */
    private void initBroadcomFmReceiverService() {
        try {
            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getService = serviceManagerClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "fm_receiver");
            if (binder != null) {
                // IFmReceiverService.Stub.asInterface
                Class<?> stubClass = Class.forName("android.broadcom.IFmReceiverService$Stub");
                Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
                mFmReceiverService = asInterface.invoke(null, binder);
                Log.d(TAG, "Broadcom FmReceiverService: Obtenido con éxito.");

                try {
                    // signature: setRdsMode(int rdsMode, int rdsFeatures, int afMode, int afThreshold)
                    mBroadcomSetRdsMode = mFmReceiverService.getClass().getMethod("setRdsMode", int.class, int.class, int.class, int.class);
                    Log.d(TAG, "Broadcom setRdsMode: CREADO con éxito.");
                } catch (NoSuchMethodException ex) {
                    Log.w(TAG, "Broadcom setRdsMode NO DISPONIBLE.");
                }
            } else {
                Log.w(TAG, "Broadcom FmReceiverService NOT FOUND (fm_receiver is null)");
            }
        } catch (Exception e) {
            Log.w(TAG, "Error localizando Broadcom FmReceiverService para RDS Silencioso.", e);
        }
    }

    // ==========================================
    // COMMAND SENDING
    // ==========================================

    private void sendCmd(byte subCmd, byte param1, byte param2) {
        if (mMcuManager == null || mSendMcuMsgData == null) {
            Log.e(TAG, "sendCmd FAILED: mMcuManager=" + (mMcuManager != null) + " mSendMcuMsgData=" + (mSendMcuMsgData != null));
            return;
        }
        try {
            byte[] payload = new byte[] { subCmd, param1, param2 };
            mSendMcuMsgData.invoke(mMcuManager, (byte) CMD_TUNER, payload, 3);
            Log.d(TAG, "CMD Enviado: sub=0x" + String.format("%02X", subCmd) + 
                        " p1=0x" + String.format("%02X", param1) + 
                        " p2=0x" + String.format("%02X", param2));
        } catch (Exception e) {
            Log.e(TAG, "Error enviando comando 0x" + String.format("%02X", subCmd), e);
        }
    }

    /**
     * V7.2f: Envía comando de hardware para forzar modo Mono o permitir Stereo.
     * @param enable true para Stereo (1), false para Mono (0).
     */
    public void setStereoMode(boolean enable) throws RemoteException {
        // Comando 0x10: 1=Stereo, 0=Mono
        sendCmd((byte) 0x10, (byte) (enable ? 1 : 0), (byte) 0);
        Log.d(TAG, "Direct MCU -> StereoMode changed to: " + (enable ? "STEREO" : "MONO") + " (cmd 0xA0 10)");
    }

    // ==========================================
    // AIDL INTERFACE IMPLEMENTATION
    // ==========================================

    @Override
    public void registerRadioClientBinder(IBinder binder) throws RemoteException {}

    @Override
    public void unRegisterRadioClientBinder() throws RemoteException {}

    @Override
    public void registerRadioCallback(IRadioCallBack cb) throws RemoteException {
        this.mCallback = cb;
        Log.d(TAG, "Callback registrado");
    }

    @Override
    public void unRegisterRadioCallback(IRadioCallBack cb) throws RemoteException {
        this.mCallback = null;
        Log.d(TAG, "Callback desregistrado");
    }

    @Override
    public void onBandEvent() throws RemoteException {
        int next = mCurrentBand + 1;
        if (next > BAND_AM2) next = BAND_FM1;
        selectBand(next);
    }

    /**
     * Elige banda por índice (0=FM1, 1=FM2, 2=FM3, 3=AM1, 4=AM2) con 0xA0 0x06 &lt;banda&gt;,
     * igual que la radio nativa (Radio_Decompiled TunerCmdFactory.onBand).
     */
    public void selectBand(int band) throws RemoteException {
        if (band < BAND_FM1 || band > BAND_AM2) return;
        mCurrentBand = band;

        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // El comando para cambiar la banda en MCU es 0x06 (SUB_SWITCH_BAND)
        sendCmd(SUB_SWITCH_BAND, (byte) mCurrentBand, (byte) 0);
        Log.d(TAG, "Direct MCU -> Change Band to: " + mCurrentBand + " (cmd 0xA0 06)");
        
        // Notificar inmediatamente el cambio a la UI
        fireEvent(101, String.valueOf(mCurrentBand));
    }

    public void closeDevice() throws RemoteException {
        Log.d(TAG, "Cerrando radio FM y restaurando contexto de audio");
        mClosed = true;
        stopCallModeWatch();

        // Evitar reasserts mientras cerramos todo.
        disarmMcuWatchdog();
        
        // V9.5: Emula secuencia estricta de salida de la app nativa 
        stopFmAudioSequence();
        
        abandonAudioFocus();
        unregisterPlaybackConfigCallback();
        unregisterPhoneStateListener();
        unbindBroadcomFmReceiverServiceIfNeeded();
        if (mAudioManager != null && mContext != null) {
            try {
                mAudioManager.unregisterMediaButtonEventReceiver(
                        new ComponentName(mContext.getPackageName(), "MediaButtonReceiver"));
            } catch (RuntimeException e) {
                Log.w(TAG, "closeDevice: unregisterMediaButtonEventReceiver falló", e);
            }
        }
        // Dejar de escuchar al MCU, cancelar reconexión y quitar el enlace de muerte
        unregisterPreviousMcuListener();
        mAudioRecoveryHandler.removeCallbacks(mMcuReconnectRunnable);
        IBinder mcuBinder = mMcuBinder;
        if (mcuBinder != null) {
            try { mcuBinder.unlinkToDeath(mMcuDeathRecipient, 0); } catch (Exception ignored) {}
        }
        RadioActivityFileLogger.logBasic(mContext, "K706_MCU", "closeDevice: escucha quitada");
    }

    private void requestAudioFocus() {
        requestAudioFocus(true);
    }

    /**
     * @param extendAntiGlitchWindow si {@code false}, no alarga la ventana anti-LOSS (p. ej. reintentos del
     *        {@link #mAutoRecoveryRunnable}): evita competir con la voz de Maps/Android Auto durante segundos.
     */
    private void requestAudioFocus(boolean extendAntiGlitchWindow) {
        if (mAudioManager != null && !mIsAudioFocusHeld) {
            if (extendAntiGlitchWindow) {
                // Ventana anti-LOSS espurio tras pedir foco (Zlink/Auto)
                mIgnoreFocusLossUntilUptimeMs = android.os.SystemClock.uptimeMillis() + 2500L;
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();

                mAudioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(attributes)
                        .setAcceptsDelayedFocusGain(true)
                        .setOnAudioFocusChangeListener(mAudioFocusChangeListener)
                        .build();

                int result = mAudioManager.requestAudioFocus(mAudioFocusRequest);
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    mIsAudioFocusHeld = true;
                    mVoiceHold.reset();
                    Log.d(TAG, "Audio Focus Granted (API 26+)");
                } else {
                    Log.w(TAG, "Audio Focus Failed (API 26+)");
                }
            } else {
                int result = mAudioManager.requestAudioFocus(mAudioFocusChangeListener, 
                        AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
                if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    mIsAudioFocusHeld = true;
                    mVoiceHold.reset();
                    Log.d(TAG, "Audio Focus Granted (Legacy)");
                } else {
                    Log.w(TAG, "Audio Focus Failed (Legacy)");
                }
            }
        }
    }

    private void abandonAudioFocus() {
        if (mAudioManager != null && mIsAudioFocusHeld) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && mAudioFocusRequest != null) {
                mAudioManager.abandonAudioFocusRequest(mAudioFocusRequest);
                Log.d(TAG, "Audio Focus Abandoned (API 26+)");
            } else {
                mAudioManager.abandonAudioFocus(mAudioFocusChangeListener);
                Log.d(TAG, "Audio Focus Abandoned (Legacy)");
            }
            mIsAudioFocusHeld = false;
        }
    }

    /**
     * Soltar AudioFocus / ruta FM sin cerrar el HAL.
     * Usado al minimizar (PowerOff modo B): libera el canal FM y deja el amp
     * desmuteado para que otras apps puedan sonar (reporte Luis: mute global pegado).
     */
    public void releaseAudioFocusOnlyForBackground() {
        try {
            // Evitar que el auto-recovery/heartbeat vuelva a reclamar AudioFocus inmediatamente.
            mUserWantsFmAudio = false;
            mAllowImplicitFmRecoverFromPoll = false;
            mIsRadioActive = false;
            try { mAudioRecoveryHandler.removeCallbacks(mAutoRecoveryRunnable); } catch (Exception ignored) {}
            mAutoRecoveryAttempts = 0;
            // En background no necesitamos vigilar el listener; evita reasserts inútiles.
            disarmMcuWatchdog();

            // Liberar ruta FM en MCU (misma idea que AUDIOFOCUS_LOSS / llamadas).
            try {
                if (mSetChannel != null && mMcuManager != null) {
                    mSetChannel.invoke(mMcuManager, (byte) 4);
                    Log.d(TAG, "releaseAudioFocusOnlyForBackground: RPC_SetChannel(4)");
                }
            } catch (Exception e) {
                Log.w(TAG, "releaseAudioFocusOnlyForBackground: SetChannel(4) falló", e);
            }

            abandonAudioFocus();

            // Crítico: RPC_SetVolumeMute(true) deja el amp mudo para TODAS las apps.
            // Tras cortar FM, abrir de nuevo el volumen MCU.
            try {
                setMute(false);
                Log.d(TAG, "releaseAudioFocusOnlyForBackground: setMute(false) amp libre");
            } catch (Exception e) {
                Log.w(TAG, "releaseAudioFocusOnlyForBackground: setMute(false) falló", e);
            }
        } catch (Exception e) {
            Log.w(TAG, "releaseAudioFocusOnlyForBackground falló", e);
        }
    }

        /**
     * V7.2d: Secuencia de inicio de audio FM.
     * CORREGIDA basándose en el análisis del log de la app nativa (TunerManagerForExt/FmService).
     * 
     * Descubrimiento clave: NO debemos llamar RPC_SetChannel(2) directamente.
     * PID 4140 (framework) lo sobreescribe con SetChannel(4) inmediatamente.
     * 
     * La app nativa hace:
     * 1. Envía comando MCU 0xA0 sub=0x0A params=0x01,0x00 (onRadioArea: radioArea: 1)
     * 2. Pide AudioFocus (FmService.requestAudioFocus)
     * 3. PID 4140 RESPONDE con RPC_SetChannel(2) -> radio_type activado
     * 
     * Nuestro error anterior: llamar SetChannel(2) ANTES de AudioFocus,
     * causando que PID 4140 lo sobreescriba con SetChannel(4).
     */
    private void startFmAudioSequence() {
        startFmAudioSequence(/*fast*/ false);
    }

    /**
     * Variante para recuperación por AudioFocus: evita sleeps/bloqueos largos.
     * En K706 el framework suele aplicar SetChannel(2) rápidamente tras requestAudioFocus.
     */
    private void startFmAudioSequence(boolean fast) {
        ensureMcuLink();
        Log.d(TAG, "=== INICIO SECUENCIA AUDIO FM V7.2d ===");

        // 1. Silenciar primero (omitir si fast + ya en FM: evita micro-corte audible cuando
        //    PlaybackManager.setMute(false) encadena enforceAudioRecovery justo tras desmutear,
        //    o el heartbeat ya devolvió el canal 2).
        boolean skipLeadingMute = false;
        if (fast && mMcuManager != null && mGetChannel != null) {
            try {
                byte ch = (byte) mGetChannel.invoke(mMcuManager);
                if (ch == 2) {
                    skipLeadingMute = true;
                }
            } catch (Exception ignored) {}
        }
        if (!skipLeadingMute) {
            try {
                setMute(true);
                Log.d(TAG, "[1/7] setMute(true) OK");
            } catch (Exception e) {
                Log.w(TAG, "[1/7] setMute(true) failed", e);
            }
        } else {
            Log.d(TAG, "[1/7] setMute(true) omitido (fast, canal ya FM)");
        }

        // 2. CLAVE: Enviar comando "Radio Area" al MCU
        // V9.6: Usar QFTunerAdapter si disponible
        if (mQfAdapter != null) {
            mQfAdapter.setLoc(1); // mode=1 (Local)
            Log.d(TAG, "[2/9] LOC(1) via QFTunerAdapter");
        } else {
            sendCmd(SUB_TUNE_AREA, (byte) 0x01, (byte) 0x00);
            Log.d(TAG, "[2/9] Radio Area/LOC notification sent (sendCmd fallback)");
        }

        // 3. Pedir foco de audio ANTES de SetChannel
        // Esto es CRÍTICO: el framework (PID 4140) responde al AudioFocus
        // llamando RPC_SetChannel(2) automáticamente si la radio area está activa
        final boolean focusHeldBefore = mIsAudioFocusHeld;
        final int chanBefore = readMcuChannel();
        requestAudioFocus();
        final int chanAfter = readMcuChannel();
        RadioActivityFileLogger.logBasic(mContext, "K706_CHAN", "fast=" + fast + " focoPrevio=" + focusHeldBefore
                + " canalAntes=" + chanBefore + " canalDespues=" + chanAfter);
        Log.d(TAG, "[3/7] requestAudioFocus - PID 4140 debería responder con SetChannel(2)");

        // 4. Esperar un poco para que PID 4140 procese el AudioFocus y llame SetChannel(2) por nosotros.
        // En recuperación por foco preferimos no bloquear (fast=true).
        if (!fast) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {}
        }

        // 5. Verificar si PID 4140 ya activó el canal FM
        // Si no, hacerlo nosotros como fallback
        if (mMcuManager != null && mSetChannel != null) {
            try {
                Method getChannel = mMcuManager.getClass().getMethod("RPC_GetChannel");
                byte currentChannel = (byte) getChannel.invoke(mMcuManager);
                Log.d(TAG, "[5/7] Canal actual: " + currentChannel);
                if (currentChannel != 2) {
                    Log.d(TAG, "[5/7] Canal NO es FM, forzando SetChannel(2)...");
                    mSetChannel.invoke(mMcuManager, (byte) 2);
                    Log.d(TAG, "[5/7] RPC_SetChannel(2) forzado OK");
                } else {
                    Log.d(TAG, "[5/7] Canal ya es FM (2), OK!");
                }
            } catch (Exception e) {
                // Fallback: forzar SetChannel(2) si falla GetChannel
                try {
                    mSetChannel.invoke(mMcuManager, (byte) 2);
                    Log.d(TAG, "[5/7] RPC_SetChannel(2) fallback OK");
                } catch (Exception e2) {
                    Log.e(TAG, "[5/7] SetChannel(2) FAILED", e2);
                }
            }
        }

        // 6. Parámetros de audio FM
        setAudioParams(true);
        Log.d(TAG, "[6/7] setAudioParams(on)");

        // 7. Desmutear
        try {
            setMute(false);
            Log.d(TAG, "[7/7] setMute(false) OK");
        } catch (Exception e) {
            Log.w(TAG, "[7/7] setMute(false) failed", e);
        }
        
        // OEM: el usuario quiere FM (aunque el sistema intente tumbar canal/mute)
        mUserWantsFmAudio = true;
        mAllowImplicitFmRecoverFromPoll = true;

        // 8. RDS - V7.2e: Re-habilitado vía comando maestro directo
        sendRdsCmd((byte) (mIsRdsEnabled ? 1 : 0));
        Log.d(TAG, "[8/9] RDS Master set to " + mIsRdsEnabled + " via cmd 0xA2");

        // 9. V7.2e: RESET FILTRO PTY (cmd 0x15)
        sendCmd(SUB_RDS_PTY, (byte) 0, (byte) 0);
        Log.d(TAG, "[9/9] Resetting PTY filter via direct cmd 0x15");
        
        // V11.6: setRdsTASwitch() ya NO se llama al inicio - lanzaba un TA SEEK scan
        // TA se maneja puramente en software con mIsTaEnabled
        mIsTaEnabled = false; // TA desactivado por defecto
        
        // 10. V9.9: ULTIMO RECURSO - BROADCOM DIRECT OVERRIDE
        // Si el MCU no emite los paquetes B5 y B7, forzamos al chip Broadcom a encender
        // sus features RDS de bajo nivel saltándonos al MCU mediante la API de sistema.
        enableBroadcomRdsFeatures();

        mIsRadioActive = true; // V9.9: Activar el flag para el Heartbeat
        Log.d(TAG, "=== FIN SECUENCIA AUDIO FM V7.2d ===");
    }
    
    /**
     * Intenta conectar con el servicio FmProxy y habilita a la fuerza 
     * todas las características del RDS (PTY, RT, etc.) usando reflection.
     */
    private void enableBroadcomRdsFeatures() {
        if (mBroadcomRdsUnsupported) return;
        try {
            // Buscamos FmProxy de Broadcom 
            Class<?> fmProxyClass = Class.forName("com.broadcom.bt.app.fm.FmProxy");
            Method getProxyMethod = fmProxyClass.getMethod("getProxy", Context.class, Class.forName("com.broadcom.bt.app.fm.IFmProxyCallback"));
            
            Log.d(TAG, "[Broadcom] Encontrado FmProxy. Intentando activar features RDS...");
            
            // Instalar un proxy dinámico para el callback no es trivial sin la interfaz cargada en nuestra app
            // Por lo que trataremos de hacer bindService directo al IFmReceiverService si está disponible
            Intent intent = new Intent();
            intent.setComponent(new ComponentName("com.broadcom.bt.app.fm", "com.broadcom.bt.app.fm.FmReceiverService"));
            // Evitar múltiples binds (y fuga si se llama más de una vez).
            if (mBroadcomFmReceiverBound) {
                return;
            }
            if (mBroadcomFmReceiverConnection == null) {
                mBroadcomFmReceiverConnection = new android.content.ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder service) {
                    try {
                        Log.d(TAG, "[Broadcom] OK Conectado a FmReceiverService. Forzando RDS...");
                        // Obtener interfaz AIDL
                        Class<?> stubClass = Class.forName("com.broadcom.bt.app.fm.IFmReceiverService$Stub");
                        Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
                        Object fmService = asInterface.invoke(null, service);
                        
                        // setRdsMode(int rdsMode, int rdsFeatures, int afMode, int afThreshold)
                        // Features Mask: PS(0x04) | PTY(0x08) | RT(0x01) | PTYN(0x20) | TP(0x02) = 0x2F
                        Method setRdsMode = fmService.getClass().getMethod("setRdsMode", int.class, int.class, int.class, int.class);
                        setRdsMode.invoke(fmService, 1, 0x2F, 0, 0); 
                        Log.d(TAG, "[Broadcom] ¡setRdsMode(1, 0x2F, 0, 0) EJECUTADO!");
                        
                    } catch (Exception e) {
                        Log.w(TAG, "[Broadcom] Error ejecutando invoke en FmReceiverService", e);
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    Log.d(TAG, "[Broadcom] Desconectado de FmReceiverService");
                }
                };
            }
            boolean bound = mContext.bindService(intent, mBroadcomFmReceiverConnection, Context.BIND_AUTO_CREATE);
            mBroadcomFmReceiverBound = bound;
            
            if (!bound) {
                Log.w(TAG, "[Broadcom] bindService falló. El servicio FmReceiverService no está accesible para la app.");
            }
            
        } catch (ClassNotFoundException e) {
            // Muy común en K706: el framework no incluye clases Broadcom. Evitar spam y reintentos.
            mBroadcomRdsUnsupported = true;
            if (!mBroadcomRdsUnsupportedLogged) {
                mBroadcomRdsUnsupportedLogged = true;
                Log.w(TAG, "[Broadcom] FmProxy no existe en esta ROM; deshabilitando override Broadcom para evitar spam.", e);
            }
        } catch (Exception e) {
            // Otros fallos (permisos/bind) no deberían spamear sin control.
            if (!mBroadcomRdsUnsupportedLogged) {
                Log.w(TAG, "[Broadcom] Broadcom FmProxy / FmReceiverService no disponible o inaccesible vía Reflection.", e);
            }
        }
    }

    private void unbindBroadcomFmReceiverServiceIfNeeded() {
        if (!mBroadcomFmReceiverBound) return;
        if (mContext == null) return;
        if (mBroadcomFmReceiverConnection == null) return;
        try {
            mContext.unbindService(mBroadcomFmReceiverConnection);
        } catch (Exception e) {
            Log.w(TAG, "unbindBroadcomFmReceiverServiceIfNeeded falló", e);
        } finally {
            mBroadcomFmReceiverBound = false;
        }
    }

    private void stopFmAudioSequence() {
        Log.d(TAG, "=== FIN SECUENCIA AUDIO FM (Teardown V9.5) ===");
        mIsRadioActive = false; // V9.9: Limpiar flag activo inmediatamente
        mUserWantsFmAudio = false;
        mAllowImplicitFmRecoverFromPoll = false;
        mPausedByTransientLossOfFocus = false;
        mMutedByDuck = false;
        mAudioRecoveryHandler.removeCallbacks(mAutoRecoveryRunnable);
        mAutoRecoveryAttempts = 0;
        try {
            // 1. Silenciar temporalmente para evitar transitorios
            setMute(true);
            setAudioParams(false); // V18.4: Apagar radio hardware
            
            // 2. Devolver canal a MPU (Media = 4)
            if (mSetChannel != null && mMcuManager != null) {
                mSetChannel.invoke(mMcuManager, (byte) 4);
                Log.d(TAG, "[Teardown] RPC_SetChannel(4) - Contexto devuelto a Android MPU");
            }
            
            // 3. V18.4: DESMUTEAR GLOBAL. Si no, YouTube/Spotify no sonarán tras cerrar la app.
            setMute(false);
            Log.d(TAG, "[Teardown] setMute(false) finalizado");
            
        } catch (Exception e) {
            Log.w(TAG, "Teardown error", e);
            try { setMute(false); } catch (Exception ignored) {}
        }
    }

    /**
     * Suspende temporalmente la FM por pérdida transitoria de AudioFocus (Maps/AA/Spotify).
     * Clava la OEM: baja el "power" del audio FM y cede el canal a Android.
     *
     * Importante: NO borra {@link #mUserWantsFmAudio}; esto permite recuperar en AUDIOFOCUS_GAIN.
     */
    private void suspendFmForTransientFocusLoss() {
        try {
            logDevAudioPlaybackSnapshot("FM_SUSPEND_TRANS");
            RadioActivityFileLogger.logBasic(mContext, "FM_MUX", "suspendFmForTransientFocusLoss");
            // “PowerDown” temporal: mute -> fm_radio_on=0 -> SetChannel(4) -> unmute (para que Android suene)
            setMute(true);
            setAudioParams(false);
            if (mSetChannel != null && mMcuManager != null) {
                mSetChannel.invoke(mMcuManager, (byte) 4);
            }
            setMute(false);
        } catch (Exception e) {
            Log.w(TAG, "suspendFmForTransientFocusLoss falló", e);
            try { setMute(false); } catch (Exception ignored) {}
        } finally {
            mIsRadioActive = false;
        }
    }

    private void setAudioParams(boolean on) {
        if (mAudioManager != null) {
            String params = on ? "fm_radio_on=1;fm_mute=0" : "fm_radio_on=0;fm_mute=1";
            try {
                mAudioManager.setParameters(params);
                Log.d(TAG, "Set Audio Params: " + params);
            } catch (Exception e) {
                Log.e(TAG, "Error setting audio params", e);
            }
        }
    }

    private void setForceUse(boolean useSpeaker) {
        try {
            Class<?> audioSystemClass = Class.forName("android.media.AudioSystem");
            Method setForceUseMethod = audioSystemClass.getMethod("setForceUse", int.class, int.class);
            int usage = 1; // FOR_MEDIA
            int mode = useSpeaker ? 1 : 0; // FORCE_SPEAKER or FORCE_NONE
            setForceUseMethod.invoke(null, usage, mode);
            Log.d(TAG, "AudioSystem.setForceUse(" + usage + ", " + mode + ")");
        } catch (Exception e) {
            Log.e(TAG, "Error calling AudioSystem.setForceUse", e);
        }
    }

    // ==========================================
    // RADIO CONTROL COMMANDS
    // ==========================================

    @Override
    public void onASEvent() throws RemoteException {
        // V7.2e: BLOQUEADO Auto Store nativo (0x08). 
        // No queremos que la MCU machaque sus presets internos.
        Log.d(TAG, "Native AutoStore (0x08) BLOCKED. Triggering Software AutoScan...");
        
        mIsScanning = true;
        // Evento 108 (2) -> Escaneo por Software iniciado
        fireEvent(108, "2"); 
        // Evento 116 -> Comando para que el Engine empiece la secuencia de Seek & Save
        fireEvent(116, "START_SOFT_AS");
    }

    @Override
    public void onPSEvent() throws RemoteException {
        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // Stop Scan es el comando 0x0C (SUB_AUTO_SCAN_STOP)
        sendCmd(SUB_AUTO_SCAN_STOP, (byte) 0, (byte) 0);
        mIsScanning = false;
        Log.d(TAG, "Direct MCU -> Stop Scan requested (cmd 0xA0 0C)");
    }

    @Override
    public void onLocDxEvent() throws RemoteException {
        mIsDxLocal = !mIsDxLocal;
        int mode = mIsDxLocal ? 1 : 0;
        
        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // Comando 0xA0 0x07 [mode] 0x00
        sendCmd(SUB_SWITCH_LOC, (byte) mode, (byte) 0x00);
        Log.d(TAG, "Direct MCU -> DX/Local set to: " + (mIsDxLocal ? "LOCAL" : "DX") + " (cmd 0xA0 07)");
        
        fireEvent(106, String.valueOf(mode));
    }

    @Override
    public void onSeekDownEvent() throws RemoteException {
        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // Seek Down es el comando 0x02 (SUB_SEEK_DOWN)
        sendCmd(SUB_SEEK_DOWN, (byte) 0x02, (byte) 0); // param1=0x02 suele indicar dirección down en este MCU
        mIsSeeking = true;
        Log.d(TAG, "Direct MCU -> Seek Down initiated (cmd 0xA0 02)");
    }

    @Override
    public void onSeekUpEvent() throws RemoteException {
        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // Seek Up es el comando 0x01 (SUB_SEEK_UP)
        sendCmd(SUB_SEEK_UP, (byte) 0x01, (byte) 0); // param1=0x01 suele indicar dirección up
        mIsSeeking = true;
        Log.d(TAG, "Direct MCU -> Seek Up initiated (cmd 0xA0 01)");
    }

    @Override
    public void onManualUpEvent() throws RemoteException {
        // V9.6: Fine = 0x03 (Up)
        sendCmd(SUB_FINE_UP, (byte) 0, (byte) 0);
    }

    @Override
    public void onManualDownEvent() throws RemoteException {
        // V9.6: Fine = 0x04 (Down)
        sendCmd(SUB_FINE_DOWN, (byte) 0, (byte) 0);
    }

    @Override
    public void onScanEvent() throws RemoteException {
        // V7.2e: BLOQUEADO Scan nativo. Redirigiendo a Software Scan.
        Log.d(TAG, "Native Scan BLOCKED. Using OpenRadioFM SoftScan...");
        
        mIsScanning = true;
        fireEvent(108, "2"); 
        fireEvent(116, "START_SOFT_SCAN");
    }

    @Override
    public void gotoFreq(int freq) throws RemoteException {
        // La freq de OpenRadioFM viene en formato x1000 (ej. 96900 = 96.9 MHz)
        int freqMcu = (freq >= 522 && freq <= 1710) ? freq : (freq / 10); 
        mCurrentFreq = freq;
        
        // V7.2e: Comunicación directa con MCU (Independencia total del SDK OEM)
        // Comando 0xA0 0x00 [hi] [lo]
        sendCmd(SUB_TUNE_FREQUENCY, (byte) ((freqMcu >> 8) & 0xFF), (byte) (freqMcu & 0xFF));
        Log.d(TAG, "Direct MCU -> Tune to " + freq + " Hz (MCU binary: " + freqMcu + ")");
        
        // V13.1: Feedback inmediato a la UI al deslizar el dial
        notifyFreqUpdate();
    }

    @Override
    public void gotoFreq2(String freq) throws RemoteException {
        try {
            float f = Float.parseFloat(freq);
            // f = 92.2 → gotoFreq espera ×1000 → 92200
            gotoFreq((int)(f * 1000));
        } catch (NumberFormatException e) {
            Log.e(TAG, "gotoFreq2: invalid freq string: " + freq);
        }
    }

    @Override
    public void gotoFreqIndex(int index) throws RemoteException {
        // V7.2e: DESACTIVADO el comando MCU 0x0D para independizarnos de su memoria interna.
        // Ahora OpenRadioFM gestiona sus propios favoritos por base de datos.
        // La UI sintonizará por frecuencia directa usando gotoFreq(int freq).
        Log.d(TAG, "Software Preset Redirect: Index " + index + " requested (MCU 0x0D ignored)");
        
        // Opcional: Notificar a la UI que use su propia memoria si el index viene de un mando al volante
        fireEvent(115, String.valueOf(index)); // Código 115: 'Cargar favorito de la app por índice'
    }

    public void onNextFavoriteEvent() throws RemoteException {
        // V13.5: Comando nativo para siguiente favorito (0x0E)
        sendCmd(SUB_TUNE_NEXT, (byte) 0, (byte) 0);
        Log.d(TAG, "Next Favorite (0x0E) command sent");
        
        // V13.1: Feedback UI
        notifyFreqUpdate();
    }

    public void onPreFavoriteEvent() throws RemoteException {
        // V13.5: Comando nativo para favorito anterior (0x0F)
        sendCmd(SUB_TUNE_PREV, (byte) 0, (byte) 0);
        Log.d(TAG, "Previous Favorite (0x0F) command sent");
        
        // V13.1: Feedback UI
        notifyFreqUpdate();
    }

    @Override
    public int getCurrentBand() throws RemoteException {
        return mCurrentBand;
    }

    @Override
    public int getCurrentFreq() throws RemoteException {
        // V7.2: La frecuencia se actualiza vía callback MCU (handlePresetList).
        // RPC_GetChannel retorna el CANAL DE AUDIO (2=FM, 4=Android), NO la frecuencia.
        // mCurrentFreq ya está en formato OpenRadioFM (×1000) gracias a updateFrequency().
        
        // Polling mientras el usuario quiere FM: tras Spotify/AA debe poder volver al cesar la media externa.
        // La agresividad la limita checkAndRecoverAudio (music/competes/canal 4), no este if.
        if (!mIsOnlineStreamingActive && (mIsRadioActive || mUserWantsFmAudio)) {
            checkAndRecoverAudio();
        }

        return mCurrentFreq; 
    }

    @Override
    public boolean IsAS() throws RemoteException { return false; }

    @Override
    public boolean IsPS() throws RemoteException { return false; }

    @Override
    public boolean IsScan() throws RemoteException { return mIsScanning; }

    @Override
    public boolean IsSeek() throws RemoteException { return mIsSeeking; }

    @Override
    public boolean IsStereo() throws RemoteException { return mIsStereo; }

    @Override
    public boolean IsDxLocal() throws RemoteException { 
        return mIsDxLocal; // V7.1: Retorna estado real en vez de siempre false
    }

    @Override
    public boolean requestPlayAudio() throws RemoteException {
        // Acción del usuario (o restauración tras llamada que sí procede): la FM vuelve a ser nuestra
        mFmYieldedToOtherApp = false;
        mFmYieldBlockLogged = false;
        mVoiceHold.reset();
        // V17.0: Limpiar estados de interrupcion al forzar play
        mIsInCall = false;
        mIsTransientFocusLoss = false;
        mAllowImplicitFmRecoverFromPoll = true;

        // “Play” = usuario quiere FM + secuencia completa (orden correcto en K706).
        try {
            startFmAudioSequence(/*fast*/ true);
        } catch (Exception e) {
            Log.w(TAG, "requestPlayAudio: startFmAudioSequence(fast) falló, fallback enforceAudioChannelRecovery()", e);
            enforceAudioChannelRecovery();
        }
        mIsRadioActive = true;
        Log.d(TAG, "requestPlayAudio: focus=" + mIsAudioFocusHeld + " radioActive=true");
        return mIsAudioFocusHeld;
    }

    /**
     * K706: pedir AudioFocus solo para routing de MEDIA keys / "lastAudioSource" OEM,
     * sin arrancar la secuencia de audio FM (no tocar canal/mute/params).
     *
     * Útil para mantener el enrutado de mandos cuando la app está en segundo plano,
     * evitando carreras/LOSS espurio al “arranque en frío”.
     */
    public boolean requestAudioFocusOnlyForRouting() {
        try {
            requestAudioFocus();
            return mIsAudioFocusHeld;
        } catch (Exception e) {
            Log.w(TAG, "requestAudioFocusOnlyForRouting falló", e);
            return false;
        }
    }

    /** Lee RPC_GetChannel; -1 si no disponible o falla (solo diagnóstico). */
    private int readMcuChannel() {
        if (mMcuManager == null || mGetChannel == null) return -1;
        try {
            return ((Number) mGetChannel.invoke(mMcuManager)).intValue();
        } catch (Exception e) {
            return -1;
        }
    }

    /** Mute pedido por el usuario (no el interno del manager); lo usa K706Engine.setMute. */
    public void setUserMuted(boolean muted) {
        mUserMuted = muted;
    }

    public void setMute(boolean mute) throws RemoteException {
        // V7.2e: Independencia total: Usamos únicamente el método RPC_SetVolumeMute del mcu_service
        // para asegurar el silencio a nivel de amplificador de hardware.
        if (mSetMute == null) {
            Log.w(TAG, "setMute: mSetMute is null (McuService NOT ready)");
            return;
        }
        if (mMcuManager == null) {
            Log.w(TAG, "setMute: mMcuManager null (servicio MCU caído)");
            return;
        }
        try {
            if (mSetMute.getParameterTypes()[0] == int.class) {
                mSetMute.invoke(mMcuManager, mute ? 1 : 0);
            } else {
                mSetMute.invoke(mMcuManager, mute);
            }
            Log.d(TAG, "Direct MCU -> Volume Mute set to: " + mute);
        } catch (Exception e) {
            Log.e(TAG, "Error setting mute in McuService", e);
        }
    }
    
    /**
     * Sincroniza el estado interno sin enviar comandos al hardware.
     */
    public void syncState(int freq, int band) {
        this.mCurrentFreq = freq;
        this.mCurrentBand = band;
        Log.d(TAG, "Estado sincronizado manual: " + freq + " / B" + band);
    }

    /**
     * Call the lowest-level Broadcom driver to configure Alternative Frequencies / Traffic Announcement 
     * WITHOUT triggering a scan/seek from the QFTuner API.
     */
    public void enableSilentlyRdsFeatures(boolean afOn, boolean taOn) {
        if (mFmReceiverService == null || mBroadcomSetRdsMode == null) {
            Log.w(TAG, "enableSilentlyRdsFeatures FAILED: Broadcom FmReceiverService not initialized. Try native method.");
            // Fallback (might trigger scan combo, user beware)
            if (afOn) sendCmd((byte) 0x10, (byte) 0x01, (byte) 0x00);
            if (taOn) sendCmd((byte) 0x12, (byte) 0x01, (byte) 0x00);
            return;
        }

        try {
            int rdsMode = 1;      // RDS always listening
            int rdsFeatures = taOn ? 1 : 0; // We guess TA is matched to bitmask in Broadcom? Or just set to 0. Actually, TS = Traffic Service might be part of rdsFeatures. Let's use standard mode.
            int afMode = afOn ? 1 : 0;
            int afThreshold = 10; // Default RSSI threshold for AF jumping
            
            // setRdsMode(int rdsMode, int rdsFeatures, int afMode, int afThreshold)
            mBroadcomSetRdsMode.invoke(mFmReceiverService, rdsMode, rdsFeatures, afMode, afThreshold);
            Log.d(TAG, "Broadcom setRdsMode invoked: AF=" + afOn + ", TA=" + taOn + " (Silently!)");
        } catch (Exception e) {
            Log.e(TAG, "Error invoking Broadcom setRdsMode.", e);
        }
    }

    @Override
    public void toggleRdsFeature(int type) {
        try {
            switch (type) {
                case 0: // RDS Switch (Global)
                    mIsRdsEnabled = !mIsRdsEnabled;
                    // V7.2e: Comando maestro 0xA2. 0x01 = ON, 0x00 = OFF
                    sendRdsCmd((byte) (mIsRdsEnabled ? 1 : 0));
                    Log.d(TAG, "Direct MCU -> RDS Global Switch set to: " + mIsRdsEnabled + " (cmd 0xA2)");
                    
                    // Sincronización Broadcom silente opcional
                    if (mBroadcomSetRdsMode != null && mFmReceiverService != null) {
                        mBroadcomSetRdsMode.invoke(mFmReceiverService, mIsRdsEnabled ? 1 : 0, 0x0F, mIsAfEnabled ? 1 : 0, 10);
                    }
                    break;
                case 1: // AF Switch
                    boolean nextAfState = !mIsAfEnabled;
                    mIsAfEnabled = nextAfState; 
                    
                    // V7.2e: Comando directo 0xA0 0x11 [state] 0x00
                    sendCmd(SUB_RDS_AF, (byte) (nextAfState ? 1 : 0), (byte) 0);
                    Log.d(TAG, "Direct MCU -> RDS AF set to: " + nextAfState + " (cmd 0xA0 11)");

                    // Notificar a la UI
                    fireEvent(111, "AF:" + (nextAfState ? "1" : "0"));

                    // Sincronizar con Broadcom silente
                    if (mBroadcomSetRdsMode != null && mFmReceiverService != null) {
                        enableSilentlyRdsFeatures(nextAfState, mIsTaEnabled);
                    }
                    break;
                case 2: // TA Switch
                    mIsTaEnabled = !mIsTaEnabled;
                    
                    // V7.2e: Comando directo 0xA0 0x12 [state] 0x00
                    sendCmd(SUB_RDS_TA, (byte) (mIsTaEnabled ? 1 : 0), (byte) 0);
                    Log.d(TAG, "Direct MCU -> RDS TA set to: " + mIsTaEnabled + " (cmd 0xA0 12)");

                    // Notificar a la UI
                    fireEvent(112, "TA_SW:" + (mIsTaEnabled ? "1" : "0"));
                    break;
                case 3: // DX/Local Toggle
                    mIsDxLocal = !mIsDxLocal;
                    byte nextLocMode = mIsDxLocal ? (byte) 1 : (byte) 0;
                    
                    // V7.2e: Comando directo 0xA0 0x07
                    sendCmd(SUB_SWITCH_LOC, nextLocMode, (byte) 0);
                    Log.d(TAG, "Direct MCU -> DX/Local set to: " + (mIsDxLocal ? "LOCAL" : "DX") + " (cmd 0xA0 07)");
                    break;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error toggling RDS feature " + type, e);
        }
    }

    // === RDS setters (idempotentes) — útiles para debug via ADB ===
    public void setRdsEnabled(boolean enabled) {
        if (mIsRdsEnabled == enabled) return;
        mIsRdsEnabled = enabled;
        // Comando maestro 0xA2: 0x01 ON, 0x00 OFF (según reverse TunerCmdFactory/QF)
        sendRdsCmd((byte) (enabled ? 1 : 0));
        Log.d(TAG, "Direct MCU -> RDS Global Switch set to: " + mIsRdsEnabled + " (cmd 0xA2)");
        try {
            if (mBroadcomSetRdsMode != null && mFmReceiverService != null) {
                mBroadcomSetRdsMode.invoke(mFmReceiverService, mIsRdsEnabled ? 1 : 0, 0x0F, mIsAfEnabled ? 1 : 0, 10);
            }
        } catch (Exception ignored) {}
    }

    public void setAfEnabled(boolean enabled) {
        if (mIsAfEnabled == enabled) return;
        mIsAfEnabled = enabled;
        sendCmd(SUB_RDS_AF, (byte) (enabled ? 1 : 0), (byte) 0);
        Log.d(TAG, "Direct MCU -> RDS AF set to: " + enabled + " (cmd 0xA0 11)");
        fireEvent(111, "AF:" + (enabled ? "1" : "0"));
        try {
            if (mBroadcomSetRdsMode != null && mFmReceiverService != null) {
                enableSilentlyRdsFeatures(mIsAfEnabled, mIsTaEnabled);
            }
        } catch (Exception ignored) {}
    }

    public void setTaEnabled(boolean enabled) {
        if (mIsTaEnabled == enabled) return;
        mIsTaEnabled = enabled;
        sendCmd(SUB_RDS_TA, (byte) (enabled ? 1 : 0), (byte) 0);
        Log.d(TAG, "Direct MCU -> RDS TA set to: " + enabled + " (cmd 0xA0 12)");
        fireEvent(112, "TA_SW:" + (enabled ? "1" : "0"));
    }

    /**
     * V9.5: Getter público para estado de scanning (AutoStore o Scan).
     * V18.5: Excluimos deliberadamente el estado de Seek para que los textos de favoritos
     * no se conviertan en frecuencia durante un simple seek.
     */
    public boolean isScanning() {
        return mIsScanning;
    }

    /**
     * V9.5: Envía comando RDS (prefijo 0xA2) al MCU.
     * Usado para setRdsPtyType y otros controles RDS.
     */
    private void sendRdsCmd(byte ptyType) {
        if (mMcuManager == null || mSendMcuMsgData == null) {
            Log.e(TAG, "sendRdsCmd FAILED: MCU no disponible");
            return;
        }
        try {
            byte[] payload = new byte[] { ptyType };
            mSendMcuMsgData.invoke(mMcuManager, (byte) 0xA2, payload, 1);
            Log.d(TAG, "RDS CMD Enviado: 0xA2 ptyType=" + (ptyType & 0xFF));
        } catch (Exception e) {
            Log.e(TAG, "Error sending RDS PTY cmd", e);
        }
    }


    public void enforceAudioRecovery() {
        enforceAudioChannelRecovery();
    }

    /**
     * Recupera la FM tras desconectar Bluetooth, solo si procede. Devuelve true si se intentó recuperar.
     */
    public boolean recoverFmAfterBluetooth() {
        String motivo = null;
        if (mClosed) motivo = "cerrado";
        else if (mIsOnlineStreamingActive) motivo = "streaming";
        else if (mIsInCall) motivo = "en llamada";
        else if (mUserMuted) motivo = "mute de usuario";
        else if (!mUserWantsFmAudio) motivo = "el usuario no quiere FM";
        else if (mAudioManager != null && mAudioManager.isMusicActive()) motivo = "otra música activa";
        if (motivo != null) {
            RadioActivityFileLogger.logBasic(mContext, "K706_BT", "recuperación omitida: " + motivo);
            return false;
        }
        RadioActivityFileLogger.logBasic(mContext, "K706_BT", "recuperando FM tras Bluetooth");
        enforceAudioChannelRecovery();
        return true;
    }

    // V9.9: Hack for Bluetooth recovery. The system's MediaFocusControl "steals" the audio channel
    // but never gives it back to us via normal OnAudioFocusChange because it uses an OEM "abandonCustomAudioFocus"
    public void enforceAudioChannelRecovery() {
        if (mIsOnlineStreamingActive) {
            Log.d(TAG, "enforceAudioChannelRecovery: omitido (streaming online activo)");
            return;
        }
        ensureMcuLink();
        Log.d(TAG, "enforceAudioChannelRecovery: Forzando SetChannel(2) tras desconexión BT");
        try {
            // Si el MCU ya reporta FM (2), no repetir la secuencia completa: su primer paso es
            // setMute(true) y produce un corte de décimas de segundo tras un desmute reciente.
            byte current = -1;
            if (mMcuManager != null && mGetChannel != null) {
                try {
                    current = (byte) mGetChannel.invoke(mMcuManager);
                } catch (Exception ignored) {}
            }
            if (current == 2) {
                Log.d(TAG, "enforceAudioChannelRecovery: canal ya FM(2) — recuperación ligera (sin pre-mute ni ritual completo)");
                requestAudioFocus();
                setAudioParams(true);
                setMute(false);
                mUserWantsFmAudio = true;
                mIsRadioActive = true;
                return;
            }
            // Cambio real de ruta (p. ej. 4→2): ritual completo; el pre-mute puede ser necesario.
            startFmAudioSequence(/*fast*/ true);
        } catch (Exception e) {
            Log.e(TAG, "enforceAudioChannelRecovery FAILED", e);
        }
    }

    // V9.9: Helper to gracefully surrender the audio channel to the system (Media = 4)
    public void returnAudioChannel() {
        mAllowImplicitFmRecoverFromPoll = false;
        // FIX (Luis, stream online → FM muda): abandonAudioFocus() solo actúa si mIsAudioFocusHeld==true.
        // Antes se ponía el flag a false ANTES de llamarlo → el abandon era no-op y el foco seguía
        // registrado en el sistema durante el streaming. Al volver a FM, requestAudioFocus() pedía foco
        // a un cliente que ya estaba en la cima de la pila: el framework OEM (PID 4140) no reaccionaba
        // con SetChannel(2) y pisaba nuestro SetChannel(2) forzado → canal 4 / radio muda.
        abandonAudioFocus();       // V17.2: Soltamos el control de Android explícitamente para el MediaPlayer
        mIsAudioFocusHeld = false; // V17.2: Previene que checkAndRecoverAudio() robe el canal 4 de Android
        setAudioParams(false);     // V18.1: Avisar al OS de que FM ya no suena (libera el mixer)
        try {
            if (mSetChannel != null && mMcuManager != null) {
                mSetChannel.invoke(mMcuManager, (byte) 4); // V13.5: RPC_SetChannel(4) - Restore to Android
                Log.d(TAG, "returnAudioChannel: Radio Channel 4 (MPU) restore requested");
        
                setMute(false);
                
                // V18.3: Segundo desmuteo retardado para ganar cualquier carrera contra el sistema
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    if (mIsOnlineStreamingActive) {
                        try {
                            setMute(false);
                            setAudioParams(false);
                            Log.d(TAG, "returnAudioChannel: Desmuteo de seguridad REFORZADO ejecutado");
                        } catch (Exception e) {
                            Log.e(TAG, "Error in delayed un-mute", e);
                        }
                    }
                }, 500);
            }
        } catch (Exception e) {
            Log.e(TAG, "returnAudioChannel FAILED", e);
        }
    }

    // V9.9: Heartbeat agresivo para evitar que MediaFocusControl o la Marcha Atrás nos roben el audio
    private void checkAndRecoverAudio() {
        if (mGetChannel == null || mSetChannel == null || mMcuManager == null) return;

        // Teléfono en modo llamada (p. ej. Bluetooth sin SIM): no recuperar FM; vigilar el fin de la llamada
        if (!mIsInCall && mAudioManager != null
                && K706CallModeTracker.isCallMode(mAudioManager.getMode())) {
            startCallModeWatch("HEARTBEAT");
            return;
        }

        try {
            // Le preguntamos a la placa base en qué canal de audio está ahora mismo
            byte currentChannel = (byte) mGetChannel.invoke(mMcuManager);
            
            // 2 = FM Radio, 4 = Android Media, 6 = Bluetooth, etc.
            if (currentChannel != 2) {
                if (mIsOnlineStreamingActive) return;
                if (mIsInCall) return;

                // AA/Maps: no recuperar mux mientras suene guía/sonificación externa.
                if (hasExternalNavOrSonificationPlaybackFromOtherUid()) {
                    return;
                }

                // Mux en Android (4) con reproducción media real: no forzar FM; foco lógico a veces sigue en true.
                if (currentChannel == 4) {
                    if (mAudioManager != null && mAudioManager.isMusicActive()) {
                        if (mIsAudioFocusHeld) {
                            mIsAudioFocusHeld = false;
                        }
                        return;
                    }
                    if (isOtherAudioCompetingForMux()) {
                        if (mIsAudioFocusHeld) {
                            mIsAudioFocusHeld = false;
                        }
                        return;
                    }
                }

                if (!mIsAudioFocusHeld) {
                    if (!mUserWantsFmAudio) {
                        return;
                    }
                    if (mFmYieldedToOtherApp) {
                        // Otra app se quedó el audio: la FM no vuelve sola hasta que el usuario lo pida
                        if (!mFmYieldBlockLogged) {
                            mFmYieldBlockLogged = true;
                            RadioActivityFileLogger.logBasic(mContext, "K706_CHAN",
                                    "heartbeat: FM cedida a otra app, no recupero el foco");
                        }
                        return;
                    }
                    if (mAudioManager != null && mAudioManager.isMusicActive()) {
                        return;
                    }
                    if (isOtherAudioCompetingForMux()) {
                        return;
                    }
                    long now = android.os.SystemClock.uptimeMillis();
                    if (!mVoiceHold.canImplicitRecover()) {
                        if (!mVoiceHoldLogged) {
                            mVoiceHoldLogged = true;
                            RadioActivityFileLogger.logBasic(mContext, "K706_CHAN",
                                    "esperando a que la llamada/voz suelte el foco (hasta GAIN)");
                        }
                        return;
                    }
                    if (now - mLastImplicitFmRecoverUptimeMs < IMPLICIT_FM_RECOVER_MIN_INTERVAL_MS) {
                        return;
                    }
                    mLastImplicitFmRecoverUptimeMs = now;
                    RadioActivityFileLogger.logBasic(mContext, "K706_CHAN", "recuperación implícita (sin espera de llamada)");
                    Log.i(TAG, "HEARTBEAT: sin AudioFocus, usuario quiere FM, sin competencia media → requestFocus + recuperar canal");
                    try {
                        requestAudioFocus(false);
                        if (mIsAudioFocusHeld) {
                            enforceAudioChannelRecovery();
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "HEARTBEAT: recuperación sin foco falló", e);
                    }
                    return;
                }

                // V17.0: pérdida transitoria declarada: recuperar si la música externa ya no suena
                if (mIsTransientFocusLoss) {
                    if (mAudioManager != null && mAudioManager.isMusicActive()) return;

                    Log.d(TAG, "HEARTBEAT: Recuperando audio FM tras pausa de música transitoria.");
                    mIsTransientFocusLoss = false;
                }

                if (mAudioManager != null && mAudioManager.isMusicActive()) {
                    return;
                }
                if (isOtherAudioCompetingForMux()) {
                    return;
                }

                long nowHeld = android.os.SystemClock.uptimeMillis();
                if (nowHeld - mLastImplicitFmRecoverUptimeMs < IMPLICIT_FM_RECOVER_MIN_INTERVAL_MS) {
                    return;
                }
                mLastImplicitFmRecoverUptimeMs = nowHeld;

                Log.w(TAG, "HEARTBEAT WARNING: Canal de audio secuestrado (Canal actual: " + currentChannel + "). Recuperación completa (no solo SetChannel).");
                try {
                    enforceAudioChannelRecovery();
                } catch (Exception e) {
                    Log.w(TAG, "HEARTBEAT: enforceAudioChannelRecovery falló", e);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "checkAndRecoverAudio FAILED", e);
        }
    }

    public void setOnlineStreamingActive(boolean active) {
        this.mIsOnlineStreamingActive = active;
        Log.d(TAG, "setOnlineStreamingActive: " + active);
        if (active) {
            // V18.3: Desmutear inmediatamente si el streaming empieza,
            // por si AudioFocusChange disparó un mute justo antes.
            try {
                setMute(false);
                setAudioParams(false);
            } catch (Exception e) {
                Log.e(TAG, "Error setting mute in setOnlineStreamingActive", e);
            }
        }
    }

    public void switchToFmAudio() {
        Log.d(TAG, "switchToFmAudio requested");
        enforceAudioChannelRecovery();
    }

    public void switchToAndroidAudio() {
        Log.d(TAG, "switchToAndroidAudio requested");
        returnAudioChannel();
    }

    public boolean isOnlineStreamingActive() {
        return mIsOnlineStreamingActive;
    }
}
