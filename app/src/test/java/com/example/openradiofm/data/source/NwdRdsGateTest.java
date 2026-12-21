package com.example.openradiofm.data.source;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Secuencias de INFORMES/kprobe_nwd_2026-12-14.log (NWD G5). */
public class NwdRdsGateTest {

    private static NwdRdsGate con(String psAnterior) {
        NwdRdsGate g = new NwdRdsGate();
        g.onFrequencyChanged();
        g.onPs("");
        assertEquals(psAnterior, g.onPs(psAnterior));
        return g;
    }

    /** 87.6 → 89.1 (tramas 31-71): CAD-100 no lleva TP y antes no se mostraba nunca. */
    @Test
    public void emisoraSinTp_muestraNombre() {
        NwdRdsGate g = con("ROCK FM");
        g.onFrequencyChanged();
        assertNull(g.onPs(""));
        assertTrue(g.isOpen());
        assertEquals("CAD-100", g.onPs("CAD-100"));
        assertNull("no se repite", g.onPs("CAD-100"));
    }

    /** 87.6 → 96.9 (tramas 182-190): la 1.ª trama trae todavía el nombre anterior. */
    @Test
    public void nombreViejo_noSePublica() {
        NwdRdsGate g = con("ROCK FM");
        g.onFrequencyChanged();
        assertNull(g.onPs("ROCK FM"));
        assertFalse(g.isOpen());
        assertNull(g.onPs(""));
        assertNull(g.onTp());
        assertEquals("LOS40", g.onPs("LOS40"));
    }

    /** El MCU repite el nombre viejo en todo un barrido: ni publicado ni dado por bueno con el tiempo. */
    @Test
    public void nombreViejoRepetidoEnBarrido() {
        NwdRdsGate g = con("ROCK FM");
        for (int i = 0; i < 5; i++) {
            g.onFrequencyChanged();
            assertNull(g.onPs("ROCK FM"));
            assertNull(g.onSettled());
            assertFalse(g.isOpen());
        }
        assertEquals("LOS40", g.onPs("LOS40"));
        assertTrue(g.isOpen());
    }

    @Test
    public void nombreViejo_conTp_esperaAlNuevo() {
        NwdRdsGate g = con("ROCK FM");
        g.onFrequencyChanged();
        assertNull(g.onPs("ROCK FM"));
        assertNull(g.onTp());
        assertTrue(g.isOpen());
        assertEquals("LOS40", g.onPs("LOS40"));
    }

    /** Misma cadena en otra frecuencia: tras el reinicio, el mismo nombre es válido. */
    @Test
    public void mismaCadenaEnOtraFrecuencia() {
        NwdRdsGate g = con("RNE-CLAS");
        g.onFrequencyChanged();
        assertNull(g.onPs("RNE-CLAS"));
        assertNull(g.onPs(""));
        assertEquals("RNE-CLAS", g.onPs("RNE-CLAS"));
    }

    /** Arranque en la emisora ya sintonizada: el nombre llega sin reinicio previo. */
    @Test
    public void arranque_publicaConTpOTrasLaEspera() {
        NwdRdsGate conTp = new NwdRdsGate();
        conTp.onFrequencyChanged();
        assertNull(conTp.onPs("ROCK FM"));
        assertEquals("ROCK FM", conTp.onTp());

        NwdRdsGate sinTp = new NwdRdsGate();
        sinTp.onFrequencyChanged();
        assertNull(sinTp.onPs("CAD-100"));
        assertEquals("CAD-100", sinTp.onSettled());
        assertTrue(sinTp.isOpen());
    }

    /** Arranque con nombre viejo: el reinicio lo descarta antes de publicarlo. */
    @Test
    public void arranqueConNombreViejo_noSePublica() {
        NwdRdsGate g = new NwdRdsGate();
        g.onFrequencyChanged();
        assertNull(g.onPs("ROCK FM"));
        assertNull(g.onPs(""));
        assertNull(g.onTp());
        assertNull(g.onSettled());
        assertEquals("LOS40", g.onPs("LOS40"));
    }
}
