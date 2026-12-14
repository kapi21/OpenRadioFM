package com.example.openradiofm.debug;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import com.example.openradiofm.ui.main.Qs6KernelMcuClient;

/**
 * Sonda de RECEPCIÓN directa del MCU en NWD/QS6 (v6, solo depuración, se dispara desde adb).
 *
 * Objetivo: comprobar si una app de terceros puede registrarse en KernelService
 * ({@code IKernelFeature.registCallback}, transacción 2) y recibir las tramas de radio (tipo 0x03)
 * sin pasar por {@code com.nwd.radio.service}. No toca el motor ni el audio: conexión propia al kernel.
 *
 * RE (smali kernel): KernelService reparte cada trama entrante a los callbacks de una RemoteCallbackList
 * cuyo {@code getCanResponseType()} contenga el tipo (KernelService.smali:2304-2322).
 * IKernelCallback: 1 = response(byte[]), 2 = responseSourceState(boolean), 3 = getCanResponseType() → byte[].
 */
public final class Qs6KernelRxProbe {
    public static final String TAG = "Qs6KernelRx";

    private static final String KERNEL_ACTION = "com.nwd.kernel.service.KernelService";
    private static final String KERNEL_PACKAGE = "com.nwd.kernel";
    private static final String FEATURE_DESC = "com.nwd.kernel.aidl.IKernelFeature";
    private static final String CALLBACK_DESC = "com.nwd.kernel.aidl.IKernelCallback";
    private static final int TX_REQUEST = 1;
    private static final int TX_REGIST_CALLBACK = 2;
    private static final int TX_UNREGIST_CALLBACK = 3;

    private static Qs6KernelRxProbe sInstance;

    private final Context mApp;
    private IBinder mKernel;
    private boolean mBindRequested;
    private boolean mRegistered;
    private volatile byte[] mTypes = new byte[] { 0x03 };
    private volatile boolean mRequestInfoOnConnect = true;
    private volatile int mFrames = 0;

    public static synchronized Qs6KernelRxProbe get(Context ctx) {
        if (sInstance == null) sInstance = new Qs6KernelRxProbe(ctx.getApplicationContext());
        return sInstance;
    }

    private Qs6KernelRxProbe(Context app) {
        mApp = app;
    }

    /** Oyente que el kernel ve como un IKernelCallback (Binder sin stub AIDL). */
    private final Binder mCallback = new Binder() {
        {
            attachInterface(null, CALLBACK_DESC);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            switch (code) {
                case 1: { // response(byte[])
                    data.enforceInterface(CALLBACK_DESC);
                    byte[] frame = data.createByteArray();
                    onFrame(frame);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                case 2: { // responseSourceState(boolean)
                    data.enforceInterface(CALLBACK_DESC);
                    boolean on = data.readInt() != 0;
                    Log.i(TAG, "responseSourceState(" + on + ")");
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                case 3: { // getCanResponseType(): lo pide el kernel en cada trama, responder rápido
                    data.enforceInterface(CALLBACK_DESC);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeByteArray(mTypes);
                    }
                    return true;
                }
                default:
                    return super.onTransact(code, data, reply, flags);
            }
        }
    };

    private final ServiceConnection mConn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.i(TAG, "KernelService conectado: " + name);
            synchronized (Qs6KernelRxProbe.this) {
                mKernel = service;
            }
            register();
            if (mRequestInfoOnConnect) requestRadioInfo();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "KernelService desconectado");
            synchronized (Qs6KernelRxProbe.this) {
                mKernel = null;
                mRegistered = false;
            }
        }
    };

    /** @param types tipos de trama a recibir (por defecto {0x03} = radio). */
    public synchronized void start(byte[] types, boolean requestInfo) {
        if (types != null && types.length > 0) mTypes = types;
        mRequestInfoOnConnect = requestInfo;
        mFrames = 0;
        Log.i(TAG, "start: tipos=" + hex(mTypes) + " requestInfo=" + requestInfo);
        if (mKernel != null) {
            register();
            if (requestInfo) requestRadioInfo();
            return;
        }
        if (mBindRequested) return;
        try {
            Intent i = new Intent(KERNEL_ACTION);
            i.setPackage(KERNEL_PACKAGE);
            mBindRequested = mApp.bindService(i, mConn, Context.BIND_AUTO_CREATE);
            Log.i(TAG, "bindService(KernelService) = " + mBindRequested);
        } catch (Throwable t) {
            Log.e(TAG, "bindService falló", t);
        }
    }

    public synchronized void stop() {
        Log.i(TAG, "stop: tramas recibidas=" + mFrames);
        if (mKernel != null && mRegistered) {
            transactBinder(TX_UNREGIST_CALLBACK, "unRegistCallback");
        }
        mRegistered = false;
        if (mBindRequested) {
            try { mApp.unbindService(mConn); } catch (Throwable ignored) {}
        }
        mBindRequested = false;
        mKernel = null;
    }

    public synchronized void status() {
        Log.i(TAG, "status: bound=" + (mKernel != null) + " registrado=" + mRegistered
                + " tipos=" + hex(mTypes) + " tramas=" + mFrames);
    }

    private synchronized void register() {
        if (mKernel == null || mRegistered) return;
        mRegistered = transactBinder(TX_REGIST_CALLBACK, "registCallback");
    }

    /** Pide al MCU el estado de radio (dataType 0x0E), para provocar tramas sin tocar el dial. */
    public synchronized void requestRadioInfo() {
        IBinder k = mKernel;
        if (k == null) {
            Log.w(TAG, "requestRadioInfo: kernel sin conectar");
            return;
        }
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(FEATURE_DESC);
            d.writeByteArray(Qs6KernelMcuClient.buildFmRequestRadioInfo());
            k.transact(TX_REQUEST, d, r, 0);
            r.readException();
            Log.i(TAG, "requestRadioInfo (0x0E) enviado");
        } catch (Throwable t) {
            Log.e(TAG, "requestRadioInfo falló", t);
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    private boolean transactBinder(int code, String what) {
        IBinder k = mKernel;
        if (k == null) return false;
        Parcel d = Parcel.obtain();
        Parcel r = Parcel.obtain();
        try {
            d.writeInterfaceToken(FEATURE_DESC);
            d.writeStrongBinder(mCallback);
            k.transact(code, d, r, 0);
            r.readException();
            Log.i(TAG, what + ": OK");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, what + ": FALLO (" + t + ")", t);
            return false;
        } finally {
            r.recycle();
            d.recycle();
        }
    }

    private void onFrame(byte[] f) {
        mFrames++;
        if (f == null) {
            Log.i(TAG, "RX null");
            return;
        }
        Log.i(TAG, "RX #" + mFrames + " len=" + f.length + " [" + hex(f) + "]" + describe(f));
    }

    /** Lectura orientativa según RadioProtocalUtil.smali (offset de datos = 5). */
    private static String describe(byte[] f) {
        if (f.length < 6 || f[2] != 0x03) return "";
        int dt = f[3] & 0xFF;
        switch (dt) {
            case 0x03:
                if (f.length >= 9) {
                    int band = f[5] & 0xFF;
                    int freq = (f[7] & 0xFF) | ((f[8] & 0xFF) << 8);
                    return " → FREQ band=" + band + " prefab=" + (f[6] & 0xFF) + " freq=" + freq
                            + (band < 3 ? " (" + (freq / 100.0) + " MHz)" : " kHz");
                }
                return " → FREQ (corta)";
            case 0x05: return " → NEAR/LOC " + (f[5] & 0xFF);
            case 0x07: return " → STEREO on/off " + (f[5] & 0xFF);
            case 0x08: return " → RDS mask 0x" + Integer.toHexString(f[5] & 0xFF);
            case 0x0B: return " → TA " + (f[5] & 0xFF);
            case 0x0D: return " → PTY " + (f[5] & 0xFF);
            case 0x0F: return " → RDS show " + (f[5] & 0xFF);
            case 0x10: return " → RT";
            case 0x11: return " → SCAN " + (f[5] & 0xFF);
            default:   return " → dt 0x" + Integer.toHexString(dt);
        }
    }

    static String hex(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder(b.length * 3);
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }
}
