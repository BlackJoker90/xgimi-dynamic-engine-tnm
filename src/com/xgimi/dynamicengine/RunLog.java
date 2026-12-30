package com.xgimi.dynamicengine;

import android.app.ActivityManager.RunningAppProcessInfo;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Remembers across restarts how the app was started and how it ended. The page and the start screen show it, because
 * nothing else on the projector says why the app disappeared.
 */
final class RunLog {
    private static final int MAX_LINES = 40;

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

        /** Not worth a word: the app was being updated, or it was idle and Android cleared it away as usual. */
        boolean isRoutine(long updatedMs) {
            return !isCrash() && (importance >= RunningAppProcessInfo.IMPORTANCE_CACHED
                    || reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED
                    || Math.abs(timeMs - updatedMs) < 60_000L);
        }

        String sentence() {
            if (reason == ApplicationExitInfo.REASON_ANR) return "It stopped responding, so the projector closed it.";
            if (isCrash()) return "It crashed.";
            switch (reason) {
                case ApplicationExitInfo.REASON_LOW_MEMORY:
                    return "The projector needed the memory and closed it.";
                case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:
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
     */
    static synchronized void processStarted(Context ctx, List<End> known, long updatedMs) {
        prefs = ctx.getSharedPreferences("run_log", Context.MODE_PRIVATE);
        startedMs = System.currentTimeMillis();
        ends = known;
        lastEnd = null;
        for (End e : known) {
            if (!e.isRoutine(updatedMs)) {
                lastEnd = e;
                break;
            }
        }
        long ownCrashMs = prefs.getLong("crash_ms", 0L);
        if (known.isEmpty() && ownCrashMs > 0L) {
            lastEnd = new End(ownCrashMs, ApplicationExitInfo.REASON_CRASH, 0, 0, "");
        }
        add("started, " + WebControlServer.VERSION + ", Android " + Build.VERSION.SDK_INT + ", firmware " + Build.DISPLAY
                + " " + Build.VERSION.INCREMENTAL + ", before that: " + prefs.getString("state", "nothing"));
        state("engine off", false);

        if (lastEnd == null || !lastEnd.isCrash() || lastEnd.timeMs <= prefs.getLong("handled_ms", 0L)) return;
        prefs.edit().putLong("handled_ms", lastEnd.timeMs).commit();
        ConfigStore store = new ConfigStore(ctx);
        ConfigStore.Settings settings = store.load();
        if (settings.enabled) {
            settings.enabled = false;
            store.save(settings);
            add("engine left off after the crash");
        }
    }

    /** Written before returning: the process may be gone a moment later. */
    static synchronized void add(String text) {
        if (prefs == null) return;
        prefs.edit().putString("lines", append(prefs.getString("lines", ""), System.currentTimeMillis(), text)).commit();
    }

    static String append(String lines, long nowMs, String text) {
        String line = text.replace('\n', ' ');
        if (lines.endsWith(" " + line + "\n")) return lines; // The same trouble again tells nothing new
        String all = lines + nowMs + " " + line + "\n";
        for (int extra = all.split("\n").length - MAX_LINES; extra > 0; extra--) all = all.substring(all.indexOf('\n') + 1);
        return all;
    }

    /** What the engine is doing. The next start puts it into the log, so a crash shows where it happened. */
    static synchronized void state(String text, boolean risky) {
        if (prefs == null) return;
        SharedPreferences.Editor e = prefs.edit().putString("state", text);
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

    /** Android's history only says that there was a crash. This keeps where. */
    static void watchForCrashes() {
        Thread.UncaughtExceptionHandler android = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                crashed(thread, error);
            } catch (Throwable ignored) {
                // Android must still get to end the process
            }
            if (android != null) android.uncaughtException(thread, error);
        });
    }

    private static synchronized void crashed(Thread thread, Throwable error) {
        if (prefs == null) return;
        prefs.edit().putLong("crash_ms", System.currentTimeMillis()).commit();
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
            int cut = line.indexOf(' ');
            if (cut > 0) all.add(new Line(Long.parseLong(line.substring(0, cut)), line.substring(cut + 1)));
        }
        Collections.reverse(all);
        all.sort((a, b) -> Long.compare(b.timeMs, a.timeMs));
        return all;
    }
}
