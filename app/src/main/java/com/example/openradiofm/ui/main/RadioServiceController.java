package com.example.openradiofm.ui.main;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import com.hcn.autoradio.IRadioServiceAPI;
import com.example.openradiofm.data.source.RadioEngine;
import com.example.openradiofm.data.source.MT8163Engine;
import com.example.openradiofm.data.source.FYTOemEngine;
import com.example.openradiofm.data.source.SpdEngine;
import com.example.openradiofm.service.RadioMediaService;
import com.ts.main.common.ITsCommon;
import com.ts.tsspeechlib.radio.ITsSpeechRadio;

import android.os.Build;

import java.util.List;

/**
 * Gestiona el descubrimiento de hardware y la conexión al servicio de radio
 * AIDL.
 */
public class RadioServiceController {
    private static final String TAG = "RadioServiceController";
    private static final String HCN_PKG = "com.hcn.autoradio";
    private static final String HCN_SERVICE_CLASS = "com.hcn.autoradio.service.FMPlugService";
    private static final String HCN_ACTION_CLASSIC = "com.hcn.autoradio.FM_PLUG_SERVICE";
    // Variante observada en la APK nativa “8581a”.
    private static final String HCN_ACTION_8581A = "com.hcn.radio.FM_PLUG_SERVICE";

    /** Evita ráfagas de bind a com.hcn.autoradio (varias instancias de este controller). */
    private static final Object sMt8163StartLock = new Object();
    private static long sLastMt8163StartWallMs;
    /** MT8163/HCN: mientras un bind está en vuelo, no reintentar (evita doble bind en onCreate/onResume). */
    private static boolean sMt8163BindInFlight;
    private static long sMt8163BindInFlightSinceElapsedMs;
    private static final long MT8163_BIND_IN_FLIGHT_SUPPRESS_MS = 8000L;

    /** Visible para LifecycleCoordinator: evita confundir cold start con force-stop. */
    public static boolean isMt8163HcnBindInFlight() {
        synchronized (sMt8163StartLock) {
            if (!sMt8163BindInFlight) return false;
            long now = SystemClock.elapsedRealtime();
            long since = sMt8163BindInFlightSinceElapsedMs > 0 ? (now - sMt8163BindInFlightSinceElapsedMs) : 0L;
            if (since >= 0L && since < MT8163_BIND_IN_FLIGHT_SUPPRESS_MS) {
                return true;
            }
            // Timeout: permitir reintento y no bloquear onResume.
            sMt8163BindInFlight = false;
            sMt8163BindInFlightSinceElapsedMs = 0L;
            return false;
        }
    }

    /**
     * Motor instanciado localmente (QS6/K706) compartido entre MainActivity y RadioMediaService.
     * Ambos crean su propio RadioServiceController; sin esto se llamaría a start() dos veces y habría
     * doble {@code QS6Engine} / doble bind a NWD.
     */
    private static volatile RadioEngine sSharedLocalEngine;
    private static final Object SHARED_LOCAL_ENGINE_LOCK = new Object();

    /**
     * Estado lógico compartido (QS6/K706): evita que MainActivity y RadioMediaService mantengan
     * estados divergentes (RDS/RT/frecuencia/mute) cuando ambos reciben callbacks del mismo engine.
     *
     * Nota: este controlador debe usar {@code getApplicationContext()} y no depender de Activity.
     */
    private static volatile RadioSessionController sSharedSessionController;
    private static final Object SHARED_SESSION_CONTROLLER_LOCK = new Object();

    public static RadioSessionController getOrCreateSharedSessionController(
            Context context,
            RadioEngine engine,
            SharedPreferences presetPrefs,
            SharedPreferences stationNamePrefs
    ) {
        if (engine == null || context == null) return null;
        synchronized (SHARED_SESSION_CONTROLLER_LOCK) {
            if (sSharedSessionController != null) return sSharedSessionController;
            try {
                // PlaybackManager se mantiene fuera de este estado compartido para no atarlo
                // a un Service o Activity específico. El control de audio se hace en cada capa.
                sSharedSessionController = new RadioSessionController(
                        context.getApplicationContext(),
                        engine,
                        null,
                        presetPrefs,
                        stationNamePrefs
                );
            } catch (Exception e) {
                Log.w(TAG, "No se pudo crear RadioSessionController compartido", e);
            }
            return sSharedSessionController;
        }
    }

    /**
     * Llamar desde {@link com.example.openradiofm.data.source.QS6Engine#release()},
     * {@link com.example.openradiofm.data.source.K706Engine#release()} o
     * {@link com.example.openradiofm.data.source.JancarIviEngine#release()} para no reutilizar un motor ya cerrado.
     */
    /**
     * MT8163/HCN: un solo {@code bindService} en MainActivity; el servicio reutiliza esta instancia
     * para widget launcher / MediaSession sin volver a enlazar.
     */
    public static void registerSharedMt8163Engine(RadioEngine engine) {
        if (!(engine instanceof MT8163Engine)) return;
        synchronized (SHARED_LOCAL_ENGINE_LOCK) {
            sSharedLocalEngine = engine;
            Log.d(TAG, "MT8163: motor HCN compartido registrado (RadioMediaService puede adjuntar)");
        }
    }

    /** @return motor MT8163 ya enlazado desde MainActivity, o null. */
    public static RadioEngine getSharedMt8163EngineForService() {
        synchronized (SHARED_LOCAL_ENGINE_LOCK) {
            return sSharedLocalEngine instanceof MT8163Engine ? sSharedLocalEngine : null;
        }
    }

    public static void clearSharedLocalEngineIfSame(RadioEngine engine) {
        if (engine == null) return;
        synchronized (SHARED_LOCAL_ENGINE_LOCK) {
            if (sSharedLocalEngine == engine) {
                sSharedLocalEngine = null;
                Log.d(TAG, "Motor local compartido liberado (referencia única)");
            }
        }
        synchronized (SHARED_SESSION_CONTROLLER_LOCK) {
            // Si el motor se libera, también invalidamos el estado compartido ligado a ese motor.
            if (sSharedSessionController != null) {
                sSharedSessionController = null;
                Log.d(TAG, "RadioSessionController compartido liberado");
            }
        }
    }

    /**
     * DEBUG/TOOLS: acceso de solo lectura al engine local compartido (K706/QS6/etc).
     * Usado por utilidades internas (p.ej. receivers de depuración) para mandar comandos al HAL
     * sin depender de la UI.
     */
    public static RadioEngine peekSharedLocalEngine() {
        synchronized (SHARED_LOCAL_ENGINE_LOCK) {
            return sSharedLocalEngine;
        }
    }

    public interface ServiceListener {
        void onModeDetected(MainActivity.FmMode mode);

        void onEngineReady(RadioEngine engine);

        void onServiceConnected(IRadioServiceAPI service);

        void onServiceDisconnected();
    }

    private final Context mContext;
    private final SharedPreferences mPrefs;
    private final ServiceListener mListener;
    private IRadioServiceAPI mRadioService;
    private boolean mBound = false;

    // --- Lógica TS (Topway/MTK8259) ---
    private ITsCommon mTsCommon;
    private ITsSpeechRadio mTsSpeechRadio;
    private boolean mTsCommonBound = false;
    private boolean mTsSpeechBound = false;

    private final ServiceConnection mTsCommonConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "TsCommon Connected");
            mTsCommon = ITsCommon.Stub.asInterface(service);
            checkAndStartTsEngine();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mTsCommon = null;
            mTsCommonBound = false;
        }
    };

    private final ServiceConnection mTsSpeechConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "TsSpeech Connected");
            mTsSpeechRadio = ITsSpeechRadio.Stub.asInterface(service);
            checkAndStartTsEngine();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mTsSpeechRadio = null;
            mTsSpeechBound = false;
        }
    };

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "Servicio conectado: " + name.flattenToShortString());
            mRadioService = "com.hcn.autoradio".equals(name.getPackageName())
                    ? com.example.openradiofm.data.source.HcnApiFactory.wrap(mContext, service)
                    : IRadioServiceAPI.Stub.asInterface(service);
            mBound = true;
            try {
                if ("com.hcn.autoradio".equals(name.getPackageName())) {
                    synchronized (sMt8163StartLock) {
                        sMt8163BindInFlight = false;
                        sMt8163BindInFlightSinceElapsedMs = 0L;
                    }
                }
            } catch (Exception ignored) {}

            // Re-evaluar modo basado en el paquete conectado
            MainActivity.FmMode newMode = MainActivity.FmMode.FM_BASICO;
            String pkg = name.getPackageName();
            if (pkg.equals("com.hcn.autoradio"))
                newMode = MainActivity.FmMode.FM_MT8163;
            else if (pkg.equals("com.nwd.radio.service"))
                newMode = MainActivity.FmMode.FM_QS6;

            if (mListener != null) {
                mListener.onModeDetected(newMode);
                mListener.onServiceConnected(mRadioService);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "Servicio DESCONECTADO (Muerte o force-stop): " + name.flattenToShortString());
            mRadioService = null;
            mBound = false;
            try {
                if ("com.hcn.autoradio".equals(name.getPackageName())) {
                    synchronized (sMt8163StartLock) {
                        sMt8163BindInFlight = false;
                        sMt8163BindInFlightSinceElapsedMs = 0L;
                    }
                }
            } catch (Exception ignored) {}
            if (mListener != null) {
                mListener.onServiceDisconnected();
            }
        }
    };

    public RadioServiceController(Context context, SharedPreferences prefs, ServiceListener listener) {
        this.mContext = context;
        this.mPrefs = prefs;
        this.mListener = listener;
    }

    /**
     * MT8163/HCN: un solo {@code bindService} debe vivir en MainActivity. RadioMediaService
     * no debe duplicar la vinculación (provoca force-stop en SourceService de algunos OEM).
     */
    public boolean isFmMt8163Mode() {
        return detectMode() == MainActivity.FmMode.FM_MT8163;
    }

    /** K706: modo MCU Topway; mandos en segundo plano dependen de sesión de medios + servicio en foreground. */
    public boolean isK706Mode() {
        return detectMode() == MainActivity.FmMode.FM_K706;
    }

    /** QS6 (NWD G5): mandos del volante e IPC NWD. */
    public boolean isQs6Mode() {
        return detectMode() == MainActivity.FmMode.FM_QS6;
    }

    /**
     * K706 y QS6 (NWD): el sistema suele enrutar teclas MEDIA / volante al reproductor “activo” o al
     * launcher si nuestra {@code MediaSession} no está en foreground; misma mitigación que K706.
     */
    public boolean isSteeringWheelMediaBridgeMode() {
        MainActivity.FmMode m = detectMode();
        return m == MainActivity.FmMode.FM_K706 || m == MainActivity.FmMode.FM_QS6;
    }

    /** Jancar IVI ({@code com.jancar.services} + IRadio). */
    public boolean isJancarIviMode() {
        return detectMode() == MainActivity.FmMode.FM_JANCAR_IVI;
    }

    public void start() {
        MainActivity.FmMode mode = detectMode();
        Log.i(TAG, "=> START() INVOCADO. MODO DETECTADO: " + mode);

        if (mListener != null) {
            mListener.onModeDetected(mode);
        }

        // Si es K706, no necesita servicio AIDL de tipo IRadioServiceAPI (usa
        // McuService)
        if (mode == MainActivity.FmMode.FM_K706) {
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof com.example.openradiofm.data.source.K706Engine) {
                        Log.i(TAG, "=> K706Engine ya activo — reutilizando instancia compartida");
                        if (mListener != null)
                            mListener.onEngineReady(sSharedLocalEngine);
                        return;
                    }
                    com.example.openradiofm.data.source.K706Engine engine = new com.example.openradiofm.data.source.K706Engine();
                    if (engine.init(mContext)) {
                        sSharedLocalEngine = engine;
                        if (mListener != null)
                            mListener.onEngineReady(engine);
                    } else {
                        Log.w(TAG, "Error iniciando K706Engine (init devolvió false)");
                    }
                }
                return;
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando K706Engine", e);
            }
        } else if (mode == MainActivity.FmMode.FM_QS6) {
            // V14.0: QS6 (NWD) ahora utiliza un engine que se auto-vincula (bindService
            // interno en init)
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof com.example.openradiofm.data.source.QS6Engine) {
                        Log.i(TAG, "=> QS6Engine ya activo — reutilizando instancia compartida (evita doble START MainActivity+RadioMediaService)");
                        if (mListener != null)
                            mListener.onEngineReady(sSharedLocalEngine);
                        return;
                    }
                    Log.i(TAG, "=> RAMA QS6 ALCANZADA. INSTANCIANDO MOTOR QS6Engine...");
                    com.example.openradiofm.data.source.QS6Engine engine = new com.example.openradiofm.data.source.QS6Engine();
                    Log.i(TAG, "=> QS6Engine INSTANCIADO OK. LLAMANDO A .init()...");
                    if (engine.init(mContext)) {
                        Log.i(TAG, "=> QS6Engine INIT EXITOSO. AVISANDO A LA INTERFAZ...");
                        sSharedLocalEngine = engine;
                        try {
                            Intent mediaSvc = new Intent(mContext, RadioMediaService.class);
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                mContext.startForegroundService(mediaSvc);
                            } else {
                                mContext.startService(mediaSvc);
                            }
                            Log.i(TAG, "QS6: RadioMediaService arrancado en paralelo (AudioFocus / sesión medios)");
                        } catch (Exception e) {
                            Log.w(TAG, "QS6: no se pudo arrancar RadioMediaService anticipado", e);
                        }
                        if (mListener != null)
                            mListener.onEngineReady(engine);
                    } else {
                        Log.w(TAG, "Error iniciando QS6Engine V14 (init devolvió false)");
                    }
                }
                return;
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando QS6Engine", e);
            }
        } else if (mode == MainActivity.FmMode.FM_SPD) {
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof SpdEngine) {
                        Log.i(TAG, "=> SpdEngine ya activo — reutilizando instancia compartida");
                        if (mListener != null) mListener.onEngineReady(sSharedLocalEngine);
                        return;
                    }
                    Log.i(TAG, "=> RAMA SPD ALCANZADA. INSTANCIANDO MOTOR SpdEngine...");
                    SpdEngine engine = new SpdEngine();
                    if (engine.init(mContext)) {
                        sSharedLocalEngine = engine;
                        if (mListener != null) mListener.onEngineReady(engine);
                    } else {
                        Log.w(TAG, "Error iniciando SpdEngine (init devolvió false)");
                    }
                }
                return;
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando SpdEngine", e);
            }
        } else if (mode == MainActivity.FmMode.FM_JANCAR_IVI) {
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof com.example.openradiofm.data.source.JancarIviEngine) {
                        Log.i(TAG, "=> JancarIviEngine ya activo — reutilizando instancia compartida");
                        if (mListener != null) {
                            mListener.onEngineReady(sSharedLocalEngine);
                        }
                        return;
                    }
                    Log.i(TAG, "tryStartJancarIviEngine(): iniciando motor Jancar IVI...");
                    com.example.openradiofm.data.source.JancarIviEngine engine =
                            new com.example.openradiofm.data.source.JancarIviEngine();
                    if (engine.init(mContext)) {
                        sSharedLocalEngine = engine;
                        try {
                            Intent mediaSvc = new Intent(mContext, RadioMediaService.class);
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                mContext.startForegroundService(mediaSvc);
                            } else {
                                mContext.startService(mediaSvc);
                            }
                            Log.i(TAG, "Jancar IVI: RadioMediaService arrancado (AudioFocus / sesión)");
                        } catch (Exception e) {
                            Log.w(TAG, "Jancar IVI: no se pudo arrancar RadioMediaService", e);
                        }
                        if (mListener != null) {
                            mListener.onEngineReady(engine);
                        }
                    } else {
                        Log.w(TAG, "Error iniciando JancarIviEngine (init devolvió false)");
                    }
                }
                return;
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando JancarIviEngine", e);
            }
        } else if (mode == MainActivity.FmMode.FM_FYT_OEM) {
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof FYTOemEngine) {
                        Log.i(TAG, "=> FYT/OEM: reutilizando instancia compartida");
                        if (mListener != null) mListener.onEngineReady(sSharedLocalEngine);
                        return;
                    }
                    FYTOemEngine engine = new FYTOemEngine();
                    if (engine.init(mContext)) {
                        sSharedLocalEngine = engine;
                        if (mListener != null) mListener.onEngineReady(engine);
                    } else {
                        Log.w(TAG, "Error iniciando FYTOemEngine (init devolvió false)");
                    }
                }
                return;
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando FYTOemEngine", e);
            }
        }

        if (mode == MainActivity.FmMode.FM_MT8163) {
            synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                if (sSharedLocalEngine instanceof MT8163Engine) {
                    Log.i(TAG, "=> MT8163: reutilizando motor ya enlazado (sin segundo bind HCN)");
                    if (mListener != null) {
                        mListener.onEngineReady(sSharedLocalEngine);
                    }
                    return;
                }
                // v6: modo directo (fmradio + puente de audio). No se hace bind a com.hcn.autoradio: despertarla
                // solo sirve para que SourceService la mate al arrancar nuestro audio (o nos mate a nosotros).
                // Dentro del cerrojo: Activity y servicio tienen cada uno su controller y no deben crear dos motores.
                if (MT8163Engine.canStartDirect(mPrefs)) {
                    Log.i(TAG, "=> MT8163 modo directo: motor sin com.hcn.autoradio");
                    MT8163Engine engine = new MT8163Engine();
                    if (engine.init(mContext.getApplicationContext())) {
                        sSharedLocalEngine = engine;
                        if (mListener != null) {
                            mListener.onEngineReady(engine);
                        }
                        return;
                    }
                    Log.w(TAG, "MT8163 modo directo: init falló; se intenta el modo com.hcn.autoradio");
                }
            }
            synchronized (sMt8163StartLock) {
                if (sMt8163BindInFlight) {
                    long now = SystemClock.elapsedRealtime();
                    long since = sMt8163BindInFlightSinceElapsedMs > 0 ? (now - sMt8163BindInFlightSinceElapsedMs) : 0L;
                    if (since >= 0L && since < MT8163_BIND_IN_FLIGHT_SUPPRESS_MS) {
                        Log.w(TAG, "MT8163: start() suprimido (bind HCN en vuelo hace " + since + "ms)");
                        return;
                    } else {
                        // Timeout: permitimos reintento.
                        sMt8163BindInFlight = false;
                        sMt8163BindInFlightSinceElapsedMs = 0L;
                    }
                }
            }
        }

        // Post-streaming en ROM OEM: bind a com.hcn.autoradio desde aquí dispara
        // SourceService.muxMediaPlayer → forceStopPackage(com.example.openradiofm).
        // onResume() ya omite el bind, pero start() se ejecuta antes (p. ej. recreación por layout).
        if (MT8163Engine.isHcnServiceBindBlockedAfterStreamEnd()) {
            Log.i(TAG, "start(): omitiendo conectarRadio() (bloqueo post-streaming; evita force-stop OEM)");
            return;
        }

        // Para MT8163 intentamos la vinculación AIDL clásica
        Log.i(TAG, "=> RAMA MT8163/Hcn ALCANZADA. LLAMANDO A conectarRadio().");
        synchronized (sMt8163StartLock) {
            long now = SystemClock.elapsedRealtime();
            if (now - sLastMt8163StartWallMs < 350) {
                Log.w(TAG, "conectarRadio: suprimido (ráfaga MT8163)");
                return;
            }
            sLastMt8163StartWallMs = now;
        }
        conectarRadio();
    }

    private void conectarRadio() {
        int engineIdx = mPrefs.getInt("pref_radio_engine", 0);
        String[][] allProviders = getAllProviders();

        // Si hay una selección manual de motor AIDL (3-6) o QS6 (2)
        if (engineIdx >= 2) {
            int targetIdx = -1;
            switch (engineIdx) {
                case 2:
                    targetIdx = 6;
                    break; // QS6
                case 3:
                    targetIdx = 0;
                    break; // MT8163/HCN
                case 4:
                    targetIdx = 1;
                    break; // MediaTek
                case 5:
                    targetIdx = 4;
                    break; // TopWay TS
                case 6:
                    targetIdx = 7; // Mediatek 8259/8667
                    break; 
                case 7:
                    targetIdx = 2; // Standard
                    break; // Mediatek 8259/8667
                default:
                    targetIdx = -1;
                    break;
            }

            // targetIdx 7 = motor TS (no es un proveedor AIDL): antes quedaba dentro del if de límites (solo hay 5)
            // y nunca se ejecutaba.
            if (targetIdx == 7) {
                tryStartTsEngine();
                return;
            }
            if (targetIdx >= 0 && targetIdx < allProviders.length) {
                if (bindToProvider(allProviders[targetIdx])) {
                    Log.d(TAG, "Forzando motor manual índice: " + engineIdx + " (Provider " + targetIdx + ")");
                    return;
                }
            }
        } else if (engineIdx == 0) {
            // Automatic detection logic
            MainActivity.FmMode detectedMode = detectMode();
            if (detectedMode == MainActivity.FmMode.FM_8259_8667) {
                tryStartTsEngine();
                return;
            }
        }

        boolean bound = false;
        for (String[] provider : allProviders) {
            if (bindToProvider(provider)) {
                bound = true;
                break;
            }
        }

        if (!bound) {
            Log.w(TAG, "No se pudo vincular a ningún proveedor RDS/AIDL.");
        }
    }

    private boolean bindToProvider(String[] provider) {
        // MT8163/HCN: algunas ROM anuncian el servicio con action alternativa (8581a).
        // Para que el modo automático sea robusto, probamos ambas actions en un solo “provider”.
        if (HCN_PKG.equals(provider[0]) && HCN_ACTION_CLASSIC.equals(provider[1])) {
            if (bindToHcnBestEffort()) {
                return true;
            }
            // Si falla, devolvemos false y dejamos que la detección siga con otros engines.
            return false;
        }

        Intent intent = new Intent(provider[1]);
        intent.setPackage(provider[0]);
        // provider puede ser { pkg, action } o { pkg, action, serviceClass }.
        if (provider.length >= 3 && provider[2] != null && !provider[2].isEmpty()) {
            intent.setComponent(new ComponentName(provider[0], provider[2]));
        }
        // V21.4: Asegurar que se incluya el flag por si el paquete está force-stopped
        intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        try {
            if (mContext.bindService(intent, mConnection, Context.BIND_AUTO_CREATE)) {
                Log.d(TAG, "Vinculando a proveedor: " + provider[0]);
                mBound = true;
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private boolean bindToHcnBestEffort() {
        // 1) Action clásica por package
        try {
            Intent i = new Intent(HCN_ACTION_CLASSIC);
            i.setPackage(HCN_PKG);
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            if (mContext.bindService(i, mConnection, Context.BIND_AUTO_CREATE)) {
                Log.d(TAG, "Vinculando a proveedor HCN (classic)");
                mBound = true;
                synchronized (sMt8163StartLock) {
                    sMt8163BindInFlight = true;
                    sMt8163BindInFlightSinceElapsedMs = SystemClock.elapsedRealtime();
                }
                return true;
            }
        } catch (Exception ignored) {}

        // 2) Variante 8581a: action distinta + ComponentName explícito
        try {
            Intent i2 = new Intent(HCN_ACTION_8581A);
            i2.setComponent(new ComponentName(HCN_PKG, HCN_SERVICE_CLASS));
            i2.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            if (mContext.bindService(i2, mConnection, Context.BIND_AUTO_CREATE)) {
                Log.d(TAG, "Vinculando a proveedor HCN (8581a action+component)");
                mBound = true;
                synchronized (sMt8163StartLock) {
                    sMt8163BindInFlight = true;
                    sMt8163BindInFlightSinceElapsedMs = SystemClock.elapsedRealtime();
                }
                return true;
            }
        } catch (Exception ignored) {}

        return false;
    }

    private MainActivity.FmMode detectMode() {
        int engineIdx = mPrefs.getInt("pref_radio_engine", 0);

        // Prioridad: Selección manual del usuario
        if (engineIdx == 1) return MainActivity.FmMode.FM_K706;
        if (engineIdx == 2) return MainActivity.FmMode.FM_QS6;
        if (engineIdx >= 3 && engineIdx <= 5) return MainActivity.FmMode.FM_MT8163;
        // Índices = orden de DialogManager.showEngineSelector (6 = MediaTek 8259/8667, 7 = Android estándar).
        // Antes estaban cruzados: elegir 8259 daba modo básico y «Estándar» arrancaba el modo TS.
        if (engineIdx == 6) return MainActivity.FmMode.FM_8259_8667;
        if (engineIdx == 7) return MainActivity.FmMode.FM_BASICO;
        if (engineIdx == 8) return MainActivity.FmMode.FM_JANCAR_IVI;

        // Si es Automático (0), intentamos detectar el hardware
        if (FYTOemEngine.isFytOemAvailable(mContext)) return MainActivity.FmMode.FM_FYT_OEM;
        if (isTS8259()) return MainActivity.FmMode.FM_8259_8667;
        if (isQS6()) return MainActivity.FmMode.FM_QS6;
        if (isK706()) return MainActivity.FmMode.FM_K706;
        if (isSpd()) return MainActivity.FmMode.FM_SPD;
        if (isJancarIvi()) return MainActivity.FmMode.FM_JANCAR_IVI;
        if (hasCarRadioService()) return MainActivity.FmMode.FM_MT8163;
        return MainActivity.FmMode.FM_BASICO;
    }

    private boolean isTS8259() {
        try {
            // El colaborador indica que el nombre correcto es com.ts.MainUI (mayúsculas importan)
            mContext.getPackageManager().getPackageInfo("com.ts.MainUI", 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isK706() {
        try {
            Object service = mContext.getSystemService("mcu_service");
            return service != null && service.getClass().getName().contains("McuManager");
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isQS6() {
        try {
            mContext.getPackageManager().getPackageInfo("com.nwd.radio.service", 0);
            return true;
        } catch (Exception e) {
            // Algunas ROM NWD exponen la radio OEM como app (com.nwd.radio) en lugar del servicio.
            try {
                mContext.getPackageManager().getPackageInfo("com.nwd.radio", 0);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    private boolean isSpd() {
        try {
            mContext.getPackageManager().getPackageInfo("com.spd.radio", 0);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isJancarIvi() {
        return com.example.openradiofm.data.source.JancarIviEngine.isJancarIviAvailable(mContext);
    }

    private boolean hasCarRadioService() {
        PackageManager pm = mContext.getPackageManager();
        int engineIdx = mPrefs.getInt("pref_radio_engine", 0);
        String[][] allProviders = getAllProviders();

        if (engineIdx > 0) {
            int target = engineIdx - 1;
            if (target < allProviders.length) {
                return checkProvider(pm, allProviders[target]);
            }
        }

        for (String[] provider : allProviders) {
            if (checkProvider(pm, provider))
                return true;
        }
        return false;
    }

    private boolean checkProvider(PackageManager pm, String[] provider) {
        try {
            // MT8163/HCN: en automático, considera “disponible” si responde a cualquiera de las actions.
            if (HCN_PKG.equals(provider[0]) && HCN_ACTION_CLASSIC.equals(provider[1])) {
                Intent i = new Intent(HCN_ACTION_CLASSIC);
                i.setPackage(HCN_PKG);
                List<ResolveInfo> list = pm.queryIntentServices(i, 0);
                if (list != null && !list.isEmpty()) return true;

                Intent i2 = new Intent(HCN_ACTION_8581A);
                i2.setComponent(new ComponentName(HCN_PKG, HCN_SERVICE_CLASS));
                List<ResolveInfo> list2 = pm.queryIntentServices(i2, 0);
                return list2 != null && !list2.isEmpty();
            }

            Intent intent = new Intent(provider[1]);
            intent.setPackage(provider[0]);
            if (provider.length >= 3 && provider[2] != null && !provider[2].isEmpty()) {
                intent.setComponent(new ComponentName(provider[0], provider[2]));
            }
            List<ResolveInfo> list = pm.queryIntentServices(intent, 0);
            return list != null && !list.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private String[][] getAllProviders() {
        return new String[][] {
                { HCN_PKG, HCN_ACTION_CLASSIC }, // MT8163/HCN (incluye fallback 8581a en bind/check)
                { "com.mediatek.fmradio", "com.mediatek.fmradio.IFmRadioService" }, // MediaTek
                { "com.android.fmradio", "com.android.fmradio.IFmRadioService" }, // Standard
                { "com.android.fmradio", "com.android.fmradio.FmRadioService" }, // Standard (Alt)
                { "com.syu.radio", "com.syu.radio.IRadioService" } // SYU
        };
    }

    private void tryStartTsEngine() {
        Log.i(TAG, "tryStartTsEngine(): Iniciando vínculo doble TS para motor MTK8259...");
        conectarTsCommon();
        conectarTsSpeechRadio();
    }

    private void conectarTsCommon() {
        Intent intent = new Intent();
        intent.setClassName("com.ts.MainUI", "com.ts.main.common.MainUI");
        try {
            mTsCommonBound = mContext.bindService(intent, mTsCommonConnection, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            mTsCommonBound = false;
            Log.w(TAG, "conectarTsCommon: bindService falló", e);
        }
    }

    private void conectarTsSpeechRadio() {
        Intent intent = new Intent();
        intent.setClassName("com.ts.MainUI", "com.ts.tsspeechlib.radio.TsRadioService");
        try {
            mTsSpeechBound = mContext.bindService(intent, mTsSpeechConnection, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            mTsSpeechBound = false;
            Log.w(TAG, "conectarTsSpeechRadio: bindService falló", e);
        }
    }

    private void checkAndStartTsEngine() {
        if (mTsCommon != null && mTsSpeechRadio != null) {
            try {
                synchronized (SHARED_LOCAL_ENGINE_LOCK) {
                    if (sSharedLocalEngine instanceof com.example.openradiofm.data.source.MTK8259_8667Engine) {
                        com.example.openradiofm.data.source.MTK8259_8667Engine shared =
                                (com.example.openradiofm.data.source.MTK8259_8667Engine) sSharedLocalEngine;
                        if (shared.isAlive()) {
                            if (mListener != null) mListener.onEngineReady(shared);
                            return;
                        }
                        Log.w(TAG, "MTK8259_8667: motor compartido cerrado/muerto, se crea uno nuevo");
                        sSharedLocalEngine = null;
                        try { shared.release(false); } catch (Exception ignored) {}
                    }
                    com.example.openradiofm.data.source.MTK8259_8667Engine engine =
                            new com.example.openradiofm.data.source.MTK8259_8667Engine(mTsCommon, mTsSpeechRadio);
                    if (engine.init(mContext)) {
                        sSharedLocalEngine = engine;
                        if (mListener != null) mListener.onEngineReady(engine);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "Error iniciando MTK8259_8667Engine", e);
            }
        }
    }

    public void release() {
        try {
            if (mBound) {
                mContext.unbindService(mConnection);
            }
        } catch (Exception ignored) {
        } finally {
            mBound = false;
            mRadioService = null;
        }
        try {
            if (mTsCommonBound) {
                mContext.unbindService(mTsCommonConnection);
                mTsCommonBound = false;
            }
        } catch (Exception ignored) {}
        try {
            if (mTsSpeechBound) {
                mContext.unbindService(mTsSpeechConnection);
                mTsSpeechBound = false;
            }
        } catch (Exception ignored) {}
        mTsCommon = null;
        mTsSpeechRadio = null;
    }
}
