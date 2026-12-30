package com.xgimi.dynamicengine;

/**
 * Decides how much laser light a picture needs. The curves keep every tone below the knee the same at any level, so
 * only black shows a change of light. A new scene therefore sets the light at once; within a scene it hardly moves.
 * Without a calibration nobody knows how much light a level gives: then the laser stays full and the curve straight.
 */
final class LightControl {
    private static final double NEW_SCENE = 0.25;   // how different the picture is, 0 to 1 ...
    private static final double UNUSUAL = 4.0;      // ... and how many times more than in the pictures before
    private static final long HOLD_MS = 3000L;      // the scene must need less light for this long
    private static final double LESS = 0.25;        // and at least this much less, in log light: a smaller gain in black is not worth a movement
    private static final double SINK_PER_S = 0.12;  // then the light sinks this fast, in log light

    /** A laser level and the curves that belong to it. */
    static final class Light {
        final int laser;
        final DynamicLutSolver.Result curve;
        final boolean newScene;

        Light(int laser, DynamicLutSolver.Result curve, boolean newScene) {
            this.laser = laser;
            this.curve = curve;
            this.newScene = newScene;
        }
    }

    private static final DynamicLutSolver.Result STRAIGHT =
            new DynamicLutSolver.Result(DynamicLutSolver.sharedIdentityLut(), 1.0, 1.0, 1.0, 1.0, true);

    private final double[] needs = new double[256]; // of this scene, a ring that holds HOLD_MS even if pictures come every 12 ms
    private final long[] times = new long[256];
    private int count;
    private long sceneMs;
    private double light;
    private double goal;
    private double before;    // what the last picture needed
    private long beforeMs;
    private boolean started;
    private boolean secondPicture;

    static Light full(int ceiling) { return new Light(ceiling, STRAIGHT, false); }

    void reset() { started = false; }

    static boolean isNewScene(FrameMetrics m) {
        return m.cutCombinedScore >= NEW_SCENE && m.cutAdaptiveRatio >= UNUSUAL;
    }

    /** The light for this picture. floor is the lowest laser level the owner allows. */
    Light next(LaserCalibration cal, FrameMetrics m, long nowMs, int floor, int ceiling) {
        if (cal == null) {
            reset();
            return full(ceiling);
        }
        int lowest = Math.min(ceiling, Math.max(floor, cal.floorLaser()));
        // Only small highlights may run into the shoulder, everything else stays exact
        double need = Math.pow(m.exactUpToPct / 100.0 / LaserCalibration.KNEE, cal.gamma());
        boolean newScene = isNewScene(m);
        int laser = cal.laserFor(follow(Math.max(cal.ratio(lowest), Math.min(1.0, need)), newScene, nowMs), lowest);
        return new Light(laser, cal.compensation(laser), newScene);
    }

    private double follow(double need, boolean newScene, long nowMs) {
        if (!started || newScene) {
            // Brighter at once. Darker only after a second picture, so that a single dark one does not flicker.
            light = goal = started ? Math.max(light, need) : need;
            secondPicture = started;
            started = true;
            count = 0;
            sceneMs = nowMs;
        } else if (secondPicture) {
            light = goal = Math.max(before, need);
            secondPicture = false;
        } else {
            needs[count % needs.length] = Math.min(before, need); // a flash of one picture does not count
            times[count++ % times.length] = nowMs;
            double most = 0.0;
            for (int i = Math.max(0, count - needs.length); i < count; i++) {
                if (nowMs - times[i % times.length] < HOLD_MS) most = Math.max(most, needs[i % needs.length]);
            }
            if (most > goal || nowMs - sceneMs >= HOLD_MS && most < goal * Math.exp(-LESS)) goal = most;
            light = Math.max(goal, light * Math.exp(-SINK_PER_S * Math.min(250L, nowMs - beforeMs) / 1000.0));
        }
        before = need;
        beforeMs = nowMs;
        return light;
    }
}
