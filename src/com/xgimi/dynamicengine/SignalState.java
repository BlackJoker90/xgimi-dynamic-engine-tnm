package com.xgimi.dynamicengine;

/**
 * SDR/HDR signal tracking that ignores failed or one-off reads, plus the rule for choosing
 * the laser ceiling. Pure Java so it can be unit tested.
 */
final class SignalState {
    static final int UNKNOWN = -1;
    static final int SDR = 0;
    static final int HDR = 1;

    private static final int CONFIRM_READS = 2;
    private static final int MAX_UNKNOWN_READS = 6;

    private boolean hdr;
    private int differingReads;
    private int unknownReads;

    SignalState(boolean initialHdr) {
        hdr = initialHdr;
    }

    /** True while a possible switch is waiting for its confirming read. */
    boolean isPending() {
        return differingReads > 0;
    }

    /** Feeds one read and returns the confirmed state. A persistent read failure falls back to SDR. */
    boolean update(int reading) {
        if (reading == UNKNOWN) {
            if (++unknownReads < MAX_UNKNOWN_READS) return hdr;
            reading = SDR;
        } else {
            unknownReads = 0;
        }
        if ((reading == HDR) == hdr) {
            differingReads = 0;
        } else if (++differingReads >= CONFIRM_READS) {
            hdr = !hdr;
            differingReads = 0;
        }
        return hdr;
    }

    /**
     * The laser ceiling. The brightness slider is authoritative. The level read back is about 1.15x
     * the applied level, so it only counts when there is no slider step and the engine has not
     * written a level yet.
     *
     * @param info {current level, max level, slider step 1..10} or null if unreadable
     */
    static int ceiling(int[] info, int maxLaser, int prevCeiling, boolean engineWrote) {
        if (info != null) {
            if (info[2] >= 1 && info[2] <= 10) return Math.min(maxLaser, info[2] * 100);
            if (!engineWrote && info[0] >= 100) return Math.min(maxLaser, info[0]);
        }
        return Math.min(maxLaser, prevCeiling);
    }
}
