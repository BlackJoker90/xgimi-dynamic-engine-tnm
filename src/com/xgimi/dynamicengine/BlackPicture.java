package com.xgimi.dynamicengine;

/**
 * Switches the laser off while the whole picture is black: it sinks to the lowest level first, so that nobody sees a
 * step, and then goes out. The first picture with anything in it ends that at once, with the light that picture needs.
 */
final class BlackPicture {
    /** Codes up to this are black with a little noise. Dark grey is a picture. */
    static final int BLACK = 2;
    static final int PICTURE_DECIDES = -1;
    private static final int PICTURES = 2; // a single black one is a flash
    private static final long SINK_MS = 1000L;

    private int seen;
    private int from;
    private long sinkMs;
    private boolean off;

    boolean isOff() { return off; }
    boolean isActive() { return off || seen >= PICTURES; }
    String label() { return off ? "OFF" : isActive() ? "FADE-OUT" : "ARM"; }

    void reset() {
        seen = 0;
        off = false;
    }

    /** The laser level to show, 0 for off, or PICTURE_DECIDES. */
    int next(boolean black, int laserNow, int lowest, long nowMs) {
        if (!black) {
            reset();
            return PICTURE_DECIDES;
        }
        if (off) return 0;
        if (++seen < PICTURES) return PICTURE_DECIDES;
        if (seen == PICTURES) {
            from = Math.max(lowest, laserNow);
            sinkMs = nowMs;
        }
        double t = (nowMs - sinkMs) / (double) SINK_MS;
        off = t >= 1.0;
        return off ? 0 : (int) Math.round(from * Math.pow((double) lowest / from, t));
    }
}
