package com.xgimi.dynamicengine;

import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Measured colour and brightness of the laser at several levels, parsed from the text the owner
 * pastes. Light is relative R, G, B linear light: 1,1,1 at the highest measured level (the
 * reference), solved from the white's xyY in the projector's own primaries. Immutable, pure Java.
 */
final class LaserCalibration {
    /** Output-code level where the highlight shoulder starts; below it compensation is exact. */
    static final double KNEE = 0.90;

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
        char[] base = DynamicLutSolver.shoulderLut(codeGain, KNEE);
        char[][] rgb = new char[3][DynamicLutSolver.LUT_SIZE];
        for (int c = 0; c < 3; c++) {
            double scale = Math.pow(ratio / l[c], 1.0 / gamma);
            for (int i = 0; i < DynamicLutSolver.LUT_SIZE; i++) {
                rgb[c][i] = (char) Math.round(base[i] * scale);
            }
        }
        return new DynamicLutSolver.Result(rgb, ratio, 1.0 / ratio, codeGain, KNEE, false);
    }

    /** Why the calibration does not apply right now (German), or null if it does. */
    static String inactiveReason(ConfigStore.Settings cfg, boolean isHdr, int hdrType, int ceilingLaser) {
        if (cfg.laserCalibration.trim().isEmpty()) return "keine Kalibrierung gespeichert";
        LaserCalibration cal = forText(cfg.laserCalibration);
        if (cal == null) return "gespeicherter Text ist ungültig";
        if (ConfigStore.profileForSignal(isHdr, hdrType) != ConfigStore.PROFILE_SDR) return "Signal ist nicht SDR";
        if (cal.referenceLaser() != ceilingLaser) {
            return "Referenz " + cal.referenceLaser() + " passt nicht zur Laser-Obergrenze " + ceilingLaser;
        }
        if (!cfg.sdrLutCompensationEnabled) return "SDR-LUT-Kompensation ist ausgeschaltet";
        return null;
    }

    /** The calibration in force for this signal and ceiling, or null for the original behaviour. */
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
                require(t.length == 2, n, "erwartet: gamma <Wert>");
                require(gamma == null, n, "gamma steht doppelt da");
                gamma = number(t[1], n);
                require(gamma >= 1.6 && gamma <= 3.0, n, "gamma muss zwischen 1,6 und 3,0 liegen");
                continue;
            }
            int channel = "rot".equals(key) ? 0
                    : ("gruen".equals(key) || "grün".equals(key)) ? 1
                    : "blau".equals(key) ? 2 : -1;
            if (channel >= 0) {
                require(t.length == 3, n, "erwartet: " + key + " <x> <y>");
                require(primaries[channel] == null, n, key + " steht doppelt da");
                primaries[channel] = xyz(number(t[1], n), number(t[2], n), 1.0, n);
                continue;
            }
            require(t.length == 4, n, "erwartet: <Laserstufe> <x> <y> <Y>");
            double level = number(t[0], n);
            require(level == Math.rint(level) && level >= XgimiHardwareBridge.FINE_MIN_LASER
                            && level <= XgimiHardwareBridge.FINE_MAX_LASER,
                    n, "die Laserstufe muss eine ganze Zahl von 3 bis 1000 sein");
            double luminance = number(t[3], n);
            require(luminance > 0.0, n, "Y muss größer als 0 sein");
            Level l = new Level(n, xyz(number(t[1], n), number(t[2], n), luminance, n));
            require(measured.put((int) level, l) == null, n, "die Laserstufe " + (int) level + " steht doppelt da");
        }
        if (gamma == null) throw new IllegalArgumentException("Die Zeile gamma fehlt");
        if (primaries[0] == null) throw new IllegalArgumentException("Die Zeile rot fehlt");
        if (primaries[1] == null) throw new IllegalArgumentException("Die Zeile gruen fehlt");
        if (primaries[2] == null) throw new IllegalArgumentException("Die Zeile blau fehlt");
        if (measured.size() < 2) {
            throw new IllegalArgumentException("Mindestens zwei Laserstufen sind nötig");
        }
        double det = det(primaries[0], primaries[1], primaries[2]);
        // Each primary column is (x/y, 1, z/y), so the triangle area in xy is det times the three y
        double area = det;
        for (double[] p : primaries) area /= p[0] + p[1] + p[2];
        if (Math.abs(area) < 1e-3) {
            throw new IllegalArgumentException("rot, gruen und blau liegen auf einer Linie");
        }
        if (area < 0) throw new IllegalArgumentException("Zwei der Farben rot, gruen und blau sind vertauscht");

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
                String name = c == 0 ? "Rot" : c == 1 ? "Grün" : "Blau";
                require(light[i][c] > 0.0, e.getValue().line, name + "-Anteil ist nicht größer als 0");
                require(i == 0 || light[i][c] > light[i - 1][c], e.getValue().line,
                        name + "-Licht steigt nicht mit der Laserstufe");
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
                require(l > 0.5 * share, measured.get(levels[i]).line, "viel zu wenig Licht für diese Laserstufe");
            }
        }
        return new LaserCalibration(gamma, levels, light, luminance);
    }

    private static void require(boolean ok, int line, String message) {
        if (!ok) throw new IllegalArgumentException("Zeile " + line + ": " + message);
    }

    private static double number(String s, int line) {
        String n = s.replace(',', '.');
        require(n.matches("[0-9]+(\\.[0-9]*)?|\\.[0-9]+"), line, "keine Zahl: " + s);
        return Double.parseDouble(n);
    }

    private static double[] xyz(double x, double y, double luminance, int line) {
        // A laser red lies on the edge of the diagram, so a real reading can add up to just over 1
        require(x > 0.0 && y > 0.0 && x + y <= 1.01, line, "x und y sind keine gültige Farbart");
        return new double[] { x / y * luminance, luminance, (1.0 - x - y) / y * luminance };
    }

    /** Determinant of the 3x3 matrix with columns a, b, c. */
    private static double det(double[] a, double[] b, double[] c) {
        return a[0] * (b[1] * c[2] - b[2] * c[1])
                - b[0] * (a[1] * c[2] - a[2] * c[1])
                + c[0] * (a[1] * b[2] - a[2] * b[1]);
    }
}
