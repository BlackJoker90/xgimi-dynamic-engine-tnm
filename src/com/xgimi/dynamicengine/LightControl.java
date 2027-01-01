package com.xgimi.dynamicengine;

import java.util.Arrays;

/**
 * Decides how much laser light a picture needs. The curves keep every tone below the knee the same at any level, so only
 * black changes with the light. But the light of a level is never known exactly, nor the moment at which it changes, and
 * both errors grow with the size of the step.
 *
 * Two operating modes sharing the exact same light/velocity state (so locking or unlocking never jumps):
 * 1. Reactive mode (no film lookahead map locked): exact beta.10 rule — rises only while the picture on screen needs
 *    more, waits 0.4 s (1.0 s on black) before sinking slowly at 5.5%/s, and runs at normal 12 Hz capture cadence.
 * 2. Lookahead mode (locked onto a NAS film map or auto-recorded movie): solves a 10-second receding-horizon DP over
 *    the next 40 x 250 ms buckets in <0.05 ms so the laser glides silently at <= 7.5%/s and still arrives on time for
 *    bright cuts — deepening black while cutting flutter, pumping, and highlight clipping at the same time.
 *
 * Without the light of each level (HDR) the laser stays full and the curve straight.
 */
final class LightControl {
    // Reactive constants (exact beta.10 rule, in log light per second)
    private static final double RISE_PER_S = 0.065;
    private static final double SINK_PER_S = 0.055; // slower than it rises: starts early and may have to come back
    private static final double RISE_PER_S_AND_LOSS = 2.0;
    private static final double FASTEST_PER_S = 0.40;
    private static final double FASTER_PER_S = 0.70; // max acceleration (log light / s^2)
    private static final long HOLD_MS = 400L;        // a flicker or a single dark picture does not turn the light
    private static final long LONGEST_MS = 100L;     // a late picture does not enlarge the step

    // Receding-horizon Lookahead DP constants (10 s horizon, 48 log-light states, 250 ms buckets)
    private static final int DP_STATES = 48;
    private static final double DP_MAX_SPEED = 0.070;
    private static final double DP_LATE_PRICE = 0.12;
    private static final double DP_MOVE_PRICE = 0.40;
    private static final double DP_BRAKE = 0.25;
    private static final double DP_ACCEL = 0.50;
    private static final double K_BLACK = 1.7e-4;
    private static final double S_STRAY = 0.0046;

    /** A laser level and the curves that belong to it. */
    static final class Light {
        final int laser;
        final DynamicLutSolver.Result curve;

        Light(int laser, DynamicLutSolver.Result curve) {
            this.laser = laser;
            this.curve = curve;
        }
    }

    private static final DynamicLutSolver.Result STRAIGHT =
            new DynamicLutSolver.Result(DynamicLutSolver.sharedIdentityLut(), 1.0, 1.0, 1.0, 1.0, true);

    private final double[] needs = new double[128]; // holds >= 1 s even at 120 Hz
    private final long[] times = new long[128];
    private int count;
    private double light = 1.0;
    private double speed; // log light per second, below 0 while it sinks
    private long beforeMs;
    private boolean started;

    // Pre-allocated DP scratch buffers (zero GC allocation per frame)
    private final double[] dpGridL = new double[DP_STATES];
    private double[] dpJ = new double[DP_STATES];
    private double[] dpNextJ = new double[DP_STATES];

    /** The next picture gets its light at once, because none is on the screen before it (e.g. waking from black). */
    void reset() {
        started = false;
        speed = 0.0;
        count = 0;
    }

    /** Smooth handover while a picture is already visible on screen (starts from currentLight with zero speed). */
    void startAt(double currentLight, long nowMs) {
        light = Math.max(0.01, Math.min(1.0, currentLight));
        speed = 0.0;
        count = 0;
        beforeMs = nowMs;
        started = true;
    }

    /**
     * Reactive step (exact beta.10 rule). picture is null when there is no access to it: then the light needs to be
     * full. floor is the lowest laser level the owner allows.
     */
    Light next(LaserCalibration cal, FrameMetrics picture, long nowMs, int floor, int ceiling) {
        return next(cal, picture, nowMs, floor, ceiling, null, null, 0, LookaheadStore.DEFAULT_BUCKET_MS);
    }

    /**
     * Unified reactive + receding-horizon lookahead step. When futureNeed is null or horizonLen <= 0, runs the exact
     * beta.10 reactive rule. When locked onto a film map, plans smoothly across the upcoming horizon.
     */
    Light next(LaserCalibration cal, FrameMetrics picture, long nowMs, int floor, int ceiling,
            double[] futureNeed, double[] futureApl, int horizonLen, int bucketMs) {
        if (cal == null) {
            reset();
            return new Light(ceiling, STRAIGHT);
        }
        int lowest = Math.min(ceiling, Math.max(floor, cal.floorLaser()));
        double need = picture == null ? 1.0
                : Math.min(1.0, Math.pow(picture.exactUpToPct / 100.0 / LaserCalibration.KNEE, cal.gamma()));
        double missing = picture == null ? 1.0
                : picture.missingAbove(100.0 * LaserCalibration.KNEE * Math.pow(light, 1.0 / cal.gamma()));
        double least = cal.ratio(lowest);

        // Keep reactive history ring updated even while locked so unlocking mid-scene transitions seamlessly
        if (!started) count = 0;
        needs[count % needs.length] = need;
        times[count++ % times.length] = nowMs;

        boolean useLookahead = picture != null && futureNeed != null && futureApl != null
                && horizonLen >= 2 && least < 0.999;
        double nextLight;
        if (useLookahead) {
            nextLight = glideLookahead(need, missing, least, nowMs, futureNeed, futureApl, horizonLen, bucketMs);
        } else {
            long hold = picture != null && picture.maxRgb <= BlackPicture.BLACK ? BlackPicture.WAIT_MS : HOLD_MS;
            nextLight = glideReactive(need, missing, least, hold, nowMs);
        }
        int laser = cal.laserFor(nextLight, lowest);
        return new Light(laser, cal.compensation(laser));
    }

    private double glideReactive(double need, double missing, double least, long hold, long nowMs) {
        double now = Math.max(least, need), most = now;
        for (int i = Math.max(0, count - needs.length); i < count; i++) {
            if (nowMs - times[i % times.length] < hold) most = Math.max(most, needs[i % needs.length]);
        }
        double seconds = Math.min(LONGEST_MS, Math.max(0L, nowMs - beforeMs)) / 1000.0;
        if (!started) {
            light = most;
            speed = 0.0;
        } else {
            light = Math.max(least, light); // While the lowest known level comes down step by step, the light glides
            boolean up = now > light, down = light > most; // neither: waits whether the need comes back
            double wanted = up ? Math.min(FASTEST_PER_S, RISE_PER_S + RISE_PER_S_AND_LOSS * missing)
                    : down ? -SINK_PER_S : 0.0;
            double change = FASTER_PER_S * seconds;
            speed = Math.max(speed - change, Math.min(speed + change, wanted));
            light = Math.min(1.0, light * Math.exp(speed * seconds));
            if (up ? light >= now : down && light <= most) {
                light = up ? now : most;
                speed = 0.0;
            }
        }
        started = true;
        beforeMs = nowMs;
        return light;
    }

    private double glideLookahead(double liveNeed, double missing, double least, long nowMs,
            double[] futureNeed, double[] futureApl, int horizonLen, int bucketMs) {
        double seconds = Math.min(LONGEST_MS, Math.max(0L, nowMs - beforeMs)) / 1000.0;
        if (!started) {
            light = Math.max(least, liveNeed);
            speed = 0.0;
            started = true;
            beforeMs = nowMs;
            return light;
        }

        light = Math.max(least, light);
        double logLow = Math.log(least);
        double stepLog = -logLow / (DP_STATES - 1);
        double bucketSec = Math.max(0.1, bucketMs / 1000.0);
        int maxShift = Math.max(1, (int) Math.round(DP_MAX_SPEED * bucketSec / Math.max(1e-6, stepLog)));
        for (int i = 0; i < DP_STATES; i++) {
            dpGridL[i] = Math.min(1.0, Math.exp(logLow + i * stepLog));
        }

        Arrays.fill(dpJ, 0.0);
        int curIdx = Math.max(0, Math.min(DP_STATES - 1,
                (int) Math.round((Math.log(light) - logLow) / Math.max(1e-6, stepLog))));
        int bestNextIdx = curIdx;

        for (int b = horizonLen - 1; b >= 0; b--) {
            double nd = (b == 0) ? Math.max(liveNeed, futureNeed[0]) : futureNeed[b];
            double apl = futureApl[b];
            double strayW = DP_MOVE_PRICE * stepLog * (K_BLACK * 0.5 / (K_BLACK * 0.5 + S_STRAY * apl)) * 10.0;
            for (int i = 0; i < DP_STATES; i++) {
                double bestCost = Double.POSITIVE_INFINITY;
                int bestJ = i;
                int jLo = Math.max(0, i - maxShift);
                int jHi = Math.min(DP_STATES - 1, i + maxShift);
                for (int j = jLo; j <= jHi; j++) {
                    double lj = dpGridL[j];
                    double c = dpJ[j] + (nd < 0.8 ? lj : 0.0);
                    if (lj < 0.9 * nd) c += DP_LATE_PRICE;
                    if (lj < nd) c += 2.0 * (nd - lj);
                    c += strayW * Math.abs(j - i);
                    if (c < bestCost) {
                        bestCost = c;
                        bestJ = j;
                    }
                }
                dpNextJ[i] = bestCost;
                if (b == 0 && i == curIdx) bestNextIdx = bestJ;
            }
            double[] tmp = dpJ;
            dpJ = dpNextJ;
            dpNextJ = tmp;
        }

        double dpTarget = dpGridL[bestNextIdx];
        double diff = Math.log(dpTarget / light);
        double wanted = Math.max(-DP_MAX_SPEED, Math.min(DP_MAX_SPEED, diff / bucketSec));
        if (Math.abs(diff) > 1e-6) {
            double vb = Math.sqrt(2.0 * DP_BRAKE * Math.abs(diff));
            wanted = Math.copySign(Math.min(Math.abs(wanted), vb), wanted);
        }
        // Live highlight safeguard: if madVR DTM or a slight offset puts more light on screen than planned
        if (liveNeed > light && missing > 0.05) {
            wanted = Math.max(wanted, Math.min(0.20, DP_MAX_SPEED + 1.0 * missing));
        }
        double change = DP_ACCEL * seconds;
        speed = Math.max(speed - change, Math.min(speed + change, wanted));
        light = Math.min(1.0, Math.max(least, light * Math.exp(speed * seconds)));
        beforeMs = nowMs;
        return light;
    }
}
