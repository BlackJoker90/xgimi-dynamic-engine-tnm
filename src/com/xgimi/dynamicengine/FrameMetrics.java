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

    public boolean valid;

    // Core scene statistics (0..100%)
    public double meanLumaPct;
    public double linearAplPct;         // Gamma 2.2 linearized optical APL (0..100%)
    public double medianLumaPct;
    public double p90LumaPct;
    public double p95LumaPct;
    public double p995LumaPct;          // Specular peak (99.5th percentile)
    public double p95PeakRgbPct;        // 95th percentile of max(R,G,B)
    public double p995PeakRgbPct;       // 99.5th percentile of max(R,G,B)
    public double exactUpToPct;         // Up to here a picture must stay exact, see VssLumaCapture.exactUpTo
    public final int[] lumaHist64 = new int[HIST_BINS];     // Per-mille 0..1000
    public final int[] peakRgbHist64 = new int[HIST_BINS];  // Per-mille 0..1000
    public final byte[] wfDensity = new byte[WF_COLS * WF_BINS]; // Column-major [col*32+bin], 0..15
    public final int[] wfPeakRgb64 = new int[WF_COLS];           // 0..255 max(R,G,B) per column
    public double nearBlackDetailFrac;  // Fraction in shadow-detail band (18..56)

    // Shot-boundary detection metrics
    public double cutColorHistDist;
    public double cutSpatialDist;
    public double cutChangedBlockFrac;
    public double cutCombinedScore;
    public double cutAdaptiveRatio;
    public boolean shotCutDetected;
    public boolean flashReturnDetected;

    // Unmasked full-frame FFTB metrics
    public int maxRgb;

    // Detected letterbox bars (rows in 72-row grid) and pillarbox bars (cols in 128-col grid)
    public int letterboxTopRows;
    public int letterboxBottomRows;
    public int pillarboxLeftCols;
    public int pillarboxRightCols;

    // Timing telemetry
    public long timestampMs;
    public float captureMs;
    public float analyzeMs;

    public void reset() {
        valid = false;
        meanLumaPct = 0.0;
        linearAplPct = 0.0;
        medianLumaPct = 0.0;
        p90LumaPct = 0.0;
        p95LumaPct = 0.0;
        p995LumaPct = 0.0;
        p95PeakRgbPct = 0.0;
        p995PeakRgbPct = 0.0;
        exactUpToPct = 0.0;
        Arrays.fill(lumaHist64, 0);
        Arrays.fill(peakRgbHist64, 0);
        Arrays.fill(wfDensity, (byte) 0);
        Arrays.fill(wfPeakRgb64, 0);
        nearBlackDetailFrac = 0.0;
        cutColorHistDist = 0.0;
        cutSpatialDist = 0.0;
        cutChangedBlockFrac = 0.0;
        cutCombinedScore = 0.0;
        cutAdaptiveRatio = 0.0;
        shotCutDetected = false;
        flashReturnDetected = false;
        maxRgb = 0;
        letterboxTopRows = 0;
        letterboxBottomRows = 0;
        pillarboxLeftCols = 0;
        pillarboxRightCols = 0;
        captureMs = 0f;
        analyzeMs = 0f;
    }
}
