package com.xgimi.dynamicengine;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

/**
 * Plays films to the app's own picture analysis and light control, and works out what a viewer would see of the light.
 * A model of two real projectors turns laser levels and curves into light. So this is calculated, not measured. It
 * prints the rows of "Calculated" in docs/measurements.md next to what is published there.
 *
 * What a picture needs comes from the app's own analysis: a change there moves the yardstick for "black" and "too dark"
 * as well. The missing light is counted from the film itself.
 *
 * A star marks what no longer rounds to the published value. Smaller moves show only next to a run without the change.
 *
 * Arguments: the folder with the film pictures, films.txt, measurements.md. The folder holds one NAME.rgb for each film:
 * 128 x 72 pixels, a byte each for red, green and blue, 24 pictures a second, nothing else. A line of films.txt has the
 * name, how many pictures count (the credits do not) and the first picture after each cut. tos is Tears of Steel, notld
 * Night of the Living Dead, letzt1 and letzt4 are two parts of The Last Man on Earth.
 */
final class FilmBench {
    private static final int COLS = 128, ROWS = 72, BYTES = COLS * ROWS * 3;
    private static final int CELL = 15;             // pixels of the projector's picture for one pixel of the film
    private static final int FULL = 300;            // laser step 3
    private static final int LOWEST = 30;           // up to here a level counts as the lowest
    private static final int BLACK = 2;             // brightest code of a black picture
    private static final int SKIPPED = 24;          // the first second does not count
    private static final int GREY = 77;             // 30% grey
    private static final double GAMMA = 2.21, KNEE = 0.985;
    private static final int READ_MS = 79, EVERY_MS = 83; // how long a look at the picture takes, and how often one starts
    private static final int CURVES_LAND_MS = 42;   // after the write
    private static final int[] LASER_LATER_MS = { -50, -25, 0, 25, 50, 75, 100 }; // than the curves: not known, so all
    private static final double[] THRESHOLDS = { 1.0, 0.85, 1.15 };               // against those the app assumes
    private static final int STEP_MS = 2;

    /** A projector: the current of its red, green and blue laser at level 0, and how much each level adds. */
    private enum Unit {
        A(new double[] { 251, 113, 147 }, new double[] { 0.501, 0.426, 0.487 }),
        B(new double[] { 342.9, 163.2, 228 }, new double[] { 0.3691, 0.2628, 0.333 });

        private static final double[] THRESHOLD = { 179, 58, 79 }, SHARE_OF_WHITE = { 0.21, 0.72, 0.07 };
        final double[] start, perLevel;

        Unit(double[] start, double[] perLevel) { this.start = start; this.perLevel = perLevel; }

        double current(int laser, int level) { return start[laser] + perLevel[laser] * level; }

        /** The light of every level, 1 = full laser. */
        double[] light(double thresholds) {
            double[] light = new double[FULL + 1];
            for (int level = 0; level <= FULL; level++) {
                for (int c = 0; c < 3; c++) {
                    double dark = thresholds * THRESHOLD[c];
                    light[level] += SHARE_OF_WHITE[c] * (current(c, level) - dark) / (current(c, FULL) - dark);
                }
            }
            return light;
        }
    }

    /** What the app sends to the projector. assumed is the light for which its curves are right. */
    private record Write(int ms, int level, double assumed) { }

    /** One look of the app at the film. */
    private record Look(int ms, int picture, double need, boolean black) { }

    /** The service without Android: learns the currents of one unit and decides the light of each picture. */
    private static final class App {
        final List<Write> writes = new ArrayList<>();
        private final Unit unit;
        private final ConfigStore.Settings cfg = new ConfigStore.Settings();
        private final LightControl light = new LightControl();
        private final LaserCurrents currents = new LaserCurrents();
        private final BlackPicture black = new BlackPicture();
        private final Random noise = new Random(3);
        private int level = FULL, before = FULL;
        private long readMs;
        private char[] curve = DynamicLutSolver.sharedIdentityLut();

        App(Unit unit) { this.unit = unit; }

        void next(FrameMetrics picture, int ms) {
            if (ms - readMs >= 700 && !black.isOff() && Math.abs(level - before) <= 4) {
                int[] now = new int[3];
                for (int c = 0; c < 3; c++) now[c] = (int) Math.round(unit.current(c, level)) + noise.nextInt(3) - 1;
                currents.read(level, FULL, now);
                readMs = ms;
            }
            before = level;
            boolean wasOff = black.isOff();
            black.next(picture.maxRgb <= BlackPicture.BLACK, ms);
            if (wasOff || black.isOff()) light.reset();
            LaserCalibration cal = LaserCalibration.forDimming(cfg, false, 0, FULL, currents);
            int floor = Math.max(cfg.dimmingFloor(ConfigStore.PROFILE_SDR), currents.lowest(FULL));
            LightControl.Light next = light.next(cal, picture, ms, floor, FULL);
            if (next.laser == level && Arrays.equals(next.curve.lut, curve)) return;
            level = next.laser;
            curve = next.curve.lut;
            writes.add(new Write(ms, level, Math.pow(curve[GREY] / 4095.0 / (GREY / 255.0), -GAMMA)));
        }
    }

    /** A film after the app has seen it. */
    private static final class Film {
        private static final int LEVELS = 16;       // of light, from 0.3 to 1, for which the missing light is counted
        private static final double LEAST = Math.log(0.3);

        final int pictures;
        final List<Look> looks = new ArrayList<>();
        final Map<Unit, App> apps = new EnumMap<>(Unit.class);
        final double[] need;
        private final float[][] missing;

        Film(Path folder, String line) {
            String[] words = line.trim().split("\\s+");
            pictures = Integer.parseInt(words[1]);
            BitSet cuts = new BitSet();
            for (int i = 2; i < words.length; i++) cuts.set(Integer.parseInt(words[i]));
            missing = new float[pictures][];
            for (Unit unit : Unit.values()) apps.put(unit, new App(unit));
            try (InputStream in = new BufferedInputStream(Files.newInputStream(folder.resolve(words[0] + ".rgb")), 1 << 20)) {
                play(in, words[0]);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            need = needs(cuts);
        }

        private void play(InputStream in, String name) throws IOException {
            VssLumaCapture capture = new VssLumaCapture();
            FrameMetrics metrics = new FrameMetrics();
            byte[] picture = new byte[BYTES], screen = new byte[1920 * 1080 * 4];
            double end = pictures * 1000.0 / 24 - 200;
            int ms = 0;
            for (int i = 0; i < pictures; i++) {
                if (in.readNBytes(picture, 0, BYTES) < BYTES) throw new EOFException(name + ".rgb ends at picture " + i);
                missing[i] = missingLight(picture);
                if (ms >= end || ms * 24 / 1000 != i) continue;
                enlarge(picture, screen);
                capture.analyzeFrameForTest(screen, metrics, true, 14, false, 0, false, 51);
                looks.add(new Look(ms, i, Math.min(1, Math.pow(metrics.exactUpToPct / 100 / KNEE, GAMMA)), metrics.maxRgb <= BLACK));
                for (App app : apps.values()) app.next(metrics, ms + READ_MS);
                ms += EVERY_MS;
            }
        }

        private static void enlarge(byte[] picture, byte[] screen) {
            int line = 1920 * 4;
            for (int row = 0; row < ROWS; row++) {
                int first = row * CELL * line;
                for (int x = 0; x < 1920; x++) System.arraycopy(picture, (row * COLS + x / CELL) * 3, screen, first + x * 4, 3);
                for (int y = 1; y < CELL; y++) System.arraycopy(screen, first, screen, first + y * line, line);
            }
        }

        /** The share of its light that the picture loses at each of the levels. */
        private static float[] missingLight(byte[] picture) {
            int[] pixels = new int[256];
            double all = 0;
            for (int i = 0; i < BYTES; i += 3) {
                int code = Math.max(picture[i] & 255, Math.max(picture[i + 1] & 255, picture[i + 2] & 255));
                pixels[code]++;
                all += LINEAR[code];
            }
            float[] share = new float[LEVELS];
            for (int k = 0; k < LEVELS; k++) {
                double limit = Math.exp(LEAST * (1 - k / (LEVELS - 1.0))), lost = 0;
                for (int code = 255; code > 0 && LINEAR[code] > limit; code--) lost += pixels[code] * (LINEAR[code] - limit);
                share[k] = (float) (all > 0 ? lost / all : 0);
            }
            return share;
        }

        /** What each picture needs, from the look before it. A picture after a cut belongs to the look after it. */
        private double[] needs(BitSet cuts) {
            double[] needs = new double[pictures];
            int at = 0;
            for (int i = 0; i < pictures; i++) {
                while (at + 1 < looks.size() && looks.get(at + 1).picture <= i) at++;
                int cut = cuts.nextSetBit(looks.get(at).picture + 1);
                boolean later = cut >= 0 && cut <= i && at + 1 < looks.size();
                needs[i] = looks.get(later ? at + 1 : at).need;
            }
            return needs;
        }

        double missingAt(int picture, double light) {
            double x = (1 - Math.log(Math.max(0.3, Math.min(1, light))) / LEAST) * (LEVELS - 1);
            int below = (int) Math.min(LEVELS - 2, x);
            float[] share = missing[picture];
            return share[below] + (x - below) * (share[below + 1] - share[below]);
        }
    }

    private static final double[] LINEAR = IntStream.range(0, 256).mapToDouble(i -> Math.pow(i / 255.0, GAMMA)).toArray();

    /** The rows of the table, in its order. */
    private enum Row {
        BLACK("Black in pictures that need less than 80% of the light (1 = not dimmed)"),
        AT_LOWEST("At the lowest laser level, share of the time"),
        JUMPS("Grey jumps by more than 3% within 0.2 s, times a minute"),
        FLUTTER("Grey flutters by more than 1%, share of the time"),
        SMALL_FLUTTER("Grey flutters by more than 0.5%, share of the time"),
        TOO_DARK("The brightest parts are more than 10% too dark, share of the time"),
        MISSING("Light missing over all films");

        final String label;

        Row(String label) { this.label = label; }
    }

    /** What follows from the levels alone, with the light of the unit as the app assumes it. */
    private static void levels(List<Film> films, Unit unit, double[] result) {
        double[] light = unit.light(1);
        double black = 0, missing = 0;
        int dark = 0, all = 0, late = 0;
        double lowest = 0, length = 0;
        for (Film film : films) {
            List<Write> writes = film.apps.get(unit).writes;
            int level = FULL, next = 0;
            for (int i = 0; i < film.pictures; i++) {
                while (next < writes.size() && writes.get(next).ms + CURVES_LAND_MS <= i * 1000.0 / 24) level = writes.get(next++).level;
                if (i < SKIPPED) continue;
                all++;
                missing += film.missingAt(i, light[level]);
                if (light[level] < film.need[i] * 0.9) late++;
                if (film.need[i] < 0.8) {
                    black += light[level];
                    dark++;
                }
            }
            double end = film.pictures * 1000.0 / 24;
            length += end;
            for (int i = 0; i < writes.size(); i++) {
                if (writes.get(i).level <= LOWEST) lowest += (i + 1 < writes.size() ? writes.get(i + 1).ms : end) - writes.get(i).ms;
            }
        }
        result[Row.BLACK.ordinal()] = black / dark;
        result[Row.AT_LOWEST.ordinal()] = 100 * lowest / length;
        result[Row.TOO_DARK.ordinal()] = 100.0 * late / all;
        result[Row.MISSING.ordinal()] = 100 * missing / all;
    }

    /** What the eye sees of grey if laser and curves do not fit: the worst of all cases. */
    private static void grey(List<Film> films, Unit unit, double[] result) {
        double minutes = films.stream().mapToInt(f -> f.pictures).sum() / 1440.0;
        for (double thresholds : THRESHOLDS) {
            double[] light = unit.light(thresholds);
            for (int later : LASER_LATER_MS) {
                double[] sum = films.parallelStream().map(f -> grey(f, f.apps.get(unit).writes, light, later))
                        .reduce(new double[3], (a, b) -> new double[] { a[0] + b[0], a[1] + b[1], a[2] + b[2] });
                worse(result, Row.JUMPS, sum[0] / minutes);
                worse(result, Row.FLUTTER, 100 * sum[1] / (minutes * 60));
                worse(result, Row.SMALL_FLUTTER, 100 * sum[2] / (minutes * 60));
            }
        }
    }

    private static void worse(double[] result, Row row, double value) {
        result[row.ordinal()] = Math.max(result[row.ordinal()], value);
    }

    /** Jumps above 3%, then seconds with flutter above 1% and above 0.5%. */
    private static double[] grey(Film film, List<Write> writes, double[] light, int later) {
        record Change(int ms, boolean ofLaser, double to) { }
        List<Change> changes = new ArrayList<>();
        int level = FULL;
        for (Write w : writes) {
            if (w.level != level) changes.add(new Change(w.ms + CURVES_LAND_MS + later, true, light[w.level]));
            changes.add(new Change(w.ms + CURVES_LAND_MS, false, w.assumed));
            level = w.level;
        }
        changes.sort(Comparator.comparingInt(Change::ms));

        int steps = (int) (film.pictures * 1000.0 / 24 / STEP_MS);
        double[] seen = new double[steps], flutter = new double[steps];
        Eye eye = new Eye(20), fast = new Eye(8), slow = new Eye(60);
        double real = 1, assumed = 1, error = 0, held = 0, shift = 0;
        boolean wasBlack = false;
        int change = 0, look = 0;
        for (int i = 0; i < steps; i++) {
            int ms = i * STEP_MS;
            for (; change < changes.size() && changes.get(change).ms <= ms; change++) {
                if (changes.get(change).ofLaser) real = changes.get(change).to; else assumed = changes.get(change).to;
            }
            while (look + 1 < film.looks.size() && film.looks.get(look + 1).ms <= ms) look++;
            boolean black = film.looks.get(look).black;
            double now = Math.log(real / assumed);
            // Nobody sees grey in a black picture: the movement goes on where it was before
            if (black && !wasBlack) held = error;
            if (!black && wasBlack) shift = held - now;
            error = black ? held : now + shift;
            wasBlack = black;
            seen[i] = eye.next(error);
            flutter[i] = fast.next(error) - slow.next(error);
        }
        double[] result = { jumps(seen), 0, 0 };
        int half = 500 / STEP_MS;
        for (int from = 0; from + half < steps; from += half) {
            double squares = 0;
            for (int i = from; i < from + half; i++) squares += flutter[i] * flutter[i];
            double size = Math.sqrt(2 * squares / half);
            if (size > 0.01) result[1] += 0.5;
            if (size > 0.005) result[2] += 0.5;
        }
        return result;
    }

    /** Smooths over about so many milliseconds, twice. */
    private static final class Eye {
        private final double part;
        private double once, twice;

        Eye(double ms) { part = 1 - Math.exp(-STEP_MS / ms); }

        double next(double value) {
            once += part * (value - once);
            twice += part * (once - twice);
            return twice;
        }
    }

    private static int jumps(double[] seen) {
        int window = 200 / STEP_MS, count = 0;
        for (int i = window; i < seen.length; i++) {
            if (Math.abs(seen[i] - seen[i - window]) <= 0.03) continue;
            count++;
            while (i < seen.length && Math.abs(seen[i] - seen[i - window]) > 0.03) i++;
            i += window / 2 - 1; // the same movement does not count twice
        }
        return count;
    }

    /** The cells of a row in the document: this app on unit A, the original, this app on unit B, the original. */
    private static String[] published(List<String> document, Row row) {
        for (String line : document) {
            if (line.startsWith("| " + row.label + " |")) return line.substring(row.label.length() + 4).replaceAll("[*%\\s]", "").split("\\|");
        }
        throw new IllegalStateException("not in the document: " + row.label);
    }

    public static void main(String[] args) throws Exception {
        List<String> document = Files.readAllLines(Path.of(args[2]));
        List<Film> films = Files.readAllLines(Path.of(args[1])).parallelStream().filter(l -> !l.isBlank())
                .map(l -> new Film(Path.of(args[0]), l)).toList();
        double[][] now = new double[Unit.values().length][Row.values().length];
        for (Unit unit : Unit.values()) {
            levels(films, unit, now[unit.ordinal()]);
            grey(films, unit, now[unit.ordinal()]);
        }
        System.out.printf(Locale.US, "Calculated, not measured. Films in %d pieces, %.0f minutes%n%-73s %21s   %21s%n%-73s %9s %11s   %9s %11s%n",
                films.size(), films.stream().mapToInt(f -> f.pictures).sum() / 1440.0, "", "unit A", "unit B", "", "now", "published", "now", "published");
        for (Row row : Row.values()) {
            String[] cells = published(document, row);
            StringBuilder line = new StringBuilder(String.format("%-73s", row.label));
            for (Unit unit : Unit.values()) {
                String was = cells[unit.ordinal() * 2];
                double value = now[unit.ordinal()][row.ordinal()];
                int digits = was.length() - was.indexOf('.') - 1;
                boolean same = String.format(Locale.US, "%." + digits + "f", value).equals(was);
                line.append(String.format(Locale.US, " %9." + (digits + 1) + "f %11s %s", value, was, same ? " " : "*"));
            }
            System.out.println(line);
        }
        System.out.println("* differs from docs/measurements.md. Whether that is better, only the screen can tell");
    }
}
