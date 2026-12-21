package com.example.openradiofm.data.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class K706CallModeTrackerTest {

    @Test
    public void llamadaCompleta_unStartYUnEnd() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(0L);
        int starts = 0;
        int ends = 0;
        int[] modos = {0, 1, 1, 2, 2, 2, 0, 0, 0};
        long[] tiempos = {0, 500, 1000, 1500, 2000, 2500, 3000, 3500, 4200};
        for (int i = 0; i < modos.length; i++) {
            int ev = t.onSample(modos[i], tiempos[i]);
            if (ev == K706CallModeTracker.EVENT_CALL_START) starts++;
            if (ev == K706CallModeTracker.EVENT_CALL_END) ends++;
        }
        assertEquals(1, starts);
        assertEquals(1, ends);
        assertFalse(t.isInCall());
    }

    @Test
    public void primeraMuestraDeLlamadaDaStart() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(0L);
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(0, 0L));
        assertEquals(K706CallModeTracker.EVENT_CALL_START, t.onSample(1, 500L));
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(2, 1000L));
        assertTrue(t.isInCall());
    }

    @Test
    public void rebote_cortoDeNormalNoDaEnd() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(0L);
        t.onSample(2, 0L);
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(0, 500L));
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(0, 1000L));
        // vuelve a llamada antes de 1 s en no-llamada: el contador se reinicia
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(2, 1400L));
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(0, 1900L));
        assertEquals(K706CallModeTracker.EVENT_NONE, t.onSample(0, 2800L));
        assertTrue(t.isInCall());
        assertEquals(K706CallModeTracker.EVENT_CALL_END, t.onSample(0, 2900L));
    }

    @Test
    public void sinLlamada_dejaDeVigilarA15s() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(1000L);
        assertTrue(t.shouldKeepWatching(1000L));
        assertTrue(t.shouldKeepWatching(15999L));
        assertFalse(t.shouldKeepWatching(16000L));
    }

    @Test
    public void enLlamada_siguesVigilandoAunPasados15s() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(0L);
        t.onSample(2, 100L);
        assertTrue(t.shouldKeepWatching(60000L));
    }

    @Test
    public void reset_limpiaEstado() {
        K706CallModeTracker t = new K706CallModeTracker();
        t.startWatch(0L);
        t.onSample(3, 0L);
        t.reset();
        assertFalse(t.isInCall());
        assertEquals(K706CallModeTracker.EVENT_CALL_START, t.onSample(1, 10L));
    }

    @Test
    public void isCallMode_de0a3() {
        assertFalse(K706CallModeTracker.isCallMode(0));
        assertTrue(K706CallModeTracker.isCallMode(1));
        assertTrue(K706CallModeTracker.isCallMode(2));
        assertTrue(K706CallModeTracker.isCallMode(3));
        assertFalse(K706CallModeTracker.isCallMode(4));
    }
}
