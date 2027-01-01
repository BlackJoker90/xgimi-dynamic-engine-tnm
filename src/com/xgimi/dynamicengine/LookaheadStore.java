package com.xgimi.dynamicengine;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Stores compact 4 Hz film lookahead maps (.deng v1/v2 with optional embedded JPEG cover art),
 * matches the live picture against local maps and an optional LAN NAS matcher service using a
 * tone-map-invariant 64-bit spatial structure fingerprint (so madVR Envy HDR->SDR DTM and 3D LUTs
 * match reliably), tracks playback position with drift correction and instant seek unlock, and
 * auto-records watched films locally so second viewings get lookahead with zero setup.
 *
 * Pure Java (no android.* dependencies) so it runs identically in desktop tests and the simulator.
 */
public final class LookaheadStore {
    static final byte[] MAGIC_V1 = { 'D', 'E', 'N', 'G', '1', 0 };
    static final byte[] MAGIC_V2 = { 'D', 'E', 'N', 'G', '2', 0 };
    public static final int DEFAULT_BUCKET_MS = 250;
    public static final int MAX_UPLOAD_BYTES = 2 * 1024 * 1024;
    static final int MAX_COVER_BYTES = 256 * 1024;
    static final int MIN_BUCKETS = 40;        // 10 s minimum
    static final int MAX_BUCKETS = 200_000;   // ~13.8 h at 4 Hz
    static final int MATCH_WINDOW = 20;       // 5 s at 4 Hz
    static final int MIN_LIT_BUCKETS = 12;    // at least 3 s of non-black frames to lock
    static final int MIN_REMAINING_BUCKETS = 12; // never lock in the last 3 s of a map (avoids EOF flash loop)
    static final int HORIZON_BUCKETS = 40;    // 10 s lookahead at 4 Hz
    private static final double LOCK_MAX_BIT_ERR = 0.22;
    private static final double LOCK_MIN_MARGIN = 0.08;
    private static final int TRACK_MAX_MATCH_BITS = 23;   // <= 23/64 (36%) counts as confirmed tracking match
    private static final int TRACK_SEVERE_BITS = 28;      // >= 28/64 (near-random 50%) = likely real seek/stop
    private static final int UNLOCK_MISS_SCORE = 15;      // 5 severe misses (1.25 s) or 15 moderate misses (3.75 s) unlocks
    private static final int TRACK_DIM_CODE = 24;         // very dim frames (<~9% code) have noisy 8-bit gradients
    private static final int MAX_DARK_TRACK = 80;         // 20 s of pure black / very dim scenes before unlock
    private static final int MAX_GAP_ADVANCE = 40;        // advance smoothly across capture gaps up to 10 s
    private static final int PAUSE_HOLD_STREAK = 2;       // 0.5 s frozen frame stops missScore (absorbs instant Pause OSD)
    private static final int PAUSE_UI_STREAK = 4;         // 1.0 s frozen frame marks playback as paused in the UI
    private static final int MAX_PAUSED_TRACK = 7200;     // 30 min static screen auto-unlocks
    private static final int RESUME_GRACE_BUCKETS = 8;    // 2.0 s grace on unpause while Pause OSD fades away
    private static final long SEARCH_COOLDOWN_MS = 1000L;
    private static final long NAS_COOLDOWN_MS = 2500L;
    private static final int AUTO_REC_MIN_BUCKETS = 480; // 2 minutes
    private static final int AUTO_REC_MAX_BUCKETS = 57_600; // 4 hours
    private static final int MAX_AUTO_MAPS = 20;

    /** Metadata for one loaded film map, exposed to the web UI. */
    public static final class FilmInfo {
        public final String name;
        public final int durationSec;
        public final boolean recorded;
        public final boolean hasCover;
        public final int sizeBytes;

        FilmInfo(String name, int durationSec, boolean recorded, boolean hasCover, int sizeBytes) {
            this.name = name;
            this.durationSec = durationSec;
            this.recorded = recorded;
            this.hasCover = hasCover;
            this.sizeBytes = sizeBytes;
        }
    }

    /** Immutable snapshot of current matching/locking state and library contents. */
    public static final class Status {
        public final boolean locked;
        public final boolean paused;
        public final String filmName;
        public final int positionSec;
        public final int durationSec;
        public final boolean hasCover;
        public final String nasStatus;
        public final List<FilmInfo> films;

        public Status(boolean locked, String filmName, int positionSec, int durationSec,
                boolean hasCover, List<FilmInfo> films) {
            this(locked, false, filmName, positionSec, durationSec, hasCover, "", films);
        }

        public Status(boolean locked, String filmName, int positionSec, int durationSec,
                boolean hasCover, String nasStatus, List<FilmInfo> films) {
            this(locked, false, filmName, positionSec, durationSec, hasCover, nasStatus, films);
        }

        public Status(boolean locked, boolean paused, String filmName, int positionSec, int durationSec,
                boolean hasCover, String nasStatus, List<FilmInfo> films) {
            this.locked = locked;
            this.paused = locked && paused;
            this.filmName = filmName;
            this.positionSec = positionSec;
            this.durationSec = durationSec;
            this.hasCover = hasCover;
            this.nasStatus = nasStatus != null ? nasStatus : "";
            this.films = films;
        }
    }

    /** Immutable in-memory film map. */
    public static final class FilmMap {
        public final String name;
        public final int bucketMs;
        public final long[] hash;
        public final byte[] needCode;    // unsigned 0..255 (= exactUpToPct * 2.55)
        public final byte[] aplSqrt;     // unsigned 0..255 (= sqrt(linearAplPct / 100) * 255)
        public final boolean[] dark;
        public final byte[] coverJpeg;   // nullable JPEG poster thumbnail
        public final boolean recorded;
        public final int sizeBytes;
        final String fileName;

        FilmMap(String name, int bucketMs, long[] hash, byte[] needCode, byte[] aplSqrt,
                boolean recorded, int sizeBytes, String fileName) {
            this(name, bucketMs, hash, needCode, aplSqrt, null, recorded, sizeBytes, fileName);
        }

        FilmMap(String name, int bucketMs, long[] hash, byte[] needCode, byte[] aplSqrt,
                byte[] coverJpeg, boolean recorded, int sizeBytes, String fileName) {
            this.name = name;
            this.bucketMs = bucketMs;
            this.hash = hash;
            this.needCode = needCode;
            this.aplSqrt = aplSqrt;
            this.coverJpeg = (coverJpeg != null && coverJpeg.length > 0) ? coverJpeg : null;
            this.dark = new boolean[hash.length];
            for (int i = 0; i < hash.length; i++) {
                this.dark[i] = (needCode[i] & 0xFF) < 12;
            }
            this.recorded = recorded;
            this.sizeBytes = sizeBytes;
            this.fileName = fileName;
        }

        public int count() { return hash.length; }

        public int durationSec() { return (int) Math.round((hash.length * (long) bucketMs) / 1000.0); }

        public boolean hasCover() { return coverJpeg != null && coverJpeg.length > 0; }

        public double needAt(int idx, double gamma) {
            int c = needCode[idx] & 0xFF;
            if (c <= 0) return 0.0;
            return Math.min(1.0, Math.pow((c / 255.0) / LaserCalibration.KNEE, gamma));
        }

        public double aplAt(int idx) {
            double s = (aplSqrt[idx] & 0xFF) / 255.0;
            return s * s;
        }

        FilmInfo info() {
            return new FilmInfo(name, durationSec(), recorded, hasCover(), sizeBytes);
        }
    }

    private final File storageDir; // null = RAM-only (unit tests / desktop simulator)
    private final CopyOnWriteArrayList<FilmMap> maps = new CopyOnWriteArrayList<>();
    private final ExecutorService matcher;
    private final boolean asyncMatching;
    private volatile String nasUrl = "";
    private volatile String nasStatus = "";
    private volatile int nasFilmCount = -1;
    private volatile long lastHealthProbeMs = 0L;

    // Live 4 Hz bucket accumulator (guarded by this)
    private long curBucketIdx = Long.MIN_VALUE;
    private long curBucketHash;
    private boolean curBucketHasLit;
    private int curBucketMaxCode;
    private double curBucketAplSum;
    private int curBucketSamples;

    // Sliding 5-second (20-bucket) query ring
    private final long[] ringHash = new long[MATCH_WINDOW];
    private final boolean[] ringDark = new boolean[MATCH_WINDOW];
    private int ringCount;
    private long bucketSeq; // monotonically incremented on every committed 250 ms bucket
    private int resetEpoch; // incremented on resetTracking() to discard stale async match results

    // Active lock state
    private volatile FilmMap lockedFilm;
    private volatile FilmMap lastNasFilm; // RAM cache of last NAS-matched film for instant local re-lock on seek/pause
    private volatile int lockedPos;
    private volatile boolean lockedPaused;
    private int missScore;
    private int darkStreak;
    private int staticStreak;
    private int resumeGrace;
    private long prevTrackedHash;
    private boolean hasPrevTrackedHash;
    private long lastSearchMs = Long.MIN_VALUE;
    private long lastNasQueryMs = Long.MIN_VALUE;
    private boolean searchInFlight;

    // Live auto-recorder (captures post-madVR-Envy playback for automatic rewatches)
    private long[] recHash = new long[1024];
    private byte[] recNeed = new byte[1024];
    private byte[] recApl = new byte[1024];
    private int recLen;
    private int recLitCount;

    public LookaheadStore(File storageDir) {
        this(storageDir, true);
    }

    LookaheadStore(File storageDir, boolean asyncMatching) {
        this.storageDir = storageDir;
        this.asyncMatching = asyncMatching;
        this.matcher = asyncMatching ? Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "DynEngineMatch");
            t.setDaemon(true);
            return t;
        }) : null;
        if (storageDir != null && storageDir.isDirectory()) {
            loadFromDisk();
        }
    }

    /** Configures an optional LAN NAS lookahead matcher URL (e.g. http://192.168.1.10:8788). */
    public synchronized void setNasUrl(String url) {
        String clean = (url == null) ? "" : url.trim();
        while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
        this.nasUrl = clean;
        // When a NAS library is configured, purge previously auto-recorded unlabeled clips so they never hijack real NAS matches
        if (!clean.isEmpty()) {
            List<String> autoNames = new ArrayList<>();
            for (FilmMap m : maps) if (m.recorded) autoNames.add(m.name);
            for (String n : autoNames) delete(n);
            recLen = 0;
            recLitCount = 0;
            this.nasStatus = "connecting...";
            this.nasFilmCount = -1;
            this.lastHealthProbeMs = System.currentTimeMillis();
            if (matcher != null) {
                final String target = clean;
                matcher.submit(() -> probeNasHealth(target));
            }
        } else {
            this.nasStatus = "";
            this.nasFilmCount = -1;
        }
    }

    private void probeNasHealth(String baseUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + "/health").openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(2000);
            int code = conn.getResponseCode();
            if (code != 200) {
                nasStatus = "HTTP " + code;
                nasFilmCount = -1;
                return;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[512];
                int n;
                while ((n = is.read(buf)) > 0 && baos.size() < 2048) baos.write(buf, 0, n);
            }
            String body = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            int fi = body.indexOf("\"films\"");
            int films = -1;
            if (fi >= 0) {
                int colon = body.indexOf(':', fi);
                if (colon > 0) {
                    int p = colon + 1;
                    while (p < body.length() && (body.charAt(p) == ' ' || body.charAt(p) == '\t')) p++;
                    int start = p;
                    while (p < body.length() && Character.isDigit(body.charAt(p))) p++;
                    if (p > start) films = Integer.parseInt(body.substring(start, p));
                }
            }
            nasFilmCount = films;
            nasStatus = films >= 0 ? ("OK (" + films + " films)") : "OK";
        } catch (Exception e) {
            String msg = e.getMessage();
            nasFilmCount = -1;
            nasStatus = "Error: " + e.getClass().getSimpleName() + (msg != null && !msg.isEmpty() ? " (" + msg + ")" : "");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Serializes a FilmMap into compact .deng v1 (without cover) or v2 (with JPEG cover art). */
    public static byte[] encode(String title, int bucketMs, long[] hash, byte[] needCode, byte[] aplSqrt)
            throws IOException {
        return encode(title, bucketMs, hash, needCode, aplSqrt, null);
    }

    public static byte[] encode(String title, int bucketMs, long[] hash, byte[] needCode, byte[] aplSqrt,
            byte[] coverJpeg) throws IOException {
        if (hash == null || needCode == null || aplSqrt == null
                || hash.length != needCode.length || hash.length != aplSqrt.length) {
            throw new IllegalArgumentException("Mismatched array lengths");
        }
        if (hash.length < MIN_BUCKETS || hash.length > MAX_BUCKETS) {
            throw new IllegalArgumentException("Film length out of range");
        }
        if (bucketMs < 100 || bucketMs > 1000) {
            throw new IllegalArgumentException("Invalid bucket interval");
        }
        if (coverJpeg != null && coverJpeg.length > MAX_COVER_BYTES) {
            throw new IllegalArgumentException("Cover image too large");
        }
        String cleanTitle = sanitizeTitle(title);
        byte[] titleBytes = cleanTitle.getBytes(StandardCharsets.UTF_8);
        if (titleBytes.length > 256) {
            titleBytes = Arrays.copyOf(titleBytes, 256);
        }
        boolean v2 = coverJpeg != null && coverJpeg.length > 0;
        int extra = v2 ? (4 + coverJpeg.length) : 0;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(14 + titleBytes.length + extra + hash.length * 10);
        DataOutputStream dos = new DataOutputStream(baos);
        dos.write(v2 ? MAGIC_V2 : MAGIC_V1);
        dos.writeShort(titleBytes.length);
        dos.write(titleBytes);
        dos.writeShort(bucketMs);
        dos.writeInt(hash.length);
        if (v2) {
            dos.writeInt(coverJpeg.length);
            dos.write(coverJpeg);
        }
        for (int i = 0; i < hash.length; i++) {
            dos.writeLong(hash[i]);
            dos.writeByte(needCode[i]);
            dos.writeByte(aplSqrt[i]);
        }
        dos.flush();
        return baos.toByteArray();
    }

    /** Parses and validates a .deng v1 or v2 binary map. Throws IllegalArgumentException on bad input. */
    public static FilmMap decode(byte[] data, String fallbackName, boolean recorded, String fileName) {
        if (data == null || data.length < 14 || data.length > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("This is not a valid film map file.");
        }
        boolean isV1 = matchesMagic(data, MAGIC_V1);
        boolean isV2 = matchesMagic(data, MAGIC_V2);
        if (!isV1 && !isV2) {
            throw new IllegalArgumentException("This is not a valid film map file.");
        }
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(data))) {
            dis.skipBytes(6);
            int titleLen = dis.readUnsignedShort();
            int baseHeader = isV2 ? 18 : 14;
            if (titleLen > 256 || baseHeader + titleLen > data.length) {
                throw new IllegalArgumentException("This is not a valid film map file.");
            }
            byte[] titleBytes = new byte[titleLen];
            dis.readFully(titleBytes);
            String title = sanitizeTitle(new String(titleBytes, StandardCharsets.UTF_8));
            if (title.isEmpty()) title = sanitizeTitle(fallbackName);
            if (title.isEmpty()) title = "Film";
            int bucketMs = dis.readUnsignedShort();
            if (bucketMs < 100 || bucketMs > 1000) {
                throw new IllegalArgumentException("This is not a valid film map file.");
            }
            int count = dis.readInt();
            if (count < MIN_BUCKETS || count > MAX_BUCKETS) {
                throw new IllegalArgumentException("This is not a valid film map file.");
            }
            byte[] cover = null;
            int coverLen = 0;
            if (isV2) {
                coverLen = dis.readInt();
                if (coverLen < 0 || coverLen > MAX_COVER_BYTES) {
                    throw new IllegalArgumentException("This is not a valid film map file.");
                }
                if (baseHeader + titleLen + (long) coverLen > data.length) {
                    throw new IllegalArgumentException("The film map file is damaged or incomplete.");
                }
                if (coverLen > 0) {
                    cover = new byte[coverLen];
                    dis.readFully(cover);
                }
            }
            long expectedBytes = (long) baseHeader + titleLen + coverLen + (long) count * 10L;
            if (data.length != expectedBytes) {
                throw new IllegalArgumentException("The film map file is damaged or incomplete.");
            }
            long[] hash = new long[count];
            byte[] needCode = new byte[count];
            byte[] aplSqrt = new byte[count];
            for (int i = 0; i < count; i++) {
                hash[i] = dis.readLong();
                needCode[i] = dis.readByte();
                aplSqrt[i] = dis.readByte();
            }
            return new FilmMap(title, bucketMs, hash, needCode, aplSqrt, cover, recorded, data.length, fileName);
        } catch (IOException e) {
            throw new IllegalArgumentException("The film map file is damaged or incomplete.");
        }
    }

    private static boolean matchesMagic(byte[] data, byte[] magic) {
        for (int i = 0; i < magic.length; i++) if (data[i] != magic[i]) return false;
        return true;
    }

    /** Uploads (or replaces) a pre-scanned film map from the NAS or browser. */
    public synchronized FilmInfo upload(String fallbackName, byte[] data) throws IOException {
        FilmMap parsed = decode(data, fallbackName, false, null);
        String fileName = safeFileName(parsed.name, false);
        FilmMap stored = new FilmMap(parsed.name, parsed.bucketMs, parsed.hash, parsed.needCode,
                parsed.aplSqrt, parsed.coverJpeg, false, data.length, fileName);
        if (storageDir != null) {
            if (!storageDir.isDirectory() && !storageDir.mkdirs()) {
                throw new IOException("Cannot create lookahead directory");
            }
            File dst = new File(storageDir, fileName);
            File tmp = new File(storageDir, fileName + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(data);
            }
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst)) throw new IOException("Failed to save film map");
        }
        replaceMap(stored);
        return stored.info();
    }

    /** Adds an already-built FilmMap in memory (for benchmarks and unit tests). */
    public synchronized void addInMemory(FilmMap map) {
        if (map != null) replaceMap(map);
    }

    private void clearLock(boolean clearRing) {
        lockedFilm = null;
        lockedPos = 0;
        lockedPaused = false;
        missScore = 0;
        darkStreak = 0;
        staticStreak = 0;
        resumeGrace = 0;
        hasPrevTrackedHash = false;
        if (clearRing) ringCount = 0;
    }

    /** Deletes a film map by display name. Returns true if it existed. */
    public synchronized boolean delete(String name) {
        if (name == null || name.isEmpty()) return false;
        FilmMap target = null;
        for (FilmMap m : maps) {
            if (m.name.equals(name)) {
                target = m;
                break;
            }
        }
        if (target == null) return false;
        maps.remove(target);
        if (lockedFilm == target) clearLock(false);
        if (lastNasFilm == target) {
            lastNasFilm = null;
        }
        if (storageDir != null && target.fileName != null) {
            File f = new File(storageDir, target.fileName);
            if (f.isFile()) f.delete();
        }
        return true;
    }

    /** Feeds one captured frame (at ~12 Hz) into the 4 Hz matcher, tracker, and auto-recorder. */
    public synchronized void observe(FrameMetrics m, long nowMs) {
        if (m == null) return;
        long bIdx = nowMs / DEFAULT_BUCKET_MS;
        int code = Math.max(0, Math.min(255, (int) Math.round(m.exactUpToPct * 2.55)));
        double apl = Math.max(0.0, Math.min(1.0, m.linearAplPct / 100.0));
        boolean lit = m.maxRgb >= 12 && code >= 12;

        if (curBucketIdx == Long.MIN_VALUE) {
            curBucketIdx = bIdx;
        } else if (bIdx > curBucketIdx) {
            commitCurrentBucket(nowMs);
            long gap = bIdx - curBucketIdx;
            if (gap > 1) {
                if (lockedFilm != null && !lockedPaused && gap <= MAX_GAP_ADVANCE) {
                    int advanced = lockedPos + (int) (gap - 1);
                    if (advanced < lockedFilm.count()) {
                        lockedPos = advanced;
                    } else {
                        clearLock(true);
                    }
                } else if (gap > MAX_GAP_ADVANCE) {
                    clearLock(true);
                }
            }
            curBucketIdx = bIdx;
        }

        if (code > curBucketMaxCode) curBucketMaxCode = code;
        curBucketAplSum += apl;
        curBucketSamples++;
        if (lit || !curBucketHasLit) {
            curBucketHash = m.spatialHash;
            curBucketHasLit = curBucketHasLit || lit;
        }
    }

    /**
     * Fills the next horizon of (need, apl) buckets if currently locked onto a film map.
     * Returns the number of filled buckets (0 when unlocked).
     */
    public synchronized int fillHorizon(double[] outNeed, double[] outApl, double gamma, int maxBuckets) {
        FilmMap film = lockedFilm;
        if (film == null || lockedPaused || outNeed == null || outApl == null) return 0;
        int pos = lockedPos;
        if (pos < 0 || pos >= film.count()) return 0;
        int n = Math.min(maxBuckets, Math.min(Math.min(outNeed.length, outApl.length), film.count() - pos));
        for (int i = 0; i < n; i++) {
            outNeed[i] = film.needAt(pos + i, gamma);
            outApl[i] = film.aplAt(pos + i);
        }
        return n;
    }

    /** Resets tracking (e.g., mode switch, HDR switch, engine stopped). Flushes auto-recording if >= 2 min. */
    public synchronized void resetTracking() {
        flushAutoRecordingIfLongEnough();
        curBucketIdx = Long.MIN_VALUE;
        curBucketSamples = 0;
        curBucketMaxCode = 0;
        curBucketAplSum = 0.0;
        curBucketHasLit = false;
        clearLock(true);
        resetEpoch++;
    }

    /** Returns an immutable status snapshot for telemetry and the web UI. */
    public synchronized Status status() {
        String url = nasUrl;
        long now = System.currentTimeMillis();
        if (!url.isEmpty() && matcher != null && now - lastHealthProbeMs > 30_000L) {
            lastHealthProbeMs = now;
            matcher.submit(() -> probeNasHealth(url));
        }
        FilmMap lf = lockedFilm;
        List<FilmInfo> list = new ArrayList<>(maps.size());
        for (FilmMap m : maps) list.add(m.info());
        list.sort(Comparator.comparing((FilmInfo f) -> f.recorded).thenComparing(f -> f.name.toLowerCase(Locale.ROOT)));
        int posSec = lf != null ? (int) Math.round((lockedPos * (long) lf.bucketMs) / 1000.0) : 0;
        int durSec = lf != null ? lf.durationSec() : 0;
        return new Status(lf != null, lf != null && lockedPaused, lf != null ? lf.name : "", posSec, durSec,
                lf != null && lf.hasCover(), nasStatus, Collections.unmodifiableList(list));
    }

    public boolean isLocked() { return lockedFilm != null; }

    public boolean isLockedPaused() { return lockedFilm != null && lockedPaused; }

    public String lockedFilmName() {
        FilmMap lf = lockedFilm;
        return lf != null ? lf.name : "";
    }

    public int lockedPositionSec() {
        FilmMap lf = lockedFilm;
        return lf != null ? (int) Math.round((lockedPos * (long) lf.bucketMs) / 1000.0) : 0;
    }

    public int lockedDurationSec() {
        FilmMap lf = lockedFilm;
        return lf != null ? lf.durationSec() : 0;
    }

    public boolean lockedHasCover() {
        FilmMap lf = lockedFilm;
        return lf != null && lf.hasCover();
    }

    public int lockedBucketMs() {
        FilmMap lf = lockedFilm;
        return lf != null ? lf.bucketMs : DEFAULT_BUCKET_MS;
    }

    /** Returns embedded JPEG cover bytes for the locked film, or for a specific named film if given. */
    public byte[] coverFor(String name) {
        if (name == null || name.isEmpty()) {
            FilmMap lf = lockedFilm;
            return lf != null ? lf.coverJpeg : null;
        }
        FilmMap lf = lockedFilm;
        if (lf != null && lf.name.equals(name)) return lf.coverJpeg;
        FilmMap cached = lastNasFilm;
        if (cached != null && cached.name.equals(name)) return cached.coverJpeg;
        for (FilmMap m : maps) {
            if (m.name.equals(name)) return m.coverJpeg;
        }
        return null;
    }

    public int mapCount() { return maps.size(); }

    public void close() {
        resetTracking();
        if (matcher != null) matcher.shutdownNow();
    }

    private void commitCurrentBucket(long nowMs) {
        if (curBucketSamples <= 0) return;
        long h = curBucketHash;
        int code = curBucketMaxCode;
        double meanApl = curBucketAplSum / curBucketSamples;
        boolean dark = !curBucketHasLit || code < 12;
        byte codeByte = (byte) Math.max(0, Math.min(255, code));
        byte aplByte = (byte) Math.max(0, Math.min(255, (int) Math.round(Math.sqrt(Math.max(0.0, Math.min(1.0, meanApl))) * 255.0)));

        curBucketSamples = 0;
        curBucketMaxCode = 0;
        curBucketAplSum = 0.0;
        curBucketHasLit = false;

        int slot = (int) (bucketSeq % MATCH_WINDOW);
        ringHash[slot] = h;
        ringDark[slot] = dark;
        bucketSeq++;
        if (ringCount < MATCH_WINDOW) ringCount++;

        if (lockedFilm == null && nasUrl.isEmpty()) {
            appendRec(h, codeByte, aplByte, !dark);
        }

        boolean hasSources = !maps.isEmpty() || lastNasFilm != null || !nasUrl.isEmpty();
        if (lockedFilm != null) {
            trackLocked(h, dark || code < TRACK_DIM_CODE);
        } else if (hasSources && ringCount >= MATCH_WINDOW && !searchInFlight
                && (lastSearchMs == Long.MIN_VALUE || nowMs - lastSearchMs >= SEARCH_COOLDOWN_MS)) {
            int lit = 0;
            for (int i = 0; i < MATCH_WINDOW; i++) if (!ringDark[i]) lit++;
            if (lit >= MIN_LIT_BUCKETS && hasRingMotion()) {
                startSearch(nowMs);
            }
        }
    }

    private void trackLocked(long hash, boolean dark) {
        FilmMap film = lockedFilm;
        if (film == null) return;

        // Detect static / paused playback (works both on clean pause AND when a Pause OSD / dimmed bar appears!)
        boolean frozen = !dark && hasPrevTrackedHash && Long.bitCount(hash ^ prevTrackedHash) <= 2;
        prevTrackedHash = hash;
        hasPrevTrackedHash = !dark;

        if (frozen) {
            staticStreak++;
            if (staticStreak >= PAUSE_HOLD_STREAK) {
                if (staticStreak >= PAUSE_UI_STREAK) {
                    lockedPaused = true;
                }
                darkStreak = 0;
                if (staticStreak >= MAX_PAUSED_TRACK) {
                    clearLock(true);
                }
                return;
            }
        } else {
            if (lockedPaused) {
                lockedPaused = false;
                missScore = 0;
                resumeGrace = RESUME_GRACE_BUCKETS;
            }
            staticStreak = 0;
        }

        int expected = lockedPos + 1;
        if (expected >= film.count()) {
            clearLock(true);
            return;
        }
        if (dark) {
            lockedPos = expected;
            darkStreak++;
            if (darkStreak >= MAX_DARK_TRACK) {
                clearLock(true);
            }
            return;
        }
        darkStreak = 0;
        int bestPos = expected;
        int bestBits = Integer.MAX_VALUE;
        int bestScore = Integer.MAX_VALUE;
        int[] offsets = (resumeGrace > 0)
                ? new int[] { 0, -1, 1, -2, 2, -3, 3, -4, 4 }
                : new int[] { 0, 1, -1, 2, -2 };
        for (int off : offsets) {
            int p = expected + off;
            if (p < 0 || p >= film.count()) continue;
            int d = Long.bitCount(film.hash[p] ^ hash);
            int score = d + Math.abs(off);
            if (score < bestScore) {
                bestScore = score;
                bestBits = d;
                bestPos = p;
            }
        }
        if (bestBits <= TRACK_MAX_MATCH_BITS) {
            lockedPos = bestPos;
            missScore = Math.max(0, missScore - 2);
            if (resumeGrace > 0) resumeGrace = 0;
        } else if (resumeGrace > 0) {
            // Pause OSD fading out right after pressing Play: hold position briefly before scoring misses
            resumeGrace--;
        } else {
            lockedPos = expected;
            missScore += (bestBits >= TRACK_SEVERE_BITS) ? 3 : 1;
            if (missScore >= UNLOCK_MISS_SCORE) {
                clearLock(true);
            }
        }
    }

    private void startSearch(long nowMs) {
        lastSearchMs = nowMs;
        final long[] qHash = new long[MATCH_WINDOW];
        final boolean[] qDark = new boolean[MATCH_WINDOW];
        long oldest = bucketSeq - MATCH_WINDOW;
        for (int i = 0; i < MATCH_WINDOW; i++) {
            int slot = (int) ((oldest + i) % MATCH_WINDOW);
            qHash[i] = ringHash[slot];
            qDark[i] = ringDark[slot];
        }
        final long snapSeq = bucketSeq;
        final int snapEpoch = resetEpoch;
        final List<FilmMap> snapshotMaps = new ArrayList<>(maps.size() + 1);
        FilmMap cached = lastNasFilm;
        if (cached != null) snapshotMaps.add(cached);
        snapshotMaps.addAll(maps);
        final String remoteUrl = nasUrl;
        final boolean allowNas = !remoteUrl.isEmpty()
                && (lastNasQueryMs == Long.MIN_VALUE || nowMs - lastNasQueryMs >= NAS_COOLDOWN_MS);
        if (allowNas) lastNasQueryMs = nowMs;

        if (!asyncMatching) {
            MatchResult res = searchLibrary(snapshotMaps, qHash, qDark);
            boolean fromNas = false;
            if (res == null && allowNas) {
                res = queryNas(remoteUrl, qHash, qDark);
                fromNas = (res != null);
            }
            applyMatchResult(res, fromNas, snapSeq, snapEpoch);
            return;
        }
        searchInFlight = true;
        matcher.submit(() -> {
            MatchResult res = null;
            boolean fromNas = false;
            try {
                res = searchLibrary(snapshotMaps, qHash, qDark);
                if (res == null && allowNas) {
                    res = queryNas(remoteUrl, qHash, qDark);
                    fromNas = (res != null);
                }
            } finally {
                synchronized (LookaheadStore.this) {
                    searchInFlight = false;
                    applyMatchResult(res, fromNas, snapSeq, snapEpoch);
                }
            }
        });
    }

    /** Queries the optional LAN NAS lookahead index service for a 5-second fingerprint match. */
    private MatchResult queryNas(String baseUrl, long[] qHash, boolean[] qDark) {
        HttpURLConnection conn = null;
        try {
            StringBuilder json = new StringBuilder(512);
            json.append("{\"hashes\":[");
            for (int i = 0; i < qHash.length; i++) {
                if (i > 0) json.append(',');
                json.append('"').append(String.format(Locale.US, "%016x", qHash[i])).append('"');
            }
            json.append("],\"dark\":[");
            for (int i = 0; i < qDark.length; i++) {
                if (i > 0) json.append(',');
                json.append(qDark[i] ? '1' : '0');
            }
            json.append("]}");

            conn = (HttpURLConnection) new URL(baseUrl + "/api/match").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(3000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] payload = json.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            if (code == 204) {
                if (!nasStatus.startsWith("OK")) {
                    nasStatus = nasFilmCount >= 0 ? ("OK (" + nasFilmCount + " films)") : "OK";
                }
                return null;
            }
            if (code != 200) {
                nasStatus = "HTTP " + code;
                return null;
            }
            String posHdr = conn.getHeaderField("X-Match-Pos");
            if (posHdr == null) return null;
            int pos = Integer.parseInt(posHdr.trim());
            String nameHdr = conn.getHeaderField("X-Film-Name");
            ByteArrayOutputStream baos = new ByteArrayOutputStream(256 * 1024);
            try (InputStream is = conn.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                int total = 0;
                while ((n = is.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_UPLOAD_BYTES) return null;
                    baos.write(buf, 0, n);
                }
            }
            FilmMap map = decode(baos.toByteArray(), nameHdr != null ? nameHdr : "NAS Film", false, null);
            if (pos < 0 || pos >= map.count()) return null;
            nasStatus = nasFilmCount >= 0 ? ("OK (" + nasFilmCount + " films)") : "OK";
            return new MatchResult(map, pos);
        } catch (Exception e) {
            String msg = e.getMessage();
            nasStatus = "Error: " + e.getClass().getSimpleName() + (msg != null && !msg.isEmpty() ? " (" + msg + ")" : "");
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void applyMatchResult(MatchResult res, boolean fromNas, long snapSeq, int snapEpoch) {
        if (res == null || snapEpoch != resetEpoch || lockedFilm != null) return;
        int advance = (int) Math.max(0L, bucketSeq - snapSeq);
        int pos = res.pos + MATCH_WINDOW - 1 + advance;
        if (pos >= 0 && pos + MIN_REMAINING_BUCKETS < res.film.count()) {
            lockedFilm = res.film;
            if (fromNas) lastNasFilm = res.film;
            lockedPos = pos;
            lockedPaused = false;
            missScore = 0;
            darkStreak = 0;
            staticStreak = 0;
            resumeGrace = 0;
            hasPrevTrackedHash = false;
            recLen = 0;
            recLitCount = 0;
        }
    }

    /** Returns true when the 5-second query ring shows actual playback motion (rejects static menus & paused frames). */
    private boolean hasRingMotion() {
        long oldest = bucketSeq - MATCH_WINDOW;
        long[] qh = new long[MATCH_WINDOW];
        boolean[] qd = new boolean[MATCH_WINDOW];
        for (int i = 0; i < MATCH_WINDOW; i++) {
            int slot = (int) ((oldest + i) % MATCH_WINDOW);
            qh[i] = ringHash[slot];
            qd[i] = ringDark[slot];
        }
        return hasQueryMotion(qh, qd);
    }

    static boolean hasQueryMotion(long[] qHash, boolean[] qDark) {
        long firstLit = 0L;
        long prevLit = 0L;
        boolean haveLit = false;
        int stepMoves = 0;
        int maxDrift = 0;
        for (int i = 0; i < qHash.length; i++) {
            if (qDark[i]) continue;
            long h = qHash[i];
            if (!haveLit) {
                firstLit = h;
                prevLit = h;
                haveLit = true;
            } else {
                if (Long.bitCount(h ^ prevLit) >= 2) stepMoves++;
                int drift = Long.bitCount(h ^ firstLit);
                if (drift > maxDrift) maxDrift = drift;
                prevLit = h;
            }
        }
        return stepMoves >= 3 || maxDrift >= 6;
    }

    private static boolean hasRecordingMotion(long[] hashes, int len) {
        if (len < 8) return false;
        int moves = 0;
        for (int i = 1; i < len; i++) {
            if (Long.bitCount(hashes[i] ^ hashes[i - 1]) >= 3) moves++;
        }
        return moves >= Math.max(20, len / 12);
    }

    private static final class MatchResult {
        final FilmMap film;
        final int pos;

        MatchResult(FilmMap film, int pos) {
            this.film = film;
            this.pos = pos;
        }
    }

    /** Searches all loaded maps for the best 5-second window match; returns null unless margin is decisive. */
    static MatchResult searchLibrary(List<FilmMap> library, long[] qHash, boolean[] qDark) {
        int litCount = 0;
        int[] litIdx = new int[MATCH_WINDOW];
        for (int j = 0; j < MATCH_WINDOW; j++) {
            if (!qDark[j]) litIdx[litCount++] = j;
        }
        if (litCount < MIN_LIT_BUCKETS || !hasQueryMotion(qHash, qDark)) return null;

        FilmMap bestFilm = null;
        int bestPos = -1;
        int bestDist = Integer.MAX_VALUE;
        int secondDist = Integer.MAX_VALUE;

        for (FilmMap film : library) {
            long[] h = film.hash;
            int limit = h.length - MATCH_WINDOW - MIN_REMAINING_BUCKETS;
            for (int pos = 0; pos <= limit; pos++) {
                int d = 0;
                for (int k = 0; k < litCount; k++) {
                    int j = litIdx[k];
                    d += Long.bitCount(h[pos + j] ^ qHash[j]);
                    if (d >= secondDist) break;
                }
                if (d < bestDist) {
                    if (film != bestFilm || Math.abs(pos - bestPos) > 8) {
                        secondDist = bestDist;
                    }
                    bestDist = d;
                    bestFilm = film;
                    bestPos = pos;
                } else if (d < secondDist && (film != bestFilm || Math.abs(pos - bestPos) > 8)) {
                    secondDist = d;
                }
            }
        }
        if (bestFilm == null) return null;
        double denom = litCount * 64.0;
        double bitErr = bestDist / denom;
        double margin = (secondDist == Integer.MAX_VALUE) ? 1.0 : ((secondDist - bestDist) / denom);
        if (bitErr < LOCK_MAX_BIT_ERR && margin > LOCK_MIN_MARGIN) {
            return new MatchResult(bestFilm, bestPos);
        }
        return null;
    }

    private void appendRec(long h, byte needCode, byte aplSqrt, boolean lit) {
        if (recLen >= AUTO_REC_MAX_BUCKETS) return;
        if (recLen >= recHash.length) {
            int nextCap = Math.min(AUTO_REC_MAX_BUCKETS, recHash.length * 2);
            recHash = Arrays.copyOf(recHash, nextCap);
            recNeed = Arrays.copyOf(recNeed, nextCap);
            recApl = Arrays.copyOf(recApl, nextCap);
        }
        recHash[recLen] = h;
        recNeed[recLen] = needCode;
        recApl[recLen] = aplSqrt;
        recLen++;
        if (lit) recLitCount++;
    }

    private void flushAutoRecordingIfLongEnough() {
        int len = recLen;
        int lit = recLitCount;
        recLen = 0;
        recLitCount = 0;
        if (!nasUrl.isEmpty()) return;
        if (len < AUTO_REC_MIN_BUCKETS || lit < AUTO_REC_MIN_BUCKETS / 4) return;
        if (!hasRecordingMotion(recHash, len)) return;
        long[] h = Arrays.copyOf(recHash, len);
        byte[] n = Arrays.copyOf(recNeed, len);
        byte[] a = Arrays.copyOf(recApl, len);
        String name = String.format(Locale.US, "Recorded %d min (%04x)",
                Math.max(1, (len * DEFAULT_BUCKET_MS) / 60_000),
                (int) (h[len / 2] & 0xFFFFL));
        try {
            byte[] encoded = encode(name, DEFAULT_BUCKET_MS, h, n, a, null);
            String fileName = safeFileName(name, true);
            FilmMap map = new FilmMap(name, DEFAULT_BUCKET_MS, h, n, a, null, true, encoded.length, fileName);
            if (storageDir != null) {
                if (storageDir.isDirectory() || storageDir.mkdirs()) {
                    File dst = new File(storageDir, fileName);
                    try (FileOutputStream fos = new FileOutputStream(dst)) {
                        fos.write(encoded);
                    }
                }
            }
            replaceMap(map);
            trimAutoRecordings();
        } catch (IOException ignored) {
            // Best effort auto-save
        }
    }

    private void trimAutoRecordings() {
        List<FilmMap> autos = new ArrayList<>();
        for (FilmMap m : maps) if (m.recorded) autos.add(m);
        while (autos.size() > MAX_AUTO_MAPS) {
            FilmMap oldest = autos.remove(0);
            delete(oldest.name);
        }
    }

    private void replaceMap(FilmMap map) {
        for (FilmMap existing : maps) {
            if (existing.name.equals(map.name)) {
                maps.remove(existing);
                if (lockedFilm == existing) {
                    lockedFilm = null;
                    lockedPos = 0;
                }
            }
        }
        maps.add(map);
    }

    private void loadFromDisk() {
        File[] files = storageDir.listFiles((dir, name) -> name.endsWith(".deng"));
        if (files == null) return;
        Arrays.sort(files, Comparator.comparing(File::getName));
        for (File f : files) {
            if (!f.isFile() || f.length() <= 0 || f.length() > MAX_UPLOAD_BYTES) continue;
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] bytes = new byte[(int) f.length()];
                int off = 0;
                while (off < bytes.length) {
                    int n = fis.read(bytes, off, bytes.length - off);
                    if (n < 0) break;
                    off += n;
                }
                if (off != bytes.length) continue;
                boolean recorded = f.getName().startsWith("auto_");
                String fallback = f.getName().replaceFirst("\\.deng$", "");
                FilmMap map = decode(bytes, fallback, recorded, f.getName());
                if (recorded && !hasRecordingMotion(map.hash, map.hash.length)) {
                    f.delete();
                    continue;
                }
                replaceMap(map);
            } catch (Exception ignored) {
                // Skip corrupt map files cleanly
            }
        }
    }

    static String sanitizeTitle(String raw) {
        if (raw == null) return "";
        String s = raw.replaceFirst("\\.(deng|mkv|mp4|m2ts|ts|avi|mov)$", "").trim();
        StringBuilder out = new StringBuilder(Math.min(80, s.length()));
        for (int i = 0; i < s.length() && out.length() < 80; i++) {
            char c = s.charAt(i);
            if (c >= 32 && c != 127) out.append(c);
        }
        return out.toString().trim();
    }

    private static String safeFileName(String title, boolean recorded) {
        String slug = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (slug.isEmpty()) slug = "film";
        if (slug.length() > 48) slug = slug.substring(0, 48);
        String hash = String.format(Locale.US, "%08x", title.hashCode());
        return (recorded ? "auto_" : "nas_") + slug + "_" + hash + ".deng";
    }
}
