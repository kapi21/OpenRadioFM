package com.example.openradiofm.data.source;

import static org.junit.Assert.assertEquals;

import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class K706FramesTest {

    private static byte[] hex(String s) {
        String[] p = s.trim().split("\\s+");
        byte[] r = new byte[p.length];
        for (int i = 0; i < p.length; i++) r[i] = (byte) Integer.parseInt(p[i], 16);
        return r;
    }

    @Test
    public void presetListFreq_tramasReales() {
        assertEquals(9220, K706Frames.presetListFreq(hex("B1 00 05 24 04 22 38 22 CE 23 32 23 AA 24 04 24 68")));
        assertEquals(8910, K706Frames.presetListFreq(hex("B1 00 02 22 CE 22 38 22 CE 23 32 23 AA 23 BE 24 36")));
        assertEquals(8910, K706Frames.presetListFreq(hex("B1 00 00 22 CE 22 2E 23 32 26 52 29 72 2A 30 22 2E")));
    }

    @Test
    public void presetListFreq_usaFrecuenciaActualNoLaMemoria() {
        // Índice 2 (memoria 2 = 0x2332 = 9010) pero la actual es 0x2400 = 9216
        assertEquals(9216, K706Frames.presetListFreq(hex("B1 00 02 24 00 22 38 22 CE 23 32 23 AA 23 BE 24 36")));
    }

    @Test
    public void presetListFreq_cortaONula() {
        assertEquals(-1, K706Frames.presetListFreq(null));
        assertEquals(-1, K706Frames.presetListFreq(hex("B1 00 05 24")));
    }

    @Test
    public void ps_real() {
        assertEquals("CAD-100", K706Frames.ps(hex("B6 43 41 44 2D 31 30 30 20")));
    }

    @Test
    public void ps_ebuYUtf8() {
        assertEquals("\u00f1", K706Frames.ps(hex("B6 9A 20 20")));
        byte[] u = "\u00f1".getBytes(StandardCharsets.UTF_8);
        byte[] d = new byte[] {(byte) 0xB6, u[0], u[1], 0x20};
        assertEquals("\u00f1", K706Frames.ps(d));
    }

    @Test
    public void rt_primerByteAltoNoSePierde() {
        // 0x9A (EBU) = "ñ" al principio del texto
        assertEquals("\u00f1a", K706Frames.rt(hex("B7 9A 61")));
    }

    @Test
    public void rt_saltaByteDeEstado() {
        assertEquals("Hola", K706Frames.rt(hex("B7 01 48 6F 6C 61")));
    }
}
