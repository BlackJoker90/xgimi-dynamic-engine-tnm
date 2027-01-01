package com.xgimi.dynamicengine;

import java.util.Arrays;

/**
 * What one picture before the curves says: brightness, percentiles, how much it differs from the last one,
 * histograms for the page and its brightest pixel.
 */
public final class FrameMetrics {
    public static final int HIST_BINS = 64;
    public static final int WF_COLS = 64;
    public static final int WF_BINS = 32;


    // Core scene statistics (0..100%)
    public double meanLumaPct;
    public double linearAplPct;         // Gamma 2.2 linearized optical APL (0..100%)
    public double p90LumaPct;
    public double p95LumaPct;
    public double p995LumaPct;          // Specular peak (99.5th percentile)
    public double p95PeakRgbPct;        // 95th percentile of max(R,G,B)
    public double p995PeakRgbPct;       // 99.5th percentile of max(R,G,B)
    public double exactUpToPct;         // Up to here a picture must stay exact, see VssLumaCapture.findHighlights
    /** The share of the picture's light that is missing if everything brighter ends at this code. */
    public final double[] missingAbove = new double[256];
    public final int[] lumaHist64 = new int[HIST_BINS];     // Per-mille 0..1000
    public final int[] peakRgbHist64 = new int[HIST_BINS];  // Per-mille 0..1000
    public final byte[] wfDensity = new byte[WF_COLS * WF_BINS]; // Column-major [col*32+bin], 0..15
    public final int[] wfPeakRgb64 = new int[WF_COLS];           // 0..255 max(R,G,B) per column
    public double nearBlackDetailFrac;  // Fraction in shadow-detail band (18..56)

    // Unmasked full-frame FFTB metrics
    public int maxRgb;
    /** 64-bit tone-map-invariant spatial gradient hash of the active picture (for NAS film lookahead matching). */
    public long spatialHash;

    // Detected letterbox bars (rows in 72-row grid) and pillarbox bars (cols in 128-col grid)
    public int letterboxTopRows;
    public int letterboxBottomRows;
    public int pillarboxLeftCols;
    public int pillarboxRightCols;

    // Timing telemetry
    public float captureMs;
    public float analyzeMs;

    /** The same for a code in percent. */
    double missingAbove(double codePct) {
        double code = Math.max(0.0, Math.min(255.0, codePct * 2.55));
        int below = Math.min(254, (int) code);
        return missingAbove[below] + (code - below) * (missingAbove[below + 1] - missingAbove[below]);
    }

    public void reset() {
        meanLumaPct = 0.0;
        linearAplPct = 0.0;
        p90LumaPct = 0.0;
        p95LumaPct = 0.0;
        p995LumaPct = 0.0;
        p95PeakRgbPct = 0.0;
        p995PeakRgbPct = 0.0;
        exactUpToPct = 0.0;
        Arrays.fill(missingAbove, 0.0);
        Arrays.fill(lumaHist64, 0);
        Arrays.fill(peakRgbHist64, 0);
        Arrays.fill(wfDensity, (byte) 0);
        Arrays.fill(wfPeakRgb64, 0);
        nearBlackDetailFrac = 0.0;
        maxRgb = 0;
        spatialHash = 0L;
        letterboxTopRows = 0;
        letterboxBottomRows = 0;
        pillarboxLeftCols = 0;
        pillarboxRightCols = 0;
        captureMs = 0f;
        analyzeMs = 0f;
    }
}
