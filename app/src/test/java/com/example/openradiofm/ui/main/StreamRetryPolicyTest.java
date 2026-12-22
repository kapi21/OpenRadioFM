package com.example.openradiofm.ui.main;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.openradiofm.ui.main.StreamRetryPolicy.Decision;

import org.junit.Test;

public class StreamRetryPolicyTest {

    private static final int IO_UNSPECIFIED = 2000;
    private static final int IO_FAILED = 2001;
    private static final int IO_TIMEOUT = 2002;
    private static final int HTTP_STATUS = 2004;

    @Test
    public void erroresDeRed() {
        assertTrue(StreamRetryPolicy.isNetworkError(IO_UNSPECIFIED));
        assertTrue(StreamRetryPolicy.isNetworkError(IO_FAILED));
        assertTrue(StreamRetryPolicy.isNetworkError(IO_TIMEOUT));
        assertFalse(StreamRetryPolicy.isNetworkError(HTTP_STATUS));
        assertFalse(StreamRetryPolicy.isNetworkError(3001));
    }

    @Test
    public void errorNoDeRed_abandona() {
        assertEquals(Decision.GIVE_UP, StreamRetryPolicy.decide(HTTP_STATUS, false, true, 0));
        assertEquals(Decision.GIVE_UP, StreamRetryPolicy.decide(HTTP_STATUS, true, false, 0));
    }

    @Test
    public void yaSono_reintentaSiempre() {
        assertEquals(Decision.RETRY, StreamRetryPolicy.decide(IO_FAILED, true, true, 100));
    }

    @Test
    public void sinInternet_reintentaSiempre() {
        assertEquals(Decision.RETRY, StreamRetryPolicy.decide(IO_TIMEOUT, false, false, 100));
    }

    @Test
    public void enlaceRotoConInternet_cincoIntentos() {
        for (int i = 0; i < StreamRetryPolicy.MAX_ATTEMPTS_WITH_INTERNET; i++) {
            assertEquals(Decision.RETRY, StreamRetryPolicy.decide(IO_UNSPECIFIED, false, true, i));
        }
        assertEquals(Decision.GIVE_UP, StreamRetryPolicy.decide(IO_UNSPECIFIED, false, true, 5));
    }

    @Test
    public void esperas() {
        assertEquals(3000L, StreamRetryPolicy.delayMs(0));
        assertEquals(5000L, StreamRetryPolicy.delayMs(1));
        assertEquals(10000L, StreamRetryPolicy.delayMs(2));
        assertEquals(10000L, StreamRetryPolicy.delayMs(50));
    }
}
