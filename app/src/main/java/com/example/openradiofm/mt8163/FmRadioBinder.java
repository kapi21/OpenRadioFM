package com.example.openradiofm.mt8163;

import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * v6: cliente mínimo del servicio de sistema {@code fmradio} (android.radio.IRadioPlayer) de las ROM HCN/MT8163.
 *
 * Habla por binder crudo, sin la app OEM {@code com.hcn.autoradio} ni la clase oculta {@code RadioPlayer}.
 * Códigos de transacción sacados de boot-carservices.vdex del HU (13-dic-2026, ver INFORMES/AUDITORIA_V6.md §6).
 * {@code RadioService} (system_server) traduce estas llamadas a paquetes MCU del grupo 0x10.
 */
public final class FmRadioBinder {
    private static final String TAG = "FmRadioBinder";
    private static final String SERVICE = "fmradio";
    private static final String DESCRIPTOR = "android.radio.IRadioPlayer";

    static final int TX_SCAN = 3;
    static final int TX_NEXT = 5;
    static final int TX_PREV = 6;
    static final int TX_STEP_UP = 7;
    static final int TX_STEP_DOWN = 8;
    static final int TX_GET_FREQ = 9;
    static final int TX_GET_REGION = 10;
    static final int TX_STEREO = 12;
    static final int TX_LOCAL = 13;
    static final int TX_SET_MUTE = 14;
    static final int TX_SET_UIBAND_INDEX_FREQ = 17;
    static final int TX_GET_UIBAND = 18;

    /** Valor de banda de RadioPlayer.BAND: (band << 8) + index. FM1 = 0x000, AM1 = 0x100. */
    public static final int BAND_FM1 = 0x000;
    public static final int BAND_AM1 = 0x100;

    private IBinder mBinder;

    /** @return true si este HU publica el servicio {@code fmradio} (sin conectarse). */
    public static boolean isServiceAvailable() {
        return new FmRadioBinder().connect();
    }

    /**
     * {@code fmradio} vive en system_server: si muere, Android entero se reinicia y nuestro proceso con él.
     * Solo lo registramos en el log para diagnóstico.
     */
    public void logDeath() {
        IBinder b = mBinder;
        if (b == null) return;
        try {
            b.linkToDeath(() -> Log.e(TAG, "fmradio ha muerto (reinicio de system_server)"), 0);
        } catch (Throwable ignored) {
        }
    }

    /** @return true si el servicio {@code fmradio} existe en este HU. */
    public boolean connect() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            mBinder = (IBinder) getService.invoke(null, SERVICE);
        } catch (Throwable t) {
            Log.w(TAG, "connect: ServiceManager no accesible", t);
            mBinder = null;
        }
        if (mBinder == null || !mBinder.isBinderAlive()) return false;
        // v6: otro HU podría publicar un "fmradio" distinto (p. ej. MediaTek AOSP): comprobar la interfaz.
        try {
            String d = mBinder.getInterfaceDescriptor();
            if (!DESCRIPTOR.equals(d)) {
                Log.w(TAG, "connect: fmradio con otra interfaz (" + d + "); no es el de HCN/MT8163");
                mBinder = null;
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "connect: no se pudo leer el descriptor de fmradio", t);
            mBinder = null;
            return false;
        }
        return true;
    }

    public boolean isConnected() {
        return mBinder != null && mBinder.isBinderAlive();
    }

    /** Sintoniza en la banda dada. index -1 = sin preset (igual que la app OEM al sintonizar a mano). */
    public boolean setUibandIndexFreq(int band, int index, int freqKhz) {
        return call(TX_SET_UIBAND_INDEX_FREQ, false, band, index, freqKhz) != null;
    }

    public boolean tuneFm(int freqKhz) {
        return setUibandIndexFreq(BAND_FM1, -1, freqKhz);
    }

    public boolean setMute(boolean mute) {
        return call(TX_SET_MUTE, false, mute ? 1 : 0) != null;
    }

    public boolean stepUp() { return call(TX_STEP_UP, true) != null; }

    public boolean stepDown() { return call(TX_STEP_DOWN, true) != null; }

    /** @return frecuencia actual en kHz, o -1 si falla. */
    public int getFreq() {
        Integer r = call(TX_GET_FREQ, true);
        return r != null ? r : -1;
    }

    /** @return valor de banda (ver {@link #BAND_FM1}), o -1 si falla. */
    public int getUiband() {
        Integer r = call(TX_GET_UIBAND, true);
        return r != null ? r : -1;
    }

    /**
     * Transacción síncrona. Si {@code readInt} es true devuelve el int de la respuesta; si no, 0 al ir bien.
     * Devuelve null ante cualquier fallo (servicio muerto, excepción remota).
     */
    private Integer call(int code, boolean readInt, int... args) {
        IBinder b = mBinder;
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            for (int a : args) data.writeInt(a);
            b.transact(code, data, reply, 0);
            reply.readException();
            return readInt ? reply.readInt() : 0;
        } catch (Throwable t) {
            Log.w(TAG, "call " + code + " falló", t);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
