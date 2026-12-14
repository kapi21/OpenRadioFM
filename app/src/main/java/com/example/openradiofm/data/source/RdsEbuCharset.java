package com.example.openradiofm.data.source;

/**
 * Juego de caracteres RDS (EBU Latin, EN 50067 anexo E, tabla G0) para PS y RadioText en bruto.
 * 0x20-0x7D se tratan como ASCII (las diferencias de EBU en ese rango son símbolos raros).
 * Comprobado en NWD: 0x9A = ñ, 0x84 = í («Sinfonía De La Mañana»).
 */
public final class RdsEbuCharset {
    private RdsEbuCharset() {}

    private static final String HIGH =
            // 0x80-0x8F
            "áàéèíìóòúùÑÇŞß¡Ĳ"
            // 0x90-0x9F
            + "âäêëîïôöûüñçşğıĳ"
            // 0xA0-0xAF
            + "ªα©‰Ğěňőπ€£$←↑→↓"
            // 0xB0-0xBF
            + "º¹²³±İńűµ¿÷°¼½¾§"
            // 0xC0-0xCF
            + "ÁÀÉÈÍÌÓÒÚÙŘČŠŽÐĿ"
            // 0xD0-0xDF
            + "ÂÄÊËÎÏÔÖÛÜřčšžđŀ"
            // 0xE0-0xEF
            + "ÃÅÆŒŷÝÕØÞŊŔĆŚŹŦð"
            // 0xF0-0xFF
            + "ãåæœŵýõøþŋŕćśźŧ ";

    /** Decodifica {@code len} bytes desde {@code off}; 0x00 y controles se ignoran. Sin recortar. */
    public static String decode(byte[] b, int off, int len) {
        if (b == null || off < 0 || len <= 0 || off >= b.length) return "";
        final int end = Math.min(b.length, off + len);
        StringBuilder sb = new StringBuilder(end - off);
        for (int i = off; i < end; i++) {
            int c = b[i] & 0xFF;
            if (c >= 0x80) {
                int k = c - 0x80;
                sb.append(k < HIGH.length() ? HIGH.charAt(k) : '?');
            } else if (c >= 0x20 && c < 0x7F) {
                sb.append((char) c);
            } else if (c == 0x0D) {
                break; // fin de RT según la norma
            }
        }
        return sb.toString();
    }
}
