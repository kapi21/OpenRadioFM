package com.example.openradiofm.ui.main;

import android.app.Dialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import android.view.Window;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.content.Context;
import androidx.appcompat.widget.SwitchCompat;
import android.widget.SeekBar;

import com.example.openradiofm.R;
import java.util.Locale;
import java.io.File;
import android.widget.Button;
import android.widget.ScrollView;
import java.text.SimpleDateFormat;
import java.util.Date;

public class EngineeringModeDialog extends Dialog {

    private final MainActivity mActivity;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Runnable mUpdateRunnable;
    private boolean mIsRunning = false;

    // UI Elements - RF
    private TextView tvSignalQualityIndex, tvStereoPilot, tvTunerMode, tvRssiBar, tvChipset;
    
    // UI Elements - RDS
    private TextView tvPsName, tvRtText, tvPiCode, tvPtyRaw, tvRdsSync, tvAfList;
    
    // UI Elements - System
    private TextView tvServiceLatency, tvMemoryUsage, tvDeviceInfo, tvRootStatus;
    
    // UI Elements - Assets
    private TextView tvAssetsInfo;

    // Log & Controls
    private TextView tvTerminalLog;
    private ScrollView scrollLog;
    private SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);

    // Dev toggles (MT8163)
    private SwitchCompat swMt8163GlobalStreamMute;
    private SwitchCompat swMt8163McuDirect;
    private SwitchCompat swMt8163McuInjectMuteKey;
    // Dev toggle (MTK8259)
    private SwitchCompat swMtk8259V5StreamMixerCompat;
    private SwitchCompat swDevAutoScanEnabled;
    private SwitchCompat swDevDayModeEnabled;
    private SwitchCompat swDevReliefHdEnabled;
    private SwitchCompat swDevFileLoggingEnabled;
    private SeekBar sbDevFileLogProfile;
    private TextView tvDevFileLogProfileValue;
    private android.content.SharedPreferences mPrefs;
    
    private int mLastFreq = -1;

    public EngineeringModeDialog(MainActivity activity) {
        super(activity);
        this.mActivity = activity;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_engineering_mode);

        if (getWindow() != null) {
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        }

        bindViews();
        setupControls();
        setupFmBridge();
        
        mIsRunning = true;
        logEvent("SYS", "ENGINEERING MATRIC INITIALIZED");
        String eng = (mActivity.mEngine != null && mActivity.mEngine.getEngineName() != null)
                ? mActivity.mEngine.getEngineName() : "?";
        logEvent("SYS", "MODE: " + mActivity.mMode + " | ENGINE: " + eng);
        startUpdateLoop();
    }

    private void bindViews() {
        mPrefs = mActivity.getSharedPreferences("RadioPresets", Context.MODE_PRIVATE);

        // RF
        tvSignalQualityIndex = findViewById(R.id.tvSignalQualityIndex);
        tvStereoPilot = findViewById(R.id.tvStereoPilot);
        tvTunerMode = findViewById(R.id.tvTunerMode);
        tvRssiBar = findViewById(R.id.tvRssiBar);
        tvChipset = findViewById(R.id.tvChipset);

        // RDS
        tvPsName = findViewById(R.id.tvPsName);
        tvRtText = findViewById(R.id.tvRtText);
        tvPiCode = findViewById(R.id.tvPiCode);
        tvPtyRaw = findViewById(R.id.tvPtyRaw);
        tvRdsSync = findViewById(R.id.tvRdsSync);
        tvAfList = findViewById(R.id.tvAfList);

        // System
        tvServiceLatency = findViewById(R.id.tvServiceLatency);
        tvMemoryUsage = findViewById(R.id.tvMemoryUsage);
        tvDeviceInfo = findViewById(R.id.tvDeviceInfo);
        tvRootStatus = findViewById(R.id.tvRootStatus);
        
        // Assets
        tvAssetsInfo = findViewById(R.id.tvAssetsInfo);
        
        // Log
        tvTerminalLog = findViewById(R.id.tvTerminalLog);
        scrollLog = findViewById(R.id.scrollLog);

        // Dev toggles
        swMt8163GlobalStreamMute = findViewById(R.id.swMt8163GlobalStreamMute);
        swMt8163McuDirect = findViewById(R.id.swMt8163McuDirect);
        swMt8163McuInjectMuteKey = findViewById(R.id.swMt8163McuInjectMuteKey);
        swMtk8259V5StreamMixerCompat = findViewById(R.id.swMtk8259V5StreamMixerCompat);
        swDevAutoScanEnabled = findViewById(R.id.swDevAutoScanEnabled);
        swDevDayModeEnabled = findViewById(R.id.swDevDayModeEnabled);
        swDevReliefHdEnabled = findViewById(R.id.swDevReliefHdEnabled);
        swDevFileLoggingEnabled = findViewById(R.id.swDevFileLoggingEnabled);
        sbDevFileLogProfile = findViewById(R.id.sbDevFileLogProfile);
        tvDevFileLogProfileValue = findViewById(R.id.tvDevFileLogProfileValue);
    }

    private void setupControls() {
        findViewById(R.id.btnCloseEng).setOnClickListener(v -> dismiss());
        findViewById(R.id.btnExitSystem).setOnClickListener(v -> dismiss());
        
        findViewById(R.id.btnTuneDown).setOnClickListener(v -> {
            if (mActivity.mEngine != null) {
                mActivity.mEngine.stepDown();
                logEvent("RF", "STEP_DOWN_CMD");
            }
        });
        
        findViewById(R.id.btnTuneUp).setOnClickListener(v -> {
            if (mActivity.mEngine != null) {
                mActivity.mEngine.stepUp();
                logEvent("RF", "STEP_UP_CMD");
            }
        });

        if (swMt8163GlobalStreamMute != null) {
            boolean enabled = true;
            try { enabled = mPrefs.getBoolean("pref_mt8163_global_stream_mute", true); }
            catch (Exception ignored) {}
            swMt8163GlobalStreamMute.setChecked(enabled);
            swMt8163GlobalStreamMute.setOnCheckedChangeListener((btn, checked) -> {
                try {
                    mPrefs.edit().putBoolean("pref_mt8163_global_stream_mute", checked).apply();
                } catch (Exception ignored) {}
                logEvent("DEV", "pref_mt8163_global_stream_mute=" + checked);
                if (checked) {
                    logEvent("WARN", "STREAM_MUSIC mute ON: puede silenciar Spotify/BT/Android Auto");
                }
            });
        }

        if (swMt8163McuDirect != null) {
            boolean enabled = false;
            try { enabled = mPrefs.getBoolean("pref_mt8163_mcu_direct", true); } // v6: por defecto ON
            catch (Exception ignored) {}
            boolean chipOk = com.example.openradiofm.data.source.MT8163Engine.isDirectModeSupportedChip();
            swMt8163McuDirect.setChecked(enabled && chipOk);
            swMt8163McuDirect.setEnabled(chipOk); // Junsun V7 / MT8768 y otros: siempre com.hcn.autoradio
            swMt8163McuDirect.setOnCheckedChangeListener((btn, checked) -> {
                try { mPrefs.edit().putBoolean("pref_mt8163_mcu_direct", checked).apply(); } catch (Exception ignored) {}
                logEvent("DEV", "pref_mt8163_mcu_direct=" + checked);
                logEvent("INFO", "Reinicia la app para aplicar (MT8163 sin com.hcn.autoradio)");
                // El motor vive en el servicio en primer plano: salir y volver no basta.
                mActivity.showToast("Para aplicarlo: Ajustes → Aplicaciones → OpenRadioFM → Forzar detención");
                if (checked && androidx.core.content.ContextCompat.checkSelfPermission(mActivity,
                        android.Manifest.permission.RECORD_AUDIO)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    // v6: sin la app OEM, el audio FM sale por el puente (AudioRecord 1998), que necesita micrófono.
                    androidx.core.app.ActivityCompat.requestPermissions(mActivity,
                            new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_FM_BRIDGE);
                }
            });
        }

        if (swMt8163McuInjectMuteKey != null) {
            boolean inj = true;
            try { inj = mPrefs.getBoolean("pref_mt8163_mcu_inject_mute_key", true); }
            catch (Exception ignored) {}
            swMt8163McuInjectMuteKey.setChecked(inj);
            swMt8163McuInjectMuteKey.setOnCheckedChangeListener((btn, checked) -> {
                try { mPrefs.edit().putBoolean("pref_mt8163_mcu_inject_mute_key", checked).apply(); }
                catch (Exception ignored) {}
                logEvent("DEV", "pref_mt8163_mcu_inject_mute_key=" + checked);
            });
        }

        if (swMtk8259V5StreamMixerCompat != null) {
            boolean enabled = false;
            try { enabled = mPrefs.getBoolean("pref_mtk8259_v5_stream_mixer_compat", false); }
            catch (Exception ignored) {}
            swMtk8259V5StreamMixerCompat.setChecked(enabled);
            swMtk8259V5StreamMixerCompat.setOnCheckedChangeListener((btn, checked) -> {
                try {
                    mPrefs.edit().putBoolean("pref_mtk8259_v5_stream_mixer_compat", checked).apply();
                } catch (Exception ignored) {}
                logEvent("DEV", "pref_mtk8259_v5_stream_mixer_compat=" + checked);
                if (checked) {
                    logEvent("WARN", "MTK8259 legacy mixer ON: solo Close/OpenRadioCh (tipo v5.0)");
                }
            });
        }

        DevAutoscanToggleHelper.bind(swDevAutoScanEnabled, mActivity);
        DevAutoscanToggleHelper.bindThresholdSeekBar(
                (android.widget.SeekBar) findViewById(R.id.sbDevAutoScanThreshold),
                findViewById(R.id.tvDevAutoScanThresholdValue),
                mActivity);

        // Kill-switch para Modo Día (si queda mal en algún dispositivo)
        if (swDevDayModeEnabled != null) {
            boolean on = true;
            try { on = mPrefs.getBoolean("pref_dev_day_mode_enabled", true); } catch (Exception ignored) {}
            swDevDayModeEnabled.setChecked(on);
            swDevDayModeEnabled.setOnCheckedChangeListener((btn, checked) -> {
                try { mPrefs.edit().putBoolean("pref_dev_day_mode_enabled", checked).apply(); } catch (Exception ignored) {}
                logEvent("DEV", "pref_dev_day_mode_enabled=" + checked);
                try {
                    if (!checked && mActivity.mThemeManager != null
                            && mActivity.mThemeManager.getActiveSkin() == com.example.openradiofm.ui.theme.ThemeManager.Skin.DAY_MODE) {
                        mActivity.mThemeManager.setSkin(com.example.openradiofm.ui.theme.ThemeManager.Skin.CLASSIC);
                        mActivity.applySkin(com.example.openradiofm.ui.theme.ThemeManager.Skin.CLASSIC);
                    }
                } catch (Exception ignored2) {}
            });
        }

        // Kill-switch: mostrar/ocultar Relieve HD en Ajustes premium
        if (swDevReliefHdEnabled != null) {
            boolean on = true;
            try { on = mPrefs.getBoolean("pref_dev_relief_hd_enabled", true); } catch (Exception ignored) {}
            swDevReliefHdEnabled.setChecked(on);
            swDevReliefHdEnabled.setOnCheckedChangeListener((btn, checked) -> {
                try { mPrefs.edit().putBoolean("pref_dev_relief_hd_enabled", checked).apply(); } catch (Exception ignored) {}
                logEvent("DEV", "pref_dev_relief_hd_enabled=" + checked);
                if (!checked) {
                    try {
                        mPrefs.edit().putBoolean("pref_relief_hd", false).apply();
                        mActivity.applyReliefHd(false);
                    } catch (Exception ignored2) {}
                }
            });
        }

        // Dev: log a fichero en RadioLogos
        if (swDevFileLoggingEnabled != null) {
            boolean on = false;
            try { on = mPrefs.getBoolean(com.example.openradiofm.utils.RadioActivityFileLogger.PREF_DEV_FILE_LOG_ENABLED, false); } catch (Exception ignored) {}
            swDevFileLoggingEnabled.setChecked(on);
            swDevFileLoggingEnabled.setOnCheckedChangeListener((btn, checked) -> {
                com.example.openradiofm.utils.RadioActivityFileLogger.onToggleChanged(mActivity, checked);
                logEvent("DEV", com.example.openradiofm.utils.RadioActivityFileLogger.PREF_DEV_FILE_LOG_ENABLED + "=" + checked);
            });
        }

        // Perfil (0..2): BASIC / MEDIUM / FULL
        if (sbDevFileLogProfile != null) {
            int prof = com.example.openradiofm.utils.RadioActivityFileLogger.PROFILE_BASIC;
            try { prof = mPrefs.getInt(com.example.openradiofm.utils.RadioActivityFileLogger.PREF_DEV_FILE_LOG_PROFILE,
                    com.example.openradiofm.utils.RadioActivityFileLogger.PROFILE_BASIC); } catch (Exception ignored) {}
            if (prof < 0) prof = 0;
            if (prof > 2) prof = 2;
            sbDevFileLogProfile.setProgress(prof);
            if (tvDevFileLogProfileValue != null) tvDevFileLogProfileValue.setText(profileLabel(prof));
            sbDevFileLogProfile.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    int p = Math.max(0, Math.min(progress, 2));
                    try { mPrefs.edit().putInt(com.example.openradiofm.utils.RadioActivityFileLogger.PREF_DEV_FILE_LOG_PROFILE, p).apply(); } catch (Exception ignored) {}
                    if (tvDevFileLogProfileValue != null) tvDevFileLogProfileValue.setText(profileLabel(p));
                    logEvent("DEV", com.example.openradiofm.utils.RadioActivityFileLogger.PREF_DEV_FILE_LOG_PROFILE + "=" + p);
                    try { com.example.openradiofm.utils.RadioActivityFileLogger.logBasic(mActivity, "DEV", "FILE_LOG_PROFILE=" + profileLabel(p)); } catch (Exception ignored2) {}
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }
    }

    private static String profileLabel(int p) {
        switch (p) {
            case 1: return "MEDIUM";
            case 2: return "FULL";
            default: return "BASIC";
        }
    }

    private void startUpdateLoop() {
        mUpdateRunnable = new Runnable() {
            @Override
            public void run() {
                if (!mIsRunning || !isShowing()) return;
                updateMetrics();
                checkAssets();
                mHandler.postDelayed(this, 1000);
            }
        };
        mHandler.post(mUpdateRunnable);
    }

    private void updateMetrics() {
        if (mActivity == null) return;

        try {
            // 1. RF
            int freq = (mActivity.mEngine != null) ? mActivity.mEngine.getCurrentFreq() : 0;
            if (freq != mLastFreq) {
                logEvent("RF", String.format(Locale.US, "FREQ_CHANGED -> %.2f MHz", freq / 1000.0f));
                mLastFreq = freq;
            }

            boolean isStereo = (mActivity.mEngine != null) && mActivity.mEngine.isStereo();
            boolean isDx = (mActivity.mEngine != null) && !mActivity.mEngine.isDxLocal();
            
            tvSignalQualityIndex.setText(mActivity.mRdsLockUiTick.hasLock ? "85% (RDS_LOCK)" : "40% (LOW)");
            tvStereoPilot.setText(isStereo ? "LOCKED (19kHz)" : "NO_PILOT");
            tvTunerMode.setText(isDx ? "DX (DISTANT)" : "LOC (LOCAL)");
            
            // RSSI Simulado
            int rssi = mActivity.mRdsLockUiTick.hasLock ? -60 : -95;
            StringBuilder bar = new StringBuilder("[");
            int bars = (rssi + 110) / 10;
            for(int i=0; i<10; i++) bar.append(i < bars ? "█" : "░");
            bar.append("]");
            tvRssiBar.setText(String.format(Locale.US, "[%ddBm] %s", rssi, bar.toString()));
            
            tvChipset.setText(mActivity.mEngine != null ? mActivity.mEngine.getEngineName().toUpperCase() : "N/A");

            // 2. RDS
            TextView mainRdsName = mActivity.findViewById(R.id.tvRdsName);
            TextView mainRdsInfo = mActivity.findViewById(R.id.tvRdsInfo);
            
            String ps = (mainRdsName != null) ? mainRdsName.getText().toString() : "N/A";
            String rt = (mainRdsInfo != null) ? mainRdsInfo.getText().toString() : "WAITING...";
            
            tvPsName.setText(ps);
            tvRtText.setText(rt.length() > 30 ? rt.substring(0, 27) + "..." : rt);
            tvPiCode.setText("WAITING...");
            tvPtyRaw.setText(mActivity.mCurrentPty != null ? mActivity.mCurrentPty : "00");
            tvRdsSync.setText(mActivity.mRdsLockUiTick.hasLock ? "LOCKED" : "SEARCHING");
            tvAfList.setText("ENABLE: " + (mActivity.mEngine != null && mActivity.mEngine.isAfEnabled()));

            // 3. System
            long start = System.nanoTime();
            if (mActivity.mEngine != null) mActivity.mEngine.getCurrentFreq();
            double latency = (System.nanoTime() - start) / 1000000.0;
            tvServiceLatency.setText(String.format(Locale.US, "%.2f ms", latency));

            long total = Runtime.getRuntime().totalMemory() / 1024 / 1024;
            long used = (total - (Runtime.getRuntime().freeMemory() / 1024 / 1024));
            tvMemoryUsage.setText(used + "MB / " + total + "MB");
            
            tvDeviceInfo.setText(android.os.Build.MODEL.toUpperCase());
            tvRootStatus.setText(new File("/system/xbin/su").exists() ? "GRANTED" : "DENIED");

        } catch (Exception e) {
            logEvent("ERR", e.getMessage());
        }
    }

    private void checkAssets() {
        File appDir = new File(mActivity.getExternalFilesDir(null) != null ? mActivity.getExternalFilesDir(null) : mActivity.getFilesDir(), "RadioLogos");
        File legacyDir = new File("/sdcard/RadioLogos");
        File dir = (legacyDir.exists() && legacyDir.isDirectory()) ? legacyDir : appDir;
        StringBuilder sb = new StringBuilder();
        sb.append("PATH...........: ").append(dir.getAbsolutePath()).append("\n");
        sb.append("DIR_STATUS....: ").append(dir.exists() ? "OK" : "MISSING").append("\n");
        
        File bg = new File(dir, "background.png");
        if (!bg.exists()) bg = new File(dir, "background.jpg");
        sb.append("BG_FILE.......: ").append(bg.exists() ? "FOUND (" + (bg.length()/1024) + "KB)" : "NOT_FOUND").append("\n");
        
        File car = new File(dir, "car_logo.png");
        sb.append("CAR_LOGO......: ").append(car.exists() ? "FOUND" : "NOT_FOUND").append("\n");
        
        File[] favs = dir.listFiles((d, name) -> name.endsWith(".fav"));
        sb.append("FAV_OBJECTS...: ").append(favs != null ? favs.length : 0).append(" FILES");
        
        tvAssetsInfo.setText(sb.toString());
    }

    private void logEvent(String tag, String msg) {
        if (tvTerminalLog == null) return;
        String entry = String.format("[%s] %s: %s\n", timeFormat.format(new Date()), tag, msg);
        mHandler.post(() -> {
            tvTerminalLog.append(entry);
            if (scrollLog != null) scrollLog.fullScroll(View.FOCUS_DOWN);
        });
    }

    // =============================================================================================
    // v6: prueba del puente FM MT8163 (fmradio + AudioRecord 1998 -> AudioTrack), sin com.hcn.autoradio
    // =============================================================================================

    private static final int REQ_RECORD_AUDIO_FM_BRIDGE = 6001;
    private final com.example.openradiofm.mt8163.FmRadioBinder mFmBinder =
            new com.example.openradiofm.mt8163.FmRadioBinder();
    private TextView tvFmBridgeStatus;

    private void setupFmBridge() {
        final android.widget.EditText etFreq = findViewById(R.id.etFmBridgeFreq);
        tvFmBridgeStatus = findViewById(R.id.tvFmBridgeStatus);
        View btnTune = findViewById(R.id.btnFmBridgeTune);
        View btnStart = findViewById(R.id.btnFmBridgeStart);
        View btnStop = findViewById(R.id.btnFmBridgeStop);
        if (etFreq == null || btnTune == null || btnStart == null || btnStop == null) return;

        final com.example.openradiofm.mt8163.FmAudioBridge bridge =
                com.example.openradiofm.mt8163.FmAudioBridge.get();
        bridge.setListener(mBridgeListener);
        setBridgeStatus(bridge.isRunning() ? "PUENTE: en marcha" : "PUENTE: parado");

        btnTune.setOnClickListener(v -> {
            int khz = parseFreqKhz(etFreq.getText().toString());
            if (khz <= 0) {
                logEvent("FM6", "Frecuencia no válida (ej. 87.6)");
                return;
            }
            if (!ensureFmBinder()) return;
            boolean ok = mFmBinder.tuneFm(khz);
            logEvent("FM6", "fmradio setUibandIndexFreq(FM1,-1," + khz + ") -> " + (ok ? "OK" : "FALLO"));
            mHandler.postDelayed(() -> logEvent("FM6", "fmradio getFreq=" + mFmBinder.getFreq()
                    + " uiband=" + mFmBinder.getUiband()), 600);
        });

        btnStart.setOnClickListener(v -> {
            if (androidx.core.content.ContextCompat.checkSelfPermission(mActivity,
                    android.Manifest.permission.RECORD_AUDIO)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                androidx.core.app.ActivityCompat.requestPermissions(mActivity,
                        new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO_FM_BRIDGE);
                logEvent("FM6", "Pide permiso de micrófono: acéptalo y pulsa AUDIO ON otra vez");
                return;
            }
            if (ensureFmBinder()) {
                logEvent("FM6", "fmradio setMute(false) -> " + (mFmBinder.setMute(false) ? "OK" : "FALLO"));
            }
            bridge.setListener(mBridgeListener);
            bridge.start();
            logEvent("FM6", "AudioRecord(1998) -> AudioTrack(MUSIC): arrancando");
            setBridgeStatus("PUENTE: arrancando...");
        });

        btnStop.setOnClickListener(v -> {
            bridge.stop();
            logEvent("FM6", "Puente parado");
        });
    }

    private boolean ensureFmBinder() {
        if (mFmBinder.isConnected() || mFmBinder.connect()) return true;
        logEvent("FM6", "Servicio fmradio NO disponible en este HU");
        return false;
    }

    /** "87.6" -> 87600; "87600" -> 87600. */
    private static int parseFreqKhz(String text) {
        try {
            double v = Double.parseDouble(text.trim().replace(',', '.'));
            if (v > 0 && v < 200) return (int) Math.round(v * 1000);
            if (v >= 200) return (int) Math.round(v);
        } catch (Exception ignored) {
        }
        return -1;
    }

    private void setBridgeStatus(String text) {
        mHandler.post(() -> {
            if (tvFmBridgeStatus != null) tvFmBridgeStatus.setText(text);
        });
    }

    private final com.example.openradiofm.mt8163.FmAudioBridge.Listener mBridgeListener =
            new com.example.openradiofm.mt8163.FmAudioBridge.Listener() {
                @Override
                public void onLevel(int peak, long bytesPerSecond) {
                    int pct = peak * 100 / 32767;
                    StringBuilder bar = new StringBuilder();
                    for (int i = 0; i < 20; i++) bar.append(i < pct / 5 ? '#' : '.');
                    setBridgeStatus("PUENTE: en marcha  nivel [" + bar + "] " + pct + "%  "
                            + (bytesPerSecond / 1024) + " KB/s");
                }

                @Override
                public void onError(String message) {
                    logEvent("FM6", "ERROR: " + message);
                    setBridgeStatus("PUENTE: error -> " + message);
                }

                @Override
                public void onStopped() {
                    setBridgeStatus("PUENTE: parado");
                }
            };

    @Override
    public void dismiss() {
        // El puente sigue sonando al cerrar el diálogo; solo soltamos la referencia a la UI.
        com.example.openradiofm.mt8163.FmAudioBridge.get().setListener(null);
        mIsRunning = false;
        mHandler.removeCallbacks(mUpdateRunnable);
        super.dismiss();
    }
}
