package com.xgimi.dynamicengine;

import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Writes a laser level with its curves and remembers what the projector holds.
 * The two go through separate services, and a level takes effect somewhere inside its call of about 49 ms. The curves
 * are therefore sent from a second thread while that call runs, so that both change at the same moment. One after the
 * other, grey would flash or dip by the whole step for up to 57 ms.
 */
final class LightWriter {
    /** From the start of the laser call to the start of the curve call: the middle of the call until it is measured. */
    static volatile long after = 17L;
    volatile long sentNs, laserDoneNs, curvesNs, curvesDoneNs;

    interface Projector {
        /** Runs onSend right before the call goes out. False if the projector did not take the level. */
        boolean laser(int level, Runnable onSend);
        boolean curves(char[][] rgb);
        /** Whether both of its services are there. */
        boolean isReady();
        /** The level the projector has without this app. */
        int full();
    }

    private static final char[][] STRAIGHT = DynamicLutSolver.gray(DynamicLutSolver.sharedIdentityLut());
    private static final Runnable NOTHING = () -> { };

    private final Projector projector;
    private final ScheduledExecutorService second =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "DynEngineCurves"));
    private volatile int laser = -1;
    private volatile char[][] curves;
    private int lastLaser = Integer.MAX_VALUE; // Before forget()
    private char[][] lastCurves = STRAIGHT;
    private boolean laserRefused;
    private volatile boolean curvesRefused;
    private volatile boolean complete;
    private volatile boolean writing;

    LightWriter(Projector projector) { this.projector = projector; }

    /** The level on the projector, -1 while unknown. */
    int laser() { return laser; }

    /** The level on the projector while it stands still, -1 while unknown or on its way. */
    int settledLaser() { return writing ? -1 : laser; }

    /** The curves on the projector, R, G and B, null while unknown. */
    char[][] curves() { return curves; }

    /** Whether the projector took all of the last light. */
    boolean isComplete() { return complete; }

    boolean holds(char[][] rgb, int level) { return complete && level == laser && Arrays.deepEquals(curves, rgb); }

    /** Has the next light written in full, because the projector may no longer hold the last one. */
    void forget() {
        if (laser > 0) lastLaser = laser;
        if (curves != null) lastCurves = curves;
        laser = -1;
        curves = null;
        complete = false;
    }

    /** The projector is as it is without this app. */
    void startOver() {
        forget();
        lastLaser = Integer.MAX_VALUE;
        lastCurves = STRAIGHT;
    }

    void close() { second.shutdown(); }

    /** Both or neither: if the projector refuses one part, it gets the other part of the old light back. */
    void write(char[][] rgb, int level) {
        // While one of its services is gone, the light on the screen stays whole
        writing = true;
        try {
            complete = projector.isReady() && (level == laser ? writeCurves(rgb) : writeBoth(rgb, level));
        } finally {
            writing = false;
        }
    }

    private boolean writeBoth(char[][] rgb, int level) {
        final int laserBefore = laser > 0 ? laser : Math.min(lastLaser, projector.full());
        final char[][] curvesBefore = curves != null ? curves : lastCurves;
        // What was refused last goes first and alone: a projector that keeps refusing it must not flicker
        if (curvesRefused && !writeCurves(rgb)) return false;
        boolean sentCurves = curves == rgb;
        if (laserRefused) {
            laserRefused = !projector.laser(level, NOTHING);
        } else {
            AtomicReference<Future<?>> sent = new AtomicReference<>();
            AtomicBoolean decided = new AtomicBoolean(); // by whichever is first: the curves going out, or the refusal
            laserRefused = !projector.laser(level, () -> { sentNs = System.nanoTime(); sent.set(second.schedule(() -> {
                if (decided.compareAndSet(false, true)) writeCurves(rgb);
            }, after, TimeUnit.MILLISECONDS)); });
            laserDoneNs = System.nanoTime();
            if (sent.get() != null && !(laserRefused && decided.compareAndSet(false, true))) {
                finish(sent.get());
                sentCurves = true;
            }
        }
        if (laserRefused) {
            if (sentCurves) writeCurves(curvesBefore);
            return false;
        }
        laser = level;
        if (writeCurves(rgb)) return true;
        if (projector.laser(laserBefore, NOTHING)) laser = laserBefore;
        return false;
    }

    /** Also when interrupted: whoever restores the projector next must be the last to write. */
    private static void finish(Future<?> curve) {
        boolean interrupted = false;
        while (true) {
            try {
                curve.get();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            } catch (ExecutionException e) {
                throw new IllegalStateException(e.getCause());
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private boolean writeCurves(char[][] rgb) {
        if (Arrays.deepEquals(curves, rgb)) return true;
        curvesNs = System.nanoTime();
        curvesRefused = !projector.curves(rgb);
        curvesDoneNs = System.nanoTime();
        if (!curvesRefused) curves = rgb;
        return !curvesRefused;
    }
}
