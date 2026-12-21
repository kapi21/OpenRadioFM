package com.example.openradiofm.data.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class K706VoiceHoldPolicyTest {

    @Test
    public void sinPerdida_puedeRecuperar() {
        assertTrue(new K706VoiceHoldPolicy().canImplicitRecover());
    }

    /** Registro del 21-dic-2026: la llamada seguía a los 8 s y la FM volvía encima. */
    @Test
    public void llamadaLarga_noCaduca() {
        K706VoiceHoldPolicy p = new K706VoiceHoldPolicy();
        p.onVoiceLoss(1000L);
        assertFalse(p.canImplicitRecover());
        assertEquals(3_600_000L, p.heldMs(3_601_000L));
        assertFalse(p.canImplicitRecover());
    }

    @Test
    public void segundaPerdidaDuranteLaEspera_noReiniciaElContador() {
        K706VoiceHoldPolicy p = new K706VoiceHoldPolicy();
        p.onVoiceLoss(1000L);
        p.onVoiceLoss(5000L);
        assertEquals(9000L, p.heldMs(10000L));
    }

    @Test
    public void alDevolverElFoco_seRecuperaYSePuedeVolverAEsperar() {
        K706VoiceHoldPolicy p = new K706VoiceHoldPolicy();
        p.onVoiceLoss(1000L);
        p.reset();
        assertTrue(p.canImplicitRecover());
        assertEquals(0L, p.heldMs(9000L));
        p.onVoiceLoss(20000L);
        assertFalse(p.canImplicitRecover());
        assertEquals(1000L, p.heldMs(21000L));
    }
}
