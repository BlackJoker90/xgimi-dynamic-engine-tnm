package com.xgimi.dynamicengine;

import java.util.Map;
import java.util.TreeMap;

/**
 * Remembers the projector's own native DBLE and HDR tone mapping before the engine changes them. The projector
 * stores both, so unlike laser and LUT they survive a restart and an uninstall. Every write goes through here;
 * an original is forgotten only once the projector reads back as it was. Pure Java.
 */
final class ProjectorOriginals {
    interface Hardware {
        int getPictureMode();
        boolean isPlayingHdr();
        int getDynamicBlackType();
        boolean setDynamicBlackType(int type);
        int getHdrDyToneStatus();
        boolean setHdrDyToneEnabled(boolean on);
    }

    /** Holds one text across restarts. Saving must be finished when save returns. */
    interface Store {
        String load();
        void save(String text);
    }

    private enum Part {
        DBLE("dble") {
            @Override int read(Hardware hw) {
                int type = hw.getDynamicBlackType();
                return type == XgimiHardwareBridge.DBLE_TYPE_PAUSE ? XgimiHardwareBridge.DBLE_TYPE_ON : type;
            }
            @Override boolean write(Hardware hw, int value) { return hw.setDynamicBlackType(value); }
        },
        TONE("tone") {
            @Override int read(Hardware hw) { return Math.min(1, hw.getHdrDyToneStatus()); }
            @Override boolean write(Hardware hw, int value) { return hw.setHdrDyToneEnabled(value > 0); }
        };

        final String id;

        Part(String id) { this.id = id; }

        /** The current value, or a negative number if it cannot be read. */
        abstract int read(Hardware hw);
        abstract boolean write(Hardware hw, int value);
    }

    private static final int READ_BACK_TRIES = 5;
    private static final long READ_BACK_GAP_MS = 60L;

    private final Store store;
    private final Map<String, Integer> originals = new TreeMap<>(); // "dble 3 SDR" -> value
    private boolean engineMayWrite;

    ProjectorOriginals(Store store) {
        this.store = store;
        for (String line : store.load().split("\n")) {
            int cut = line.lastIndexOf(' ');
            if (cut > 0) originals.put(line.substring(0, cut), Integer.parseInt(line.substring(cut + 1)));
        }
    }

    /** Called when the engine starts. Before that, and after giveBack, writes are refused. */
    synchronized void allowEngine() { engineMayWrite = true; }

    boolean setDble(Hardware hw, int type) { return change(Part.DBLE, hw, type); }

    boolean setTone(Hardware hw, boolean on) { return change(Part.TONE, hw, on ? 1 : 0); }

    private synchronized boolean change(Part part, Hardware hw, int value) {
        if (!engineMayWrite) return false;
        int current = part.read(hw);
        // Never change what could not be given back: the value and the picture mode it belongs to must be known
        if (current < 0 || hw.getPictureMode() < 0) return false;
        String key = key(part, hw);
        if (current != value && !originals.containsKey(key)) {
            originals.put(key, current);
            persist();
        }
        return part.write(hw, value);
    }

    /** Writes the originals of the active picture mode back and reports every part. Safe to repeat. */
    synchronized void giveBack(Hardware hw, RestoreReport report) {
        engineMayWrite = false;
        boolean modeKnown = hw.getPictureMode() >= 0;
        for (Part part : Part.values()) {
            if (!modeKnown && originals.keySet().stream().anyMatch(k -> k.startsWith(part.id + " "))) {
                report.add(part.id, RestoreReport.State.FAILED, "");
                continue;
            }
            String key = key(part, hw);
            Integer original = originals.get(key);
            if (original != null) {
                boolean same = isBack(part, hw, original);
                if (!same) {
                    part.write(hw, original);
                    for (int i = 0; i < READ_BACK_TRIES && !same; i++) {
                        same = isBack(part, hw, original);
                        if (!same) pause();
                    }
                }
                if (same) {
                    originals.remove(key);
                    persist();
                }
                report.add(part.id, same ? RestoreReport.State.OK : RestoreReport.State.FAILED,
                        original > 0 ? "on" : "off");
            }
            boolean elsewhere = false;
            String signal = hw.isPlayingHdr() ? "HDR" : "SDR";
            for (Map.Entry<String, Integer> other : originals.entrySet()) {
                String[] where = other.getKey().split(" "); // part, picture mode, signal
                if (!where[0].equals(part.id) || other.getKey().equals(key)) continue;
                elsewhere = true;
                report.add(part.id, RestoreReport.State.OTHER_MODE,
                        (where[2].equals(signal) ? where[1] : where[2]) + (other.getValue() > 0 ? " on" : " off"));
            }
            if (original == null && !elsewhere) report.add(part.id, RestoreReport.State.UNCHANGED, "");
        }
    }

    private static boolean isBack(Part part, Hardware hw, int original) {
        int now = part.read(hw);
        return now >= 0 && (now == original
                || part == Part.DBLE && isDbleOff(now) && isDbleOff(original));
    }

    private static boolean isDbleOff(int type) {
        return type == XgimiHardwareBridge.DBLE_TYPE_OFF || type == XgimiHardwareBridge.DBLE_TYPE_INSTANT_OFF;
    }

    private static String key(Part part, Hardware hw) {
        return part.id + " " + hw.getPictureMode() + " " + (hw.isPlayingHdr() ? "HDR" : "SDR");
    }

    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : originals.entrySet()) {
            sb.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        store.save(sb.toString());
    }

    private static void pause() {
        try {
            Thread.sleep(READ_BACK_GAP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
