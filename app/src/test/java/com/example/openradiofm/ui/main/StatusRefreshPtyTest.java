package com.example.openradiofm.ui.main;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** Reposición del género (PTY) tras el refresco que limpia el RDS. */
public class StatusRefreshPtyTest {

    @Test
    public void trasLimpiar_reponeElGuardado() {
        assertEquals("10", StatusRefreshCoordinator.ptyToRestore(null, "10"));
        assertEquals("10", StatusRefreshCoordinator.ptyToRestore(" ", "10"));
    }

    @Test
    public void siYaLlegoUnoNuevo_noLoPisa() {
        assertNull(StatusRefreshCoordinator.ptyToRestore("1", "10"));
    }

    @Test
    public void sinGuardado_noHaceNada() {
        assertNull(StatusRefreshCoordinator.ptyToRestore(null, null));
        assertNull(StatusRefreshCoordinator.ptyToRestore(null, ""));
    }
}
