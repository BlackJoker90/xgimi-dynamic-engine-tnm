package com.xgimi.dynamicengine;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Colour and brightness of the laser at several levels, parsed from the text the owner pastes, or
 * typical brightness where nobody has measured. Light is relative R, G, B linear light: 1,1,1 at the highest measured level (the
 * reference), solved from the white's xyY in the projector's own primaries. Immutable, pure Java.
 */
final class LaserCalibration {
    /**
     * Output-code level where the highlight shoulder starts; below it compensation is exact. More room above it would
     * only cost black: which highlights may end in the shoulder is decided by VssLumaCapture.HIGHLIGHTS.
     */
    static final double KNEE = 0.985;
    private static final String[] COLOURS = { "red", "green", "blue" };

    /**
     * Lumens of white at brightness 1 to 10 (level 100 to 1000), measured on another Titan Noir Max by laurentwillen.com.
     * Level 3 continues the line from 200 to 100. A candidate: a second published series falls only half as far, but the
     * laser currents of the owner's projector follow this one to 5 %.
     */
    private static final int[] TYPICAL_LEVELS = { 3, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000 };
    private static final double[] TYPICAL_LUMENS = { 564, 940, 1328, 1704, 2068, 2419, 2789, 3137, 3485, 3825, 4177 };
    /** Of the panel without a LUT, measured on a Titan Noir Max; the page fills it in as well. */
    private static final double TYPICAL_GAMMA = 2.21;

    private final double gamma;
    private final int[] levels;       // ascending, the last one is the reference
    private final double[][] light;   // [level][R, G, B]
    private final double[] luminance; // [level], measured Y relative to the reference

    private LaserCalibration(double gamma, int[] levels, double[][] light, double[] luminance) {
        this.gamma = gamma;
        this.levels = levels;
        this.light = light;
        this.luminance = luminance;
    }

    double gamma() { return gamma; }
    int referenceLaser() { return levels[levels.length - 1]; }
    int floorLaser() { return levels[0]; }
    int[] levels() { return levels.clone(); }

    /** R, G, B light at a laser level, linear between measurements and held beyond them. */
    double[] lightAt(int laser) {
        int hi = upperLevel(laser);
        double t = share(laser, hi);
        double[] out = new double[3];
        for (int c = 0; c < 3; c++) out[c] = light[hi - 1][c] + t * (light[hi][c] - light[hi - 1][c]);
        return out;
    }

    /** Measured luminance at a laser level, 1 at the reference. Black falls by the same factor. */
    double luminanceAt(int laser) {
        int hi = upperLevel(laser);
        return luminance[hi - 1] + share(laser, hi) * (luminance[hi] - luminance[hi - 1]);
    }

    private int upperLevel(int laser) {
        int hi = 1;
        while (hi < levels.length - 1 && levels[hi] < laser) hi++;
        return hi;
    }

    private double share(int laser, int hi) {
        return Math.max(0.0, Math.min(1.0, (double) (laser - levels[hi - 1]) / (levels[hi] - levels[hi - 1])));
    }

    /** The light of the weakest channel: the brightness all three can deliver in calibrated balance. */
    double ratio(int laser) {
        double[] l = lightAt(laser);
        return Math.min(l[0], Math.min(l[1], l[2]));
    }

    /** Lowest laser level, at or above floor and the lowest measurement, that delivers the ratio. */
    int laserFor(double ratio, int floor) {
        int lo = Math.min(referenceLaser(), Math.max(floorLaser(), floor));
        int hi = referenceLaser();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ratio(mid) < ratio - 1e-9) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    /** The R, G, B compensation LUTs for a laser level: gain 1/ratio, then each channel balanced. */
    DynamicLutSolver.Result compensation(int laser) {
        double[] l = lightAt(laser);
        double ratio = ratio(laser);
        double codeGain = Math.pow(1.0 / ratio, 1.0 / gamma);
        char[][] rgb = new char[3][DynamicLutSolver.LUT_SIZE];
        for (int c = 0; c < 3; c++) {
            double scale = Math.pow(ratio / l[c], 1.0 / gamma);
            for (int i = 0; i < DynamicLutSolver.LUT_SIZE; i++) {
                double code = DynamicLutSolver.shoulder(codeGain * i / 255.0, KNEE, codeGain);
                rgb[c][i] = (char) Math.round(code * scale * DynamicLutSolver.MAX_LUT_VAL);
            }
        }
        return new DynamicLutSolver.Result(rgb, ratio, 1.0 / ratio, codeGain, KNEE, false);
    }

    /** Why the calibration does not apply right now (for a person), or null if it does. */
    static String inactiveReason(ConfigStore.Settings cfg, boolean isHdr, int hdrType, int ceilingLaser) {
        if (!cfg.sdrLutCompensationEnabled) return "SDR LUT compensation is switched off";
        if (cfg.laserCalibration.trim().isEmpty()) return "no calibration is saved";
        LaserCalibration cal = forText(cfg.laserCalibration);
        if (cal == null) return "the saved text is not valid";
        if (ConfigStore.profileForSignal(isHdr, hdrType) != ConfigStore.PROFILE_SDR) return "the signal is not SDR";
        if (cal.referenceLaser() != ceilingLaser) {
            return "it was measured for level " + cal.referenceLaser() + ", but full laser is now level " + ceilingLaser;
        }
        return null;
    }

    /** What the light follows: the calibration, else the typical values; null = nothing may dim (HDR, or no curves). */
    static LaserCalibration forDimming(ConfigStore.Settings cfg, boolean isHdr, int hdrType, int ceilingLaser) {
        LaserCalibration cal = active(cfg, isHdr, hdrType, ceilingLaser);
        if (cal != null || !cfg.sdrLutCompensationEnabled
                || ConfigStore.profileForSignal(isHdr, hdrType) != ConfigStore.PROFILE_SDR) return cal;
        return typical(ceilingLaser);
    }

    /** Brightness only, up to this ceiling. How the colour of white shifts differs too much to guess: it stays uncorrected. */
    static LaserCalibration typical(int ceilingLaser) {
        int n = 0;
        while (n < TYPICAL_LEVELS.length && TYPICAL_LEVELS[n] < ceilingLaser) n++;
        if (n == 0) return null; // Full laser is the lowest level there is
        int[] levels = Arrays.copyOf(TYPICAL_LEVELS, n + 1);
        double[] luminance = Arrays.copyOf(TYPICAL_LUMENS, n + 1);
        levels[n] = ceilingLaser;
        if (n == TYPICAL_LEVELS.length) {
            luminance[n] = luminance[n - 1];
        } else {
            luminance[n] = TYPICAL_LUMENS[n - 1] + (TYPICAL_LUMENS[n] - TYPICAL_LUMENS[n - 1])
                    * (ceilingLaser - TYPICAL_LEVELS[n - 1]) / (TYPICAL_LEVELS[n] - TYPICAL_LEVELS[n - 1]);
        }
        double full = luminance[n];
        double[][] light = new double[n + 1][3];
        for (int i = 0; i <= n; i++) {
            luminance[i] /= full;
            Arrays.fill(light[i], luminance[i]);
        }
        return new LaserCalibration(TYPICAL_GAMMA, levels, light, luminance);
    }

    /** The saved calibration if it applies to this signal and ceiling, or null. */
    static LaserCalibration active(ConfigStore.Settings cfg, boolean isHdr, int hdrType, int ceilingLaser) {
        return inactiveReason(cfg, isHdr, hdrType, ceilingLaser) == null ? forText(cfg.laserCalibration) : null;
    }

    private static final class Parsed {
        final String text;
        final LaserCalibration calibration;

        Parsed(String text, LaserCalibration calibration) {
            this.text = text;
            this.calibration = calibration;
        }
    }

    private static volatile Parsed lastParsed;

    /** Like parse, but null for blank or invalid text, and only parsed again when the text changes. */
    static LaserCalibration forText(String text) {
        Parsed p = lastParsed;
        if (p != null && p.text.equals(text)) return p.calibration;
        LaserCalibration cal = null;
        if (!text.trim().isEmpty()) {
            try {
                cal = parse(text);
            } catch (IllegalArgumentException ignored) {}
        }
        lastParsed = new Parsed(text, cal);
        return cal;
    }

    private static final class Level {
        final int line;
        final double[] xyz;

        Level(int line, double[] xyz) {
            this.line = line;
            this.xyz = xyz;
        }
    }

    static LaserCalibration parse(String text) {
        Double gamma = null;
        double[][] primaries = new double[3][];
        TreeMap<Integer, Level> measured = new TreeMap<>();
        String[] lines = text.replace("\uFEFF", "").split("\r\n|\r|\n");
        for (int n = 1; n <= lines.length; n++) {
            String line = lines[n - 1];
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash);
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] t = line.split("\\s+");
            String key = t[0].toLowerCase(Locale.ROOT);
            if ("gamma".equals(key)) {
                require(t.length == 2, n, "the gamma value is missing");
                require(gamma == null, n, "gamma appears twice");
                gamma = number(t[1], n);
                require(gamma >= 1.6 && gamma <= 3.0, n, "gamma must be between 1.6 and 3.0");
                continue;
            }
            int channel = "red".equals(key) || "rot".equals(key) ? 0
                    : "green".equals(key) || "gruen".equals(key) || "grün".equals(key) ? 1
                    : "blue".equals(key) || "blau".equals(key) ? 2 : -1;
            if (channel >= 0) {
                require(t.length == 3, n, "expected: " + COLOURS[channel] + " <x> <y>");
                require(primaries[channel] == null, n, COLOURS[channel] + " appears twice");
                primaries[channel] = xyz(number(t[1], n), number(t[2], n), 1.0, n);
                continue;
            }
            require(t.length == 4, n, "expected: <laser level> <x> <y> <Y>");
            double level = number(t[0], n);
            require(level == Math.rint(level) && level >= XgimiHardwareBridge.FINE_MIN_LASER
                            && level <= XgimiHardwareBridge.FINE_MAX_LASER,
                    n, "the laser level must be a whole number from 3 to 1000");
            double luminance = number(t[3], n);
            require(luminance > 0.0, n, "Y must be greater than 0");
            Level l = new Level(n, xyz(number(t[1], n), number(t[2], n), luminance, n));
            require(measured.put((int) level, l) == null, n, "the laser level " + (int) level + " appears twice");
        }
        if (gamma == null) throw new IllegalArgumentException("The line gamma is missing");
        for (int c = 0; c < 3; c++) {
            if (primaries[c] == null) throw new IllegalArgumentException("The line " + COLOURS[c] + " is missing");
        }
        if (measured.size() < 2) {
            throw new IllegalArgumentException("At least two laser levels are needed");
        }
        double det = det(primaries[0], primaries[1], primaries[2]);
        // Each primary column is (x/y, 1, z/y), so the triangle area in xy is det times the three y
        double area = det;
        for (double[] p : primaries) area /= p[0] + p[1] + p[2];
        if (Math.abs(area) < 1e-3) {
            throw new IllegalArgumentException("red, green and blue lie on one line");
        }
        if (area < 0) throw new IllegalArgumentException("Two of the colours red, green and blue are swapped");

        int[] levels = new int[measured.size()];
        double[][] light = new double[measured.size()][3];
        double[] luminance = new double[measured.size()];
        double referenceY = measured.lastEntry().getValue().xyz[1];
        int i = 0;
        for (Map.Entry<Integer, Level> e : measured.entrySet()) {
            double[] w = e.getValue().xyz;
            levels[i] = e.getKey();
            luminance[i] = w[1] / referenceY;
            light[i][0] = det(w, primaries[1], primaries[2]) / det;
            light[i][1] = det(primaries[0], w, primaries[2]) / det;
            light[i][2] = det(primaries[0], primaries[1], w) / det;
            for (int c = 0; c < 3; c++) {
                require(light[i][c] > 0.0, e.getValue().line, "the " + COLOURS[c] + " part is not greater than 0");
                require(i == 0 || light[i][c] > light[i - 1][c], e.getValue().line,
                        COLOURS[c] + " light does not rise with the laser level");
            }
            i++;
        }
        double[] reference = light[light.length - 1].clone();
        for (double[] l : light) {
            for (int c = 0; c < 3; c++) l[c] /= reference[c];
        }
        // A laser gives more light than its level's share, never a small part of it: catches a slipped decimal
        for (i = 0; i < levels.length; i++) {
            double share = (double) levels[i] / levels[levels.length - 1];
            for (double l : light[i]) {
                require(l > 0.5 * share, measured.get(levels[i]).line, "far too little light for this laser level");
            }
        }
        return new LaserCalibration(gamma, levels, light, luminance);
    }

    private static void require(boolean ok, int line, String message) {
        if (!ok) throw new IllegalArgumentException("Line " + line + ": " + message);
    }

    private static double number(String s, int line) {
        String n = s.replace(',', '.');
        require(n.matches("[0-9]+(\\.[0-9]*)?|\\.[0-9]+"), line, "not a number: " + s);
        return Double.parseDouble(n);
    }

    private static double[] xyz(double x, double y, double luminance, int line) {
        // A laser red lies on the edge of the diagram, so a real reading can add up to just over 1
        require(x > 0.0 && y > 0.0 && x + y <= 1.01, line, "x and y are not a valid chromaticity");
        return new double[] { x / y * luminance, luminance, (1.0 - x - y) / y * luminance };
    }

    /** Determinant of the 3x3 matrix with columns a, b, c. */
    private static double det(double[] a, double[] b, double[] c) {
        return a[0] * (b[1] * c[2] - b[2] * c[1])
                - b[0] * (a[1] * c[2] - a[2] * c[1])
                + c[0] * (a[1] * b[2] - a[2] * b[1]);
    }
}
