package com.example.openradiofm.ui.main;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Modo noche: horario y luces del coche a la vez. */
public class NightModeLightsTest {

    @Test
    public void lucesEncendidas_siempreNoche() {
        assertTrue(NightModeManager.shouldBeNight(false, false, true));
        assertTrue(NightModeManager.shouldBeNight(true, false, true));
    }

    @Test
    public void lucesApagadasDeNoche_mandaElHorario() {
        assertTrue(NightModeManager.shouldBeNight(true, true, false));
        assertFalse(NightModeManager.shouldBeNight(true, false, false));
    }

    @Test
    public void sinAutomaticoNiLuces_noTocaNada() {
        assertFalse(NightModeManager.shouldBeNight(false, true, false));
    }
}
