package com.example.openradiofm.data.source;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Interpretación de tramas del MCU K706 (sin dependencias de Android, para poder probarla en JVM).
 */
final class K706Frames {

    private K706Frames() {}

    /**
     * Trama 0xB1: [B1, banda, idxMemoria, frecActualHi, frecActualLo, 6 memorias x 2 bytes].
     * Devuelve la frecuencia actual (bytes 3-4, big-endian, ×100) o -1 si la trama es inválida.
     */
    static int presetListFreq(byte[] d) {
        if (d == null || d.length < 5) return -1;
        return ((d[3] & 0xFF) << 8) | (d[4] & 0xFF);
    }

    /** Decodifica en UTF-8 si hay bytes altos y es UTF-8 válido; si no, charset EBU de RDS. */
    static String text(byte[] d, int off, int len) {
        if (d == null || off < 0 || len <= 0 || off >= d.length) return "";
        int end = Math.min(d.length, off + len);
        int n = end - off;
        boolean high = false;
        for (int i = off; i < end; i++) {
            if ((d[i] & 0xFF) >= 0x80) { high = true; break; }
        }
        String s = null;
        if (high) {
            try {
                s = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(d, off, n)).toString();
            } catch (CharacterCodingException e) {
                s = null;
            }
        }
        if (s == null) s = RdsEbuCharset.decode(d, off, n);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            sb.append(Character.isISOControl(c) ? ' ' : c);
        }
        return sb.toString();
    }

    /** Trama 0xB6 (PS): hasta 8 bytes desde el 1. */
    static String ps(byte[] d) {
        if (d == null || d.length < 3) return "";
        return text(d, 1, Math.min(8, d.length - 1)).trim();
    }

    /** Trama 0xB7 (RT): texto desde 1, o desde 2 si el byte 1 es de estado (&lt; 10). */
    static String rt(byte[] d) {
        if (d == null || d.length <= 1) return "";
        int off = (d.length > 2 && (d[1] & 0xFF) < 10) ? 2 : 1;
        return text(d, off, d.length - off).replaceAll("\\s{2,}", " ").trim();
    }
}
