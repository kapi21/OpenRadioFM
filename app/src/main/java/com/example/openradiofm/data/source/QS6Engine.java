package com.example.openradiofm.data.source;

import android.content.Context;
import android.content.Intent;
import android.content.ContentResolver;
import android.database.ContentObserver;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings;
import android.util.Log;
import java.io.UnsupportedEncodingException;

import com.example.openradiofm.engine.NWDTunerAdapter;
import com.example.openradiofm.ui.main.Qs6KernelMcuClient;
import com.example.openradiofm.ui.main.RadioServiceController;
import com.nwd.radio.service.RadioCallback;

/**
 * V22.3: Motor modular para QS6 G5 (NWD) — Delegando sintonía al NWDTunerAdapter.
 * Corrección de nombres de métodos de RadioCallback y restauración de compatibilidad.
 */
public class QS6Engine implements RadioEngine {
    private static final String TAG = "QS6Engine";
    
    private Context mContext;
    // volatile: se lee desde hilo Binder (callbacks NWD) y se anula en release() (main).
    private volatile RadioEngineCallback mCallback;
    private NWDTunerAdapter mAdapter;
    private Qs6KernelMcuClient mKernel;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private volatile int mCurrentFreq = 87500;
    private volatile int mCurrentBand = 0;
    private volatile boolean mIsMute = false;
    private volatile boolean mIsAfEnabled = false;
    private volatile boolean mIsTaEnabled = false;
    private boolean mIsTpEnabled = false;
    private volatile boolean mIsScanning = false;
    private volatile boolean mIsDxLocal = false;
    private volatile boolean mOnlineStreamingActive = false;
    /** RDS global (bit 0x80): el SDK no expone lectura fiable; se lleva el estado localmente. */
    private boolean mIsRdsGlobalEnabled = true;
    /** true tras release() completo: descarta callbacks NWD tardíos del motor muerto. */
    private volatile boolean mReleased = false;
    /** true tras closeDevice()/switchToAndroidAudio(): la radio no es la fuente de audio. */
    private volatile boolean mAudioReleased = false;
    /**
     * Anti-rebote: tras un tune() propio, el ContentObserver puede leer la frecuencia ANTERIOR
     * de Settings.System (p. ej. disparado por PS_DATA de la emisora previa) antes de que el MCU
     * escriba la nueva. Durante esta ventana se ignoran lecturas de Settings ≠ frecuencia pedida.
     */
    private static final long TUNE_SETTINGS_GUARD_MS = 1500L;
    private volatile long mLastTuneCmdMs = 0L;
    private volatile int mPendingTuneFreq = -1;
    // QS6/NWD: el firmware puede no limpiar RT al cambiar de banda/frecuencia.
    // Solo se toca en hilo principal.
    private String mLastRt = "";
    /** Anti-spam: evita ráfagas de broadcasts de audio routing en arranque. */
    private long mLastRequestPlayAudioWallMs = 0L;
    /** Un aviso por instancia si el espejo a Settings.System no está permitido en este firmware. */
    private boolean mWarnedNwdSettingsMirrorUnavailable = false;

    // Constantes NWD (Verificadas vía RE Fase B)
    private static final String ACTION_CHANGE_SOURCE = "com.nwd.action.ACTION_CHANGE_SOURCE";
    private static final String ACTION_REQUEST_CHANGE_SOURCE = "com.nwd.action.ACTION_REQUEST_CHANGE_SOURCE";
    private static final String ACTION_APP_IN_OUT = "com.nwd.action.ACTION_APP_IN_OUT";
    private static final String ACTION_EXIT_ARM_FM_RAIDO = "com.nwd.android.ACTION_EXIT_ARM_FM_RAIDO"; // RE §B.5: Typo RAIDO obligatorio
    
    // Claves Settings.System (vía RE Fase D: NWD-D001)
    private static final String KEY_NWD_RADIO_BACK_SERVICE_ON = "nwd_radio_back_service_on";
    private static final String KEY_NWD_RADIO_CURRENT_FREQ = "nwd_radio_current_freq";
    private static final String KEY_NWD_RADIO_CURRENT_BAND = "nwd_radio_current_band";
    private static final String KEY_NWD_RADIO_CURRENT_PS_DATA = "nwd_radio_current_ps_data";
    private static final String KEY_MCU_CURRENT_SOURCE = "mcu_current_source";
    // Claves no confirmadas: se intentan leer si existen en el firmware.
    private static final String KEY_NWD_RADIO_CURRENT_RT_MESSAGE = "nwd_radio_current_rt_message";
    private static final String KEY_NWD_RADIO_CURRENT_PTY = "nwd_radio_current_pty";

    private static final int SOURCE_RADIO = 0x04;      // RE: 0x04 = Radio
    private static final int SOURCE_ANDROID = 0x00;    // RE: 0x00 = Android/System
    private static final int APP_ID_RADIO = 8;         // RE: AppID 8 activa InitFM()

    @Override
    public boolean init(Context context) {
        mContext = context;
        mReleased = false;
        mKernel = new Qs6KernelMcuClient(context);
        mKernel.setListener(this::onKernelBound);
        // v6: recepción directa de tramas de radio del MCU (sin com.nwd.radio.service).
        mKernel.setFrameListener(this::onKernelFrame);
        try { mKernel.connect(); } catch (Throwable ignored) {}

        // Servicio de radio OEM: solo respaldo para equipos NWD cuya radio no está en el MCU.
        // No se vincula hasta saberlo (startRadioProbe).
        mAdapter = NWDTunerAdapter.getInstance(context);
        mAdapter.setCallback(mNwdCallback);
        mAdapter.setOnConnected(this::onOemServiceConnected);

        try { registerNwdSettingsObservers(); } catch (Throwable ignored) {}
        try { registerSourceObserver(); } catch (Throwable ignored) {}

        mMainHandler.postDelayed(mRadioProbe, RADIO_PROBE_INTERVAL_MS);

        // QS6: minimizar dependencia del stack OEM.
        // No “arrancar la nativa” (UI) nunca, pero sí puede ser necesario pedir routing de audio
        // si el sistema quedó en SOURCE_ANDROID o tras streaming. Solo hacerlo si parece necesario.
        try { maybeRequestPlayAudioOnStartup(); } catch (Throwable ignored) {}
        return true;
    }

    // =============================================================================================
    // ¿Dónde está la radio? En unos NWD, en el MCU (G5: tramas tipo 03 por com.nwd.kernel); en otros, en
    // un chip aparte o en el SoC (ArmRadioManager/SprdRadioManager/AWRadioManager de la OEM). En estos
    // últimos el kernel acepta nuestras tramas sin excepción pero no hacen nada, así que se pide el
    // estado (dt 0x0E) y, si no llega ninguna frecuencia, se pasa al servicio OEM por AIDL.
    // =============================================================================================

    private static final long RADIO_PROBE_INTERVAL_MS = 1500L;
    private static final int RADIO_PROBE_MAX_TRIES = 4;
    private int mRadioProbeTries = 0;
    /** El MCU no contestó: las órdenes van al servicio OEM (si está vinculado). */
    private volatile boolean mOemFallback = false;

    private final Runnable mRadioProbe = new Runnable() {
        @Override
        public void run() {
            if (mReleased || mDirectRx) return;
            if (mRadioProbeTries++ < RADIO_PROBE_MAX_TRIES) {
                if (mKernel != null && mKernel.isBound()) {
                    mKernel.setFrameListener(QS6Engine.this::onKernelFrame); // por si el registro falló
                    requestMcuRadioInfo();
                }
                mMainHandler.postDelayed(this, RADIO_PROBE_INTERVAL_MS);
                return;
            }
            if (!NWDTunerAdapter.isServiceAvailable(mContext)) {
                Log.w(TAG, "Radio: el MCU no contesta y no hay servicio OEM; se sigue por MCU");
                return;
            }
            Log.w(TAG, "Radio: sin tramas del MCU, se usa el servicio OEM (AIDL)");
            mOemFallback = true;
            mAdapter.connect();
            try { pollNwdSettingsAndFire(); } catch (Throwable ignored) {}
        }
    };

    private void requestMcuRadioInfo() {
        try { mKernel.requestRaw(Qs6KernelMcuClient.buildFmRequestRadioInfo()); }
        catch (Throwable t) { Log.w(TAG, "requestRadioInfo: " + t.getMessage()); }
    }

    /** Primera frecuencia válida recibida del MCU: el servicio OEM sobra (aunque ya se hubiera vinculado). */
    private void onMcuRadioConfirmed() {
        mDirectRx = true;
        mMainHandler.removeCallbacks(mRadioProbe);
        Log.i(TAG, "Radio en el MCU confirmada: sin servicio OEM");
        if (mOemFallback) {
            mOemFallback = false;
            mAdapter.disconnect();
        }
    }

    /** Las sintonías pedidas mientras se esperaba al MCU no llegaron a ninguna radio: repetir la última. */
    private void onOemServiceConnected() {
        if (mReleased || !useOemService() || mLastRequestedFreq <= 0) return;
        mAdapter.tuneWithBand(mLastRequestedFreq, mLastRequestedBand);
    }

    private boolean useOemService() {
        return mOemFallback && !mDirectRx && mAdapter != null && mAdapter.isConnected();
    }

    /** Envía la orden al MCU. false si la radio no está en el MCU o el kernel no responde (usar AIDL). */
    private boolean sendToMcu(byte[] frame, String what) {
        if (mKernel == null || useOemService()) return false;
        try {
            mKernel.requestRaw(frame);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "MCU " + what + " falló: " + t.getMessage());
            return false;
        }
    }

    /** Camino actual de la radio, para el menú de ingeniería. */
    public String getRadioPath() {
        return mDirectRx ? "MCU" : (mOemFallback ? "OEM" : "?");
    }

    private final RadioCallback.Stub mNwdCallback = new RadioCallback.Stub() {
        @Override public void notifyState(byte state) throws RemoteException {}

        @Override public void notifyCurrentFrequency(byte bandType, int frequency, String psName, int prefabIndex) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            mMainHandler.post(() -> {
                if (mReleased) return;
                final int prevFreq = mCurrentFreq;
                final int prevBand = mCurrentBand;
                // V22.4: Mapeo robusto. Algunos firmwares NWD reportan 1-based o 0-based.
                // OpenRadioFM: 0-2 FM, 3-4 AM.
                mCurrentBand = (int) bandType;
                
                // V22.4: Mapeo robusto. NWD reporta en unidades de 10kHz (ej: 8750 o 10150).
                // OpenRadioFM usa kHz (ej: 87500 o 101500).
                int rawFreq = frequency;
                if (bandType < 3) {
                    // FM: 87.5 - 108.0 MHz
                    if (rawFreq < 20000) {
                        mCurrentFreq = rawFreq * 10;
                    } else if (rawFreq > 500000) {
                        mCurrentFreq = rawFreq / 10; // Caso raro: Hz?
                    } else {
                        mCurrentFreq = rawFreq;
                    }
                    if (mCurrentBand >= 3) mCurrentBand = 0;
                } else {
                    // AM: 522 - 1620 kHz
                    mCurrentFreq = rawFreq;
                    if (mCurrentBand < 3) mCurrentBand = 3;
                }

                if (mCurrentFreq != prevFreq || mCurrentBand != prevBand) {
                    clearRtIfNeeded(false);
                    resetRdsDedupe();
                }
                // AIDL es autoritativo: fin de la ventana anti-rebote.
                mPendingTuneFreq = -1;

                // V22.5: Independencia Total -> Escribir en Settings.System para que el MCU/OS vean nuestro estado
                syncToNwdSystemSettings(mCurrentFreq, mCurrentBand, psName, isRadioAudioActive());

                final RadioEngineCallback cb = mCallback;
                if (cb != null) {
                    cb.onFrequencyChanged(mCurrentFreq);
                    cb.onBandChanged(mCurrentBand);
                    if (psName != null && !psName.isEmpty()) cb.onRdsName(psName);
                }
            });
        }

        // Callbacks AIDL llegan en hilo Binder: todo acceso a mCallback se hace dentro del post
        // (main), para no desreferenciar un mCallback anulado por release() entre medias (NPE).
        @Override public void notifyNearOn(boolean isOn) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            mMainHandler.post(() -> {
                mIsDxLocal = isOn;
                final RadioEngineCallback cb = mCallback;
                if (cb != null) cb.onDxLocalChanged(isOn);
            });
        }

        // Piloto estéreo de la emisora: antes se ignoraba e isStereo() devolvía siempre true.
        @Override public void notifyStereo(boolean isStereo) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            mMainHandler.post(() -> {
                final int prev = mStereoPilot;
                mStereoPilot = isStereo ? 1 : 0;
                if (prev == mStereoPilot) return;
                final RadioEngineCallback cb = mCallback;
                if (cb != null) cb.onStereoChanged(isStereo);
            });
        }

        // Ajuste ST on/off del MCU (dataType 0x07 en la OEM).
        @Override public void notifyStereoOn(boolean isOn) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            mStereoDecoderOn = isOn;
        }

        @Override public void notifyRDSStateChange() throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            // Notificación genérica de cambio en RDS (AF/TA/TP)
            if (mReleased) return;
            final NWDTunerAdapter adapter = mAdapter;
            if (adapter != null) {
                // Consulta AIDL síncrona: se hace aquí (hilo Binder), no en main.
                final boolean af = adapter.getRDSState(1); // SDK: 1=AF? a verificar
                final boolean ta = adapter.getRDSState(2);
                mMainHandler.post(() -> {
                    mIsAfEnabled = af;
                    mIsTaEnabled = ta;
                    final RadioEngineCallback cb = mCallback;
                    if (cb != null) cb.onRdsStatus(af, ta, mIsTpEnabled);
                });
            }
        }

        @Override public void notifyCurrentPTYType(byte ptyType) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            mMainHandler.post(() -> {
                final RadioEngineCallback cb = mCallback;
                if (cb != null) cb.onRdsPty(String.valueOf(ptyType));
            });
        }

        @Override public void notifyPrefabFrequency(com.nwd.radio.service.data.Frequency[] frequencys) throws RemoteException {}
        @Override public void notifyPrefabPTYType(byte ptyType) throws RemoteException {}
        @Override public void notifyRadioPoint(com.nwd.radio.service.data.RadioPoint[] radioPoints) throws RemoteException {}

        @Override public void notifyCurrentIsTA(boolean isTA) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            mMainHandler.post(() -> {
                mIsTaEnabled = isTA;
                final RadioEngineCallback cb = mCallback;
                if (cb != null) cb.onRdsStatus(mIsAfEnabled, isTA, mIsTpEnabled);
            });
        }

        @Override public void notifyRdsShowState(boolean isShow) throws RemoteException {}

        @Override public void notifyRtMessage(String rtMessage) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            final String trimmed = (rtMessage == null) ? "" : rtMessage.trim();
            // Antes se llamaba onRdsText() directamente en hilo Binder; ahora en main como el resto.
            mMainHandler.post(() -> {
                // Evitar RT "pegado" fuera de FM / durante transiciones.
                if (mCurrentBand >= 3) return; // AM
                if (trimmed.equals(mLastRt)) return;
                mLastRt = trimmed;
                final RadioEngineCallback cb = mCallback;
                if (cb != null) cb.onRdsText(trimmed);
            });
        }

        @Override public void notifyRadioScanState(int state) throws RemoteException {
            if (mDirectRx) return; // el MCU ya nos lo da directo (handleKernelFrame)
            if (mReleased) return;
            final boolean scanning = (state != 0);
            final boolean changed = (scanning != mIsScanning);
            mIsScanning = scanning;
            // No avisar a la UI: es el seek del MCU y abría la ventana del buscador automático.
            if (!changed) return;
        }
    };

    /**
     * Recreación de la UI (rotación / Activity destruida sin finish): mantener el motor vivo,
     * igual que K706/MT8163. Antes caía al default de RadioEngine → release() → closeDevice()
     * (EXIT_ARM_FM + SOURCE_ANDROID) y cortaba la radio.
     */
    @Override
    public void release(boolean persist) {
        if (persist) {
            Log.d(TAG, "release(persist=true): recreación detectada. Manteniendo QS6 vivo.");
            return;
        }
        release();
    }

    @Override
    public void release() {
        // Lo llaman la Activity y el servicio: la segunda vez (ya reabierta la app) callaría la radio nueva.
        if (mReleased) return;
        closeDevice(); // Asegurar cierre de audio antes de desconectar AIDL
        mReleased = true;
        // Cancelar warmup rebind (2,2 s) y requestPlayAudio diferido (450 ms): si no, podían
        // reconectar AIDL o re-pedir SOURCE_RADIO tras el cierre.
        mMainHandler.removeCallbacksAndMessages(null);
        try { unregisterNwdSettingsObservers(); } catch (Throwable ignored) {}
        try { unregisterSourceObserver(); } catch (Throwable ignored) {}
        try { if (mKernel != null) mKernel.disconnect(); } catch (Throwable ignored) {}
        sAutoScanActive = false;
        if (mAdapter != null) {
            // El adapter es singleton: desconectar y soltar NUESTRO stub para que no retenga
            // este motor ni lo re-registre en una reconexión posterior.
            mAdapter.disconnect();
            mAdapter.setOnConnected(null);
            mAdapter.clearCallback(mNwdCallback);
        }
        mCallback = null;
        RadioServiceController.clearSharedLocalEngineIfSame(this);
        mMainHandler.postDelayed(this::verifySourceReleased, 800L);
        mMainHandler.postDelayed(this::verifySourceReleased, 1800L);
    }

    /** La fuente es la radio, o se acaba de pedir y el kernel aún no la ha escrito. */
    private boolean ownsRadioSource() {
        return isRadioSourceSelected() || (mLastRequestPlayAudioWallMs > 0L
                && android.os.SystemClock.elapsedRealtime() - mLastRequestPlayAudioWallMs < 2000L);
    }

    /** Tras cerrar: si el equipo sigue en radio y no se ha reabierto la app, soltar la fuente otra vez. */
    private void verifySourceReleased() {
        if (RadioServiceController.peekSharedLocalEngine() != null) return;
        final int src = readMcuSource();
        Log.i(TAG, "Cierre: fuente = " + src);
        if (src == SOURCE_RADIO) switchToAndroidAudio();
    }

    // =============================================================================================
    // Fuente de audio NWD (mcu_current_source, la escribe el kernel). Probado 14-dic-2026: al cerrar la
    // app OEM desde recientes el kernel pasa la fuente a 0 (launcher) y la radio se queda muda aunque
    // OpenRadioFM siga en pantalla. No se recupera en segundo plano a ciegas: 0 también es Spotify/BT.
    // =============================================================================================

    private ContentObserver mSourceObserver;

    private int readMcuSource() {
        try {
            return Settings.System.getInt(mContext.getContentResolver(), KEY_MCU_CURRENT_SOURCE, -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Si el usuario actúa sobre la radio y la fuente no es la radio, pedirla antes de la orden. */
    private void ensureRadioSource(String why) {
        if (mContext == null || mReleased || !isRadioAudioActive()) return;
        final int src = readMcuSource();
        if (src >= 0 && src != SOURCE_RADIO) {
            Log.i(TAG, "Fuente " + src + " ≠ radio al hacer " + why + ": pidiendo SOURCE_RADIO");
            mLastRequestPlayAudioWallMs = 0L; // que no lo frene el anti-ráfagas
            requestPlayAudio();
        }
    }

    private void registerSourceObserver() {
        if (mContext == null || mSourceObserver != null) return;
        mSourceObserver = new ContentObserver(mMainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                final int src = readMcuSource();
                if (src == SOURCE_RADIO) sendFrequencyToCan(true);
                if (src == SOURCE_RADIO || src < 0) return;
                if (!isRadioAudioActive()) return;
                if (!com.example.openradiofm.ui.main.MainActivity.isMainActivityResumed()) {
                    Log.d(TAG, "Fuente → " + src + " con la app en segundo plano: no se recupera");
                    return;
                }
                // Dar tiempo a que otra fuente legítima se asiente; volver a comprobar antes de pedir.
                mMainHandler.postDelayed(() -> {
                    if (mReleased || !isRadioAudioActive()) return;
                    if (!com.example.openradiofm.ui.main.MainActivity.isMainActivityResumed()) return;
                    final int now = readMcuSource();
                    if (now == SOURCE_RADIO || now < 0) return;
                    Log.i(TAG, "Fuente → " + now + " con OpenRadioFM en pantalla: recuperando SOURCE_RADIO");
                    mLastRequestPlayAudioWallMs = 0L;
                    requestPlayAudio();
                }, 700L);
            }
        };
        mContext.getContentResolver().registerContentObserver(
                Settings.System.getUriFor(KEY_MCU_CURRENT_SOURCE), false, mSourceObserver);
    }

    private void unregisterSourceObserver() {
        if (mContext == null || mSourceObserver == null) return;
        try { mContext.getContentResolver().unregisterContentObserver(mSourceObserver); } catch (Throwable ignored) {}
        mSourceObserver = null;
    }

    // =============================================================================================
    // RX directo del MCU (KernelService → IKernelCallback). Probado en NWD G5 el 14-dic-2026.
    // Entrantes: F0 len 03 dt 01 datos… CS (datos desde el byte 5). Ver INFORMES/PRUEBA_KERNEL_NWD.md.
    // =============================================================================================

    /** true desde la primera frecuencia recibida del MCU: AIDL y Settings se ignoran. */
    private volatile boolean mDirectRx = false;
    /** Máscara RDS que informa el MCU (dt 0x08): 0x01 AF, 0x02 TA, 0x04 PTY, 0x08 RDS enganchado, 0x80 RDS on. */
    private volatile int mRdsMask = -1;
    /** PS mostrado para la frecuencia anterior: el MCU lo repite en la 1.ª trama de la nueva (PS pegado). */
    private String mPrevStationPs = "";
    private String mRxPs = "";
    private int mRxPty = -1;
    /**
     * RDS de la emisora actual enganchado (bit 0x08 de dt 0x08). Probado en el HU: mientras no engancha,
     * el MCU repite el PS de la última emisora en TODAS las tramas 0x03 (seek/barrido incluidos).
     */
    private boolean mRxRdsSynced = false;
    /** Último PS visto sin RDS enganchado; se publica al engancharse si no es el de la emisora anterior. */
    private String mRxPendingPs = "";
    private static final int RDS_BIT_SYNC = 0x08;

    private static final int RDS_BIT_AF = 0x01;
    private static final int RDS_BIT_TA = 0x02;
    private static final int RDS_BIT_GLOBAL = 0x80;

    /** Hilo Binder: copiar y pasar a main. Solo tramas de radio (tipo 0x03). */
    private void onKernelFrame(byte[] f) {
        if (mReleased || f == null || f.length < 7 || (f[0] & 0xFF) != 0xF0 || f[2] != 0x03) return;
        final byte[] frame = f.clone();
        mMainHandler.post(() -> {
            if (mReleased) return;
            try {
                handleKernelFrame(frame);
            } catch (Throwable t) {
                Log.w(TAG, "handleKernelFrame", t);
            }
        });
    }

    private void handleKernelFrame(byte[] f) {
        final int dt = f[3] & 0xFF;
        if (!mDirectRx) {
            if (dt == 0x03 && isPlausibleFrequencyFrame(f)) onMcuRadioConfirmed();
            else if (mOemFallback) return; // manda el servicio OEM
        }
        final int d0 = f[5] & 0xFF;
        final RadioEngineCallback cb = mCallback;
        switch (dt) {
            case 0x02: // estado de seek: 2 = buscando, 1 = parado.
                // Solo interno: avisar a la UI con onScanStatusChanged abría la ventana del
                // buscador automático en cada seek (probado en el HU el 14-dic-2026).
                if (mIsScanning != (d0 == 2)) Log.d(TAG, "RX seek=" + d0 + " en " + mCurrentFreq);
                mIsScanning = (d0 == 2);
                break;
            case 0x03:
                handleRxFrequency(f, cb);
                break;
            case 0x05: { // LOC/near: OEM responseNear → nearOn = (bit0 == 0)
                final boolean local = (d0 & 0x01) == 0;
                if (local != mIsDxLocal) {
                    mIsDxLocal = local;
                    if (cb != null) cb.onDxLocalChanged(local);
                }
                break;
            }
            case 0x06: { // piloto estéreo de la emisora
                final int pilot = (d0 == 1) ? 1 : 0;
                if (pilot != mStereoPilot) {
                    mStereoPilot = pilot;
                    if (cb != null) cb.onStereoChanged(pilot == 1);
                }
                break;
            }
            case 0x07: // ajuste ST on/off
                mStereoDecoderOn = (d0 != 0);
                break;
            case 0x08: { // máscara RDS
                final int prev = mRdsMask;
                mRdsMask = d0;
                final boolean synced = (d0 & RDS_BIT_SYNC) != 0;
                if (synced != mRxRdsSynced) {
                    mRxRdsSynced = synced;
                    if (synced) publishPendingPs(cb);
                }
                mIsRdsGlobalEnabled = (d0 & RDS_BIT_GLOBAL) != 0;
                final boolean af = (d0 & RDS_BIT_AF) != 0;
                final boolean ta = (d0 & RDS_BIT_TA) != 0;
                if (prev < 0 || af != mIsAfEnabled || ta != mIsTaEnabled) {
                    mIsAfEnabled = af;
                    mIsTaEnabled = ta;
                    if (cb != null) cb.onRdsStatus(af, ta, mIsTpEnabled);
                }
                break;
            }
            case 0x0D: { // PTY
                if (d0 != mRxPty) {
                    mRxPty = d0;
                    if (cb != null && mCurrentBand < 3) cb.onRdsPty(String.valueOf(d0));
                }
                break;
            }
            case 0x10: { // RadioText: [5] = 00 (cabecera) + hasta 64 bytes EBU
                if (mCurrentBand >= 3) break;
                if (!mRxRdsSynced) break; // sin RDS enganchado podría ser el RT de la emisora anterior
                final String rt = RdsEbuCharset.decode(f, 5, f.length - 6).trim();
                if (!rt.equals(mLastRt)) {
                    mLastRt = rt;
                    if (cb != null) cb.onRdsText(rt);
                }
                break;
            }
            default:
                // 0x09 (?), 0x0A límites de banda, 0x0B TA actual, 0x0C memorias, 0x0F show RDS: no se usan.
                break;
        }
    }

    /** Trama de frecuencia creíble: confirma que la radio está en el MCU. */
    static boolean isPlausibleFrequencyFrame(byte[] f) {
        if (f.length < 10) return false;
        final int band = f[5] & 0xFF;
        final int raw = (f[7] & 0xFF) | ((f[8] & 0xFF) << 8);
        if (band < 3) return raw >= 6400 && raw <= 10900;
        return band <= 5 && raw >= 144 && raw <= 1800;
    }

    /** dt 0x03: [5]=band [6]=prefab [7..8]=freq LE (FM en 10 kHz, AM en kHz) [9..16]=PS opcional. */
    private void handleRxFrequency(byte[] f, RadioEngineCallback cb) {
        if (f.length < 10) return;
        int band = f[5] & 0xFF;
        final int raw = (f[7] & 0xFF) | ((f[8] & 0xFF) << 8);
        if (raw <= 0) return;
        final int freqKhz = (band < 3) ? raw * 10 : raw;
        mRxBand = band;
        if (mBandSwitchPending) {
            finishBandSwitchIfDone();
            // Mientras se cambia, estas tramas son de la banda que se deja o de paso.
            if (mSwitchFreq > 0 && freqKhz != mSwitchFreq) return;
        }
        band = applyPinnedFmBand(band, freqKhz);
        final String ps = (f.length >= 18) ? RdsEbuCharset.decode(f, 9, 8).trim() : "";
        mRxPrefab = f[6] & 0xFF;

        final boolean changed = (freqKhz != mCurrentFreq || band != mCurrentBand)
                || freqKhz != mRxFreqKhz;
        mRxFreqKhz = freqKhz;
        if (changed) {
            final int prevBand = mCurrentBand;
            if (!mRxPs.isEmpty()) mPrevStationPs = mRxPs;
            mRxPs = "";
            mRxPendingPs = "";
            mRxRdsSynced = false; // hasta que el MCU vuelva a marcar 0x08
            mRxPty = -1;
            mCurrentFreq = freqKhz;
            mCurrentBand = band;
            clearRtIfNeeded(false);
            resetRdsDedupe();
            mPendingTuneFreq = -1; // el MCU es autoritativo
            if (cb != null) {
                cb.onFrequencyChanged(freqKhz);
                if (band != prevBand) cb.onBandChanged(band);
            }
            sendFrequencyToCan(false);
        }
        if (ps.isEmpty() || ps.equals(mRxPs)) return;
        if (!mRxRdsSynced) {
            // Sin RDS enganchado el PS que llega es el de la emisora anterior: guardar y esperar.
            mRxPendingPs = ps;
            return;
        }
        mRxPs = ps;
        if (cb != null) cb.onRdsName(ps);
        sendFrequencyToCan(false);
    }

    // ------------------------------------------------------------
    // Frecuencia para el resto del coche. Con la radio de fuente, el servicio OEM la emite y la escucha
    // com.nwd.can.setting (cuadro de instrumentos, según el coche). Si ese servicio no está, la emitimos
    // nosotros con los mismos extras (RadioManager.notifyFrequencyChangeExtenal); si está, sobraría.
    // ------------------------------------------------------------
    private static final String ACTION_SEND_RADIO_FREQUENCE = "com.nwd.action.ACTION_SEND_RADIO_FREQUENCE";
    private static final String ACTION_SEND_RADIO_FREQUENCE_NEW = "com.nwd.action.ACTION_SEND_RADIO_FREQUENCE_NEW";
    private int mRxPrefab = 0;
    private String mLastCanFrequency = "";

    private void sendFrequencyToCan(boolean force) {
        if (!mDirectRx || mContext == null) return;
        final String key = mCurrentFreq + "/" + mCurrentBand + "/" + mRxPs;
        if (!force && key.equals(mLastCanFrequency)) return;
        if (readMcuSource() != SOURCE_RADIO || isOemRadioServiceAvailable()) return;
        mLastCanFrequency = key;
        final byte band = (byte) mCurrentBand;
        final int freqUnits = (mCurrentBand < 3) ? mCurrentFreq / 10 : mCurrentFreq;
        try {
            final Intent i = new Intent(ACTION_SEND_RADIO_FREQUENCE);
            i.putExtra("extra_radio_frequence",
                    new com.nwd.radio.service.data.Frequency(band, freqUnits, mRxPs));
            i.putExtra("extra_radio_prestore_num", mRxPrefab);
            i.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            mContext.sendBroadcast(i);

            final Intent n = new Intent(ACTION_SEND_RADIO_FREQUENCE_NEW);
            n.putExtra("extra_frequence", freqUnits);
            n.putExtra("extra_band", band);
            mContext.sendBroadcast(n);
        } catch (Throwable t) {
            Log.w(TAG, "sendFrequencyToCan: " + t.getMessage());
        }
    }

    private void publishPendingPs(RadioEngineCallback cb) {
        final String ps = mRxPendingPs;
        mRxPendingPs = "";
        if (ps.isEmpty() || ps.equals(mRxPs)) return;
        if (ps.equals(mPrevStationPs)) {
            Log.d(TAG, "RX: PS «" + ps + "» es de la emisora anterior, se espera al nuevo");
            return;
        }
        mRxPs = ps;
        if (cb != null) cb.onRdsName(ps);
        sendFrequencyToCan(false);
    }

    /** Última frecuencia vista en tramas del MCU (independiente de la sintonía optimista de tune()). */
    private int mRxFreqKhz = -1;

    /** Marca el inicio de la ventana anti-rebote de Settings.System tras una orden de sintonía propia. */
    private void markTuneCommand(int freqKhz) {
        mPendingTuneFreq = freqKhz;
        mLastTuneCmdMs = android.os.SystemClock.elapsedRealtime();
        mMainHandler.post(this::resetRdsDedupe);
    }

    @Override public void tune(int freqKhz) {
        // La banda actual puede no casar con la frecuencia (p. ej. FM pedida estando en AM):
        // en ese caso el frame salía con banda AM y 101500 truncado a 16 bits.
        tuneWithBand(freqKhz, bandForFrequency(freqKhz, mCurrentBand));
    }

    /** Mantiene la banda actual si la frecuencia es de su rango; si no, FM1 (0) o AM1 (3). */
    private static int bandForFrequency(int freqKhz, int currentBand) {
        final boolean isFmFreq = freqKhz > 30000;
        final boolean isFmBand = currentBand < 3;
        if (isFmFreq == isFmBand) return currentBand;
        return isFmFreq ? 0 : 3;
    }

    /**
     * Sintonía que no llegó al MCU (kernel aún sin vincular, típico en el arranque): se reenvía
     * al conectar KernelService. Si el AIDL la entregó, reenviarla es inofensivo (misma frecuencia).
     */
    private volatile int mReplayTuneFreq = -1;
    private volatile int mReplayTuneBand = 0;
    private volatile int mLastRequestedFreq = -1;
    private volatile int mLastRequestedBand = 0;

    private void onKernelBound(boolean bound) {
        if (!bound) return;
        mMainHandler.post(() -> {
            if (mReleased) return;
            // Pedir el estado completo al MCU (frecuencia+PS, LOC, estéreo, máscara RDS, PTY…).
            if (mKernel != null && mKernel.isRxRegistered()) {
                requestMcuRadioInfo();
            }
            final int f = mReplayTuneFreq;
            if (f <= 0) return;
            final int b = mReplayTuneBand;
            mReplayTuneFreq = -1;
            // Solo si sigue siendo la última sintonía pedida por la app (no comparar con mCurrentFreq:
            // el servicio OEM puede haber avisado ya de 87,5 de arranque, que es justo lo que se corrige).
            if (f != mLastRequestedFreq || b != mLastRequestedBand) return;
            Log.i(TAG, "KernelService conectado: reenviando sintonía pendiente " + f + "/B" + b);
            tuneWithBand(f, b);
        });
    }
    @Override public void seekUp() {
        ensureRadioSource("seekUp");
        // Seek de emisora (salto de estación): actionType 3/4 en protocolo NWD.
        if (sendToMcu(Qs6KernelMcuClient.buildFmSearchUp(), "seekUp")) return;
        try { if (mAdapter != null) mAdapter.seek(true); } catch (Throwable ignored) {}
    }
    @Override public void seekDown() {
        ensureRadioSource("seekDown");
        if (sendToMcu(Qs6KernelMcuClient.buildFmSearchDown(), "seekDown")) return;
        try { if (mAdapter != null) mAdapter.seek(false); } catch (Throwable ignored) {}
    }
    
    @Override 
    public void setMute(boolean mute) { 
        mIsMute = mute; 
        // V22.5: En QS6, sendRadioCommand(0x05) cambia de banda.
        // Implementamos muteo vía cambio de fuente para asegurar silencio absoluto sin efectos secundarios.
        if (mute) switchToAndroidAudio();
        else switchToFmAudio();
    }
    @Override public void setBand(int band) {
        final boolean am = band >= 3;
        if (am != (mCurrentBand >= 3)) {
            if (am) goToAm(); else goToFm();
        } else {
            // Dentro de FM o de AM el MCU no tiene orden para elegir subbanda: sintonizar con ella.
            tuneWithBand(mCurrentFreq, band);
        }
    }

    /** Pasa a FM en la última frecuencia que recuerde el MCU. */
    public void goToFm() {
        sPinnedFmFreqKhz = -1;
        ensureRadioSource("goToFm");
        if (!useOemService()) {
            if (mRxBand >= 3) startBandSwitch(false, 0, 0);
            else sendToMcu(Qs6KernelMcuClient.buildFmGoToFm(), "goToFm");
            return;
        }
        tuneWithBand(87500, 0); // radio OEM que no es de MCU: no hay orden equivalente por AIDL
    }

    /** Pasa a AM en la última frecuencia que recuerde el MCU. */
    public void goToAm() {
        sPinnedFmFreqKhz = -1;
        ensureRadioSource("goToAm");
        if (!useOemService()) {
            if (mRxBand >= 0 && mRxBand < 3) startBandSwitch(true, 0, 3);
            else sendToMcu(Qs6KernelMcuClient.buildFmGoToAm(), "goToAm");
            return;
        }
        tuneWithBand(531, 3);
    }

    /** El servicio de radio OEM está activo y atiende por su cuenta las teclas del volante. */
    public boolean isOemRadioServiceAvailable() {
        return mContext != null && NWDTunerAdapter.isServiceAvailable(mContext);
    }

    /** La radio es la fuente de audio del equipo (o no se sabe). */
    public boolean isRadioSourceSelected() {
        final int src = readMcuSource();
        return src < 0 || src == SOURCE_RADIO;
    }

    @Override public void bandCycle() {
        sPinnedFmFreqKhz = -1; // el usuario cambia de banda: la que diga el MCU
        if (sendToMcu(Qs6KernelMcuClient.buildFmBandCycle(), "bandCycle")) return;
        try { if (mAdapter != null) mAdapter.bandCycle(); } catch (Throwable ignored) {}
    }

    @Override public String getEngineName() { return "QS6 (Modular)"; }
    @Override public int getCurrentFreq() { return mCurrentFreq; }
    @Override public int getCurrentBand() { return mCurrentBand; }
    @Override public void stopScan() {
        // El protocolo NWD no tiene orden de parada (ni acción del MCU ni broadcast que atienda la OEM):
        // resintonizar donde está el dial corta el seek. Probado en el G5 (15-dic-2026): corta en ~100 ms.
        Log.i(TAG, "stopScan: resintonizando " + mCurrentFreq + "/B" + mCurrentBand
                + " (buscando=" + mIsScanning + ")");
        tuneWithBand(mCurrentFreq, mCurrentBand);
    }

    @Override
    public boolean requestPlayAudio() {
        if (mReleased) return false; // motor cerrado: no volver a encender la radio
        Log.d(TAG, "QS6: requestPlayAudio -> SOURCE_RADIO (" + SOURCE_RADIO + ")");
        // Antes del anti-spam: aunque se suprima el broadcast, la intención es que la radio suene.
        mAudioReleased = false;
        try {
            // Anti-spam (arranque/recreate/resume)
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - mLastRequestPlayAudioWallMs < 1200L) {
                Log.d(TAG, "QS6: requestPlayAudio suppressed (burst)");
                return true;
            }
            mLastRequestPlayAudioWallMs = now;

            // 1. Cambio de fuente (Muestra volumen/MCU routing)
            Intent intentReq = new Intent(ACTION_REQUEST_CHANGE_SOURCE);
            intentReq.putExtra("extra_source_id", (byte) SOURCE_RADIO);
            mContext.sendBroadcast(intentReq);

            Intent intentDirect = new Intent(ACTION_CHANGE_SOURCE);
            intentDirect.putExtra("extra_source_id", (byte) SOURCE_RADIO);
            mContext.sendBroadcast(intentDirect);

            // 2. Activación de App FM (Crítico para InitFM en Sprd/AW)
            // RE §B.3: requiere extra_app_id=8 para pasar de launcher (4) a Radio.
            Intent intentApp = new Intent(ACTION_APP_IN_OUT);
            intentApp.putExtra("extra_app_id", APP_ID_RADIO);
            intentApp.putExtra("extra_app_operation", 1);
            intentApp.putExtra("extra_app_event", 0);
            mContext.sendBroadcast(intentApp);
            
            // V22.6: Asegurar que el sistema vea el cambio de fuente y el servicio activo
            syncToNwdSystemSettings(mCurrentFreq, mCurrentBand, "", true);
            
            return true;
        } catch (Throwable e) {
            Log.e(TAG, "QS6: Error grave activando audio FM", e);
            return false;
        }
    }

    @Override
    public void switchToAndroidAudio() {
        Log.d(TAG, "QS6: switchToAndroidAudio -> SOURCE_ANDROID");
        mAudioReleased = true;
        // El anti-ráfagas de requestPlayAudio() solo debe filtrar peticiones de radio repetidas.
        // Tras soltar la fuente, el siguiente desmute tiene que salir siempre: si no, un
        // mute→desmute rápido (<1,2 s) dejaba la fuente en Android con la UI «sonando».
        mLastRequestPlayAudioWallMs = 0L;
        try {
            // V22.6: Añadir broadcast de petición para mayor redundancia (simétrico a requestPlayAudio)
            Intent intentReq = new Intent(ACTION_REQUEST_CHANGE_SOURCE);
            intentReq.putExtra("extra_source_id", (byte) SOURCE_ANDROID);
            mContext.sendBroadcast(intentReq);

            Intent intent = new Intent(ACTION_CHANGE_SOURCE);
            intent.putExtra("extra_source_id", (byte) SOURCE_ANDROID);
            mContext.sendBroadcast(intent);

            // Notificamos salida de la App Radio (opcional, ayuda a liberar ARM FM)
            Intent intentApp = new Intent(ACTION_APP_IN_OUT);
            intentApp.putExtra("extra_app_id", APP_ID_RADIO);
            intentApp.putExtra("extra_app_operation", 0); // 0 = Out
            mContext.sendBroadcast(intentApp);
            
            // Forzar sincronización de claves de sistema para que el MCU vea el cambio de fuente.
            // Antes escribía source = mIsMute ? ANDROID : RADIO, y en closeDevice()/streaming
            // (mIsMute=false) dejaba mcu_current_source=RADIO → el siguiente arranque no pedía audio.
            syncToNwdSystemSettings(mCurrentFreq, mCurrentBand, "", false);
        } catch (Exception ignored) {}
    }

    @Override public void enforceAudioRecovery() { requestPlayAudio(); tune(mCurrentFreq); }
    @Override public void switchToFmAudio() { requestPlayAudio(); }
    @Override public boolean isOnlineStreamingActive() { return mOnlineStreamingActive; }
    @Override public void setOnlineStreamingActive(boolean active) { 
        mOnlineStreamingActive = active; 
        if (active) switchToAndroidAudio();
    }

    @Override public void toggleRdsFeature(int type) {
        final int bit;
        final boolean on;
        if (type == 1) {
            bit = RDS_BIT_AF;
            on = !mIsAfEnabled;
        } else if (type == 2) {
            // TA desactivado en NWD (14-dic-2026): al activarlo (máscara 0x8b) el MCU empezó a barrer el
            // dial buscando una emisora con tráfico y el kernel abrió la app de radio OEM.
            Log.i(TAG, "TA no disponible en NWD (desactivado: barre el dial y abre la app OEM)");
            return;
        } else if (type == 0) {
            // RDS global = bit 0x80: el MCU lo informa en su máscara (dt 0x08 = 0x80/0x88 en la prueba
            // del 14-dic-2026), así que existe aunque la app OEM no lo use.
            bit = RDS_BIT_GLOBAL;
            on = !mIsRdsGlobalEnabled;
            mIsRdsGlobalEnabled = on;
        } else {
            Log.d(TAG, "toggleRdsFeature(" + type + "): no soportado en QS6");
            return;
        }
        // Directo al MCU con la máscara completa que él mismo nos dio (como hace la OEM: dataType 0x08).
        final int mask = mRdsMask;
        if (mDirectRx && mask >= 0 && mKernel != null) {
            final int newMask = on ? (mask | bit) : (mask & ~bit);
            try {
                mKernel.requestRaw(Qs6KernelMcuClient.buildFmSetRdsState(newMask));
                Log.d(TAG, "RDS mask MCU 0x" + Integer.toHexString(mask) + " → 0x" + Integer.toHexString(newMask));
                return; // el MCU confirmará con dt 0x08
            } catch (Throwable t) {
                Log.w(TAG, "MCU setRdsState falló, respaldo AIDL: " + t.getMessage());
            }
        }
        if (mAdapter != null) mAdapter.setRDSState(bit, on);
    }
    
    @Override public boolean isAfEnabled() { return mIsAfEnabled; }
    @Override public boolean isTaEnabled() { return mIsTaEnabled; }
    @Override public boolean isTpEnabled() { return mIsTpEnabled; }
    @Override public boolean isScanning() { return mIsScanning; }
    @Override
    public void toggleDxLocal() {
        // UI espera "isLocal": true -> LOC (icono lleno), false -> DX.
        final boolean targetLocal = !mIsDxLocal;
        // Preferencia: MCU (KernelService) usando NearOn.
        if (!sendToMcu(Qs6KernelMcuClient.buildFmNearOn(targetLocal), "toggleDxLocal")) {
            // RE OEM: LOC es setNearOn (acción 8), no un bit RDS (antes se mandaba setRDSState(0x08)).
            try { if (mAdapter != null) mAdapter.setNearOn(targetLocal); } catch (Throwable ignored) {}
        }
        mIsDxLocal = targetLocal;
        mMainHandler.post(() -> {
            final RadioEngineCallback cb = mCallback;
            if (cb != null) cb.onDxLocalChanged(targetLocal);
        });
    }
    @Override public boolean isDxLocal() { return mIsDxLocal; }
    @Override public void setCallback(RadioEngineCallback cb) { this.mCallback = cb; }

    // === Métodos de compatibilidad para MainActivity y otros ===
    public boolean isNwdServiceBound() { return mAdapter != null && mAdapter.isConnected(); }

    /**
     * Inicio/fin del AutoScan lento (ScanManager). Todo va por MCU; aquí solo se mantiene la subbanda
     * FM pedida mientras el dial se mueve: si el MCU está en FM2, sus tramas cambiarían la banda de la
     * UI a mitad del barrido y las memorias se guardarían en otra.
     */
    public void setAutoScanActive(boolean active) {
        if (!active && sAutoScanActive && sPinnedFmFreqKhz > 0 && mCurrentBand < 3) {
            // Al terminar se conserva la etiqueta hasta que el MCU vuelva a moverse.
            sPinnedFmFreqKhz = mCurrentFreq;
        }
        sAutoScanActive = active;
    }

    // ------------------------------------------------------------
    // Subbanda FM fijada por la app. El MCU NWD no tiene orden para elegir FM1/FM2/FM3 dentro de FM
    // (OEM RadioManager.setCurrentFrequency solo manda 0x0C/0x0D para pasar entre FM y AM; la banda
    // de la trama de sintonía la ignora). Tras el prefeb() OEM del volante se queda en FM2 aunque
    // sintonicemos con banda 0. Mientras el MCU siga en la frecuencia que pidió la app, mostramos la
    // banda que pidió la app. Estático: Activity y servicio tienen cada uno su QS6Engine.
    // ------------------------------------------------------------
    private static volatile int sPinnedFmFreqKhz = -1;
    private static volatile int sPinnedFmBand = 0;
    private static volatile boolean sAutoScanActive = false;

    private static void pinFmBand(int freqKhz, int band) {
        if (band >= 0 && band < 3 && freqKhz > 30000) {
            sPinnedFmBand = band;
            sPinnedFmFreqKhz = freqKhz;
        } else {
            sPinnedFmFreqKhz = -1;
        }
    }

    private static int applyPinnedFmBand(int mcuBand, int freqKhz) {
        final int pf = sPinnedFmFreqKhz;
        if (pf <= 0 || mcuBand >= 3) return mcuBand;
        if (freqKhz != pf && !sAutoScanActive) {
            sPinnedFmFreqKhz = -1; // el MCU se ha ido a otra frecuencia: manda él
            return mcuBand;
        }
        return sPinnedFmBand;
    }

    private boolean sendTuneToMcu(int freqKhz, int band) {
        final int freqUnits = (band < 3) ? Math.max(0, freqKhz / 10) : Math.max(0, freqKhz);
        return sendToMcu(Qs6KernelMcuClient.buildFmTune(freqUnits, (byte) (band & 0xFF), 0), "tune");
    }

    // ------------------------------------------------------------
    // Paso FM↔AM. Probado en el G5 (15-dic-2026): estando en AM, el MCU ignora la sintonía de una
    // frecuencia FM (no contesta nada); antes hay que mandar «ir a FM» (0x0C) / «ir a AM» (0x0D), como
    // hace la OEM. Si hay un seek en marcha, esa orden solo lo corta y hay que repetirla. Se espera a
    // que el MCU informe de la banda nueva (~300 ms) y entonces se sintoniza. No se repite a ciegas:
    // 0x0D estando ya en AM1 pasa a AM2.
    // ------------------------------------------------------------
    private static final long BAND_SWITCH_RETRY_MS = 600L;
    private static final int BAND_SWITCH_MAX_TRIES = 3;
    /** Banda de la última trama del MCU, sin la subbanda fijada por la app; -1 = aún no se sabe. */
    private volatile int mRxBand = -1;
    private boolean mSwitchToAm;
    /** Sintonía tras el cambio; 0 = quedarse donde diga el MCU. */
    private int mSwitchFreq;
    private int mSwitchBand;
    private int mSwitchTries;
    private boolean mBandSwitchPending = false;

    private final Runnable mBandSwitch = new Runnable() {
        @Override
        public void run() {
            if (mReleased) return;
            if (mSwitchTries++ >= BAND_SWITCH_MAX_TRIES) {
                Log.w(TAG, "El MCU no pasa a " + (mSwitchToAm ? "AM" : "FM"));
                mBandSwitchPending = false;
                requestMcuRadioInfo(); // que la UI vuelva a lo que haya de verdad
                return;
            }
            sendToMcu(mSwitchToAm ? Qs6KernelMcuClient.buildFmGoToAm()
                    : Qs6KernelMcuClient.buildFmGoToFm(), "bandSwitch");
            mMainHandler.postDelayed(this, BAND_SWITCH_RETRY_MS);
        }
    };

    private void startBandSwitch(boolean toAm, int freqKhz, int band) {
        mMainHandler.post(() -> {
            mMainHandler.removeCallbacks(mBandSwitch);
            mSwitchToAm = toAm;
            mSwitchFreq = freqKhz;
            mSwitchBand = band;
            mSwitchTries = 0;
            mBandSwitchPending = true;
            mBandSwitch.run();
        });
    }

    /** Llega una frecuencia del MCU: si ya está en la banda pedida, terminar el cambio. */
    private void finishBandSwitchIfDone() {
        if (!mBandSwitchPending || (mRxBand >= 3) != mSwitchToAm) return;
        mBandSwitchPending = false;
        mMainHandler.removeCallbacks(mBandSwitch);
        if (mSwitchFreq > 0) sendTuneToMcu(mSwitchFreq, mSwitchBand);
    }

    public void tuneWithBand(int freqKhz, int band) {
        pinFmBand(freqKhz, band);
        mCurrentFreq = freqKhz;
        mCurrentBand = band;
        mLastRequestedFreq = freqKhz;
        mLastRequestedBand = band;
        markTuneCommand(freqKhz);
        ensureRadioSource("tune");
        if (mRxBand >= 0 && (mRxBand >= 3) != (band >= 3) && !useOemService()) {
            startBandSwitch(band >= 3, freqKhz, band);
            return;
        }
        mBandSwitchPending = false;
        mMainHandler.removeCallbacks(mBandSwitch);
        if (sendTuneToMcu(freqKhz, band)) {
            mReplayTuneFreq = -1;
            return;
        }
        mReplayTuneFreq = freqKhz;
        mReplayTuneBand = band;
        try { if (mAdapter != null) mAdapter.tuneWithBand(freqKhz, band); } catch (Throwable ignored) {}
    }
    public RadioEngineCallback getCallback() { return mCallback; }
    public void wakeNwdRadioFromEngineeringMenu() { requestPlayAudio(); }
    /** -1 = el servicio NWD aún no ha informado; 0 = mono; 1 = estéreo. Solo se escribe en main. */
    private volatile int mStereoPilot = -1;
    private volatile boolean mStereoDecoderOn = true;
    public boolean isStereoPilotReported() { return mStereoPilot >= 0; }
    public boolean isStereoDecoderEnabled() { return mStereoDecoderOn; }

    @Override
    public void stepUp() {
        ensureRadioSource("stepUp");
        // En QS6/NWD, el “paso fino” observado en campo se corresponde con ACTION (1,1)/(2,1).
        if (sendToMcu(Qs6KernelMcuClient.buildFmSeekUp(), "stepUp")) return;
        tune(mCurrentFreq + 50);
    }

    @Override
    public void stepDown() {
        ensureRadioSource("stepDown");
        if (sendToMcu(Qs6KernelMcuClient.buildFmSeekDown(), "stepDown")) return;
        tune(mCurrentFreq - 50);
    }
    @Override public void scan() {
        // Consigna: el autoscan lo gestionamos con nuestro ScanManager (no AMS/OEM).
        // Dejamos no-op para evitar disparar la app nativa/servicio OEM.
        Log.d(TAG, "scan(): no-op (ScanManager propio)");
    }
    @Override public boolean isStereo() {
        // Piloto real si el servicio NWD lo ha notificado; si no, respuesta conservadora (estéreo).
        final int pilot = mStereoPilot;
        return pilot < 0 || pilot == 1;
    }
    @Override public void setStereo(boolean enable) {
        mStereoDecoderOn = enable;
        // Preferencia: MCU (KernelService), acción 0x09 como la OEM. Fallback a AIDL.
        if (sendToMcu(Qs6KernelMcuClient.buildFmSetStereoOn(enable), "setStereo")) return;
        try { if (mAdapter != null) mAdapter.setStereoOn(enable); } catch (Throwable ignored) {}
    }
    @Override
    public void openEq(Context context) {
        if (context == null) return;
        try {
            // QS6/NWD: el DSP/EQ suele vivir en una app OEM. Probamos paquetes conocidos y, si falla,
            // usamos el panel genérico de AudioEffect o los ajustes de sonido.
            String[] pkgs = new String[] {
                    // Posibles nombres OEM (varían por ROM)
                    "com.nwd.audioset",
                    "com.nwd.soundeffect",
                    "com.nwd.soundeffects",
                    "com.nwd.dsp",
                    "com.nwd.eq",
                    // Paquetes comunes en otras plataformas soportadas
                    "com.qf.soundeffect",
                    "com.android.musicfx",
                    "com.android.soundfx",
            };
            for (String p : pkgs) {
                try {
                    android.content.Intent launch = context.getPackageManager().getLaunchIntentForPackage(p);
                    if (launch != null) {
                        launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        context.startActivity(launch);
                        Log.i(TAG, "QS6: EQ abierto: " + p);
                        return;
                    }
                } catch (Exception ignored) {
                }
            }

            // Fallback estándar Android: panel de efectos de audio.
            try {
                android.content.Intent i = new android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                // No atamos a una sesión concreta; algunos OEM ignoran EXTRA_AUDIO_SESSION.
                context.startActivity(i);
                Log.i(TAG, "QS6: EQ abierto via AudioEffect panel");
                return;
            } catch (Exception ignored) {
            }

            // Último fallback: ajustes de sonido
            try {
                android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS);
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                Log.i(TAG, "QS6: EQ fallback a ajustes de sonido");
            } catch (Exception e) {
                Log.w(TAG, "QS6: no se pudo abrir EQ", e);
            }
        } catch (Exception e) {
            Log.w(TAG, "QS6: openEq falló", e);
        }
    }

    /** Apertura “larga” del EQ: panel estándar Android (si existe) o ajustes de sonido. */
    public static void openAndroidAudioEffectPanel(Context context) {
        if (context == null) return;
        try {
            android.content.Intent i = new android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
            return;
        } catch (Exception ignored) {
        }
        try {
            android.content.Intent i = new android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } catch (Exception ignored) {
        }
    }
    @Override 
    public void closeDevice() {
        Log.d(TAG, "QS6: closeDevice -> Liberando recursos de audio");
        try {
            // 1. Apagar audio en MCU (si ya suena otra fuente, p. ej. Bluetooth, no tocarla)
            final boolean owns = ownsRadioSource();
            if (owns) switchToAndroidAudio();
            
            // 2. Mandar señal de salida ARM (RE §B.5)
            mContext.sendBroadcast(new Intent(ACTION_EXIT_ARM_FM_RAIDO));
            if (!owns) return;

            // 3. Notificar salida de App a través de SourceManager
            Intent intentApp = new Intent(ACTION_APP_IN_OUT);
            intentApp.putExtra("extra_app_id", APP_ID_RADIO);
            intentApp.putExtra("extra_app_operation", 0); // 0 = EXIT/OUT
            mContext.sendBroadcast(intentApp);
            // (Ya no se escribe nwd_radio_back_service_on: clave inexistente en la OEM.)
        } catch (Exception e) {
            Log.w(TAG, "Error en closeDevice", e);
        }
    }
    @Override
    public void gotoPreset(int index) {
        // En QS6, OpenRadioFM gestiona presets propios (SharedPreferences) desde MainActivity.
        // Este método se usa sobre todo por integraciones genéricas; si se llama aquí,
        // intentamos delegar al OEM “prefeb” cuando sea posible.
        try {
            if (mAdapter != null) {
                // No existe un "gotoPreset(index)" documentado en RadioFeature; prefeb navega por lista interna.
                // Mantenemos comportamiento no-op seguro.
                Log.d(TAG, "gotoPreset(" + index + "): no soportado por NWD prefeb (usa MainActivity presets)");
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void nextFavorite() {
        // NWD: prefeb(true) → siguiente “prefab/preset” del servicio OEM (si existe).
        try { if (mAdapter != null) mAdapter.prefeb(true); } catch (Throwable ignored) {}
    }

    @Override
    public void prevFavorite() {
        try { if (mAdapter != null) mAdapter.prefeb(false); } catch (Throwable ignored) {}
    }

    // =============================================================================================
    // RX “Shadow” (Settings.System) — para reducir dependencia de callbacks AIDL.
    // =============================================================================================

    private ContentObserver mNwdSettingsObserver;
    private boolean mObserversRegistered = false;

    private void registerNwdSettingsObservers() {
        if (mContext == null || mObserversRegistered) return;
        android.content.ContentResolver cr = mContext.getContentResolver();
        mNwdSettingsObserver = new ContentObserver(mMainHandler) {
            @Override
            public void onChange(boolean selfChange) {
                super.onChange(selfChange);
                try { pollNwdSettingsAndFire(); } catch (Throwable ignored) {}
            }
        };
        try { cr.registerContentObserver(Settings.System.getUriFor(KEY_NWD_RADIO_CURRENT_FREQ), false, mNwdSettingsObserver); } catch (Throwable ignored) {}
        try { cr.registerContentObserver(Settings.System.getUriFor(KEY_NWD_RADIO_CURRENT_BAND), false, mNwdSettingsObserver); } catch (Throwable ignored) {}
        try { cr.registerContentObserver(Settings.System.getUriFor(KEY_NWD_RADIO_CURRENT_PS_DATA), false, mNwdSettingsObserver); } catch (Throwable ignored) {}
        try { cr.registerContentObserver(Settings.System.getUriFor(KEY_NWD_RADIO_CURRENT_RT_MESSAGE), false, mNwdSettingsObserver); } catch (Throwable ignored) {}
        try { cr.registerContentObserver(Settings.System.getUriFor(KEY_NWD_RADIO_CURRENT_PTY), false, mNwdSettingsObserver); } catch (Throwable ignored) {}
        mObserversRegistered = true;
        // Primer pull inmediato
        try { pollNwdSettingsAndFire(); } catch (Throwable ignored) {}
    }

    private void unregisterNwdSettingsObservers() {
        if (mContext == null || !mObserversRegistered) return;
        try {
            if (mNwdSettingsObserver != null) {
                mContext.getContentResolver().unregisterContentObserver(mNwdSettingsObserver);
            }
        } catch (Throwable ignored) {
        } finally {
            mNwdSettingsObserver = null;
            mObserversRegistered = false;
        }
    }

    private void pollNwdSettingsAndFire() {
        if (mContext == null) return;
        if (mDirectRx) return; // con RX directo del MCU, Settings (escrito por el servicio OEM) sobra
        android.content.ContentResolver cr = mContext.getContentResolver();

        int band = mCurrentBand;
        int freqKhz = mCurrentFreq;
        try {
            band = Settings.System.getInt(cr, KEY_NWD_RADIO_CURRENT_BAND, mCurrentBand);
            int nwdFreq = Settings.System.getInt(cr, KEY_NWD_RADIO_CURRENT_FREQ, (band < 3) ? (mCurrentFreq / 10) : mCurrentFreq);
            freqKhz = (band < 3) ? (nwdFreq * 10) : nwdFreq;
        } catch (Throwable ignored) {}

        boolean bandChanged = (band != mCurrentBand);
        if (band != mCurrentBand) {
            mCurrentBand = band;
            if (mCallback != null) mCallback.onBandChanged(band);
        }
        boolean freqChanged = (freqKhz > 0 && freqKhz != mCurrentFreq);
        final long sinceTune = android.os.SystemClock.elapsedRealtime() - mLastTuneCmdMs;
        // Tras un tune propio, mientras Settings no refleje la frecuencia pedida, PS/RT/PTY de Settings
        // son de la emisora anterior: no pintarlos (antes solo se filtraba la frecuencia).
        final boolean staleRdsWindow = mPendingTuneFreq > 0
                && sinceTune < TUNE_SETTINGS_GUARD_MS
                && freqKhz != mPendingTuneFreq;
        if (freqChanged && mPendingTuneFreq > 0) {
            if (sinceTune < TUNE_SETTINGS_GUARD_MS && freqKhz != mPendingTuneFreq) {
                // Valor obsoleto de Settings (el MCU aún no escribió la nueva): no revertir.
                Log.d(TAG, "poll settings: ignorando freq " + freqKhz + " (tune pendiente a "
                        + mPendingTuneFreq + ", " + sinceTune + " ms)");
                freqChanged = false;
            } else {
                mPendingTuneFreq = -1;
            }
        }
        if (freqChanged) {
            mCurrentFreq = freqKhz;
            resetRdsDedupe();
            if (mCallback != null) mCallback.onFrequencyChanged(freqKhz);
        }
        if (bandChanged) resetRdsDedupe();

        if (staleRdsWindow) {
            Log.d(TAG, "poll settings: ignorando PS/RT/PTY (tune pendiente a " + mPendingTuneFreq + ")");
            return;
        }

        // PS: hex de 8 bytes (16 hex) según RE §D.4.
        // Sin repetir: nuestras propias escrituras del espejo redisparan este observer.
        try {
            String hexPs = Settings.System.getString(cr, KEY_NWD_RADIO_CURRENT_PS_DATA);
            String ps = decodeHexPsToString(hexPs);
            if (ps != null && !ps.isEmpty() && !ps.equals(mLastPsFired) && mCallback != null) {
                mLastPsFired = ps;
                mCallback.onRdsName(ps);
            }
        } catch (Throwable ignored) {}

        // RT/PTY: solo si el firmware publica claves (no garantizado).
        try {
            String rt = Settings.System.getString(cr, KEY_NWD_RADIO_CURRENT_RT_MESSAGE);
            // Limpiar RT si cambiamos a AM o si cambia banda/frecuencia (evita "RT pegado" al pasar por AM).
            if (mCurrentBand >= 3 || bandChanged || freqChanged) {
                clearRtIfNeeded(false);
            } else if (rt != null) {
                String trimmed = rt.trim();
                if (!trimmed.isEmpty() && !trimmed.equals(mLastRt) && mCallback != null) {
                    mLastRt = trimmed;
                    mCallback.onRdsText(trimmed);
                }
            }
        } catch (Throwable ignored) {}

        try {
            String pty = Settings.System.getString(cr, KEY_NWD_RADIO_CURRENT_PTY);
            if (pty != null) {
                pty = pty.trim();
                if (!pty.isEmpty() && !pty.equals(mLastPtyFired) && mCallback != null) {
                    mLastPtyFired = pty;
                    mCallback.onRdsPty(pty);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** Último PS/PTY emitido desde Settings (solo hilo principal); se olvida al cambiar de dial. */
    private String mLastPsFired = "";
    private String mLastPtyFired = "";

    private void resetRdsDedupe() {
        mLastPsFired = "";
        mLastPtyFired = "";
    }

    private void clearRtIfNeeded(boolean alsoClearSettings) {
        try {
            if (!mLastRt.isEmpty()) {
                mLastRt = "";
                if (mCallback != null) mCallback.onRdsText("");
            }
        } catch (Throwable ignored) {}

        if (!alsoClearSettings || mContext == null) return;
        try {
            Settings.System.putString(mContext.getContentResolver(), KEY_NWD_RADIO_CURRENT_RT_MESSAGE, "");
        } catch (Throwable ignored) {}
    }

    private static String decodeHexPsToString(String hex) {
        if (hex == null) return null;
        String clean = hex.trim().replace(" ", "");
        if (clean.isEmpty() || (clean.length() % 2) != 0) return null;
        int n = clean.length() / 2;
        if (n <= 0) return null;
        byte[] bytes = new byte[n];
        try {
            for (int i = 0; i < n; i++) {
                int hi = Character.digit(clean.charAt(i * 2), 16);
                int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
                if (hi < 0 || lo < 0) return null;
                bytes[i] = (byte) ((hi << 4) | lo);
            }
            String s = new String(bytes, "UTF-8");
            // El PS suele venir con padding \0 o espacios
            s = s.replace("\u0000", "").trim();
            return s;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * V22.5: Sincroniza el estado de OpenRadioFM con las claves de Settings.System de Nowada.
     * Esto permite que el MCUDeviceManager del sistema lea nuestra frecuencia y la envíe al MCU/LCD,
     * logrando independencia total de la app de radio nativa.
     */
    /** La radio es la fuente de audio actual (no muteada, sin streaming online, no liberada). */
    private boolean isRadioAudioActive() {
        return !mIsMute && !mOnlineStreamingActive && !mAudioReleased;
    }

    private void syncToNwdSystemSettings(int freqKhz, int band, String psName, boolean radioActive) {
        if (mContext == null) return;
        ContentResolver cr = mContext.getContentResolver();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(mContext)) {
            warnNwdSettingsMirrorOnce("Settings.System.canWrite=false");
            return;
        }
        int nwdFreq = (band < 3) ? freqKhz / 10 : freqKhz;
        boolean any = false;
        any |= safePutSystemInt(cr, KEY_NWD_RADIO_CURRENT_FREQ, nwdFreq);
        any |= safePutSystemInt(cr, KEY_NWD_RADIO_CURRENT_BAND, band);
        // mcu_current_source lo escribe el kernel NWD (SourceMgr/MCUDeviceManager) al cambiar de fuente;
        // si lo escribíamos nosotros, falseábamos el estado que lee maybeRequestPlayAudioOnStartup().
        // nwd_radio_back_service_on no aparece en ningún smali OEM: ya no se escribe.
        if (psName != null && !psName.isEmpty()) {
            try {
                String hexPs = bytesToHex(psName.getBytes("UTF-8"));
                if (hexPs.length() > 16) hexPs = hexPs.substring(0, 16);
                any |= safePutSystemString(cr, KEY_NWD_RADIO_CURRENT_PS_DATA, hexPs);
            } catch (Throwable ignored) {}
        }
        if (!any) {
            warnNwdSettingsMirrorOnce("claves NWD rechazadas por el sistema (p. ej. definidas como Secure)");
        }
    }

    private void warnNwdSettingsMirrorOnce(String reason) {
        if (mWarnedNwdSettingsMirrorUnavailable) return;
        mWarnedNwdSettingsMirrorUnavailable = true;
        Log.w(TAG, "Espejo NWD en Settings no disponible: " + reason
                + ". La UI RDS sigue por AIDL; si el equipo lo permite, concede modificación de ajustes del sistema.");
    }

    private static boolean safePutSystemInt(ContentResolver cr, String key, int value) {
        try {
            Settings.System.putInt(cr, key, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean safePutSystemString(ContentResolver cr, String key, String value) {
        try {
            Settings.System.putString(cr, key, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final char[] HEX_ARRAY = "0123456789ABCDEF".toCharArray();
    private static String bytesToHex(byte[] bytes) {
        char[] hexChars = new char[bytes.length * 2];
        for (int j = 0; j < bytes.length; j++) {
            int v = bytes[j] & 0xFF;
            hexChars[j * 2] = HEX_ARRAY[v >>> 4];
            hexChars[j * 2 + 1] = HEX_ARRAY[v & 0x0F];
        }
        return new String(hexChars);
    }

    /**
     * Arranque QS6: pedir SOURCE_RADIO solo si parece necesario.
     * Evita tocar audio si estamos muteados o en streaming.
     */
    private void maybeRequestPlayAudioOnStartup() {
        if (mContext == null) return;
        if (mIsMute) return;
        if (mOnlineStreamingActive) return;

        try {
            android.content.ContentResolver cr = mContext.getContentResolver();
            int source = Settings.System.getInt(cr, KEY_MCU_CURRENT_SOURCE, -1);
            int backSvc = Settings.System.getInt(cr, KEY_NWD_RADIO_BACK_SERVICE_ON, -1);

            // Si ya está en radio, no forzar.
            if (source == SOURCE_RADIO) {
                return;
            }
            // Si hay back service ON pero fuente desconocida, evitamos interferir en caliente.
            // Solo forzar si parece que la radio está "apagada" (backSvc==0) o sin dato.
            if (backSvc == 1 && source == -1) {
                return;
            }
        } catch (Throwable ignored) {
            // Si no podemos leer settings, dejamos el arranque neutro (sin forzar audio).
            return;
        }

        // Diferido: deja que el sistema asiente callbacks iniciales y evita choque con tune de arranque.
        mMainHandler.postDelayed(() -> {
            try {
                if (mReleased || mIsMute || mOnlineStreamingActive) return;
                requestPlayAudio();
            } catch (Throwable ignored) {}
        }, 450L);
    }
}
