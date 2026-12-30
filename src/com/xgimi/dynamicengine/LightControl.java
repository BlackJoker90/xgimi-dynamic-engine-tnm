package com.xgimi.dynamicengine;

/**
 * Decides how much laser light a picture needs. The curves keep every tone below the knee the same at any level, so only
 * black changes with the light. But the light of a level is never known exactly, nor the moment at which it changes, and
 * both errors grow with the size of the step. So the light only glides: up as soon as a picture needs more, down after a
 * second in which none did. It rises as fast as light is missing in the picture: a lamp that is a little too dark can
 * wait, a bright scene can not. It also starts and turns gently, because grey shows every sudden change of the speed.
 * Cuts are no exception, a jump right after a cut is seen as well.
 * Without the light of each level (HDR) the laser stays full and the curve straight.
 */
final class LightControl {
    // In log light. A curve that arrives 100 ms before or after its laser level is then off by less than 1 % ...
    private static final double RISE_PER_S = 0.05;
    private static final double SINK_PER_S = 0.08;
    // ... unless much of the picture is missing, which anybody sees: then the light comes back faster
    private static final double RISE_PER_S_AND_LOSS = 2.0;
    private static final double FASTEST_PER_S = 0.4;
    private static final double FASTER_PER_S = 0.6; // how much the speed itself may change within a second
    private static final long HOLD_MS = 1000L;
    private static final long LONGEST_MS = 100L;    // a picture that comes late does not make the step larger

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

    private final double[] needs = new double[128]; // a ring that holds HOLD_MS even if pictures come every 8 ms
    private final long[] times = new long[128];
    private int count;
    private double light;
    private double speed; // log light per second, below 0 while it sinks
    private long beforeMs;
    private boolean started;

    /** The next picture gets its light at once, because none is on the screen before it. */
    void reset() { started = false; }

    /**
     * The light for a picture, null if nobody knows what is on the screen: that may need everything.
     * floor is the lowest laser level the owner allows.
     */
    Light next(LaserCalibration cal, FrameMetrics picture, long nowMs, int floor, int ceiling) {
        if (cal == null) {
            reset();
            return new Light(ceiling, STRAIGHT);
        }
        int lowest = Math.min(ceiling, Math.max(floor, cal.floorLaser()));
        // Only small highlights may run into the shoulder, everything else stays exact
        double need = picture == null ? 1.0
                : Math.min(1.0, Math.pow(picture.exactUpToPct / 100.0 / LaserCalibration.KNEE, cal.gamma()));
        double missing = picture == null ? 1.0
                : picture.missingAbove(100.0 * LaserCalibration.KNEE * Math.pow(light, 1.0 / cal.gamma()));
        int laser = cal.laserFor(glide(need, missing, cal.ratio(lowest), nowMs), lowest);
        return new Light(laser, cal.compensation(laser));
    }

    private double glide(double need, double missing, double least, long nowMs) {
        if (!started) count = 0;
        needs[count % needs.length] = need;
        times[count++ % times.length] = nowMs;
        double most = Math.max(least, need);
        for (int i = Math.max(0, count - needs.length); i < count; i++) {
            if (nowMs - times[i % times.length] < HOLD_MS) most = Math.max(most, needs[i % needs.length]);
        }
        double seconds = Math.min(LONGEST_MS, nowMs - beforeMs) / 1000.0;
        if (!started) {
            light = most;
            speed = 0.0;
        } else {
            light = Math.max(least, light); // While the lowest known level comes down step by step, the light glides
            boolean up = most > light;
            double wanted = up ? Math.min(FASTEST_PER_S, RISE_PER_S + RISE_PER_S_AND_LOSS * missing) : -SINK_PER_S;
            double change = FASTER_PER_S * seconds;
            speed = Math.max(speed - change, Math.min(speed + change, wanted));
            light = Math.min(1.0, light * Math.exp(speed * seconds));
            if (up ? light >= most : light <= most) {
                light = most;
                speed = 0.0;
            }
        }
        started = true;
        beforeMs = nowMs;
        return light;
    }
}
