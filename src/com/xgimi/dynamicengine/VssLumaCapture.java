package com.xgimi.dynamicengine;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import dalvik.system.PathClassLoader;

/**
 * Live pre-LUT video frame luma, CIE L*, linear APL, shot-cut signals, and pixel-exact FFTB capture
 * using MediaTek MT5877 VSSCapture (/vendor/framework/com.mediatek.VSSCapture.jar).
 *
 * Pre-LUT capture guarantees zero feedback oscillation when dynamic 256-pt gamma LUT changes.
 * Includes Binder death handler registration so HAL capture slots never leak on crash/update.
 */
public final class VssLumaCapture implements AutoCloseable {
    private static final String TAG = "XgimiDynVss";

    private static final int FRAME_W = 1920;
    private static final int FRAME_H = 1080;
    private static final int FRAME_BYTES = FRAME_W * FRAME_H * 4;
    private static final int[] SENTINEL_OFFSETS = {
            3,
            (FRAME_W / 2) * 4 + 3,
            ((FRAME_H / 2) * FRAME_W) * 4 + 3,
            FRAME_BYTES - 1
    };
    private static final byte[] SENTINEL_BYTES = { 0x5A, (byte) 0xA5, 0x3C, (byte) 0xC3 };

    /** The picture before the curves. Behind them every light change would change what is measured. */
    private static final int MON_OUT = 1;

    private static final double HIGHLIGHTS = 0.0006;
    private static final double[] LIGHT = new double[256];
    static { for (int i = 0; i < 256; i++) LIGHT[i] = Math.pow(i / 255.0, DynamicLutSolver.PANEL_GAMMA); }

    private static final int GRID_COLS = 128;
    private static final int GRID_ROWS = 72;
    private static final int GRID_SIZE = GRID_COLS * GRID_ROWS;

    private static final double[] LUT_LINEAR_PCT = new double[256];
    private static final double[] LUT_LINEAR_PQ_NITS = new double[256];

    private static final double PQ_M1 = 2610.0 / 16384.0;
    private static final double PQ_M2 = (2523.0 / 4096.0) * 128.0;
    private static final double PQ_C1 = 3424.0 / 4096.0;
    private static final double PQ_C2 = (2413.0 / 4096.0) * 32.0;
    private static final double PQ_C3 = (2392.0 / 4096.0) * 32.0;

    static {
        for (int i = 0; i < 256; i++) {
            double norm = i / 255.0;
            double lin = Math.pow(norm, 2.2);
            LUT_LINEAR_PCT[i] = lin * 100.0;
            LUT_LINEAR_PQ_NITS[i] = pqCodeToNits(norm);
        }
    }

    /** SMPTE ST.2084 PQ EOTF mapping normalized code [0..1] to display luminance in nits [0..10000]. */
    public static double pqCodeToNits(double codeNorm) {
        double c = Math.max(0.0, Math.min(1.0, codeNorm));
        if (c <= 0.0) return 0.0;
        double ep = Math.pow(c, 1.0 / PQ_M2);
        double num = Math.max(0.0, ep - PQ_C1);
        double den = Math.max(1e-6, PQ_C2 - PQ_C3 * ep);
        return 10000.0 * Math.pow(num / den, 1.0 / PQ_M1);
    }

    private static final String[] CANDIDATE_JARS = {
            "/vendor/framework/com.mediatek.VSSCapture.jar",
            "/system_ext/framework/com.mediatek.VSSCapture.jar",
            "/system/framework/com.mediatek.VSSCapture.jar"
    };

    // Staged vendor JNI + VNDK runtime dependencies.
    // On Android 14 MT5877, libhidlbase.so -> libvndksupport.so -> libdl_android.so -> ld-android.so,
    // and neither libdl_android.so nor ld-android.so is in /system/etc/public.libraries.txt, so both
    // must be staged in the PathClassLoader namespace for dlopen("libvsscapture.so") to succeed.
    private static final String[] NATIVE_LIB_NAMES = {
            "libvsscapture.so",
            "vendor.mediatek.tv.mtkvsscapture-V1-ndk.so",
            "libmtkdmabuffer.so",
            "libcutils.so",
            "libbase.so",
            "libutils.so",
            "libdmabufheap.so",
            "libhidlbase.so",
            "libc++.so",
            "libvndksupport.so",
            "android.hardware.common-V2-ndk.so",
            "libdl_android.so",
            "ld-android.so"
    };

    private static final Object STDOUT_LOCK = new Object();
    private static ClassLoader sVssClassLoader;
    private static String sLoadedJarPath;

    private final Context appContext;
    private Object vssInstance;
    private Method mSetTrigger;
    private Method mGetFrameBuffer;
    private Method mDisconnectEx;
    private boolean opened;

    private byte[] frameBuf;
    private final int[] rowMaxLuma = new int[GRID_ROWS];
    private final int[] rowLitCount = new int[GRID_ROWS];
    private final int[] rowOuterMaxLuma = new int[GRID_ROWS];
    private final int[] colMaxLuma = new int[GRID_COLS];
    private final int[] colLitCount = new int[GRID_COLS];
    private final int[] curGrid = new int[GRID_SIZE];
    private final int[] curGridRgb = new int[GRID_SIZE];
    private final int[] hist256 = new int[256];
    private final int[] histPeakRgb256 = new int[256];
    private final int[] peaks = new int[256];
    private final int[] wfCounts = new int[FrameMetrics.WF_COLS * FrameMetrics.WF_BINS];
    private final int[] wfColMaxRgb = new int[FrameMetrics.WF_COLS];

    private int stableLetterboxRows;
    private int letterboxCandidateRows;
    private int letterboxCandidateCount;
    private int stablePillarboxCols;
    private int pillarboxCandidateCols;
    private int pillarboxCandidateCount;
    private boolean bottomBandUnmasked;

    private String lastError = "";

    VssLumaCapture() {
        this.appContext = null;
    }

    public VssLumaCapture(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public String getLastError() { return lastError; }
    public boolean isOpen() { return opened && vssInstance != null; }
    public String getBackendLabel() { return "VSS(MON_OUT)"; }

    public synchronized void open() throws IOException {
        if (opened) return;
        lastError = "";
        String clinitLog = "";
        try {
            File nativeDir = stageNativeLibs(appContext);
            ClassLoader cl = getOrCreateClassLoader(appContext, nativeDir);
            Class<?> vssClass;
            synchronized (STDOUT_LOCK) {
                PrintStream origOut = System.out;
                ByteArrayOutputStream cap = new ByteArrayOutputStream(512);
                PrintStream tee = new PrintStream(cap, true, StandardCharsets.UTF_8.name()) {
                    @Override
                    public void write(int b) { super.write(b); origOut.write(b); }
                    @Override
                    public void write(byte[] buf, int off, int len) { super.write(buf, off, len); origOut.write(buf, off, len); }
                };
                System.setOut(tee);
                try {
                    vssClass = Class.forName("com.mediatek.VSSCapture.VSSCapture", true, cl);
                } finally {
                    System.setOut(origOut);
                }
                String captured = cap.toString(StandardCharsets.UTF_8.name());
                for (String line : captured.split("\r?\n")) {
                    if (line.contains("loadLibrary") && line.contains("fail")) {
                        clinitLog = line.trim();
                        break;
                    }
                }
            }
            Object inst = vssClass.getConstructor().newInstance();
            Method initMethod = vssClass.getMethod("initMtvSS");
            Method discMethod = vssClass.getMethod("disConnectEx", int.class);
            vssInstance = inst;
            mDisconnectEx = discMethod;

            int initRet = ((Number) initMethod.invoke(inst)).intValue();
            if (initRet != 0) {
                Log.w(TAG, "initMtvSS returned " + initRet + "; cleaning own capture slot " + MON_OUT);
                try { discMethod.invoke(inst, MON_OUT); } catch (Throwable ignored) {}
                clearOwnVssHalSlot(cl, MON_OUT);
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("VSSCapture open interrupted", ie);
                }
                initRet = ((Number) initMethod.invoke(inst)).intValue();
                if (initRet != 0) {
                    throw new IOException("initMtvSS returned " + initRet);
                }
            }

            invokeIntChecked(inst, "connectEx", new Class<?>[]{int.class}, new Object[]{MON_OUT});
            try {
                vssClass.getMethod("regVssFrameCbHandler").invoke(inst);
            } catch (Throwable t) {
                Log.w(TAG, "regVssFrameCbHandler skipped: " + t.getMessage());
            }
            invokeIntChecked(inst, "setDumpFormat", new Class<?>[]{int.class}, new Object[]{0});
            invokeIntChecked(inst, "setCrop",
                    new Class<?>[]{int.class, int.class, int.class, int.class},
                    new Object[]{0, 0, 3840, 2160});
            invokeIntChecked(inst, "setMonOutOutputWindow",
                    new Class<?>[]{int.class, int.class},
                    new Object[]{FRAME_W, FRAME_H});

            mSetTrigger = vssClass.getMethod("setTrigger");
            mGetFrameBuffer = vssClass.getMethod("getframeBuffer", byte[].class);
            opened = true;
            stableLetterboxRows = 0;
            letterboxCandidateRows = 0;
            letterboxCandidateCount = 0;
            stablePillarboxCols = 0;
            pillarboxCandidateCols = 0;
            pillarboxCandidateCount = 0;
            bottomBandUnmasked = false;
            Log.i(TAG, "Opened " + getBackendLabel() + " via " + sLoadedJarPath);
        } catch (Throwable t) {
            Throwable root = t;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            if (root instanceof LinkageError) {
                synchronized (VssLumaCapture.class) {
                    sVssClassLoader = null;
                }
            }
            String desc = describeThrowable(t);
            if (!clinitLog.isEmpty()) {
                desc = desc + " [clinit: " + clinitLog + "]";
            }
            lastError = desc;
            closeQuietly();
            throw new IOException("VSSCapture open failed: " + lastError, t);
        }
    }

    /** exactBlack: also find a single lit pixel in a picture that looks black. */
    public synchronized boolean capture(
            FrameMetrics out,
            boolean letterboxDetect,
            int subtitleMaskPct,
            boolean exactBlack,
            int excludeTopPx,
            boolean isHdr,
            int measuredPeakNits
    ) {
        if (!opened || vssInstance == null) {
            out.reset();
            return false;
        }
        if (frameBuf == null) {
            frameBuf = new byte[FRAME_BYTES];
        }

        long t0 = SystemClock.elapsedRealtimeNanos();
        for (int s = 0; s < SENTINEL_OFFSETS.length; s++) {
            frameBuf[SENTINEL_OFFSETS[s]] = SENTINEL_BYTES[s];
        }
        try {
            int trigRet = ((Number) mSetTrigger.invoke(vssInstance)).intValue();
            if (trigRet != 0) {
                lastError = "setTrigger returned " + trigRet;
                out.reset();
                return false;
            }
            int readRet = ((Number) mGetFrameBuffer.invoke(vssInstance, (Object) frameBuf)).intValue();
            if (readRet != 0) {
                lastError = "getframeBuffer returned " + readRet;
                out.reset();
                return false;
            }
            boolean allSentinelsIntact = true;
            for (int s = 0; s < SENTINEL_OFFSETS.length; s++) {
                if (frameBuf[SENTINEL_OFFSETS[s]] != SENTINEL_BYTES[s]) {
                    allSentinelsIntact = false;
                    break;
                }
            }
            if (allSentinelsIntact) {
                lastError = "Buffer unchanged (4-point sentinel intact)";
                out.reset();
                return false;
            }
        } catch (Throwable t) {
            lastError = describeThrowable(t);
            out.reset();
            return false;
        }

        long t1 = SystemClock.elapsedRealtimeNanos();
        analyzeFrame(frameBuf, out, letterboxDetect, subtitleMaskPct, exactBlack, excludeTopPx, isHdr, measuredPeakNits);
        long t2 = SystemClock.elapsedRealtimeNanos();

        out.captureMs = (t1 - t0) / 1_000_000f;
        out.analyzeMs = (t2 - t1) / 1_000_000f;
        return true;
    }

    /** Package-private test hook to analyze synthetic 1920x1080 RGBA buffers without native HAL. */
    synchronized void analyzeFrameForTest(
            byte[] buf,
            FrameMetrics out,
            boolean letterboxDetect,
            int subtitleMaskPct,
            boolean exactBlack,
            int excludeTopPx,
            boolean isHdr,
            int measuredPeakNits
    ) {
        if (buf == null || buf.length < FRAME_BYTES) {
            throw new IllegalArgumentException("Expected 1920x1080 RGBA buffer");
        }
        analyzeFrame(buf, out, letterboxDetect, subtitleMaskPct, exactBlack, excludeTopPx, isHdr, measuredPeakNits);
    }

    private void analyzeFrame(
            byte[] buf,
            FrameMetrics out,
            boolean letterboxDetect,
            int subtitleMaskPct,
            boolean exactBlack,
            int excludeTopPx,
            boolean isHdr,
            int measuredPeakNits
    ) {
        int topSkipPx = Math.max(0, Math.min(120, excludeTopPx));
        int topSkipGridRows = (topSkipPx + 14) / 15;
        int gridMaxRgb = 0;
        Arrays.fill(colMaxLuma, 0);
        Arrays.fill(colLitCount, 0);

        for (int row = 0; row < GRID_ROWS; row++) {
            int y = row * 15 + 7;
            int rowBase = y * FRAME_W;
            int rMax = 0;
            int rLit = 0;
            int rOuterMax = 0;
            int gridRowBase = row * GRID_COLS;
            boolean inExcludedHud = row < topSkipGridRows;
            for (int col = 0; col < GRID_COLS; col++) {
                int x = col * 15 + 7;
                int off = (rowBase + x) << 2;
                int r = buf[off] & 0xFF;
                int g = buf[off + 1] & 0xFF;
                int b = buf[off + 2] & 0xFF;
                // BT.2020 luma coefficients for HDR10 (0.2627, 0.6780, 0.0593); BT.709 for SDR
                int luma = isHdr
                        ? ((67 * r + 174 * g + 15 * b) >> 8)
                        : ((54 * r + 183 * g + 19 * b) >> 8);
                int gIdx = gridRowBase + col;
                curGrid[gIdx] = luma;
                curGridRgb[gIdx] = (r << 16) | (g << 8) | b;
                if (!inExcludedHud) {
                    if (luma > rMax) rMax = luma;
                    if (luma > 20) rLit++;
                    if ((col < 26 || col >= GRID_COLS - 26) && luma > rOuterMax) rOuterMax = luma;
                    if (luma > colMaxLuma[col]) colMaxLuma[col] = luma;
                    if (luma > 20) colLitCount[col]++;
                    int pxMax = r > g ? (r > b ? r : b) : (g > b ? g : b);
                    if (pxMax > gridMaxRgb) gridMaxRgb = pxMax;
                }
            }
            rowMaxLuma[row] = rMax;
            rowLitCount[row] = rLit;
            rowOuterMaxLuma[row] = rOuterMax;
        }

        int topCrop = topSkipGridRows;
        int bottomCrop = 0;
        int leftCrop = 0;
        int rightCrop = 0;
        if (letterboxDetect) {
            int maxBarRows = 13;
            int detected = 0;
            // Start from i = 0 so symmetric bottom rows are always verified even when top HUD skips rows.
            for (int i = 0; i < maxBarRows; i++) {
                boolean topBlack = (i < topSkipGridRows)
                        || rowMaxLuma[i] <= 18
                        || (rowOuterMaxLuma[i] <= 18 && rowLitCount[i] <= 28);
                int bi = GRID_ROWS - 1 - i;
                boolean botBlack = rowMaxLuma[bi] <= 18
                        || (rowOuterMaxLuma[bi] <= 18 && rowLitCount[bi] <= 28);
                if (topBlack && botBlack) {
                    detected = i + 1;
                } else {
                    break;
                }
            }
            // Allow releasing bars even on dark 16:9 frames; require active brightness to latch deeper bars.
            boolean releasing = detected < stableLetterboxRows;
            if (releasing || gridMaxRgb > 28) {
                if (detected == letterboxCandidateRows) {
                    if (letterboxCandidateCount < 8) letterboxCandidateCount++;
                    int requiredFrames = releasing ? 3 : 5;
                    if (letterboxCandidateCount >= requiredFrames) {
                        stableLetterboxRows = detected;
                    }
                } else {
                    letterboxCandidateRows = detected;
                    letterboxCandidateCount = 1;
                }
            }
            topCrop = Math.max(topSkipGridRows, stableLetterboxRows);
            bottomCrop = stableLetterboxRows;

            int maxSideCols = 22;
            int detectedCols = 0;
            for (int i = 0; i < maxSideCols; i++) {
                int ri = GRID_COLS - 1 - i;
                boolean leftBlack = colMaxLuma[i] <= 18 || colLitCount[i] <= 2;
                boolean rightBlack = colMaxLuma[ri] <= 18 || colLitCount[ri] <= 2;
                if (leftBlack && rightBlack) {
                    detectedCols = i + 1;
                } else {
                    break;
                }
            }
            boolean releasingCol = detectedCols < stablePillarboxCols;
            if (releasingCol || gridMaxRgb > 28) {
                if (detectedCols == pillarboxCandidateCols) {
                    if (pillarboxCandidateCount < 8) pillarboxCandidateCount++;
                    int requiredFrames = releasingCol ? 3 : 5;
                    if (pillarboxCandidateCount >= requiredFrames) {
                        stablePillarboxCols = detectedCols;
                    }
                } else {
                    pillarboxCandidateCols = detectedCols;
                    pillarboxCandidateCount = 1;
                }
            }
            leftCrop = stablePillarboxCols;
            rightCrop = stablePillarboxCols;
        } else {
            stableLetterboxRows = 0;
            stablePillarboxCols = 0;
        }

        int colStart = leftCrop;
        int colEnd = Math.max(colStart + 16, GRID_COLS - rightCrop);
        int subRows = (GRID_ROWS * subtitleMaskPct) / 100;
        int eblStartRow = topCrop;
        int eblEndRow = Math.max(eblStartRow + 4, GRID_ROWS - Math.max(bottomCrop, subRows));
        // On 16:9 full-frame content with broad lit imagery (>24% of bottom band > luma 48, vs <12% for
        // sparse subtitle text), unmask the bottom band with hysteresis (<18% to re-mask) so bright
        // ground/horizons are not clipped and borderline scenes never chatter.
        if (bottomCrop == 0 && subRows > 0 && eblEndRow < GRID_ROWS) {
            int bandRows = GRID_ROWS - eblEndRow;
            int bandTotal = bandRows * (colEnd - colStart);
            int bandLit = 0;
            for (int row = eblEndRow; row < GRID_ROWS; row++) {
                int base = row * GRID_COLS;
                for (int col = colStart; col < colEnd; col++) {
                    if (curGrid[base + col] > 48) bandLit++;
                }
            }
            if (bandTotal > 0) {
                int threshold = bottomBandUnmasked ? 18 : 24;
                bottomBandUnmasked = (bandLit * 100) > (bandTotal * threshold);
                if (bottomBandUnmasked) eblEndRow = GRID_ROWS;
            }
        } else {
            bottomBandUnmasked = false;
        }

        Arrays.fill(hist256, 0);
        Arrays.fill(histPeakRgb256, 0);
        Arrays.fill(wfCounts, 0);
        Arrays.fill(wfColMaxRgb, 0);
        long lumaSum = 0;
        int nearBlackDetailCount = 0;
        int sampleCount = 0;

        for (int row = eblStartRow; row < eblEndRow; row++) {
            int base = row * GRID_COLS;
            for (int col = colStart; col < colEnd; col++) {
                int idx = base + col;
                int y = curGrid[idx];
                int rgb = curGridRgb[idx];
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                lumaSum += y;
                hist256[y]++;
                int pxMax = r > g ? (r > b ? r : b) : (g > b ? g : b);
                histPeakRgb256[pxMax]++;
                int wfCol = col >> 1;
                wfCounts[(wfCol << 5) | (y >> 3)]++;
                if (pxMax > wfColMaxRgb[wfCol]) wfColMaxRgb[wfCol] = pxMax;
                if (y >= 18 && y <= 56) nearBlackDetailCount++;
                sampleCount++;
            }
        }

        if (sampleCount > 0) {
            out.meanLumaPct = (lumaSum * 100.0) / (sampleCount * 255.0);
            out.nearBlackDetailFrac = (double) nearBlackDetailCount / sampleCount;

            int t90 = Math.max(1, (int) (sampleCount * 0.90));
            int t95 = Math.max(1, (int) (sampleCount * 0.95));
            int t995 = Math.max(1, (int) (sampleCount * 0.995));
            int accum = 0;
            double linSum = 0.0;
            double peakNits = Math.max(15.0, (double) measuredPeakNits);
            int p90 = -1, p95 = -1, p995 = -1;
            for (int i = 0; i < 256; i++) {
                int c = hist256[i];
                if (c == 0) continue;
                double linPct = isHdr
                        ? Math.min(100.0, (LUT_LINEAR_PQ_NITS[i] / peakNits) * 100.0)
                        : LUT_LINEAR_PCT[i];
                linSum += c * linPct;
                accum += c;
                if (p90 < 0 && accum >= t90) p90 = i;
                if (p95 < 0 && accum >= t95) p95 = i;
                if (p995 < 0 && accum >= t995) p995 = i;
            }
            if (p90 < 0) p90 = 0;
            if (p95 < 0) p95 = p90;
            if (p995 < 0) p995 = p95;

            int peakAccum = 0;
            int p95Peak = -1, p995Peak = -1;
            for (int i = 0; i < 256; i++) {
                int c = histPeakRgb256[i];
                if (c == 0) continue;
                peakAccum += c;
                if (p95Peak < 0 && peakAccum >= t95) p95Peak = i;
                if (p995Peak < 0 && peakAccum >= t995) p995Peak = i;
            }
            if (p95Peak < 0) p95Peak = p95;
            if (p995Peak < 0) p995Peak = p995;

            for (int bIdx = 0; bIdx < FrameMetrics.HIST_BINS; bIdx++) {
                int i0 = bIdx << 2;
                int ySum = hist256[i0] + hist256[i0 + 1] + hist256[i0 + 2] + hist256[i0 + 3];
                int pSum = histPeakRgb256[i0] + histPeakRgb256[i0 + 1]
                        + histPeakRgb256[i0 + 2] + histPeakRgb256[i0 + 3];
                out.lumaHist64[bIdx] = (int) Math.round((ySum * 1000.0) / sampleCount);
                out.peakRgbHist64[bIdx] = (int) Math.round((pSum * 1000.0) / sampleCount);
            }

            int colSamples = Math.max(1, (eblEndRow - eblStartRow) * 2);
            int wfTotal = FrameMetrics.WF_COLS * FrameMetrics.WF_BINS;
            for (int wIdx = 0; wIdx < wfTotal; wIdx++) {
                int wc = wfCounts[wIdx];
                if (wc == 0) {
                    out.wfDensity[wIdx] = 0;
                } else {
                    int q = (int) Math.ceil(15.0 * Math.sqrt(Math.min(1.0, (wc * 3.0) / colSamples)));
                    out.wfDensity[wIdx] = (byte) Math.max(1, Math.min(15, q));
                }
            }
            System.arraycopy(wfColMaxRgb, 0, out.wfPeakRgb64, 0, FrameMetrics.WF_COLS);

            out.linearAplPct = linSum / sampleCount;
            out.p90LumaPct = (p90 * 100.0) / 255.0;
            out.p95LumaPct = (p95 * 100.0) / 255.0;
            out.p995LumaPct = (p995 * 100.0) / 255.0;
            out.p95PeakRgbPct = (p95Peak * 100.0) / 255.0;
            out.p995PeakRgbPct = (p995Peak * 100.0) / 255.0;
            out.spatialHash = computeSpatialHash(curGrid, eblStartRow, eblEndRow, colStart, colEnd);
            findHighlights(peaks, readPeaks(buf, eblStartRow, eblEndRow, colStart, colEnd), out);
        } else {
            out.reset();
        }
        out.letterboxTopRows = topCrop;
        out.letterboxBottomRows = bottomCrop;
        out.pillarboxLeftCols = leftCrop;
        out.pillarboxRightCols = rightCrop;

        out.maxRgb = exactBlack && gridMaxRgb <= BlackPicture.BLACK ? brightestPixel(buf) : gridMaxRgb;
    }

    /**
     * 64-bit tone-map-invariant spatial structure hash over the active picture (excluding letterbox and subtitles).
     * Divides the active area into an 8x6 block grid and encodes 42 horizontal + 22 vertical neighbor comparisons,
     * so any monotonic tone curve (madVR Envy HDR->SDR DTM, 3D LUT, gamma) leaves the signature intact.
     */
    static long computeSpatialHash(int[] grid, int rowStart, int rowEnd, int colStart, int colEnd) {
        int rows = Math.max(1, rowEnd - rowStart);
        int cols = Math.max(1, colEnd - colStart);
        double[] blk = new double[48];
        for (int br = 0; br < 6; br++) {
            int r0 = rowStart + (br * rows) / 6;
            int r1 = Math.max(r0 + 1, rowStart + ((br + 1) * rows) / 6);
            if (r1 > rowEnd) r1 = rowEnd;
            for (int bc = 0; bc < 8; bc++) {
                int c0 = colStart + (bc * cols) / 8;
                int c1 = Math.max(c0 + 1, colStart + ((bc + 1) * cols) / 8);
                if (c1 > colEnd) c1 = colEnd;
                long sum = 0;
                int cnt = 0;
                for (int r = r0; r < r1; r++) {
                    int base = r * GRID_COLS;
                    for (int c = c0; c < c1; c++) {
                        sum += grid[base + c];
                        cnt++;
                    }
                }
                blk[br * 8 + bc] = cnt > 0 ? (double) sum / cnt : 0.0;
            }
        }
        long bits = 0L;
        int bit = 0;
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 7; c++) {
                if (blk[r * 8 + c] > blk[r * 8 + c + 1]) bits |= (1L << bit);
                bit++;
            }
        }
        for (int r = 0; r < 5 && bit < 64; r++) {
            for (int c = 0; c < 8 && bit < 64; c += (r < 3 ? 2 : 1)) {
                if (blk[r * 8 + c] > blk[(r + 1) * 8 + c]) bits |= (1L << bit);
                bit++;
            }
        }
        return bits;
    }

    /**
     * How much light is missing if everything brighter than a code ends there, and the code above which a picture may
     * lose light: HIGHLIGHTS of the light of a white screen. This counts light and not pixels, so a growing lamp raises
     * it bit by bit. A percentile would jump from the darkest to the full laser within one pixel.
     */
    private static void findHighlights(int[] peaks, int count, FrameMetrics out) {
        double missing = 0.0, upTo = 0.0;
        int brighter = 0;
        out.missingAbove[255] = 0.0;
        for (int code = 254; code >= 0; code--) {
            brighter += peaks[code + 1];
            double more = brighter * (LIGHT[code + 1] - LIGHT[code]) / count;
            if (missing <= HIGHLIGHTS && missing + more > HIGHLIGHTS) upTo = code + 1 - (HIGHLIGHTS - missing) / more;
            missing += more;
            out.missingAbove[code] = missing;
        }
        if (missing > 0.0) for (int code = 0; code < 255; code++) out.missingAbove[code] /= missing;
        out.exactUpToPct = upTo * 100.0 / 255.0;
    }

    /**
     * The brightest colour of every 8th pixel in every row. The start shifts so that thin lines and small text are hit
     * about as often wherever they lie (6 and 5 came out best of all pairs). Otherwise the light would move with them.
     */
    private int readPeaks(byte[] buf, int startRow, int endRow, int startCol, int endCol) {
        Arrays.fill(peaks, 0);
        int count = 0;
        for (int y = startRow * 15; y < endRow * 15; y++) {
            int row = y * FRAME_W;
            for (int x = startCol * 15 + (6 * y + 5 * (y >> 3) & 7); x < endCol * 15; x += 8, count++) {
                int i = row + x << 2;
                peaks[Math.max(buf[i] & 0xFF, Math.max(buf[i + 1] & 0xFF, buf[i + 2] & 0xFF))]++;
            }
        }
        return count;
    }

    /** Looks at every pixel, because a star falls between the samples. Stops at the first row that is not black. */
    private static int brightestPixel(byte[] buf) {
        int max = 0;
        for (int row = 0; row < FRAME_H && max <= BlackPicture.BLACK; row++) {
            for (int i = row * FRAME_W * 4, end = i + FRAME_W * 4; i < end; i += 4) {
                max = Math.max(max, Math.max(buf[i] & 0xFF, Math.max(buf[i + 1] & 0xFF, buf[i + 2] & 0xFF)));
            }
        }
        return max;
    }

    @Override
    public synchronized void close() {
        closeQuietly();
    }

    public synchronized void closeQuietly() {
        Object inst = vssInstance;
        Method disc = mDisconnectEx;
        vssInstance = null;
        mSetTrigger = null;
        mGetFrameBuffer = null;
        mDisconnectEx = null;
        opened = false;
        if (inst != null && disc != null) {
            try { disc.invoke(inst, MON_OUT); } catch (Throwable ignored) {}
        }
    }

    private static void clearOwnVssHalSlot(ClassLoader cl, int targetSlot) {
        if (targetSlot < 0 || targetSlot >= 8) return;
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            Method getSvc = smCls.getMethod("getService", String.class);
            Object binder = getSvc.invoke(null, "vendor.mediatek.tv.mtkvsscapture.IMtkVssCapture/default");
            if (binder == null) return;
            Class<?> stubCls = Class.forName("vendor.mediatek.tv.mtkvsscapture.IMtkVssCapture$Stub", true, cl);
            Class<?> iBinderCls = Class.forName("android.os.IBinder");
            Object svc = stubCls.getMethod("asInterface", iBinderCls).invoke(null, binder);
            if (svc == null) return;
            Method mStop = svc.getClass().getMethod("stopCapture", int.class);
            Method mUnreg = svc.getClass().getMethod("unregisterCallback", int.class);
            Method mClear = svc.getClass().getMethod("clear", int.class);
            try { mStop.invoke(svc, targetSlot); } catch (Throwable ignored) {}
            try { mUnreg.invoke(svc, targetSlot); } catch (Throwable ignored) {}
            try { mClear.invoke(svc, targetSlot); } catch (Throwable ignored) {}
            Log.i(TAG, "Cleared stale IMtkVssCapture HAL slot " + targetSlot);
        } catch (Throwable t) {
            Log.w(TAG, "Stale HAL slot cleanup skipped: " + t.getMessage());
        }
    }

    private static void invokeIntChecked(Object target, String name, Class<?>[] types, Object[] args)
            throws Exception {
        Method m = target.getClass().getMethod(name, types);
        Object res = m.invoke(target, args);
        int code = (res instanceof Number) ? ((Number) res).intValue() : -1;
        if (code != 0) {
            throw new IOException(name + " returned error code " + code);
        }
    }

    private static synchronized ClassLoader getOrCreateClassLoader(Context ctx, File nativeDir)
            throws IOException {
        if (sVssClassLoader != null) return sVssClassLoader;
        String foundJar = null;
        for (String p : CANDIDATE_JARS) {
            File f = new File(p);
            if (f.isFile() && f.canRead()) {
                foundJar = p;
                break;
            }
        }
        if (foundJar == null) {
            throw new IOException("com.mediatek.VSSCapture.jar not found in /vendor/framework");
        }
        sLoadedJarPath = foundJar;
        sVssClassLoader = new PathClassLoader(foundJar, nativeDir.getAbsolutePath(), ctx.getClassLoader());
        return sVssClassLoader;
    }

    private static final String[] CORE_PUBLIC_LIBS = {
            "libc.so", "libm.so", "libdl.so", "liblog.so", "libbinder_ndk.so",
            "libz.so", "libnativewindow.so", "libsync.so", "libandroid.so",
            "libGLESv1_CM.so", "libGLESv2.so", "libGLESv3.so", "libEGL.so",
            "libvulkan.so", "libmediandk.so", "libnativehelper.so", "libstdc++.so",
            "libicu.so", "libicuuc.so", "libicui18n.so", "libaaudio.so",
            "libamidi.so", "libcamera2ndk.so", "libjnigraphics.so", "libneuralnetworks.so",
            "libOpenMAXAL.so", "libOpenSLES.so", "libRS.so", "libwebviewchromium_plat_support.so"
    };

    static Set<String> loadPublicLibraries() {
        Set<String> pub = new HashSet<>(Arrays.asList(CORE_PUBLIC_LIBS));
        File pubFile = new File("/system/etc/public.libraries.txt");
        if (pubFile.isFile() && pubFile.canRead()) {
            try (BufferedReader br = new BufferedReader(new FileReader(pubFile))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    int sp = line.indexOf(' ');
                    if (sp > 0) line = line.substring(0, sp).trim();
                    if (line.endsWith(".so")) pub.add(line);
                }
            } catch (IOException ignored) {}
        }
        return pub;
    }

    private static List<String> buildSearchDirs(boolean is64, boolean preferVendor) {
        String libSub = is64 ? "lib64" : "lib";
        List<String> apexDirs = new ArrayList<>();
        File apexRoot = new File("/apex");
        File[] apexEntries = apexRoot.listFiles();
        if (apexEntries != null) {
            Arrays.sort(apexEntries);
            for (File e : apexEntries) {
                if (e.isDirectory() && e.getName().startsWith("com.android.vndk.") && !e.getName().contains("@")) {
                    File sub = new File(e, libSub);
                    if (sub.isDirectory()) apexDirs.add(sub.getAbsolutePath());
                }
            }
        }
        String bionicDir = "/apex/com.android.runtime/" + libSub + "/bionic";
        List<String> dirs = new ArrayList<>();
        if (preferVendor) {
            dirs.add("/vendor/" + libSub);
            dirs.add("/odm/" + libSub);
            dirs.add("/system_ext/" + libSub);
            dirs.add("/system/" + libSub);
            dirs.addAll(apexDirs);
            dirs.add(bionicDir);
        } else {
            dirs.add("/system/" + libSub);
            dirs.addAll(apexDirs);
            dirs.add(bionicDir);
            dirs.add("/system_ext/" + libSub);
            dirs.add("/vendor/" + libSub);
            dirs.add("/odm/" + libSub);
        }
        return dirs;
    }

    private static boolean isVendorLibraryName(String libName) {
        return "libvsscapture.so".equals(libName)
                || libName.startsWith("libmtk")
                || libName.startsWith("vendor.");
    }

    private static File findReadableLib(String libName, boolean is64) {
        for (String dir : buildSearchDirs(is64, isVendorLibraryName(libName))) {
            File cand = new File(dir, libName);
            if (cand.isFile() && cand.canRead()) return cand;
        }
        return null;
    }

    private static void copyLibIfNeeded(File src, File dir, byte[] copyBuf) throws IOException {
        File dst = new File(dir, src.getName());
        if (dst.isFile() && dst.length() == src.length()) return;
        File tmp = new File(dir, src.getName() + ".tmp");
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(tmp)) {
            int n;
            while ((n = fis.read(copyBuf)) != -1) fos.write(copyBuf, 0, n);
        }
        tmp.setReadOnly();
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) throw new IOException("Failed to stage " + src.getName());
    }

    /** Minimal pure-Java ELF32/ELF64 little-endian DT_NEEDED parser. Returns empty list on non-ELF/error. */
    static List<String> parseElfNeeded(File elfFile) {
        if (elfFile == null || !elfFile.isFile() || !elfFile.canRead()) return Collections.emptyList();
        try (RandomAccessFile raf = new RandomAccessFile(elfFile, "r")) {
            long fileLen = raf.length();
            if (fileLen < 64) return Collections.emptyList();
            byte[] eh = new byte[64];
            raf.readFully(eh);
            if (eh[0] != 0x7F || eh[1] != 'E' || eh[2] != 'L' || eh[3] != 'F') return Collections.emptyList();
            int elfClass = eh[4] & 0xFF; // 1 = ELF32, 2 = ELF64
            int dataEnc = eh[5] & 0xFF;  // 1 = little-endian
            if (dataEnc != 1 || (elfClass != 1 && elfClass != 2)) return Collections.emptyList();

            boolean is64 = (elfClass == 2);
            long ePhoff = is64 ? readU64Le(eh, 32) : readU32Le(eh, 28);
            int ePhentsize = readU16Le(eh, is64 ? 54 : 42);
            int ePhnum = readU16Le(eh, is64 ? 56 : 44);
            if (ePhoff <= 0 || ePhentsize < (is64 ? 56 : 32) || ePhnum <= 0 || ePhnum > 256) {
                return Collections.emptyList();
            }

            List<long[]> loads = new ArrayList<>(); // [vaddr, memsz, offset, filesz]
            long dynOffset = -1, dynSize = 0;
            byte[] ph = new byte[ePhentsize];
            for (int i = 0; i < ePhnum; i++) {
                long pos = ePhoff + (long) i * ePhentsize;
                if (pos + ePhentsize > fileLen) break;
                raf.seek(pos);
                raf.readFully(ph);
                long pType = readU32Le(ph, 0);
                long pOff, pVaddr, pFilesz, pMemsz;
                if (is64) {
                    pOff = readU64Le(ph, 8);
                    pVaddr = readU64Le(ph, 16);
                    pFilesz = readU64Le(ph, 32);
                    pMemsz = readU64Le(ph, 40);
                } else {
                    pOff = readU32Le(ph, 4);
                    pVaddr = readU32Le(ph, 8);
                    pFilesz = readU32Le(ph, 16);
                    pMemsz = readU32Le(ph, 20);
                }
                if (pType == 1) { // PT_LOAD
                    loads.add(new long[]{pVaddr, pMemsz, pOff, pFilesz});
                } else if (pType == 2) { // PT_DYNAMIC
                    dynOffset = pOff;
                    dynSize = pFilesz;
                }
            }
            if (dynOffset < 0 || dynSize <= 0 || dynOffset + dynSize > fileLen) {
                return Collections.emptyList();
            }

            int entSize = is64 ? 16 : 8;
            int count = (int) Math.min(4096, dynSize / entSize);
            long strTabVaddr = -1;
            long strSz = 0;
            List<Long> neededOffs = new ArrayList<>();
            byte[] dyn = new byte[count * entSize];
            raf.seek(dynOffset);
            raf.readFully(dyn);
            for (int i = 0; i < count; i++) {
                int base = i * entSize;
                long tag = is64 ? readU64Le(dyn, base) : readU32Le(dyn, base);
                long val = is64 ? readU64Le(dyn, base + 8) : readU32Le(dyn, base + 4);
                if (tag == 0) break; // DT_NULL
                else if (tag == 1) neededOffs.add(val); // DT_NEEDED
                else if (tag == 5) strTabVaddr = val;  // DT_STRTAB
                else if (tag == 10) strSz = val;       // DT_STRSZ
            }
            if (neededOffs.isEmpty() || strTabVaddr < 0) return Collections.emptyList();

            long strFileOff = -1;
            for (long[] seg : loads) {
                if (strTabVaddr >= seg[0] && strTabVaddr < seg[0] + Math.max(seg[1], seg[3])) {
                    strFileOff = seg[2] + (strTabVaddr - seg[0]);
                    break;
                }
            }
            if (strFileOff < 0 || strFileOff >= fileLen) return Collections.emptyList();
            int readLen = (int) Math.min(fileLen - strFileOff, (strSz > 0 && strSz <= 1024 * 1024) ? strSz : 65536);
            byte[] strTab = new byte[readLen];
            raf.seek(strFileOff);
            raf.readFully(strTab);

            List<String> needed = new ArrayList<>();
            for (long offLong : neededOffs) {
                int off = (int) offLong;
                if (off < 0 || off >= strTab.length) continue;
                int end = off;
                while (end < strTab.length && strTab[end] != 0) end++;
                if (end > off) {
                    String name = new String(strTab, off, end - off, StandardCharsets.US_ASCII);
                    if (!name.isEmpty()) needed.add(name);
                }
            }
            return needed;
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
    }

    private static int readU16Le(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static long readU32Le(byte[] b, int o) {
        return (b[o] & 0xFFL)
                | ((b[o + 1] & 0xFFL) << 8)
                | ((b[o + 2] & 0xFFL) << 16)
                | ((b[o + 3] & 0xFFL) << 24);
    }

    private static long readU64Le(byte[] b, int o) {
        return readU32Le(b, o) | (readU32Le(b, o + 4) << 32);
    }

    private static File stageNativeLibs(Context ctx) throws IOException {
        boolean is64 = Process.is64Bit();
        String buildId = Build.FINGERPRINT + ":" + Build.TIME;
        String dirName = "vss-native-" + Integer.toHexString(buildId.hashCode())
                + (is64 ? "-64" : "-32");
        File cacheRoot = ctx.getCodeCacheDir();
        File dir = new File(cacheRoot, dirName);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create codeCache dir: " + dir);
        }
        File[] siblings = cacheRoot.listFiles();
        if (siblings != null) {
            for (File sib : siblings) {
                if (sib.isDirectory() && sib.getName().startsWith("vss-native-")
                        && !sib.getName().equals(dirName)) {
                    File[] oldFiles = sib.listFiles();
                    if (oldFiles != null) {
                        for (File of : oldFiles) of.delete();
                    }
                    sib.delete();
                }
            }
        }

        File primary = findReadableLib("libvsscapture.so", is64);
        if (primary == null) {
            throw new IOException("libvsscapture.so missing or unreadable");
        }

        Set<String> publicLibs = loadPublicLibraries();
        byte[] copyBuf = new byte[65536];
        List<String> rootDeps = parseElfNeeded(primary);
        if (rootDeps.isEmpty()) {
            // Fallback to known MT5877 list if ELF parsing fails unexpectedly
            for (String libName : NATIVE_LIB_NAMES) {
                File src = findReadableLib(libName, is64);
                if (src != null) copyLibIfNeeded(src, dir, copyBuf);
            }
            return dir;
        }

        Set<String> visited = new HashSet<>();
        ArrayDeque<String[]> queue = new ArrayDeque<>(); // [libName, parentName]
        copyLibIfNeeded(primary, dir, copyBuf);
        visited.add("libvsscapture.so");
        for (String dep : rootDeps) {
            if (!publicLibs.contains(dep) && visited.add(dep)) {
                queue.add(new String[]{dep, "libvsscapture.so"});
            }
        }

        while (!queue.isEmpty()) {
            String[] item = queue.poll();
            String libName = item[0];
            String parent = item[1];
            File src = findReadableLib(libName, is64);
            if (src == null) {
                throw new IOException("Missing/unreadable native dependency: " + libName + " (needed by " + parent + ")");
            }
            copyLibIfNeeded(src, dir, copyBuf);
            for (String dep : parseElfNeeded(src)) {
                if (!publicLibs.contains(dep) && visited.add(dep)) {
                    queue.add(new String[]{dep, libName});
                }
            }
        }
        Log.i(TAG, String.format(Locale.US, "Staged %d VSS native libs (%s) in %s",
                visited.size(), is64 ? "64-bit" : "32-bit", dir.getName()));
        return dir;
    }

    private static String describeThrowable(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String msg = root.getMessage();
        return root.getClass().getSimpleName() + (msg != null ? (": " + msg) : "");
    }
}
