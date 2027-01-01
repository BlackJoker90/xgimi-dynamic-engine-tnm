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
        lightGlides();
        blackStaysDeep();
        lookaheadBeatsReactiveWithoutTradeoffs();
        lookaheadStoreAndMatcher();
        lookaheadHttpApi();
        smoothHandoverAndSubtitleHysteresis();
        greyStandsStillWhateverTheLightIs();
        currentsTellTheLight();
        withoutCalibrationTheCurrentsCount();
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

    /** One even area of this brightness, in percent. */
    private static FrameMetrics picture(double pct) {
        FrameMetrics m = new FrameMetrics();
        m.exactUpToPct = pct;
        m.maxRgb = (int) Math.round(pct * 2.55);
        for (int code = 0; code < 256 && code < pct * 2.55; code++) {
            m.missingAbove[code] = 1.0 - Math.pow(code / 255.0 / (pct / 100.0), DynamicLutSolver.PANEL_GAMMA);
        }
        return m;
    }

    /** Shows pictures that must stay exact up to this code (in percent) for a while and returns the last light. */
    private static LightControl.Light hold(LightControl c, LaserCalibration cal, double upTo, long from, long to) {
        LightControl.Light l = null;
        for (long t = from; t <= to; t += TICK) l = c.next(cal, picture(upTo), t, FLOOR, CEILING);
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
        check("What is missing is counted as a share of the picture's light", m.missingAbove[255] == 0.0
                && Math.abs(m.missingAbove[0] - 1.0) < 1e-9 && m.missingAbove[40] > m.missingAbove[200] && m.missingAbove[200] > 0.0);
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

    private static void lightGlides() {
        LaserCurrents currents = new LaserCurrents();
        currents.read(300, CEILING, owner(300));
        currents.read(25, CEILING, owner(25));
        LaserCalibration cal = LaserCalibration.estimated(CEILING, currents);
        LightControl c = new LightControl();
        double before = cal.ratio(hold(c, cal, 40, 1000L, 3000L).laser);
        double fastest = 0.0, gentle = before;
        long t = 3080L, bright = t;
        for (int laser = 0; laser < CEILING && t < 20_000L; t += TICK) {
            laser = c.next(cal, picture(100), t, FLOOR, CEILING).laser;
            if (t < bright + 200L) gentle = cal.ratio(laser);
            else if (t < bright + 200L + TICK) check("A bright scene starts gently: " + gentle / before, gentle / before < 1.03);
            fastest = Math.max(fastest, Math.log(cal.ratio(laser) / before));
            before = cal.ratio(laser);
        }
        check("A bright scene gets its light in small steps, at most " + fastest + ", within " + (t - bright) + " ms",
                fastest < 0.045 && t - bright < 3500L);

        long dark = t;
        boolean early = false;
        fastest = 0.0;
        for (; t < dark + 20_000L; t += TICK) {
            int laser = c.next(cal, picture(40), t, FLOOR, CEILING).laser;
            if (t < dark + 300L && laser != CEILING) early = true;
            fastest = Math.max(fastest, Math.log(before / cal.ratio(laser)));
            before = cal.ratio(laser);
        }
        check("A dark one keeps it for a moment, then it sinks slowly, at most " + fastest, !early && fastest < 0.013);
        check("And reaches its own light in the end", before == cal.ratio(new LightControl().next(cal, picture(40), 0L, FLOOR, CEILING).laser));

        int still = hold(c, cal, 90, t, t + 10_000L).laser;
        t += 10_000L + TICK;
        check("A single dark picture does not move the light", c.next(cal, picture(20), t, FLOOR, CEILING).laser == still
                && c.next(cal, picture(90), t + TICK, FLOOR, CEILING).laser == still);

        hold(c, cal, 40, t, t + 20_000L);
        before = cal.ratio(c.next(cal, picture(40), t + 20_080L, FLOOR, CEILING).laser);
        check("A picture that comes late does not make the step larger",
                Math.log(cal.ratio(c.next(cal, picture(100), t + 21_000L, FLOOR, CEILING).laser) / before) < 0.045);

        c.reset();
        check("After the laser was off the next picture has its light at once", c.next(cal, picture(100), t + 21_080L, FLOOR, CEILING).laser == CEILING);

        LightControl lamp = new LightControl();
        FrameMetrics small = lamp();
        before = cal.ratio(hold(lamp, cal, 40, 1000L, 1500L).laser);
        fastest = 0.0;
        for (t = 1580L; t < 5000L; t += TICK) {
            double now = cal.ratio(lamp.next(cal, small, t, FLOOR, CEILING).laser);
            fastest = Math.max(fastest, Math.log(now / before));
            before = now;
        }
        check("A small lamp in a dark picture brings its light back slowly, at most " + fastest,
                fastest < 0.013 && before > cal.ratio(FLOOR) * 1.15);
        LightControl unknown = new LightControl();
        hold(unknown, cal, 40, 1000L, 1500L);
        int blind = 0;
        for (t = 1580L; t < 6500L; t += TICK) blind = unknown.next(cal, null, t, FLOOR, CEILING).laser;
        check("If nobody knows the picture, the light goes back to full", blind == CEILING);

        LightControl learning = new LightControl();
        hold(learning, cal, 40, 1000L, 1500L);
        before = 1.0;
        fastest = 0.0;
        for (t = 1580L; t < 9000L; t += TICK) { // new currents: what is known reaches 30 levels further every half second
            int known = Math.max(FLOOR, 270 - (int) ((t - 1580L) / 500L) * 30);
            double now = cal.ratio(learning.next(cal, picture(40), t, known, CEILING).laser);
            if (t > 1580L) fastest = Math.max(fastest, Math.log(before / now));
            before = now;
        }
        check("While it gets to know the light of the levels it glides down as well, at most " + fastest, fastest < 0.013);
    }

    /** What a viewer sees of black: it stays deep after a brief flash, sinks early in a dark shot, and reaches level 3. */
    private static void blackStaysDeep() {
        LaserCurrents currents = new LaserCurrents();
        currents.read(300, CEILING, owner(300));
        currents.read(3, CEILING, owner(3));
        LaserCalibration cal = LaserCalibration.estimated(CEILING, currents);
        LightControl c = new LightControl();
        double deep = cal.ratio(hold(c, cal, 30, 1000L, 1400L).laser), lit = deep;
        for (long t = 1480L; t <= 2200L; t += TICK) lit = cal.ratio(c.next(cal, lamp(), t, FLOOR, CEILING).laser);
        double after = lit;
        for (long t = 2280L; t < 3400L; t += TICK) after = Math.max(after, cal.ratio(c.next(cal, picture(30), t, FLOOR, CEILING).laser));
        check("A lamp that swings through brings some light: " + lit / deep, lit > deep * 1.02);
        check("Once it is gone black does not keep rising: " + after / lit, after < lit * 1.015);

        LightControl cut = new LightControl();
        double before = cal.ratio(hold(cut, cal, 100, 1000L, 3000L).laser);
        double dark = cal.ratio(hold(cut, cal, 30, 3080L, 4580L).laser);
        check("A dark shot of a second and a half already has a deeper black: " + dark / before, dark < before * 0.95);

        LightControl deepest = new LightControl();
        int reached = CEILING;
        for (long t = 1000L; t <= 26_000L; t += TICK) reached = deepest.next(cal, picture(20), t, 3, CEILING).laser;
        check("A dark scene reaches the lowest hardware laser level (3) when Max is selected: " + reached,
                reached == 3 && cal.ratio(3) < cal.ratio(25));

        LightControl fade = new LightControl();
        hold(fade, cal, 100, 1000L, 3000L);
        int lowest = CEILING;
        for (long t = 3080L; t < 3900L; t += TICK) lowest = Math.min(lowest, fade.next(cal, picture(0), t, FLOOR, CEILING).laser);
        check("A short black between two bright scenes moves nothing: " + lowest,
                lowest == CEILING && fade.next(cal, picture(100), 3960L, FLOOR, CEILING).laser == CEILING);
    }

    /**
     * At the exact same 12 Hz cadence (zero extra Binder load), 10 s DP Lookahead beats beta.10 reactive
     * simultaneously on deeper black, fewer late highlights, AND zero >3% brightness jumps across changing APL.
     */
    private static void lookaheadBeatsReactiveWithoutTradeoffs() {
        LaserCurrents currents = new LaserCurrents();
        currents.read(300, CEILING, owner(300));
        currents.read(3, CEILING, owner(3));
        LaserCalibration cal = LaserCalibration.estimated(CEILING, currents);

        // 45-second sequence of alternating dark & bright cuts (changing APL)
        int[] scenePct = { 25, 100, 20, 75, 100, 35, 95, 25, 85, 20 };
        int totalMs = 45_000;
        int nBuckets = totalMs / 250 + 2;
        double[] mapNeed = new double[nBuckets];
        double[] mapApl = new double[nBuckets];
        for (int b = 0; b < nBuckets; b++) {
            int pct = scenePct[Math.min(scenePct.length - 1, (b * 250) / 4500)];
            mapNeed[b] = Math.min(1.0, Math.pow((pct / 100.0) / LaserCalibration.KNEE, cal.gamma()));
            mapApl[b] = Math.pow(pct / 100.0, cal.gamma()) * 0.25;
        }

        LightControl reactive = new LightControl();
        LightControl ahead = new LightControl();
        double[] hNeed = new double[40], hApl = new double[40];
        record Write(int ms, double light) {}
        List<Write> reactW = new ArrayList<>(), aheadW = new ArrayList<>();
        int prevR = -1, prevA = -1;
        double rBlack = 0, aBlack = 0;
        int darkFrames = 0, rLate = 0, aLate = 0;

        for (int ms = 0; ms < totalMs; ms += 83) {
            int pct = scenePct[Math.min(scenePct.length - 1, ms / 4500)];
            FrameMetrics m = picture(pct);
            double trueNeed = Math.min(1.0, Math.pow((pct / 100.0) / LaserCalibration.KNEE, cal.gamma()));

            LightControl.Light rl = reactive.next(cal, m, ms, FLOOR, CEILING);
            if (rl.laser != prevR) { reactW.add(new Write(ms, cal.ratio(rl.laser))); prevR = rl.laser; }

            int b0 = Math.min(nBuckets - 1, ms / 250);
            int hLen = Math.min(40, nBuckets - b0);
            System.arraycopy(mapNeed, b0, hNeed, 0, hLen);
            System.arraycopy(mapApl, b0, hApl, 0, hLen);
            LightControl.Light al = ahead.next(cal, m, ms, 3, CEILING, hNeed, hApl, hLen, 250);
            if (al.laser != prevA) { aheadW.add(new Write(ms, cal.ratio(al.laser))); prevA = al.laser; }

            if (ms >= 1000) {
                double rL = cal.ratio(rl.laser), aL = cal.ratio(al.laser);
                if (trueNeed < 0.8) { rBlack += rL; aBlack += aL; darkFrames++; }
                if (rL < trueNeed * 0.9) rLate++;
                if (aL < trueNeed * 0.9) aLate++;
            }
        }

        // Verify zero >3% grey jumps for Lookahead across -50..+100 ms laser/LUT lag
        int aheadJumps = 0;
        double worstStep = 0.0;
        for (int lag : new int[] { -50, -25, 0, 25, 50, 75, 100 }) {
            int steps = totalMs / 2;
            double[] seen = new double[steps];
            double pEye = 1.0 - Math.exp(-2.0 / 20.0), e1 = 0, e2 = 0;
            double real = aheadW.get(0).light(), assumed = real;
            int wiL = 0, wiC = 0;
            for (int i = 0; i < steps; i++) {
                int ms = i * 2;
                while (wiL < aheadW.size() && aheadW.get(wiL).ms() + 42 + lag <= ms) real = aheadW.get(wiL++).light();
                while (wiC < aheadW.size() && aheadW.get(wiC).ms() + 42 <= ms) assumed = aheadW.get(wiC++).light();
                double err = Math.log(real / assumed);
                e1 += pEye * (err - e1);
                e2 += pEye * (e1 - e2);
                seen[i] = e2;
                if (i >= 100 && ms >= 1000) {
                    double diff = Math.abs(seen[i] - seen[i - 100]);
                    worstStep = Math.max(worstStep, diff);
                    if (diff > 0.03) aheadJumps++;
                }
            }
        }
        check("Lookahead beats beta.10 simultaneously on black (" + String.format(java.util.Locale.US, "%.3f vs %.3f", aBlack / darkFrames, rBlack / darkFrames)
                + ") and highlights (" + aLate + " vs " + rLate + " late)",
                aBlack < rBlack && aLate < rLate);
        check("Lookahead produces zero >3% grey jumps across -50..+100 ms lag (worst "
                + String.format(java.util.Locale.US, "%.2f%%", 100 * worstStep) + ")",
                aheadJumps == 0 && worstStep < 0.03);
    }

    /** Binary .deng round-trip, madVR-Envy-distorted spatial hash lock, zero false locks, seek unlock, auto-record. */
    private static void lookaheadStoreAndMatcher() {
        try {
            // 1) Binary encode/decode round-trip (v1 & v2 with JPEG cover art) & validation
            int n = 120; // 30 seconds at 4 Hz
            long[] hashes = new long[n];
            byte[] needCodes = new byte[n];
            byte[] aplSqrt = new byte[n];
            java.util.Random rng = new java.util.Random(12345);
            for (int i = 0; i < n; i++) {
                hashes[i] = rng.nextLong();
                needCodes[i] = (byte) (40 + (i % 180));
                aplSqrt[i] = (byte) (20 + (i % 100));
            }
            byte[] fakeCover = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, (byte) 0xFF, (byte) 0xD9 };
            byte[] encoded = LookaheadStore.encode("Blade Runner 2049.mkv", 250, hashes, needCodes, aplSqrt, fakeCover);
            LookaheadStore.FilmMap decoded = LookaheadStore.decode(encoded, "fallback", false, "test.deng");
            check("Lookahead .deng v2 binary round-trip preserves title, length, cover art, hashes, and needs",
                    "Blade Runner 2049".equals(decoded.name) && decoded.count() == n
                            && decoded.hasCover() && Arrays.equals(decoded.coverJpeg, fakeCover)
                            && decoded.hash[50] == hashes[50] && decoded.needCode[50] == needCodes[50]);
            byte[] encodedV1 = LookaheadStore.encode("Legacy Movie", 250, hashes, needCodes, aplSqrt);
            LookaheadStore.FilmMap decodedV1 = LookaheadStore.decode(encodedV1, "fallback", false, "v1.deng");
            check("Lookahead .deng v1 remains backwards compatible",
                    "Legacy Movie".equals(decodedV1.name) && !decodedV1.hasCover() && decodedV1.hash[10] == hashes[10]);

            boolean badRejected = false;
            try { LookaheadStore.decode(new byte[] { 1, 2, 3, 4 }, "x", false, null); } catch (IllegalArgumentException e) { badRejected = true; }
            boolean truncRejected = false;
            try { LookaheadStore.decode(Arrays.copyOf(encoded, encoded.length - 10), "x", false, null); } catch (IllegalArgumentException e) { truncRejected = true; }
            check("Lookahead .deng parser rejects invalid and truncated files", badRejected && truncRejected);

            // 2) Spatial hash invariance under simulated madVR Envy gamma/gain/offset transform
            int[] gridA = new int[128 * 72], gridB = new int[128 * 72];
            for (int r = 0; r < 72; r++) {
                for (int c = 0; c < 128; c++) {
                    int v = (int) (30 + 180 * (0.5 + 0.3 * Math.sin(c * 0.08 + r * 0.05) + 0.2 * Math.cos(r * 0.11)));
                    gridA[r * 128 + c] = v;
                    // Monotonic madVR DTM + gamma shift + gain
                    double norm = v / 255.0;
                    double dtm = Math.pow(norm, 1.25) * 1.3;
                    dtm = dtm / (1.0 + 0.3 * dtm);
                    gridB[r * 128 + c] = Math.max(0, Math.min(255, (int) Math.round(dtm * 255.0 + 4)));
                }
            }
            long hA = VssLumaCapture.computeSpatialHash(gridA, 0, 62, 0, 128);
            long hB = VssLumaCapture.computeSpatialHash(gridB, 0, 62, 0, 128);
            check("64-bit spatial hash is invariant to madVR tone-mapping (diff " + Long.bitCount(hA ^ hB) + " bits)",
                    Long.bitCount(hA ^ hB) <= 2);

            // 3) Lock under bit noise (~8% flipped bits), zero false lock on unrelated film, instant seek unlock
            LookaheadStore store = new LookaheadStore(null, false);
            store.upload("Blade Runner 2049", encoded);
            // Feed unrelated movie first -> must NEVER lock
            long t = 0;
            for (int i = 0; i < 30; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = rng.nextLong();
                store.observe(m, t);
            }
            check("Lookahead never false-locks on an unrelated film", !store.isLocked());

            // Feed matching film starting at bucket 20 with 5 flipped bits (~8% noise) per frame
            for (int i = 20; i < 45; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = hashes[i] ^ 0x0010_0400_0008_0201L; // 5 bits flipped
                store.observe(m, t);
            }
            double[] outN = new double[40], outA = new double[40];
            int hLen = store.fillHorizon(outN, outA, 2.4, 40);
            check("Lookahead locks onto matching film under distortion and fills 10 s horizon",
                    store.isLocked() && "Blade Runner 2049".equals(store.lockedFilmName()) && hLen >= 20);

            // Brief 3 s fade-to-black + 2.5 s moderate noise (26/64 bits: subtitle / dark madVR shift) must NOT drop lock
            for (int i = 45; i < 57; i++, t += 250) {
                FrameMetrics m = picture(2); // dark fade-to-black
                m.spatialHash = rng.nextLong();
                store.observe(m, t);
            }
            check("Lookahead stays locked through a 3 s fade-to-black", store.isLocked());
            for (int i = 57; i < 67; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = hashes[i] ^ 0x03FF_FFFFL; // 26 bits flipped (moderate noise)
                store.observe(m, t);
            }
            check("Lookahead stays locked through 2.5 s of moderate subtitle/DTM distortion", store.isLocked());
            // Recover with 4 clean frames
            for (int i = 67; i < 71; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = hashes[i];
                store.observe(m, t);
            }

            // Pause with a static Pause-OSD overlay -> must STAY locked, report paused, freeze position, and resume cleanly on Play!
            int posBeforePause = store.lockedPositionSec();
            long pauseOsdHash = 0x55AA_33CC_0F0F_F0F0L; // completely different static Pause-OSD screen
            for (int i = 0; i < 12; i++, t += 250) { // 3 seconds paused
                FrameMetrics m = picture(40);
                m.spatialHash = pauseOsdHash;
                store.observe(m, t);
            }
            check("Lookahead stays locked and reports paused when Pause OSD is on screen",
                    store.isLocked() && store.isLockedPaused() && store.fillHorizon(outN, outA, 2.4, 40) == 0
                            && Math.abs(store.lockedPositionSec() - posBeforePause) <= 1);
            // Press Play: 1 s OSD fade-out, then resume film at bucket 71..74 -> clears paused & resumes horizon!
            for (int i = 0; i < 3; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = rng.nextLong(); // OSD fade transition
                store.observe(m, t);
            }
            for (int i = 71; i < 75; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = hashes[i];
                store.observe(m, t);
            }
            check("Lookahead resumes cleanly after unpause without dropping cover/lock",
                    store.isLocked() && !store.isLockedPaused() && store.fillHorizon(outN, outA, 2.4, 40) >= 20);

            // Simulate user seeking to an unrelated chapter -> must unlock within ~2-3 s
            for (int i = 0; i < 12; i++, t += 250) {
                FrameMetrics m = picture(50);
                m.spatialHash = ~hashes[Math.min(n - 1, 75 + i)]; // inverted = 64/64 bit mismatch
                store.observe(m, t);
            }
            check("Lookahead unlocks quickly on real seek/chapter skip", !store.isLocked());

            // 4) Auto-recorder saves >= 2 min playback on resetTracking() and locks on rewatch
            LookaheadStore autoStore = new LookaheadStore(null, false);
            long[] recHashes = new long[520]; // 130 seconds
            long at = 0;
            for (int i = 0; i < recHashes.length; i++, at += 250) {
                recHashes[i] = rng.nextLong();
                FrameMetrics m = picture(45);
                m.spatialHash = recHashes[i];
                autoStore.observe(m, at);
            }
            autoStore.resetTracking();
            check("Auto-recorder saves watched film (>= 2 min) for future rewatches",
                    autoStore.mapCount() == 1 && autoStore.status().films.get(0).recorded);
            for (int i = 10; i < 35; i++, at += 250) {
                FrameMetrics m = picture(45);
                m.spatialHash = recHashes[i];
                autoStore.observe(m, at);
            }
            check("Auto-recorded film automatically locks on second viewing", autoStore.isLocked());
            // 5) Static menu/paused screen must NEVER lock or be saved by auto-recorder
            LookaheadStore staticStore = new LookaheadStore(null, false);
            long staticHash = 0x1234_5678_9ABC_DEF0L;
            long[] staticFilm = new long[520];
            Arrays.fill(staticFilm, staticHash);
            staticStore.upload("Static Menu", LookaheadStore.encode("Static Menu", 250, staticFilm, new byte[520], new byte[520]));
            long st = 0;
            for (int i = 0; i < 520; i++, st += 250) {
                FrameMetrics m = picture(43);
                m.spatialHash = staticHash;
                staticStore.observe(m, st);
            }
            check("Static menu/paused screen never triggers lookahead lock", !staticStore.isLocked());
            staticStore.resetTracking();
            check("Auto-recorder never saves a static menu/paused screen", staticStore.mapCount() == 1);
            staticStore.close();

            store.close();
            autoStore.close();
        } catch (Exception e) {
            check("LookaheadStore test threw: " + e, false);
        }
    }

    /** HTTP /api/lookahead upload, list, delete, and PIN protection. */
    private static void lookaheadHttpApi() {
        LookaheadStore store = new LookaheadStore(null, false);
        ConfigStore.Settings cfg = new ConfigStore.Settings();
        cfg.webUiPinEnabled = true;
        cfg.webUiPin = "2468";
        WebControlServer server = new WebControlServer(0, new WebControlServer.Backend() {
            @Override public ConfigStore.Settings getSettings() { return cfg; }
            @Override public void updateSettings(ConfigStore.Settings next) {}
            @Override public DynamicEngineService.TelemetrySnapshot getTelemetry() { return new DynamicEngineService.TelemetrySnapshot(); }
            @Override public boolean isBypassActive() { return false; }
            @Override public void setBypassActive(boolean bypass) {}
            @Override public PresetBook getPresets() { return new PresetBook(); }
            @Override public void updatePresets(PresetBook book) {}
            @Override public LookaheadStore.Status getLookaheadStatus() { return store.status(); }
            @Override public LookaheadStore.FilmInfo uploadLookahead(String name, byte[] data) throws java.io.IOException { return store.upload(name, data); }
            @Override public boolean deleteLookahead(String name) { return store.delete(name); }
            @Override public byte[] getLookaheadCover(String name) { return store.coverFor(name); }
        });
        try {
            server.start();
            int port = server.getPort();
            // Unauthenticated GET must return 401
            java.net.HttpURLConnection unauth = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/api/lookahead").openConnection();
            check("GET /api/lookahead enforces PIN auth (401)", unauth.getResponseCode() == 401);

            // Login
            java.net.HttpURLConnection login = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/api/login").openConnection();
            login.setRequestMethod("POST");
            login.setDoOutput(true);
            login.getOutputStream().write("{\"pin\":\"2468\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String loginBody = new String(login.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String token = loginBody.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");

            // Upload valid .deng v2 with JPEG cover art
            byte[] fakeJpg = new byte[] { (byte) 0xFF, (byte) 0xD8, 1, 2, 3, (byte) 0xFF, (byte) 0xD9 };
            byte[] deng = LookaheadStore.encode("Dune Part Two", 250, new long[48], new byte[48], new byte[48], fakeJpg);
            java.net.HttpURLConnection up = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/api/lookahead").openConnection();
            up.setRequestMethod("POST");
            up.setRequestProperty("Authorization", "Bearer " + token);
            up.setRequestProperty("X-Film-Name", "Dune Part Two.deng");
            up.setDoOutput(true);
            up.getOutputStream().write(deng);
            int upCode = up.getResponseCode();
            String upBody = new String(up.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            check("POST /api/lookahead uploads valid .deng v2 map with cover",
                    upCode == 200 && upBody.contains("\"Dune Part Two\"") && upBody.contains("\"hasCover\":true"));

            // Fetch JPEG cover art via GET /api/lookahead/cover
            java.net.HttpURLConnection cov = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/api/lookahead/cover?name=Dune+Part+Two").openConnection();
            cov.setRequestProperty("Authorization", "Bearer " + token);
            int covCode = cov.getResponseCode();
            byte[] covBytes = cov.getInputStream().readAllBytes();
            check("GET /api/lookahead/cover returns embedded JPEG poster", covCode == 200 && Arrays.equals(covBytes, fakeJpg));

            // Test live NAS bridge: stand up a tiny mock NAS matcher server and verify LookaheadStore locks remotely with cover!
            long[] nasHashes = new long[60];
            byte[] nasNeed = new byte[60], nasApl = new byte[60];
            java.util.Random nasRng = new java.util.Random(99);
            for (int i = 0; i < 60; i++) { nasHashes[i] = nasRng.nextLong(); nasNeed[i] = (byte) 80; nasApl[i] = (byte) 40; }
            byte[] nasDeng = LookaheadStore.encode("NAS Interstellar", 250, nasHashes, nasNeed, nasApl, fakeJpg);
            com.sun.net.httpserver.HttpServer mockNas = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            mockNas.createContext("/api/match", ex -> {
                ex.getRequestBody().readAllBytes();
                ex.getResponseHeaders().add("X-Match-Pos", "10");
                ex.getResponseHeaders().add("X-Film-Name", "NAS Interstellar");
                ex.sendResponseHeaders(200, nasDeng.length);
                ex.getResponseBody().write(nasDeng);
                ex.close();
            });
            mockNas.start();
            try {
                LookaheadStore remoteClient = new LookaheadStore(null, false);
                remoteClient.setNasUrl("http://127.0.0.1:" + mockNas.getAddress().getPort());
                long rt = 0;
                for (int i = 10; i < 34; i++, rt += 250) {
                    FrameMetrics fm = picture(50);
                    fm.spatialHash = nasHashes[i];
                    remoteClient.observe(fm, rt);
                }
                check("Live NAS bridge locks remotely and delivers embedded cover art",
                        remoteClient.isLocked() && "NAS Interstellar".equals(remoteClient.lockedFilmName())
                                && remoteClient.lockedHasCover() && Arrays.equals(remoteClient.coverFor(""), fakeJpg));
                remoteClient.close();
            } finally {
                mockNas.stop(0);
            }

            // Delete map
            java.net.HttpURLConnection del = (java.net.HttpURLConnection) new java.net.URL("http://127.0.0.1:" + port + "/api/lookahead/delete").openConnection();
            del.setRequestMethod("POST");
            del.setRequestProperty("Authorization", "Bearer " + token);
            del.setDoOutput(true);
            del.getOutputStream().write("{\"name\":\"Dune Part Two\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            int delCode = del.getResponseCode();
            String delBody = new String(del.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            check("POST /api/lookahead/delete removes map cleanly", delCode == 200 && delBody.contains("\"films\":[]"));
        } catch (Exception e) {
            check("Lookahead HTTP API test threw: " + e, false);
        } finally {
            server.stop();
            store.close();
        }
    }

    /** Smooth handover prevents toggle flashes, and bottom-band hysteresis prevents subtitle threshold chatter. */
    private static void smoothHandoverAndSubtitleHysteresis() {
        LaserCurrents currents = new LaserCurrents();
        currents.read(300, CEILING, owner(300));
        currents.read(3, CEILING, owner(3));
        LaserCalibration cal = LaserCalibration.estimated(CEILING, currents);
        LightControl c = new LightControl();
        c.startAt(1.0, 1000L);
        int first = c.next(cal, picture(20), 1080L, 3, CEILING).laser;
        check("startAt glides smoothly from full laser instead of jumping straight to floor: " + first,
                first < CEILING && first > 280);

        // Subtitle bottom band oscillating between 20% and 23% lit must not chatter
        VssLumaCapture cap = new VssLumaCapture();
        FrameMetrics m = new FrameMetrics();
        byte[] buf = new byte[1920 * 1080 * 4];
        double[] peaks = new double[4];
        int[] litCols = { 26, 33, 27, 21 }; // ~20%, 26% (>24% unmasks), 21% (stays unmasked >=18%), 16% (<18% re-masks)
        for (int k = 0; k < litCols.length; k++) {
            Arrays.fill(buf, (byte) 10);
            // Put bright pixels in bottom 14% (rows 62..71 => y=930..1080)
            fill(buf, 0, 930, litCols[k] * 15, 150, 200);
            cap.analyzeFrameForTest(buf, m, false, 14, false, 0, false, 170);
            peaks[k] = m.exactUpToPct;
        }
        check("Bottom-band unmask hysteresis prevents threshold chatter",
                peaks[0] < 10.0 && peaks[1] > 60.0 && peaks[2] > 60.0 && peaks[3] < 10.0);
    }

    /** A small lamp in a dark picture: it needs all the light, but little of the picture is missing without it. */
    private static FrameMetrics lamp() {
        FrameMetrics small = picture(40);
        small.exactUpToPct = 100;
        Arrays.setAll(small.missingAbove, code -> small.missingAbove[code] * 0.98 + (code < 255 ? 0.02 : 0.0));
        return small;
    }

    // Two published units of the same projector: currents of red, green and blue at a level
    private static int[] owner(int level) { return line(level, 251, .501, 113, .426, 147, .487); }
    private static int[] other(int level) { return line(level, 342.9, .3691, 163.2, .2628, 228, .333); }

    private static int[] line(int level, double... c) {
        int[] rgb = new int[3];
        for (int i = 0; i < 3; i++) rgb[i] = (int) Math.round(c[2 * i] + c[2 * i + 1] * level);
        return rgb;
    }

    /** What a projector really shows, if its lasers start to give light at another current than assumed. */
    private static double shown(java.util.function.IntFunction<int[]> unit, int level, double thresholds) {
        double[] start = { 179, 58, 79 }, share = { 0.26, 0.68, 0.06 };
        double light = 0.0;
        for (int i = 0; i < 3; i++) {
            light += share[i] * (unit.apply(level)[i] - thresholds * start[i]) / (unit.apply(CEILING)[i] - thresholds * start[i]);
        }
        return light;
    }

    /** The promise to everyone without a probe: whatever the picture does, grey does not jump. */
    private static void greyStandsStillWhateverTheLightIs() {
        for (int late : new int[] {0, 40, Integer.MAX_VALUE}) { // readings without an answer at first
            double largest = 0.0, darkest = CEILING;
            for (java.util.function.IntFunction<int[]> unit : List.<java.util.function.IntFunction<int[]>>of(LightTests::owner, LightTests::other)) {
                for (double thresholds : new double[] {0.85, 1.0, 1.15}) {
                    double[] of = largestGreyStep(unit, thresholds, late);
                    largest = Math.max(largest, of[0]);
                    darkest = Math.min(darkest, of[1]);
                }
            }
            check("Without a probe grey moves by at most 2 % between two pictures (4 % if the currents come late or never), on"
                    + " either unit, even if its lasers start 15 % earlier or later: " + largest,
                    largest < (late == 0 ? 0.02 : 0.04) && darkest == FLOOR);
        }
    }

    private static double[] largestGreyStep(java.util.function.IntFunction<int[]> unit, double thresholds, int late) {
        java.util.Random random = new java.util.Random(7);
        LightControl c = new LightControl();
        LaserCurrents currents = new LaserCurrents();
        double grey = 0.0, upTo = 30, largest = 0.0;
        int laser = CEILING, darkest = CEILING, readings = 0;
        for (int i = 0; i < 8000; i++) {
            if (random.nextInt(25) == 0) upTo = random.nextInt(3) == 0 ? 100 : 20 + random.nextInt(80);
            LaserCalibration cal = LaserCalibration.estimated(CEILING, currents);
            laser = c.next(cal, picture(upTo), 1000L + i * TICK, Math.max(FLOOR, currents.lowest(CEILING)), CEILING).laser;
            double now = Math.log(shown(unit, laser, thresholds) / cal.ratio(laser));
            largest = Math.max(largest, Math.abs(now - grey));
            grey = now;
            darkest = Math.min(darkest, laser);
            if (i % 7 != 6) continue;
            int[] rgb = unit.apply(laser);
            for (int k = 0; k < 3; k++) rgb[k] += random.nextInt(3) - 1; // as steady as on the projector
            currents.read(laser, CEILING, readings++ < late ? null : rgb);
        }
        return new double[] {largest, darkest};
    }

    private static void currentsTellTheLight() {
        LaserCurrents owner = new LaserCurrents(), other = new LaserCurrents();
        check("Before the first reading nothing dims", owner.lowest(CEILING) == CEILING);
        owner.read(300, CEILING, owner(300));
        check("After it, a little way", owner.lowest(CEILING) == 270);
        owner.read(270, CEILING, owner(270));
        owner.read(290, CEILING, owner(290));
        check("And on from the lowest level read", owner.lowest(CEILING) == 240);
        other.read(300, CEILING, other(300));
        for (int i = 0; i < 20; i++) {
            owner.read(5, CEILING, owner(5));
            other.read(25, CEILING, other(25));
        }
        check("Down to the lowest level there is", owner.lowest(CEILING) == 3 && other.lowest(CEILING) == 3);
        double worst = 0.0, worstOther = 0.0;
        double[] lumens = { 940, 1328, 1704, 2068, 2419 }, nits = { 46, 55, 64, 73, 82, 90, 100, 109, 115, 124 };
        for (int i = 0; i < lumens.length; i++) worst = Math.max(worst, Math.abs(owner.light(100 * i + 100, 300) / (lumens[i] / 1704) - 1));
        for (int i = 0; i < nits.length; i++) worstOther = Math.max(worstOther, Math.abs(other.light(100 * i + 100, 300) / (nits[i] / 64) - 1));
        check("The currents give the light that laurentwillen.com measured: off by " + worst, worst < 0.05);
        check("And on the other kind of unit what the XGIMI blog measured: off by " + worstOther, worstOther < 0.03);

        LaserCurrents odd = new LaserCurrents();
        double usual = odd.light(25, 300);
        for (int i = 0; i < 9; i++) odd.read(300, CEILING, i % 2 == 0 ? null : new int[] {4010, 2410, 2940});
        check("Nothing dims while the projector may still tell its currents", odd.lowest(CEILING) == CEILING);
        odd.read(300, CEILING, null);
        check("If it does not, or tells something else, it dims all the same, as halfway between the two units",
                odd.lowest(CEILING) == 3 && odd.light(25, 300) == usual && usual > owner.light(25, 300) && usual < other.light(25, 300));
        odd.read(25, CEILING, owner(25));
        check("What it tells later does not count while the laser is dimmed", odd.lowest(CEILING) == 3 && odd.light(25, 300) == usual);
        odd.read(300, CEILING, owner(300));
        check("But from full laser on", odd.lowest(CEILING) == 270);
        odd.reset();
        check("A new picture mode is read anew", odd.lowest(CEILING) == CEILING);
    }

    private static void withoutCalibrationTheCurrentsCount() {
        ConfigStore.Settings cfg = new ConfigStore.Settings();
        LaserCurrents currents = new LaserCurrents();
        currents.read(300, CEILING, owner(300));
        currents.read(25, CEILING, owner(25));
        int sdr = XgimiHardwareBridge.HDR_TYPE_SDR;
        String broken = "";
        for (int ceiling : new int[] {100, 300, 545, 1000}) {
            LaserCalibration cal = LaserCalibration.forDimming(cfg, false, sdr, ceiling, currents);
            if (cal.referenceLaser() != ceiling || Math.abs(cal.ratio(ceiling) - 1.0) > 1e-9) broken += " full laser " + ceiling;
            for (int laser = 4; laser <= ceiling; laser++) {
                double[] l = cal.lightAt(laser);
                if (l[0] != l[1] || l[1] != l[2] || l[0] <= cal.ratio(laser - 1)) broken += " " + laser + " of " + ceiling;
                if (Math.abs(l[0] - currents.light(laser, ceiling)) > 1e-9) broken += " light at " + laser + " of " + ceiling;
            }
            char[][] rgb = cal.compensation(FLOOR).rgb;
            if (!Arrays.equals(rgb[0], rgb[1]) || !Arrays.equals(rgb[1], rgb[2])) broken += " colour at " + ceiling;
        }
        check("Without a calibration the light is that of the currents and no colour is corrected" + broken, broken.isEmpty());
        LaserCalibration estimated = LaserCalibration.forDimming(cfg, false, sdr, CEILING, currents);
        LightControl.Light dark = new LightControl().next(estimated, picture(20), 1000L, FLOOR, CEILING);
        check("A dark picture dims, and its curves make up for exactly the light that is missing",
                dark.laser == FLOOR && Math.abs(dark.curve.rgb[1][64] / 4095.0 - 64 / 255.0 * Math.pow(1.0 / estimated.ratio(FLOOR), 1.0 / 2.21)) < 2e-4);

        cfg.laserCalibration = DynamicEngineUnitTests.calibrationText(2.4, DynamicEngineUnitTests.CAL_LEVELS, DynamicEngineUnitTests.CAL_LIGHT);
        check("A calibration that applies goes first",
                LaserCalibration.forDimming(cfg, false, sdr, CEILING, currents) == LaserCalibration.active(cfg, false, sdr, CEILING));
        check("One for another brightness does not count: the currents do",
                LaserCalibration.active(cfg, false, sdr, 500) == null && LaserCalibration.forDimming(cfg, false, sdr, 500, currents).referenceLaser() == 500);
        check("Nothing dims with HDR", LaserCalibration.forDimming(cfg, true, XgimiHardwareBridge.HDR_TYPE_HDR10, CEILING, currents) == null);
        cfg.sdrLutCompensationEnabled = false;
        check("Nor without curves, whatever is saved", LaserCalibration.forDimming(cfg, false, sdr, CEILING, currents) == null
                && LaserCalibration.inactiveReason(cfg, false, sdr, CEILING).contains("switched off"));
        check("Nor where full laser is the lowest level",
                LaserCalibration.estimated(3, currents) == null && LaserCalibration.estimated(4, currents) != null);

        boolean full = true;
        LightControl c = new LightControl();
        for (int i = 0; i < 50; i++) {
            LightControl.Light l = c.next(null, picture(20), 1000L + i * TICK, FLOOR, CEILING);
            full &= l.laser == CEILING
                    && Arrays.deepEquals(l.curve.rgb, DynamicLutSolver.gray(DynamicLutSolver.sharedIdentityLut()));
        }
        check("Then the laser stays full and the curves straight", full);
        check("When SDR is back, the light starts at that of the picture",
                c.next(calibration(), picture(40), 9000L, FLOOR, CEILING).laser
                        == new LightControl().next(calibration(), picture(40), 0L, FLOOR, CEILING).laser);
    }

    /** Whether the laser ever goes off, for one pixel of this code on black. */
    private static boolean touchesTheLaser(int code, int x, int y) {
        byte[] buf = new byte[1920 * 1080 * 4];
        buf[(y * 1920 + x) * 4 + 2] = (byte) code;
        VssLumaCapture capture = new VssLumaCapture();
        FrameMetrics m = new FrameMetrics();
        BlackPicture black = new BlackPicture();
        boolean touched = false;
        for (long t = 0; t < 2000L; t += TICK) {
            capture.analyzeFrameForTest(buf, m, true, 14, true, 0, false, 170);
            black.next(m.maxRgb <= BlackPicture.BLACK, t);
            touched |= black.isOff();
        }
        return touched;
    }

    private static void onlyBlackSwitchesOff() {
        // Numbers, not BlackPicture.BLACK: a test that follows the constant lets any other value pass
        check("Noise on black counts as black, up to code 2", touchesTheLaser(2, 700, 500));
        check("One single pixel of code 3 keeps the laser as it is, in the picture and in the subtitle band",
                !touchesTheLaser(3, 701, 501) && !touchesTheLaser(3, 960, 1060));
    }


    private static void blackGoesOutAndComesBack() {
        BlackPicture b = new BlackPicture();
        long t = 0L;
        boolean early = false;
        for (; t < 900L; t += TICK) {
            b.next(true, t);
            early |= b.isOff();
        }
        b.next(false, t);
        for (long from = t + TICK; (t += TICK) < from + 900L; ) {
            b.next(true, t);
            early |= b.isOff();
        }
        check("A short black between two scenes leaves the laser on", !early);
        b.next(true, t + 200L);
        check("Lasting black switches it off after a second", b.isOff());
        b.next(false, t + 200L + TICK);
        check("The first picture with anything in it ends it at once", !b.isOff());
    }

    /** A projector that takes 49 ms for a level and 8 ms for curves, like the real one. */
    private static final class SlowProjector implements LightWriter.Projector {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        volatile boolean takesLaser = true, takesCurves = true, dead;
        volatile int laserMs = 49, full = 300;
        volatile boolean answersDuringCurves;
        volatile LightWriter writer;
        volatile int settledMeanwhile;
        volatile long sentNs, curvesNs, laserDoneNs;

        @Override
        public boolean laser(int level, Runnable onSend) {
            if (dead) return false;
            onSend.run();
            sentNs = System.nanoTime();
            settledMeanwhile = writer == null ? -1 : writer.settledLaser();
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

            p.writer = w;
            w.write(curves(280), 280);
            check("While the laser is on its way no level is given for its currents",
                    p.settledMeanwhile == -1 && w.settledLaser() == 280);
            w.write(curves(300), 300);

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
