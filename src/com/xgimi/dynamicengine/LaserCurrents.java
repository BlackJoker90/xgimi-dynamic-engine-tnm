package com.xgimi.dynamicengine;

/**
 * How bright each laser level is on this very projector, without a meter.
 * Two published measurements of the Titan Noir Max differ by three quarters at the lowest level, so no table fits every
 * unit. But a laser gives light in proportion to its current above a threshold, the current rises in a straight line with
 * the level, and the projector tells its currents. Both measurements follow from the currents of such units, one within
 * 3 %, the other within 5 % up to level 500. Until the line is known, the light goes only a little below what was read.
 */
final class LaserCurrents {
    /** R, G, B: below this current the laser gives no light. From the temperature table of a Titan Noir Max. */
    private static final double[] THRESHOLD = { 179, 58, 79 };
    private static final double[] SHARE_OF_WHITE = { 0.26, 0.68, 0.06 };
    /** Halfway between two known units, for the first moments. */
    private static final double[] USUAL_START = { 297, 138, 187 };
    private static final double[] USUAL_PER_LEVEL = { 0.435, 0.344, 0.410 };
    private static final int REACH = 30;    // levels below the lowest reading: there the usual line is still within 2 %
    private static final int ENOUGH = 20;   // levels between two readings that make a line

    private int low = -1;
    private int high = -1;
    private int[] atLow;
    private int[] atHigh;
    private boolean silent;

    /** The currents while the laser stood at a level, null if the projector does not tell them. */
    synchronized void read(int level, int[] rgb) {
        if (rgb == null) {
            silent = low < 0;
            return;
        }
        silent = false;
        // The ends are read again whenever the laser is there: currents drift as it warms up
        if (low < 0 || level <= low) {
            low = level;
            atLow = rgb;
        }
        if (high < 0 || level >= high) {
            high = level;
            atHigh = rgb;
        }
    }

    /** After a change of the picture mode or the signal, which may come with other currents. */
    synchronized void reset() {
        low = high = -1;
        silent = false;
    }

    /** The lowest level whose light is known well enough. */
    synchronized int lowest(int ceiling) {
        if (silent) return XgimiHardwareBridge.FINE_MIN_LASER;
        return low < 0 ? ceiling : Math.max(XgimiHardwareBridge.FINE_MIN_LASER, Math.min(ceiling, low - REACH));
    }

    /** The light of a level, 1 at the ceiling. */
    synchronized double light(int level, int ceiling) {
        boolean known = isLine();
        double light = 0.0;
        for (int c = 0; c < 3; c++) {
            double perLevel = known ? (double) (atHigh[c] - atLow[c]) / (high - low) : USUAL_PER_LEVEL[c];
            double start = known ? atLow[c] - perLevel * low : USUAL_START[c];
            light += SHARE_OF_WHITE[c] * (start + perLevel * level - THRESHOLD[c]) / (start + perLevel * ceiling - THRESHOLD[c]);
        }
        return light;
    }

    private boolean isLine() {
        if (low < 0 || high - low < ENOUGH) return false;
        for (int c = 0; c < 3; c++) {
            double perLevel = (double) (atHigh[c] - atLow[c]) / (high - low);
            if (perLevel <= 0.0 || atLow[c] - perLevel * low <= THRESHOLD[c]) return false; // not what a laser does
        }
        return true;
    }
}
