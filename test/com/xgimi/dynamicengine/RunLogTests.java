package com.xgimi.dynamicengine;

/** How an end of the app is judged and told, what the log keeps, and when the picture is asked for again. */
final class RunLogTests {
    private static final int SERVICE = 125; // importance of an app with a foreground service
    private static final int CACHED = 400;  // importance of an app with nothing in use

    private RunLogTests() {}

    static void run() {
        testEnds();
        testLog();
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
        check("An idle app that is cleared away is routine, a working one is not",
                end(3, 0, CACHED).isRoutine(0L) && !end(3, 0, SERVICE).isRoutine(0L));
        check("The end that belongs to an update is routine",
                end(10, 0, SERVICE).isRoutine(990_000L) && !end(10, 0, SERVICE).isRoutine(500_000L));
        check("A crash is never routine", !end(5, 11, CACHED).isRoutine(1_000_000L));
        check("Every end has its own sentence", end(5, 11, SERVICE).sentence().equals("It crashed.")
                && end(6, 0, SERVICE).sentence().contains("stopped responding")
                && end(10, 0, SERVICE).sentence().contains("from outside")
                && end(2, 9, SERVICE).sentence().contains("no clear reason"));
    }

    private static void testLog() {
        String log = "";
        for (int i = 0; i < 100; i++) log = RunLog.append(log, i, "line " + i);
        check("The log keeps the latest 40 lines", log.split("\n").length == 40
                && log.startsWith("60 line 60\n") && log.endsWith("99 line 99\n"));
        check("The same trouble again adds nothing", RunLog.append(log, 200, "line 99").equals(log));
        check("A line break stays in its line", RunLog.append("", 5, "a\nb").equals("5 a b\n"));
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
