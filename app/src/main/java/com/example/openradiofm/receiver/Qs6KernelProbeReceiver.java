package com.example.openradiofm.receiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.example.openradiofm.debug.Qs6KernelRxProbe;

/**
 * Dispara la sonda de recepción por KernelService (NWD/QS6). Solo desde adb: el manifiesto exige
 * android.permission.DUMP, que tiene el shell y ninguna app normal.
 *
 * adb shell am broadcast -a com.example.openradiofm.QS6_KERNEL_PROBE -n com.example.openradiofm/.receiver.Qs6KernelProbeReceiver --es op start
 *   op = start | stop | status | info   (info = pedir estado de radio 0x0E)
 *   --es types "03,01"  tipos de trama a recibir (hex, por defecto 03)
 *   --ez info false     no pedir estado al conectar
 * Ver: adb logcat -s Qs6KernelRx
 */
public final class Qs6KernelProbeReceiver extends BroadcastReceiver {
    public static final String ACTION = "com.example.openradiofm.QS6_KERNEL_PROBE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return;
        String op = intent.getStringExtra("op");
        if (op == null) op = "start";
        Qs6KernelRxProbe probe = Qs6KernelRxProbe.get(context);
        switch (op) {
            case "start":
                probe.start(parseTypes(intent.getStringExtra("types")), intent.getBooleanExtra("info", true));
                break;
            case "stop":
                probe.stop();
                break;
            case "info":
                probe.requestRadioInfo();
                break;
            case "status":
                probe.status();
                break;
            default:
                Log.w(Qs6KernelRxProbe.TAG, "op desconocida: " + op);
        }
    }

    private static byte[] parseTypes(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        String[] parts = s.split("[,\\s]+");
        byte[] out = new byte[parts.length];
        int n = 0;
        for (String p : parts) {
            try { out[n++] = (byte) Integer.parseInt(p.trim(), 16); } catch (Exception ignored) {}
        }
        if (n == 0) return null;
        byte[] r = new byte[n];
        System.arraycopy(out, 0, r, 0, n);
        return r;
    }
}
