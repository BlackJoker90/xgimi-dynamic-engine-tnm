package com.xgimi.dynamicengine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** How much light a picture gets, when black switches it off, and that laser and curves arrive together. */
final class LightTests {
    private static final int CEILING = 300;
    private static final int FLOOR = 25;
    private static final long TICK = 80L; // one picture

    static void run() {
        lightFitsThePicture();
        growingHighlightNeverJumps();
        newSceneSetsTheLightAtOnce();
        lightHoldsWithinAScene();
        withoutCalibrationTypicalValues();
        onlyBlackSwitchesOff();
        blackGoesOutAndComesBack();
        laserAndCurvesTogether();
        refusedLevelNeverLeavesNewCurves();
        refusedAtTheStartLeavesTheProjectorAsItCame();
    }

    private static void check(String name, boolean ok) { DynamicEngineUnitTests.check(name, ok); }

    private static LaserCalibration calibration() {
        return LaserCalibration.parse(DynamicEngineUnitTests.calibrationText(
                2.4, DynamicEngineUnitTests.CAL_LEVELS, DynamicEngineUnitTests.CAL_LIGHT));
    }

    private static FrameMetrics picture(double peakPct) {
        FrameMetrics m = new FrameMetrics();
        m.exactUpToPct = peakPct;
        return m;
    }

    private static FrameMetrics newScene(double peakPct) {
        FrameMetrics m = picture(peakPct);
        m.cutCombinedScore = 0.6;
        m.cutAdaptiveRatio = 9.0;
        return m;
    }

    /** Shows the same picture for a while and returns the last light. */
    private static LightControl.Light hold(LightControl c, FrameMetrics m, long from, long to) {
        LightControl.Light l = null;
        for (long t = from; t <= to; t += TICK) l = c.next(calibration(), m, t, FLOOR, CEILING);
        return l;
    }

    private static void lightFitsThePicture() {
        LaserCalibration cal = calibration();
        boolean lowest = true, exact = true;
        for (double peak = 40; peak <= 100; peak += 5) {
            LightControl.Light l = new LightControl().next(cal, picture(peak), 1000L, FLOOR, CEILING);
            double need = Math.min(1.0, Math.pow(peak / 100.0 / 0.985, 2.4));
            lowest &= cal.ratio(l.laser) >= need - 1e-9 && (l.laser == FLOOR || cal.ratio(l.laser - 1) < need);
            exact &= Arrays.deepEquals(l.curve.rgb, cal.compensation(l.laser).rgb);
        }
        check("The first picture gets the lowest laser level that keeps its peak below the knee", lowest);
        check("Every level comes with its own curves", exact);
        check("A full-range peak gets the whole laser",
                new LightControl().next(cal, picture(100), 1000L, FLOOR, CEILING).laser == CEILING);
        check("A black picture never goes below the lowest measurement",
                new LightControl().next(cal, picture(0), 1000L, 3, CEILING).laser == 25);
        check("A black picture stops at a higher floor of the owner",
                new LightControl().next(cal, picture(0), 1000L, 60, CEILING).laser == 60);
    }

    /** A white patch that grows on dark grey, seen through the picture analysis. */
    private static void growingHighlightNeverJumps() {
        LaserCalibration cal = calibration();
        byte[] buf = new byte[1920 * 1080 * 4];
        Arrays.fill(buf, (byte) 40);
        VssLumaCapture capture = new VssLumaCapture();
        FrameMetrics m = new FrameMetrics();
        double last = 0.0, largest = 0.0, first = 0.0;
        for (int samples = 0; samples <= 200; samples++) {
            if (samples > 0) {
                fill(buf, 600 + (samples - 1) % 20 * 15, 300 + (samples - 1) / 20 * 15, 15, 15, 255);
            }
            capture.analyzeFrameForTest(buf, m, true, 14, true, 0, false, 170);
            double light = cal.ratio(new LightControl().next(cal, m, 1000L, FLOOR, CEILING).laser);
            if (samples == 0) first = light;
            else largest = Math.max(largest, light - last);
            last = light;
        }
        check("A small bright spot leaves the laser at its lowest", first == cal.ratio(FLOOR));
        check("A growing one raises it bit by bit up to full: at most by " + largest, last > 0.95 && largest < 0.2);

        sameLightWhereverItIs("A line of 600 x 2", 600, 1, 0, 0, 600, 2);
        sameLightWhereverItIs("A line of 1800 x 1", 60, 1, 0, 0, 1800, 1);
        sameLightWhereverItIs("A line that leans to the right", 800, 600, 1.5, 1, 4, 1);
        sameLightWhereverItIs("A line that leans to the left", 800, 600, -1, 1, 4, 1);
        sameLightWhereverItIs("A row of short upright strokes", 600, 40, 20, 0, 2, 30);
    }

    /** One shape made of parts, moved by single pixels in both directions. */
    private static void sameLightWhereverItIs(String name, int left, int parts, double right, int down, int width,
            int height) {
        LaserCalibration cal = calibration();
        VssLumaCapture capture = new VssLumaCapture();
        FrameMetrics m = new FrameMetrics();
        byte[] buf = new byte[1920 * 1080 * 4];
        double lowest = 1.0, highest = 0.0;
        for (int shift = 0; shift < 32; shift++) {
            Arrays.fill(buf, (byte) 40);
            for (int part = 0; part < parts; part++) {
                fill(buf, left + (shift > 15 ? shift - 15 : 0) + (int) Math.floor(part * right),
                        200 + Math.min(shift, 15) + part * down, width, height, 255);
            }
            capture.analyzeFrameForTest(buf, m, true, 14, true, 0, false, 170);
            double light = cal.ratio(new LightControl().next(cal, m, 1000L, FLOOR, CEILING).laser);
            lowest = Math.min(lowest, light);
            highest = Math.max(highest, light);
        }
        check(name + " needs the same light wherever it is: " + lowest + " to " + highest, highest < lowest * 1.1);
    }

    private static void fill(byte[] buf, int left, int top, int width, int height, int code) {
        for (int y = top; y < top + height; y++) {
            int at = (y * 1920 + left) * 4;
            Arrays.fill(buf, at, at + width * 4, (byte) code);
        }
    }

    private static void newSceneSetsTheLightAtOnce() {
        LaserCalibration cal = calibration();
        LightControl c = new LightControl();
        int dark = hold(c, picture(40), 1000L, 3000L).laser;
        check("A brighter scene has its light with its first picture",
                c.next(cal, newScene(100), 3080L, FLOOR, CEILING).laser == CEILING);
        hold(c, picture(100), 3160L, 6000L);
        int first = c.next(cal, newScene(40), 6080L, FLOOR, CEILING).laser;
        int second = c.next(cal, picture(40), 6160L, FLOOR, CEILING).laser;
        check("A darker scene has its light with its second picture", first == CEILING && second == dark);

        c = new LightControl();
        int bright = hold(c, picture(90), 1000L, 3000L).laser;
        c.next(cal, newScene(40), 3080L, FLOOR, CEILING);
        check("A single dark picture does not flicker",
                c.next(cal, newScene(90), 3160L, FLOOR, CEILING).laser == bright);
    }

    private static void lightHoldsWithinAScene() {
        LaserCalibration cal = calibration();
        LightControl c = new LightControl();
        int start = hold(c, picture(60), 1000L, 3000L).laser;
        check("A flash of one picture does not move the light",
                c.next(cal, picture(100), 3080L, FLOOR, CEILING).laser == start
                        && c.next(cal, picture(60), 3160L, FLOOR, CEILING).laser == start);
        c.next(cal, picture(80), 3240L, FLOOR, CEILING);
        int up = c.next(cal, picture(80), 3320L, FLOOR, CEILING).laser;
        check("Two brighter pictures raise the light to what they need",
                up > start && cal.ratio(up) >= Math.pow(0.80 / 0.985, 2.4) - 1e-9);

        boolean still = true;
        long t = 3400L;
        for (int i = 0; i < 200; i++, t += TICK) {
            double peak = 76.5 + 3.5 * Math.sin(i / 3.0); // a little life in the picture
            still &= c.next(cal, picture(peak), t, FLOOR, CEILING).laser == up;
        }
        check("Small changes within a scene do not move the light at all", still);

        boolean early = false;
        double fastest = 0.0, before = cal.ratio(up);
        long from = t;
        for (; t < from + 8000L; t += TICK) {
            int laser = c.next(cal, picture(55), t, FLOOR, CEILING).laser;
            if (t < from + 2900L && laser != up) early = true;
            fastest = Math.max(fastest, Math.log(before / cal.ratio(laser)) * 1000.0 / TICK);
            before = cal.ratio(laser);
        }
        check("Within a scene the light sinks late and slowly, got " + fastest, !early && fastest < 0.35);
        check("A still picture reaches its own light in the end",
                hold(c, picture(55), t, t + 20_000L).laser
                        == new LightControl().next(cal, picture(55), 0L, FLOOR, CEILING).laser);
    }

    private static void withoutCalibrationTypicalValues() {
        ConfigStore.Settings cfg = new ConfigStore.Settings();
        int sdr = XgimiHardwareBridge.HDR_TYPE_SDR;
        String broken = "";
        for (int ceiling : new int[] {100, 300, 545, 1000}) {
            LaserCalibration cal = LaserCalibration.forDimming(cfg, false, sdr, ceiling);
            if (cal.referenceLaser() != ceiling || Math.abs(cal.ratio(ceiling) - 1.0) > 1e-9) broken += " full laser " + ceiling;
            for (int laser = 4; laser <= ceiling; laser++) {
                double[] l = cal.lightAt(laser);
                if (l[0] != l[1] || l[1] != l[2] || l[0] <= cal.ratio(laser - 1)) broken += " " + laser + " of " + ceiling;
            }
            char[][] rgb = cal.compensation(FLOOR).rgb;
            if (!Arrays.equals(rgb[0], rgb[1]) || !Arrays.equals(rgb[1], rgb[2])) broken += " colour at " + ceiling;
        }
        check("Without a calibration the light rises with every level and no colour is corrected" + broken, broken.isEmpty());
        LaserCalibration typical = LaserCalibration.forDimming(cfg, false, sdr, CEILING);
        check("The light is the published one: 940 of 1704 lumens at level 100 of 300",
                Math.abs(typical.ratio(100) - 940.0 / 1704.0) < 1e-9 && Math.abs(typical.luminanceAt(200) - 1328.0 / 1704.0) < 1e-9);
        LightControl.Light dark = new LightControl().next(typical, picture(20), 1000L, FLOOR, CEILING);
        check("A dark picture dims, and its curves make up for exactly the light that is missing",
                dark.laser == FLOOR && Math.abs(dark.curve.rgb[1][64] / 4095.0 - 64 / 255.0 * Math.pow(1.0 / typical.ratio(FLOOR), 1.0 / 2.21)) < 2e-4);

        cfg.laserCalibration = DynamicEngineUnitTests.calibrationText(2.4, DynamicEngineUnitTests.CAL_LEVELS, DynamicEngineUnitTests.CAL_LIGHT);
        check("A calibration that applies goes first",
                LaserCalibration.forDimming(cfg, false, sdr, CEILING) == LaserCalibration.active(cfg, false, sdr, CEILING));
        check("One for another brightness does not count: typical values for the new full laser",
                LaserCalibration.active(cfg, false, sdr, 500) == null && LaserCalibration.forDimming(cfg, false, sdr, 500).referenceLaser() == 500);
        check("Nothing dims with HDR", LaserCalibration.forDimming(cfg, true, XgimiHardwareBridge.HDR_TYPE_HDR10, CEILING) == null);
        cfg.sdrLutCompensationEnabled = false;
        check("Nor without curves, whatever is saved", LaserCalibration.forDimming(cfg, false, sdr, CEILING) == null
                && LaserCalibration.inactiveReason(cfg, false, sdr, CEILING).contains("switched off"));
        check("Nor where full laser is the lowest level", LaserCalibration.typical(3) == null && LaserCalibration.typical(4) != null);

        boolean full = true;
        LightControl c = new LightControl();
        for (int i = 0; i < 50; i++) {
            LightControl.Light l = c.next(null, i % 7 == 0 ? newScene(20) : picture(20), 1000L + i * TICK, FLOOR, CEILING);
            full &= l.laser == CEILING
                    && Arrays.deepEquals(l.curve.rgb, DynamicLutSolver.gray(DynamicLutSolver.sharedIdentityLut()));
        }
        check("Then the laser stays full and the curves straight", full);
        check("When SDR is back, the light starts at that of the picture",
                c.next(calibration(), picture(40), 9000L, FLOOR, CEILING).laser
                        == new LightControl().next(calibration(), picture(40), 0L, FLOOR, CEILING).laser);
    }

    /** Whether the laser ever leaves the level of the picture, for one pixel of this code on black. */
    private static boolean touchesTheLaser(int code, int x, int y) {
        byte[] buf = new byte[1920 * 1080 * 4];
        buf[(y * 1920 + x) * 4 + 2] = (byte) code;
        VssLumaCapture capture = new VssLumaCapture();
        FrameMetrics m = new FrameMetrics();
        BlackPicture black = new BlackPicture();
        boolean touched = false;
        for (long t = 0; t < 2000L; t += TICK) {
            capture.analyzeFrameForTest(buf, m, true, 14, true, 0, false, 170);
            touched |= black.next(m.maxRgb <= BlackPicture.BLACK, 25, 3, t) != BlackPicture.PICTURE_DECIDES;
        }
        return touched;
    }

    private static void onlyBlackSwitchesOff() {
        check("Noise on black counts as black", touchesTheLaser(BlackPicture.BLACK, 700, 500));
        check("One single pixel above it keeps the laser as it is, in the picture and in the subtitle band",
                !touchesTheLaser(BlackPicture.BLACK + 1, 701, 501) && !touchesTheLaser(BlackPicture.BLACK + 1, 960, 1060));
    }


    private static void blackGoesOutAndComesBack() {
        BlackPicture b = new BlackPicture();
        check("One black picture changes nothing",
                b.next(true, 200, 3, 0L) == BlackPicture.PICTURE_DECIDES
                        && b.next(false, 200, 3, 80L) == BlackPicture.PICTURE_DECIDES && !b.isActive());
        int before = 200;
        boolean sinks = true;
        long t = 160L;
        b.next(true, 200, 3, t);
        for (t += TICK; !b.isOff() && t < 5000L; t += TICK) {
            int level = b.next(true, before, 3, t);
            sinks &= level <= before && (level * 1.6 > before || b.isOff());
            before = level;
        }
        check("Lasting black sinks in small steps and is off after a second",
                sinks && b.isOff() && before == 0 && t < 1500L);
        check("The first picture with anything in it ends it at once",
                b.next(false, 3, 3, t) == BlackPicture.PICTURE_DECIDES && !b.isOff() && !b.isActive());
    }

    /** A projector that takes 49 ms for a level and 8 ms for curves, like the real one. */
    private static final class SlowProjector implements LightWriter.Projector {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        volatile boolean takesLaser = true, takesCurves = true, dead;
        volatile int laserMs = 49, full = 300;
        volatile boolean answersDuringCurves;
        volatile long sentNs, curvesNs, laserDoneNs;

        @Override
        public boolean laser(int level, Runnable onSend) {
            if (dead) return false;
            onSend.run();
            sentNs = System.nanoTime();
            sleep(Thread.currentThread().isInterrupted() ? 5 : laserMs); // interrupted: the curves come after the laser
            while (answersDuringCurves && curvesNs < sentNs) Thread.onSpinWait();
            laserDoneNs = System.nanoTime();
            log.add("laser " + level);
            return takesLaser;
        }

        @Override
        public boolean curves(char[][] rgb) {
            curvesNs = System.nanoTime();
            sleep(8);
            log.add("curves " + (int) rgb[1][128]);
            return takesCurves;
        }

        @Override
        public int full() { return full; }

        @Override
        public boolean isReady() { return true; }

        /** Like a Binder call, it does not notice an interrupt. */
        private static void sleep(long ms) {
            for (long end = System.nanoTime() + ms * 1_000_000L; System.nanoTime() < end; ) Thread.onSpinWait();
        }
    }

    private static char[][] curves(int laser) { return calibration().compensation(laser).rgb; }

    private static void laserAndCurvesTogether() {
        SlowProjector p = new SlowProjector();
        LightWriter w = new LightWriter(p);
        try {
            w.write(curves(300), 300);
            check("Curves are written while the laser call runs", p.curvesNs > p.sentNs && p.curvesNs < p.laserDoneNs
                    && w.laser() == 300 && Arrays.deepEquals(w.curves(), curves(300)));

            p.log.clear();
            w.write(curves(300), 300);
            check("Nothing is written twice", p.log.isEmpty());

            p.takesLaser = false;
            w.write(curves(50), 50);
            check("A level the projector refused gets the old curves back",
                    w.laser() == 300 && Arrays.deepEquals(w.curves(), curves(300)) && !w.isComplete()
                            && p.log.get(p.log.size() - 1).equals("curves " + (int) curves(300)[1][128]));
            p.log.clear();
            w.write(curves(50), 50);
            check("While it refuses the level the curves are left alone", p.log.equals(List.of("laser 50")));

            p.dead = true;
            p.log.clear();
            w.write(curves(50), 50);
            check("Without a laser service the curves stay as they are", w.laser() == 300 && p.log.isEmpty());

            p.dead = false;
            p.takesLaser = true;
            p.takesCurves = false;
            w.write(curves(50), 50);
            check("Curves the projector refused: the old level is back too",
                    w.laser() == 300 && Arrays.deepEquals(w.curves(), curves(300)) && !w.isComplete());
            p.log.clear();
            w.write(curves(50), 50);
            check("While it refuses them the laser is left alone",
                    p.log.equals(List.of("curves " + (int) curves(50)[1][128])));
            p.takesCurves = true;
            w.write(curves(50), 50);
            check("Both are written once it takes them", w.holds(curves(50), 50));

            p.log.clear();
            Thread.currentThread().interrupt();
            w.write(curves(200), 200);
            check("An interrupted write still ends with its curves in place",
                    Thread.interrupted() && p.log.contains("curves " + (int) curves(200)[1][128]));

            w.forget();
            p.log.clear();
            w.write(curves(50), 50);
            check("After forgetting, laser and curves are both written", p.log.size() == 2);
        } finally {
            w.close();
        }
    }

    /** After a restart of its services nobody knows what the projector holds. */
    private static void refusedAtTheStartLeavesTheProjectorAsItCame() {
        SlowProjector p = new SlowProjector();
        LightWriter w = new LightWriter(p);
        p.takesLaser = false;
        w.write(curves(25), 25);
        check("A first level it refuses: straight curves", p.log.get(p.log.size() - 1).equals(
                "curves " + (int) DynamicLutSolver.sharedIdentityLut()[128]) && w.laser() == -1 && !w.isComplete());
        w.close();
        p = new SlowProjector();
        w = new LightWriter(p);
        p.takesCurves = false;
        w.write(curves(25), 25);
        check("First curves it refuses: full laser",
                p.log.get(p.log.size() - 1).equals("laser 300") && w.laser() == 300 && !w.isComplete());
        p.takesCurves = true;
        w.write(curves(25), 25);
        w.forget();
        p.takesCurves = false;
        w.write(curves(25), 25);
        check("Curves it refuses after a restart: the level from before",
                p.log.get(p.log.size() - 1).equals("laser 25") && w.laser() == 25 && !w.isComplete());
        p.takesCurves = true;
        w.write(curves(300), 300);
        w.forget();
        p.takesCurves = false;
        p.full = 100;
        w.write(curves(100), 100);
        check("But never more than the brightness set meanwhile", w.laser() == 100);
        w.close();
    }

    /** The refusal may come at any time while the curves are on their way. */
    private static void refusedLevelNeverLeavesNewCurves() {
        for (boolean duringCurves : new boolean[] {true, false}) {
            SlowProjector p = new SlowProjector();
            LightWriter w = new LightWriter(p);
            w.write(curves(300), 300);
            p.takesLaser = false;
            p.laserMs = 5;
            p.answersDuringCurves = duringCurves;
            p.log.clear();
            w.write(curves(50), 50);
            int size = p.log.size();
            boolean newSent = p.log.contains("curves " + (int) curves(50)[1][128]);
            boolean oldBack = p.log.get(size - 1).equals("curves " + (int) curves(300)[1][128]);
            SlowProjector.sleep(40);
            check("A level refused " + (duringCurves ? "while the new curves are being written" : "before the new curves"),
                    Arrays.deepEquals(w.curves(), curves(300)) && p.log.size() == size
                            && newSent == oldBack && (newSent || !duringCurves));
            w.close();
        }
    }
}
