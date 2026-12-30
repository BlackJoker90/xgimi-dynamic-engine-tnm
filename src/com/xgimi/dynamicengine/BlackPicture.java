package com.xgimi.dynamicengine;

/**
 * Switches the laser off once the whole picture has been black for a second. Until then the light goes on as with any
 * other dark picture: a short black between two scenes must not change what comes after it.
 */
final class BlackPicture {
    /** Codes up to this are black with a little noise. Dark grey is a picture. */
    static final int BLACK = 2;
    private static final long WAIT_MS = 1000L;

    private boolean black;
    private long sinceMs;
    private boolean off;

    boolean isOff() { return off; }
    String label() { return off ? "OFF" : "ARM"; }

    void reset() {
        black = false;
        off = false;
    }

    void next(boolean isBlack, long nowMs) {
        if (!isBlack) {
            reset();
            return;
        }
        if (!black) sinceMs = nowMs;
        black = true;
        off = nowMs - sinceMs >= WAIT_MS;
    }
}
