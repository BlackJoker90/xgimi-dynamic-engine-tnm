package com.xgimi.dynamicengine;

/**
 * How bright each laser level is on this very projector, without a meter.
 * Two published measurements of the Titan Noir Max differ by three quarters at the lowest level, so no table fits every
 * unit. But a laser gives light in proportion to its current above a threshold, the current rises in a straight line with
 * the level, and the projector tells its currents. Both measurements follow from the currents of such units, one within
 * 3 %, the other within 5 % up to level 500. What it assumes about a level moves in small steps while it learns, because
 * the curves on the screen follow it.
 */
final class LaserCurrents {
    /** R, G, B: below this current the laser gives no light. From the temperature table of a Titan Noir Max. */
    private static final double[] THRESHOLD = { 179, 58, 79 };
    private static final double[] SHARE_OF_WHITE = { 0.26, 0.68, 0.06 };
    /** Halfway between two known units. Both stay within 20 % of it. */
    private static final double[] USUAL_START = { 297, 138, 187 };
    private static final double[] USUAL_PER_LEVEL = { 0.435, 0.344, 0.410 };
    private static final double ODD = 0.35;     // so far from it, the numbers are something else than these currents
    private static final int REACH = 30;        // levels below the lowest reading that the light may go
    private static final double TRUST = 60.0;   // levels between two readings at which their slope counts half
    private static final int MISSES = 10;       // readings in a row, about five seconds

    private int low = -1;
    private int high = -1;
    private double[] atLow;
    private double[] atHigh;
    private int missed;
    private boolean silent;

    /** The currents while the laser stood at a level, null if the projector does not tell them. */
    synchronized void read(int level, int ceiling, int[] rgb) {
        if (!isUsual(level, rgb)) {
            silent |= low < 0 && ++missed >= MISSES;
            return;
        }
        // The light already follows the usual line. Another one shows as a step in grey, except at full laser
        if (silent && level < ceiling) return;
        silent = false;
        if (low < 0 || level <= low) {
            // One reading alone would move grey by up to 2 %. A new level starts from what the line says about it
            atLow = closer(low < 0 ? null : level == low ? atLow : onTheLine(level), rgb);
            low = level;
        }
        if (level >= high) {
            atHigh = level == high ? closer(atHigh, rgb) : closer(null, rgb);
            high = level;
        }
    }

    /** After a change of the picture mode or the signal, which may come with other currents. */
    synchronized void reset() {
        low = high = -1;
        missed = 0;
        silent = false;
    }

    /** The lowest level whose light is known well enough. */
    synchronized int lowest(int ceiling) {
        if (silent) return XgimiHardwareBridge.FINE_MIN_LASER;
        return low < 0 ? ceiling : Math.max(XgimiHardwareBridge.FINE_MIN_LASER, Math.min(ceiling, low - REACH));
    }

    /** The light of a level, 1 at the ceiling. */
    synchronized double light(int level, int ceiling) {
        double light = 0.0;
        for (int c = 0; c < 3; c++) {
            double perLevel = perLevel(c), start = low < 0 ? USUAL_START[c] : atHigh[c] - perLevel * high;
            light += SHARE_OF_WHITE[c] * (start + perLevel * level - THRESHOLD[c]) / (start + perLevel * ceiling - THRESHOLD[c]);
        }
        return light;
    }

    private double[] onTheLine(int level) {
        double[] rgb = new double[3];
        for (int c = 0; c < 3; c++) rgb[c] = atHigh[c] + perLevel(c) * (level - high);
        return rgb;
    }

    private double perLevel(int c) {
        double usual = USUAL_PER_LEVEL[c], span = high - low;
        if (span <= 0.0) return usual;
        double read = Math.max(usual / 2.0, Math.min(usual * 2.0, (atHigh[c] - atLow[c]) / span));
        return usual + (read - usual) * span * span / (span * span + TRUST * TRUST);
    }

    private static boolean isUsual(int level, int[] rgb) {
        for (int c = 0; rgb != null && c < 3; c++) {
            if (Math.abs(rgb[c] / (USUAL_START[c] + USUAL_PER_LEVEL[c] * level) - 1.0) > ODD) return false;
        }
        return rgb != null;
    }

    /** A quarter of the way: the same level reads a milliampere more or less each time, and drifts as the laser warms up. */
    private static double[] closer(double[] from, int[] to) {
        double[] now = new double[3];
        for (int c = 0; c < 3; c++) now[c] = from == null ? to[c] : from[c] + (to[c] - from[c]) / 4.0;
        return now;
    }
}
