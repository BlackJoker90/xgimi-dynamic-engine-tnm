package com.xgimi.dynamicengine;

import java.util.Collections;
import java.util.List;

/** How an end of the app is judged and told, what the log keeps, and when the picture is asked for again. */
final class RunLogTests {
    private static final int SERVICE = 125; // importance of an app with a foreground service
    private static final int CACHED = 400;  // importance of an app with nothing in use

    private RunLogTests() {}

    static void run() {
        testEnds();
        testUnrecorded();
        testLog();
        testAccessibilityList();
        testCaptureRetry();
    }

    private static void check(String name, boolean cond) { DynamicEngineUnitTests.check(name, cond); }

    private static RunLog.End end(int reason, int status, int importance) {
        return new RunLog.End(1_000_000L, reason, status, importance, "");
    }

    private static void testEnds() {
        check("Java crash, native crash and hanging are the app's own fault",
                end(4, 0, SERVICE).isCrash() && end(5, 11, SERVICE).isCrash() && end(6, 0, SERVICE).isCrash());
        check("A segfault counts as a crash, being killed does not",
                end(2, 11, SERVICE).isCrash() && !end(2, 9, SERVICE).isCrash());
        check("Stopped from outside or for memory is no crash",
                !end(10, 0, SERVICE).isCrash() && !end(3, 0, SERVICE).isCrash());
        check("An app that is not in use and cleared away is routine", end(3, 0, CACHED).isRoutine(0L, false));
        check("An app in use that the projector treats as unused is told",
                !end(3, 0, CACHED).isRoutine(0L, true) && !end(10, 0, CACHED).isRoutine(0L, true)
                        && !end(3, 0, SERVICE).isRoutine(0L, false));
        check("The end that belongs to an update is routine",
                end(10, 0, SERVICE).isRoutine(990_000L, true) && !end(10, 0, SERVICE).isRoutine(500_000L, true));
        check("A crash is never routine", !end(5, 11, CACHED).isRoutine(1_000_000L, false));
        check("Every end has its own sentence", end(5, 11, SERVICE).sentence().equals("It crashed.")
                && end(6, 0, SERVICE).sentence().contains("stopped responding")
                && end(10, 0, SERVICE).sentence().contains("from outside")
                && end(2, 9, SERVICE).sentence().contains("no clear reason")
                && end(9, 0, CACHED).sentence().contains("computing power"));
        check("Ended for being unused is not told as too much computing", new RunLog.End(1L, 9, 0, CACHED,
                "[EXCESSIVE CPU USAGE] excessive binder traffic during cached").sentence().contains("took it for unused"));
    }

    /** The previous run started at 1000 s, this one at 2000 s. */
    private static RunLog.End unrecorded(List<RunLog.End> known, String before, long bootedMs) {
        return RunLog.unrecorded(known, 1_000_000L, before, 1_500_000L, bootedMs, 2_000_000L);
    }

    private static void testUnrecorded() {
        List<RunLog.End> none = Collections.emptyList();
        List<RunLog.End> recorded = Collections.singletonList(new RunLog.End(1_200_000L, 10, 0, SERVICE, ""));
        List<RunLog.End> older = Collections.singletonList(new RunLog.End(900_000L, 10, 0, SERVICE, ""));
        check("What Android recorded needs no guess", unrecorded(recorded, RunLog.OPENING, 0L) == null);
        check("An older record says nothing about the last run", unrecorded(older, RunLog.ENGINE_OFF, 0L) != null);
        RunLog.End gone = unrecorded(none, RunLog.ENGINE_OFF, 0L);
        check("Gone while the page was on: told, and no crash", gone != null && !gone.isCrash()
                && gone.sentence().contains("did not record why"));
        check("Switched off with the projector: nothing to tell", unrecorded(none, "On, reading the picture", 1_800_000L) == null);
        RunLog.End error = unrecorded(recorded, "crashed", 0L);
        check("An error counts as a crash even after Android's record of the end", error != null && error.isCrash()
                && error.timeMs > recorded.get(0).timeMs);
        check("Not in use: nothing to tell", unrecorded(none, RunLog.UNUSED, 0L) == null);
        RunLog.End opening = unrecorded(none, RunLog.OPENING, 1_800_000L);
        check("Gone while opening the picture access is a crash, even if the projector was switched off afterwards",
                opening != null && opening.isCrash() && opening.timeMs == 1_500_000L);
        check("The first start with the log guesses nothing", RunLog.unrecorded(none, 0L, "", 0L, 0L, 5L) == null);
    }

    private static void testLog() {
        String log = "";
        for (int i = 0; i < 100; i++) log = RunLog.append(log, i, "line " + i);
        check("The log keeps the latest 60 lines", log.split("\n").length == 60
                && log.startsWith("40 line 40\n") && log.endsWith("99 line 99\n"));
        check("The same trouble again adds nothing", RunLog.append(log, 200, "line 99").equals(log));
        String start = "1 started, old\n2 allowed: old\n3 started, new\n4 allowed: new\n";
        for (int i = 0; i < 100; i++) start = RunLog.append(start, 5, i % 2 == 0 ? "start screen opened" : "start screen left");
        check("Opening and leaving the start screen never pushes out what the latest start found", start.split("\n").length == 60
                && start.startsWith("3 started, new\n4 allowed: new\n") && !start.contains("old"));
        check("Every start counts", RunLog.append("5 started\n", 6, "started").equals("5 started\n6 started\n"));
        check("The spaces Android's file format adds never reach the next line",
                RunLog.append("5 started\n    ", 6, "started").equals("5 started\n6 started\n"));
        check("A line break stays in its line", RunLog.append("", 5, "a\nb").equals("5 a b\n"));
    }

    private static void testAccessibilityList() {
        String own = "a.b/a.b.RemoteHotkeyService", other = "c.d/c.d.Reader";
        check("An empty list gets the app's service", Anchor.withService(null, "a.b").equals(own)
                && Anchor.withService("", "a.b").equals(own));
        check("Other services stay in the list", Anchor.withService(other, "a.b").equals(other + ":" + own));
        check("In the list already, long or short: unchanged",
                Anchor.withService(own + ":" + other, "a.b").equals(own + ":" + other)
                        && Anchor.withService("a.b/.RemoteHotkeyService", "a.b").equals("a.b/.RemoteHotkeyService"));
        check("An app with a longer name is not this one",
                Anchor.withService("x." + own, "a.b").equals("x." + own + ":" + own));
    }

    private static void testCaptureRetry() {
        CaptureRetry retry = new CaptureRetry();
        StringBuilder at = new StringBuilder();
        int inOneHour = 0;
        for (long now = 0L; now < 3_600_000L; now += 100L) {
            if (!retry.due(now)) continue;
            retry.attempt(now);
            inOneHour++;
            if (now <= 62_000L) at.append(now / 1000L).append(' ');
        }
        check("A refused picture is asked for after 2, 4, 8, 16, 32 s: " + at, at.toString().equals("0 2 6 14 30 62 "));
        check("and in one hour only a few times: " + inOneHour, inOneHour <= 15);

        CaptureRetry flapping = new CaptureRetry();
        int attempts = 0;
        for (long now = 0L; now < 120_000L; now += 100L) {
            if (!flapping.due(now)) continue;
            flapping.attempt(now);
            flapping.captured(now + 300L);
            attempts++;
        }
        check("A picture that breaks off at once does not start the count anew: " + attempts, attempts <= 7);

        CaptureRetry steady = new CaptureRetry();
        steady.attempt(0L);
        steady.attempt(2_000L);
        steady.captured(20_000L);
        steady.attempt(20_100L);
        check("After a steady picture the first pause is short again", !steady.due(22_000L) && steady.due(22_100L));
    }
}
