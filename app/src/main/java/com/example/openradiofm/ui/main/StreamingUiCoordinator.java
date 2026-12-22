package com.example.openradiofm.ui.main;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;

import com.example.openradiofm.R;
import com.example.openradiofm.ui.theme.ThemeManager;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Streaming por red (ExoPlayer / {@link OnlineStreamManager}) frente a FM por hardware
 * ({@code mEngine} en {@link MainActivity}): listeners de stream, icono nube y
 * {@linkplain #updateDataActivityUi(MainActivity) actualización única} del indicador de datos.
 * (Fase 3 refactor 5.2.0.MCU.)
 */
public final class StreamingUiCoordinator {

    /** Opacidad del icono nube cuando hay logos online pero sin conectividad. */
    private static final float CLOUD_DATA_OFFLINE_ALPHA = 0.38f;

    /** Sin URL y sin internet: espera antes de repetir la búsqueda. */
    private static final long STREAM_LOOKUP_RETRY_MS = 5000L;

    /** Solo vale la última petición de stream (al saltar rápido de memoria). */
    private static final AtomicInteger sStreamRequest = new AtomicInteger();

    /** Comprobación diferida tras una frecuencia de paso (hilo principal). */
    private static Runnable sRecheck;

    /** Tiempo con la frecuencia quieta para dar por acabado un seek, y espera máxima en total. */
    private static final long EXIT_SETTLE_MS = 500L;
    private static final long EXIT_MAX_WAIT_MS = 10000L;

    /** Salida a FM pendiente (hilo principal). */
    private static Runnable sExitPending;
    private static int sExitFreq;
    private static long sExitDeadlineMs;

    private StreamingUiCoordinator() {}

    /** Audio por internet (no FM hardware). */
    private static boolean isOnlineStreamPlaying(MainActivity a) {
        return a.mOnlineStreamManager != null && a.mOnlineStreamManager.isPlaying();
    }

    private static boolean isOnlineStreamLoading(MainActivity a) {
        return a.mOnlineStreamManager != null && a.mOnlineStreamManager.isLoading();
    }

    /**
     * Conectividad a Internet (NetworkCapabilities). Independiente del estado del motor FM.
     */
    static boolean isInternetReachable(MainActivity a) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    a.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network net = cm.getActiveNetwork();
            if (net == null) return false;
            android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            Log.e(MainActivity.TAG, "isInternetReachable: Error checking connection", e);
            return false;
        }
    }

    static void ensureDataActivityIndicatorManager(MainActivity a) {
        if (a.mDataActivityIndicatorManager != null) return;
        if (a.ivDataActivity == null) return;
        if (a.mUiMediator.ivDataActivityIcon == null) return;
        a.mDataActivityIndicatorManager = new DataActivityIndicatorManager(
                a.mUiMediator.ivDataActivity, a.mUiMediator.ivDataActivityIcon);
    }

    /**
     * Punto único para pintar el icono de actividad de datos / streaming vs FM idle.
     */
    static void updateDataActivityUi(MainActivity a) {
        if (a.ivDataActivity == null) return;

        boolean offlineMode = a.mPrefs.getBoolean("pref_offline_mode", true);
        boolean onlineEnabled = !offlineMode;

        // Reloj monotónico: si la hora del sistema salta hacia atrás, la caché no caducaba en horas.
        long now = SystemClock.elapsedRealtime();
        boolean isConnected;
        if (now - a.mLastInternetCheckTime < 10000) {
            isConnected = a.mLastInternetCache;
        } else {
            isConnected = isInternetReachable(a);
            a.mLastInternetCache = isConnected;
            a.mLastInternetCheckTime = now;
        }

        boolean modeActive = OnlineModeState.get().isActive();
        // Con el modo encendido el icono sigue visible sin conexión: si no, no se podría salir.
        if (!onlineEnabled || (!isConnected && !modeActive)) {
            MainActivity.setVisibilityIfChanged(a.ivDataActivity, View.GONE);
            if (a.mUiMediator != null && a.mUiMediator.ivDataActivityIcon != null) {
                MainActivity.setVisibilityIfChanged(a.mUiMediator.ivDataActivityIcon, View.GONE);
            }
            if (a.mDataActivityIndicatorManager != null) {
                a.mDataActivityIndicatorManager.stop();
            }
            return;
        }

        ensureDataActivityIndicatorManager(a);
        if (a.mDataActivityIndicatorManager == null) return;

        boolean playing = isOnlineStreamPlaying(a);
        boolean loading = isOnlineStreamLoading(a);
        ThemeManager.Skin skin = a.mThemeManager != null ? a.mThemeManager.getActiveSkin() : null;
        int nightBlue = a.getResources().getColor(R.color.night_blue_primary, null);

        a.mDataActivityIndicatorManager.render(
                true,
                isConnected || modeActive,
                a.mActiveDataOps,
                playing,
                loading || (modeActive && !playing),
                skin,
                CLOUD_DATA_OFFLINE_ALPHA,
                nightBlue
        );
    }

    /** Busca el stream de la frecuencia y lo arranca; el modo online ya debe estar encendido. */
    static void startOnlineForFrequency(MainActivity a, int freq) {
        lookupStream(a, freq, sStreamRequest.incrementAndGet(), true);
    }

    private static void lookupStream(MainActivity a, int freq, int request, boolean first) {
        final int bgGen = a.getUiWorkGeneration();
        com.example.openradiofm.util.AppIoExecutor.execute(() -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            if (a.getUiWorkGeneration() != bgGen) return;
            if (request != sStreamRequest.get()) return;
            try {
                com.example.openradiofm.data.model.RadioStation station =
                        a.mRepository.getStationInfo(freq, null);
                String url = (station != null) ? station.getStreamUrl() : null;
                if (url == null || url.isEmpty()) {
                    if (first) {
                        a.runOnUiThread(() -> {
                            if (!a.isFinishing() && request == sStreamRequest.get()) {
                                a.showToast(a.getString(R.string.toast_stream_searching));
                            }
                        });
                    }
                    url = a.mRepository.resolveStreamUrlForFrequency(freq);
                }
                final String streamUrl = url;
                a.runOnUiThread(() -> {
                    if (a.getUiWorkGeneration() != bgGen || !isCurrentRequest(a, freq, request)) return;
                    if (streamUrl != null && !streamUrl.isEmpty()) {
                        a.mOnlineStreamManager.startStream(streamUrl);
                        a.showToast(a.getString(R.string.toast_stream_starting));
                    } else if (!OnlineStreamManager.isInternetValidated(a)) {
                        if (first) a.showToast(a.getString(R.string.toast_online_waiting));
                        a.getMainHandler().postDelayed(() -> {
                            if (isCurrentRequest(a, freq, request)) lookupStream(a, freq, request, false);
                        }, STREAM_LOOKUP_RETRY_MS);
                    } else {
                        a.showToast(a.getString(R.string.toast_stream_unavailable));
                        exitToFm(a, false);
                    }
                });
            } catch (Exception e) {
                Log.e(MainActivity.TAG, "Streaming: getStationInfo falló", e);
                a.runOnUiThread(() -> {
                    if (!isCurrentRequest(a, freq, request)) return;
                    a.showToast(a.getString(R.string.toast_station_load_error));
                    exitToFm(a, false);
                });
            }
        });
    }

    private static boolean isCurrentRequest(MainActivity a, int freq, int request) {
        if (a.isFinishing() || a.isDestroyed() || a.mOnlineStreamManager == null) return false;
        OnlineModeState mode = OnlineModeState.get();
        return request == sStreamRequest.get() && mode.isActive() && mode.streamFreq() == freq;
    }

    /** Apaga el modo online y vuelve a la FM. */
    static void exitToFm(MainActivity a, boolean toast) {
        OnlineModeState.get().deactivate();
        if (isOnlineStreamPlaying(a) || isOnlineStreamLoading(a)) {
            a.mOnlineStreamManager.stopStream();
        }
        updateDataActivityUi(a);
        if (toast) a.showToast(a.getString(R.string.toast_returning_fm));
    }

    /** Cambio de frecuencia ya aplicado (hilo principal). */
    static void onFrequencyChanged(MainActivity a, int freq) {
        boolean streamActive = isOnlineStreamPlaying(a) || isOnlineStreamLoading(a);
        OnlineModeState.Action action =
                OnlineModeState.get().onFrequencyChanged(freq, SystemClock.elapsedRealtime());
        if (streamActive || action != OnlineModeState.Action.NONE) {
            Log.i(MainActivity.TAG, "Modo online: frecuencia " + freq + " -> " + action);
        }
        switch (action) {
            case NONE:
                if (streamActive) a.mOnlineStreamManager.stopStream();
                break;
            case SWITCH:
                // Si aún se buscaba el primer stream, la FM sigue hasta tenerlo.
                if (streamActive) a.mOnlineStreamManager.prepareSwitch();
                startOnlineForFrequency(a, freq);
                break;
            case WAIT:
                scheduleRecheck(a);
                break;
            case EXIT:
                exitWhenFrequencySettles(a, freq);
                break;
            case KEEP:
            default:
                break;
        }
    }

    /**
     * Pedir el audio de la FM a mitad de un seek lo corta entre emisoras (visto en NWD): el stream
     * sigue hasta que la frecuencia se queda quieta. No se usa {@code isScanning()} porque K706 y
     * MT8163 (modo directo) no lo activan durante un seek.
     */
    private static void exitWhenFrequencySettles(MainActivity a, int freq) {
        long now = SystemClock.elapsedRealtime();
        if (sExitPending != null) {
            if (freq == sExitFreq) return; // aviso repetido: no alargar la espera
            a.getMainHandler().removeCallbacks(sExitPending);
        } else {
            sExitDeadlineMs = now + EXIT_MAX_WAIT_MS;
        }
        sExitFreq = freq;
        sExitPending = () -> {
            sExitPending = null;
            if (a.isFinishing() || a.isDestroyed()) return;
            if (OnlineModeState.get().shouldExitOnRecheck(a.mLastFreq, SystemClock.elapsedRealtime())) {
                exitToFm(a, true);
            }
        };
        a.getMainHandler().postDelayed(sExitPending,
                Math.max(0L, Math.min(EXIT_SETTLE_MS, sExitDeadlineMs - now)));
    }

    private static void scheduleRecheck(MainActivity a) {
        final long delay = OnlineModeState.PRESET_WINDOW_MS + 100L;
        if (sRecheck != null) a.getMainHandler().removeCallbacks(sRecheck);
        sRecheck = () -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            OnlineModeState mode = OnlineModeState.get();
            long now = SystemClock.elapsedRealtime();
            if (mode.inPresetWindow(now)) {
                a.getMainHandler().postDelayed(sRecheck, delay);
            } else if (mode.shouldExitOnRecheck(a.mLastFreq, now)) {
                exitToFm(a, true);
            }
        };
        a.getMainHandler().postDelayed(sRecheck, delay);
    }

    static void install(MainActivity a) {
        sExitPending = null;
        a.mOnlineStreamManager = new OnlineStreamManager(a, a.mPlaybackManager);
        a.mOnlineStreamManager.setListener(new OnlineStreamManager.StreamListener() {
            @Override
            public void onStreamStatusChanged(boolean isLoading, boolean isPlaying) {
                a.runOnUiThread(() -> updateDataActivityUi(a));
            }

            @Override
            public void onStreamError(String message) {
                a.runOnUiThread(() -> a.showToast(message));
            }

            @Override
            public void onStreamWaitingForNetwork() {
                a.runOnUiThread(() -> a.showToast(a.getString(R.string.toast_online_waiting)));
            }

            @Override
            public void onBeforeStreamStart() {
                a.removeHcnBindAfterHandoffCallbacks();
            }

            @Override
            public void onStreamStoppedMt8163() {
                com.example.openradiofm.data.source.MT8163Engine.setBlockHcnServiceBindAfterStreamEnd(true);
                try {
                    boolean mcuDirect = false;
                    try {
                        mcuDirect = com.example.openradiofm.data.source.MT8163Engine.isDirectModeEnabled(a);
                    } catch (Exception ignored) {}
                    if (!mcuDirect) {
                        android.content.Intent wakeIntent = new android.content.Intent("com.hcn.autoradio.FMRADIO_START");
                        wakeIntent.setPackage("com.hcn.autoradio");
                        wakeIntent.addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                        a.sendBroadcast(wakeIntent);
                    }
                } catch (Exception ignored) {}
                a.removeHcnBindAfterHandoffCallbacks();
            }
        });

        if (a.ivDataActivity != null) {
            a.ivDataActivity.setOnTouchListener((v, event) -> {
                if (a.mUiMediator.ivDataActivityIcon == null) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        a.mUiMediator.ivDataActivityIcon.setAlpha(0.42f);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        a.mUiMediator.ivDataActivityIcon.setAlpha(1.0f);
                        break;
                    default:
                        break;
                }
                return false;
            });

            a.ivDataActivity.setOnClickListener(v -> {
                if (OnlineModeState.get().isActive() || isOnlineStreamPlaying(a) || isOnlineStreamLoading(a)) {
                    exitToFm(a, true);
                    return;
                }

                int freq = (a.mEngine != null) ? a.mEngine.getCurrentFreq() : -1;
                if (freq <= 0) return;

                OnlineModeState.get().activate(freq);
                updateDataActivityUi(a);
                startOnlineForFrequency(a, freq);
            });

            a.ivDataActivity.setOnLongClickListener(v -> {
                int freq = (a.mEngine != null) ? a.mEngine.getCurrentFreq() : -1;
                if (freq > 0) {
                    a.showToast(a.getString(R.string.toast_station_cache_sync));
                    a.mRepository.clearCacheForFrequency(freq);

                    if (OnlineModeState.get().isActive() || isOnlineStreamPlaying(a) || isOnlineStreamLoading(a)) {
                        exitToFm(a, false);
                    }

                    final int bgGenCache = a.getUiWorkGeneration();
                    com.example.openradiofm.util.AppIoExecutor.execute(() -> {
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (a.getUiWorkGeneration() != bgGenCache) return;
                        a.mRepository.getStationInfo(freq, logoUrl -> {
                            String name = (a.mRdsManager != null) ? a.mRdsManager.getDisplayName(freq) : a.mLastPs;
                            a.runOnUiThread(() -> {
                                if (a.isFinishing() || a.isDestroyed()) return;
                                if (a.getUiWorkGeneration() != bgGenCache) return;
                                a.updateFrequencyDisplay(freq, name);
                            });
                        });
                    });
                }
                return true;
            });
        }

        updateDataActivityUi(a);
    }
}
