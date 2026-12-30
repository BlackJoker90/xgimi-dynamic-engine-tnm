package com.xgimi.dynamicengine;

import android.content.SharedPreferences;
import java.util.Arrays;
import java.util.Locale;

/** Measuring build only: when inside its call does the laser change, and which start of the curve call hides it? */
final class Experiment {
    interface Rig {
        /** Runs the action with nobody else writing. False if the engine is off. */
        boolean exclusive(Runnable r);
        XgimiHardwareBridge bridge();
        LightWriter writer();
        VssLumaCapture capture();
        LaserCalibration calibration();
        int ceiling();
        SharedPreferences store();
    }

    private static final int LOW = 50;
    private static final String[] RESULTS = { "at", "currents", "alone", "both", "capture", "error", "done" };
    private final Rig rig;
    private volatile String state = "idle";
    private volatile long watchedMs;
    private volatile boolean flicker;

    Experiment(Rig rig) {
        this.rig = rig;
        LightWriter.after = rig.store().getInt("after", 17);
    }

    synchronized String handle(String body) {
        java.util.regex.Matcher number = java.util.regex.Pattern.compile("\"after\":(\\d+)").matcher(body);
        if (number.find()) LightWriter.after = Math.max(0, Math.min(70, Integer.parseInt(number.group(1))));
        if (body.contains("\"keep\":true")) rig.store().edit().putInt("after", (int) LightWriter.after).commit();
        if (body.contains("\"run\":true") && "idle".equals(state)) go("measuring", this::measure);
        if (body.contains("\"flicker\":")) {
            flicker = body.contains("\"flicker\":true");
            watchedMs = android.os.SystemClock.elapsedRealtime();
            if (flicker && "idle".equals(state)) go("flicker", this::alternate);
        }
        StringBuilder o = new StringBuilder("{\"state\":\"" + state + "\",\"after\":" + LightWriter.after
                + ",\"kept\":" + rig.store().getInt("after", -1) + ",\"calibrated\":" + (rig.calibration() != null)
                + ",\"ceiling\":" + rig.ceiling());
        for (String key : RESULTS) {
            String v = rig.store().getString(key, "");
            if (!v.isEmpty()) o.append(",\"").append(key).append("\":\"").append(v.replace("\\", "/").replace("\"", "'").replace("\n", "\\n")).append('"');
        }
        return o.append('}').toString();
    }

    private void go(String name, Runnable r) {
        state = name;
        new Thread(() -> {
            try { r.run(); } catch (Throwable t) { save("error", t.toString()); } finally { state = "idle"; }
        }, "DynEngineExperiment").start();
    }

    private void save(String key, Object value) { rig.store().edit().putString(key, "" + value).commit(); }

    private char[][] curvesFor(int laser) {
        LaserCalibration cal = rig.calibration();
        if (cal != null) return cal.compensation(laser).rgb;
        double light = laser >= rig.ceiling() ? 1.0 : 0.43; // estimate, so that it flickers less
        char[] c = new char[256];
        for (int i = 0; i < 256; i++) c[i] = (char) Math.min(4095, Math.round(4095 * i / 255.0 * Math.pow(light, -1 / 2.21)));
        return new char[][] {c, c, c};
    }

    private static void pause(long ms) { try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IllegalStateException(e); } }
    private static double ms(long fromNs, long toNs) { return (toNs - fromNs) / 1e6; }

    /** Flips between two levels until nobody watches any more. With the right start of the curves nothing is to be seen. */
    private void alternate() {
        rig.exclusive(() -> {
            boolean low = false;
            while (flicker && android.os.SystemClock.elapsedRealtime() - watchedMs < 5000L) {
                low = !low;
                int laser = low ? LOW : rig.ceiling();
                rig.writer().write(curvesFor(laser), laser);
                pause(400);
            }
            rig.writer().forget();
        });
        flicker = false;
    }

    private void measure() {
        for (String key : RESULTS) save(key, "");
        save("at", System.currentTimeMillis());
        StringBuilder currents = new StringBuilder(), alone = new StringBuilder(), both = new StringBuilder();
        boolean ran = rig.exclusive(() -> {
            XgimiHardwareBridge hw = rig.bridge();
            int top = rig.ceiling();
            hw.setGammaLut256Rgb(curvesFor(top)[0], curvesFor(top)[1], curvesFor(top)[2]);
            // The current at each level of the calibration: does the light follow from it, for people without a probe?
            for (int laser : new int[] { top, 200, 100, 50, 25, 10, 3, top }) {
                if (laser > top) continue;
                hw.setLaserLevel(laser);
                pause(600);
                currents.append(laser).append(' ').append(Arrays.toString(hw.getCurHwCurrentRgb()).replace(" ", "")).append('\n');
            }
            for (int i = 0; i < 16; i++) { // the drive currents, read as often as possible while the laser call runs
                int laser = i % 2 == 0 ? LOW : top;
                long[] t = new long[2];
                boolean[] stop = new boolean[1];
                StringBuilder seen = new StringBuilder();
                Thread reader = new Thread(() -> {
                    int[] last = null;
                    while (!stop[0]) {
                        long a = System.nanoTime();
                        int[] rgb = hw.getCurHwCurrentRgb();
                        long b = System.nanoTime();
                        if (t[0] != 0L && !Arrays.equals(rgb, last)) {
                            seen.append(String.format(Locale.US, " %.1f-%.1f:%s", ms(t[0], a), ms(t[0], b), Arrays.toString(rgb).replace(" ", "")));
                            last = rgb;
                        }
                    }
                });
                reader.start();
                pause(30);
                boolean ok = hw.setLaserLevel(laser, () -> t[0] = System.nanoTime());
                t[1] = System.nanoTime();
                pause(120);
                stop[0] = true;
                try { reader.join(1000); } catch (InterruptedException e) { return; }
                alone.append(String.format(Locale.US, "%d %s %.1f |%s\n", laser, ok, ms(t[0], t[1]), seen));
            }
            LightWriter w = rig.writer();
            w.forget();
            w.write(curvesFor(top), top);
            for (int i = 0; i < 24; i++) {
                int laser = i % 2 == 0 ? LOW : top;
                pause(100);
                w.write(curvesFor(laser), laser);
                both.append(String.format(Locale.US, "%d laser 0-%.1f curves %.1f-%.1f\n", laser,
                        ms(w.sentNs, w.laserDoneNs), ms(w.sentNs, w.curvesNs), ms(w.sentNs, w.curvesDoneNs)));
            }
            w.forget();
        });
        save("currents", currents);
        save("alone", ran ? alone.toString() : "engine off");
        save("both", both.toString());
        VssLumaCapture c = rig.capture();
        save("capture", c == null || !c.isOpen() ? "not open" : c.windowTimes());
        save("done", true);
    }
}
