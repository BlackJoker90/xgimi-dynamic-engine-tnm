package com.xgimi.dynamicengine;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Remembers across restarts how the app was started and how it ended. The page and the start screen show it, because
 * nothing else on the projector says why the app disappeared.
 */
final class RunLog {
    private static final int MAX_LINES = 60;

    /** Own reason, next to Android's, for a run that ended without Android keeping a record of it. */
    static final int NOT_RECORDED = -1;

    /* What the app was doing, kept for the next start. */
    static final String UNUSED = "not in use";
    static final String ENGINE_OFF = "engine off";
    static final String OPENING = "On, opening the picture access";
    private static final String CRASHED = "crashed";

    /** One earlier run of the app and how Android says it ended. */
    static final class End {
        final long timeMs;
        final int reason;     // ApplicationExitInfo.REASON_
        final int status;     // the signal, for REASON_SIGNALED
        final int importance; // RunningAppProcessInfo.IMPORTANCE_ at that moment
        final String detail;

        End(long timeMs, int reason, int status, int importance, String detail) {
            this.timeMs = timeMs;
            this.reason = reason;
            this.status = status;
            this.importance = importance;
            this.detail = detail;
        }

        /** The app failed by itself, in contrast to being stopped from outside. */
        boolean isCrash() {
            switch (reason) {
                case ApplicationExitInfo.REASON_CRASH:
                case ApplicationExitInfo.REASON_CRASH_NATIVE:
                case ApplicationExitInfo.REASON_ANR:
                    return true;
                case ApplicationExitInfo.REASON_SIGNALED: // SIGILL, SIGABRT, SIGBUS, SIGFPE, SIGSEGV
                    return status == 4 || status == 6 || status == 7 || status == 8 || status == 11;
                default:
                    return false;
            }
        }

        /**
         * Not worth a word: the app was being updated, or it was not in use and Android cleared it away as usual. An
         * app in use that Android treats as unused is just what must be told.
         */
        boolean isRoutine(long updatedMs, boolean inUse) {
            return !isCrash() && (!inUse && importance >= RunningAppProcessInfo.IMPORTANCE_CACHED
                    || reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED
                    || Math.abs(timeMs - updatedMs) < 60_000L);
        }

        String sentence() {
            if (reason == ApplicationExitInfo.REASON_ANR) return "It stopped responding, so the projector closed it.";
            if (isCrash()) return "It crashed.";
            switch (reason) {
                case NOT_RECORDED:
                    return "It was gone all at once, and the projector did not record why.";
                case ApplicationExitInfo.REASON_LOW_MEMORY:
                    return "The projector needed the memory and closed it.";
                case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
                    if (detail.contains("during cached")) return "The projector took it for unused and closed it.";
                    return "It used too much computing power, so the projector closed it.";
                case ApplicationExitInfo.REASON_USER_REQUESTED:
                    return "It was stopped from outside, in the settings or by the projector’s own clean-up.";
                case ApplicationExitInfo.REASON_DEPENDENCY_DIED:
                    return "A part of the projector’s system failed and took it along.";
                default:
                    return "The projector closed it and gave no clear reason.";
            }
        }
    }

    static final class Line {
        final long timeMs;
        final String text;

        Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    private static SharedPreferences prefs; // null until the process has started: then nothing is kept
    private static List<End> ends = Collections.emptyList();
    private static End lastEnd;
    private static long startedMs;

    private RunLog() {}

    /**
     * Called once per process, before anything else of the app runs. After a crash it leaves the engine off, so that a
     * fault cannot repeat itself on the projector's hardware until someone switches the engine on again.
     *
     * @param known     earlier ends from Android, the latest first; empty before Android 11
     * @param updatedMs when the app was last installed or updated
     * @param bootedMs  when the projector was switched on
     */
    static synchronized void processStarted(Context ctx, List<End> known, long updatedMs, long bootedMs) {
        prefs = ctx.getSharedPreferences("run_log", Context.MODE_PRIVATE);
        long previousMs = prefs.getLong("started_ms", 0L);
        String before = prefs.getString("state", "");
        startedMs = System.currentTimeMillis();
        prefs.edit().putLong("started_ms", startedMs).commit();
        ConfigStore store = new ConfigStore(ctx);
        ConfigStore.Settings settings = store.load();

        ends = new ArrayList<>(known);
        End own = unrecorded(known, previousMs, before, prefs.getLong("state_ms", 0L), bootedMs, startedMs);
        if (own != null) prefs.edit().putString("own_end", own.timeMs + " " + own.reason).commit();
        String[] kept = prefs.getString("own_end", "").split(" ");
        if (kept.length == 2) ends.add(new End(Long.parseLong(kept[0]), Integer.parseInt(kept[1]), 0, 0, "seen by the app only"));
        ends.sort((a, b) -> Long.compare(b.timeMs, a.timeMs));
        // The first start with this log knows nothing about earlier runs and tells everything
        boolean inUse = previousMs == 0L || DynamicEngineService.shouldRunService(settings);
        lastEnd = null;
        for (End e : ends) {
            if (e.isRoutine(updatedMs, inUse)) continue;
            lastEnd = e;
            break;
        }
        add("started, " + WebControlServer.VERSION + ", Android " + Build.VERSION.SDK_INT + ", firmware " + Build.DISPLAY
                + " " + Build.VERSION.INCREMENTAL + ", projector on for " + (startedMs - bootedMs) / 60_000L
                + " min, Android knows " + known.size() + " ends, before that: " + (before.isEmpty() ? "no log" : before));
        state(UNUSED, false);

        boolean news = lastEnd != null && lastEnd.isCrash() && lastEnd.timeMs > prefs.getLong("handled_ms", 0L);
        // The projector may have set its clock back since: the app's own word does not depend on the time
        if ((news || before.equals(CRASHED)) && settings.enabled) {
            settings.enabled = false;
            store.save(settings);
            add("engine left off after the crash");
        }
        // Android writes these in the order they were given: a crash never counts as handled with the engine still on
        if (news) prefs.edit().putLong("handled_ms", lastEnd.timeMs).apply();
    }

    /** What the app can tell about the end of its previous run beyond Android's record of it, or null. */
    static End unrecorded(List<End> known, long previousMs, String before, long sinceMs, long bootedMs, long nowMs) {
        if (previousMs == 0L) return null;
        boolean recorded = !known.isEmpty() && known.get(0).timeMs >= previousMs;
        // After an error the app ends itself. Android's record then names the signal, so this one has to come after it
        if (before.equals(CRASHED)) {
            return new End(recorded ? known.get(0).timeMs + 1L : sinceMs, ApplicationExitInfo.REASON_CRASH, 0, 0, "");
        }
        if (recorded) return null;
        // Opening takes moments. A run that never got past it was brought down by it.
        if (before.equals(OPENING)) return new End(sinceMs, ApplicationExitInfo.REASON_CRASH, 0, 0, "");
        boolean inUse = !before.isEmpty() && !before.equals(UNUSED);
        return inUse && bootedMs < previousMs ? new End(nowMs, NOT_RECORDED, 0, 0, "") : null; // else it was the power
    }

    /** Written before returning: the process may be gone a moment later. */
    static synchronized void add(String text) {
        if (prefs == null) return;
        prefs.edit().putString("lines", append(prefs.getString("lines", ""), System.currentTimeMillis(), text)).commit();
    }

    static String append(String lines, long nowMs, String text) {
        String line = text.replace('\n', ' ');
        // Android's file format adds spaces behind the last line break, which would end up in front of the next line
        if (!lines.isEmpty()) lines = lines.trim() + "\n";
        // The same trouble again tells nothing new, but every start counts
        if (lines.endsWith(" " + line + "\n") && !line.startsWith("started")) return lines;
        List<String> all = new ArrayList<>(Arrays.asList((lines + nowMs + " " + line).split("\n")));
        while (all.size() > MAX_LINES) {
            // What the latest start found outlives everything that came after it
            int start = latest(all, "started"), allowed = latest(all, "allowed:"), oldest = 0;
            while (oldest == start || oldest == allowed) oldest++;
            all.remove(oldest);
        }
        return String.join("\n", all) + "\n";
    }

    private static int latest(List<String> lines, String kind) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).startsWith(kind, lines.get(i).indexOf(' ') + 1)) return i;
        }
        return -1;
    }

    /** What the engine is doing. The next start puts it into the log, so a crash shows where it happened. */
    static synchronized void state(String text, boolean risky) {
        if (prefs == null) return;
        SharedPreferences.Editor e = prefs.edit().putString("state", text).putLong("state_ms", System.currentTimeMillis());
        if (risky) e.commit(); else e.apply();
    }

    /** An error with the places in this app it came from. */
    static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder().append(t);
        int shown = 0;
        for (StackTraceElement e : t.getStackTrace()) {
            if (!e.getClassName().startsWith("com.xgimi.dynamicengine") || shown++ >= 4) continue;
            sb.append(" < ").append(e.getFileName()).append(':').append(e.getLineNumber());
        }
        return sb.toString();
    }

    /**
     * Keeps where an error happened and then ends the app itself. Left to Android, the second crash within two minutes
     * keeps the app away for half an hour, with the laser as dim as it was. Android brings back an app that just ended
     * within seconds, and waits longer each time if that goes on.
     */
    static void watchForCrashes() {
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                crashed(thread, error);
            } finally {
                Process.killProcess(Process.myPid());
            }
        });
    }

    private static synchronized void crashed(Thread thread, Throwable error) {
        if (prefs == null) return;
        state(CRASHED, true);
        add("crashed in " + thread.getName() + ": " + describe(error));
    }

    static synchronized long startedMs() { return startedMs; }

    /** The latest end that was neither an update nor routine, or null. */
    static synchronized End lastEnd() { return lastEnd; }

    /** Own lines and Android's record of every end, the latest first. */
    static synchronized List<Line> history() {
        List<Line> all = new ArrayList<>();
        for (End e : ends) {
            all.add(new Line(e.timeMs, "ended, reason " + e.reason + ", status " + e.status + ", importance "
                    + e.importance + (e.detail.isEmpty() ? "" : ": " + e.detail)));
        }
        for (String line : prefs == null ? new String[0] : prefs.getString("lines", "").split("\n")) {
            line = line.trim();
            int cut = line.indexOf(' ');
            if (line.matches("\\d{1,18} .*")) all.add(new Line(Long.parseLong(line.substring(0, cut)), line.substring(cut + 1)));
        }
        Collections.reverse(all);
        all.sort((a, b) -> Long.compare(b.timeMs, a.timeMs));
        return all;
    }
}
