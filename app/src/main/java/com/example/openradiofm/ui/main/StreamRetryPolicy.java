package com.example.openradiofm.ui.main;

/** Decide si un fallo del stream se reintenta (sin Android). */
public final class StreamRetryPolicy {

    public enum Decision { RETRY, GIVE_UP }

    static final int MAX_ATTEMPTS_WITH_INTERNET = 5;

    private StreamRetryPolicy() {}

    static boolean isNetworkError(int code) {
        // PlaybackException: 2000 ERROR_CODE_IO_UNSPECIFIED, 2001 IO_NETWORK_CONNECTION_FAILED,
        // 2002 IO_NETWORK_CONNECTION_TIMEOUT.
        return code == 2000 || code == 2001 || code == 2002;
    }

    static Decision decide(int code, boolean everPlayed, boolean internetValidated, int attempts) {
        if (!isNetworkError(code)) return Decision.GIVE_UP;
        if (everPlayed || !internetValidated) return Decision.RETRY;
        // Nunca llegó a sonar y hay internet: enlace roto.
        return attempts < MAX_ATTEMPTS_WITH_INTERNET ? Decision.RETRY : Decision.GIVE_UP;
    }

    static long delayMs(int attempts) {
        if (attempts <= 0) return 3000L;
        if (attempts == 1) return 5000L;
        return 10000L;
    }
}
