package com.xgimi.dynamicengine;

/**
 * When the picture may be asked for again after it was refused: at once, then after 2 s, 4 s, 8 s and so on. Every
 * attempt opens the projector's capture anew, so a source that never allows it must not be asked all evening.
 */
final class CaptureRetry {
    static final long FIRST_MS = 2_000L;
    static final long LONGEST_MS = 600_000L;
    /** A capture that breaks off sooner than this counts as one more refusal. */
    static final long STEADY_MS = 10_000L;

    private long pauseMs = FIRST_MS;
    private long lastMs;
    private long nextMs = Long.MIN_VALUE;

    boolean due(long nowMs) { return nowMs >= nextMs; }

    void attempt(long nowMs) {
        lastMs = nowMs;
        nextMs = nowMs + pauseMs;
        pauseMs = Math.min(LONGEST_MS, pauseMs * 2);
    }

    void captured(long nowMs) {
        if (nowMs - lastMs >= STEADY_MS) pauseMs = FIRST_MS;
    }
}
