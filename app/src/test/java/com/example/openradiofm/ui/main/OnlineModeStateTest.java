package com.example.openradiofm.ui.main;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.openradiofm.ui.main.OnlineModeState.Action;

import org.junit.Before;
import org.junit.Test;

public class OnlineModeStateTest {

    private static final int A = 87600;
    private static final int B = 93900;
    private static final int C = 98000;
    private static final int D = 104500;
    private static final long T = 100_000L;
    private static final long W = OnlineModeState.PRESET_WINDOW_MS;

    private OnlineModeState state;

    @Before
    public void setUp() {
        state = new OnlineModeState();
        state.activate(A);
    }

    @Test
    public void inactivo_noHaceNada() {
        OnlineModeState off = new OnlineModeState();
        off.notePresetTune(B, T);
        assertFalse(off.isActive());
        assertEquals(Action.NONE, off.onFrequencyChanged(B, T));
    }

    @Test
    public void memoria_cambiaDeStream() {
        state.notePresetTune(B, T);
        assertEquals(Action.SWITCH, state.onFrequencyChanged(B, T + 100));
        assertEquals(B, state.streamFreq());
        assertTrue(state.isActive());
    }

    @Test
    public void mismaMemoria_seMantiene() {
        state.notePresetTune(A, T);
        assertEquals(Action.KEEP, state.onFrequencyChanged(A, T + 100));
    }

    @Test
    public void seekSinMarca_sale() {
        assertEquals(Action.EXIT, state.onFrequencyChanged(B, T));
        assertEquals(A, state.streamFreq());
    }

    @Test
    public void seekQueCaeEnUnaMemoriaSinMarca_sale() {
        state.notePresetTune(B, T);
        state.onFrequencyChanged(B, T + 100);
        // A es una memoria, pero esta vez llega por seek (marca de B caducada).
        assertEquals(Action.EXIT, state.onFrequencyChanged(A, T + W + 1000));
    }

    @Test
    public void marcaCaducada_sale() {
        state.notePresetTune(B, T);
        assertEquals(Action.EXIT, state.onFrequencyChanged(B, T + W + 1));
    }

    @Test
    public void frecuenciaDePaso_esperaYLuegoCambia() {
        state.notePresetTune(B, T);
        assertEquals(Action.WAIT, state.onFrequencyChanged(C, T + 230));
        assertEquals(A, state.streamFreq());
        assertEquals(Action.SWITCH, state.onFrequencyChanged(B, T + 450));
        assertEquals(B, state.streamFreq());
    }

    @Test
    public void tresMemoriasSeguidas_soloLaUltimaCambia() {
        state.notePresetTune(B, T);
        state.notePresetTune(C, T + 100);
        state.notePresetTune(D, T + 200);
        assertEquals(Action.WAIT, state.onFrequencyChanged(B, T + 300));
        assertEquals(Action.WAIT, state.onFrequencyChanged(C, T + 350));
        assertEquals(Action.SWITCH, state.onFrequencyChanged(D, T + 400));
        assertEquals(D, state.streamFreq());
    }

    @Test
    public void recheck() {
        state.notePresetTune(B, T);
        assertTrue(state.inPresetWindow(T + 100));
        assertFalse(state.shouldExitOnRecheck(C, T + 100));
        assertFalse(state.inPresetWindow(T + W + 100));
        assertTrue(state.shouldExitOnRecheck(C, T + W + 100));
        assertFalse(state.shouldExitOnRecheck(A, T + W + 100));
    }

    @Test
    public void deactivate_borraLaMarca() {
        state.notePresetTune(B, T);
        state.deactivate();
        assertFalse(state.isActive());
        assertFalse(state.inPresetWindow(T + 1));
        assertFalse(state.shouldExitOnRecheck(C, T + 1));
        state.activate(A);
        assertEquals(Action.EXIT, state.onFrequencyChanged(B, T + 100));
    }
}
