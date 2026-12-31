package com.xgimi.dynamicengine;

import java.io.DataInputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** The A/B switch, giving the projector's own settings back, and the removal over the web page. */
final class AbAndRemovalTests {
    private AbAndRemovalTests() {}

    static void run() {
        try {
            testEngineMode();
            testOriginalsAreGivenBack();
        testStoredOriginalsNeverStopTheStart();
            testOriginalsPerPictureMode();
            testOriginalsPerSignal();
            testOriginalsRefuseWhatCannotBeUndone();
            testEndpoints();
            testUpdateEndpoints();
            testSwitchSurvivesOtherWrites();
        } catch (Exception e) {
            e.printStackTrace(System.out);
            check("AbAndRemovalTests ran without an exception: " + e, false);
        }
    }

    private static void check(String name, boolean cond) { DynamicEngineUnitTests.check(name, cond); }

    private static void testEngineMode() {
        ConfigStore.Settings on = new ConfigStore.Settings();
        ConfigStore.Settings off = new ConfigStore.Settings();
        off.dynamicsOn = false;
        DynamicEngineService.MeasureHold hold = new DynamicEngineService.MeasureHold(200, false);
        check("Measuring wins over stock mode and the A/B switch, stock mode over the A/B switch",
                EngineMode.of(on, false, null) == EngineMode.DYNAMICS
                        && EngineMode.of(off, false, null) == EngineMode.REFERENCE
                        && EngineMode.of(on, true, null) == EngineMode.STOCK
                        && EngineMode.of(off, true, null) == EngineMode.STOCK
                        && EngineMode.of(off, true, hold) == EngineMode.MEASURE);
    }

    /** A projector that stores DBLE and tone mapping per picture mode, as the firmware does. */
    private static final class FakeProjector implements ProjectorOriginals.Hardware {
        int pictureMode = 3;
        boolean hdr;
        boolean ignoresWrites;
        boolean unreadable;
        final Map<String, Integer> dble = new HashMap<>();
        final Map<String, Integer> tone = new HashMap<>();
        int writes;

        private String mode() { return pictureMode + (hdr ? "H" : "S"); }
        @Override public int getPictureMode() { return pictureMode; }
        @Override public boolean isPlayingHdr() { return hdr; }
        @Override public int getDynamicBlackType() { return unreadable ? -1 : dble.getOrDefault(mode(), 0); }
        @Override public boolean setDynamicBlackType(int type) {
            writes++;
            if (!ignoresWrites) dble.put(mode(), type);
            return true;
        }
        @Override public int getHdrDyToneStatus() { return unreadable ? -1 : tone.getOrDefault(mode(), 0); }
        @Override public boolean setHdrDyToneEnabled(boolean on) {
            writes++;
            if (!ignoresWrites) tone.put(mode(), on ? 1 : 0);
            return true;
        }
    }

    private static final class MemoryStore implements ProjectorOriginals.Store {
        String text = "";
        /** As Android's settings file does it: spaces follow a line break at the end. */
        @Override public String load() { return text.endsWith("\n") ? text + "    " : text; }
        @Override public void save(String next) { text = next; }
    }

    private static RestoreReport giveBack(ProjectorOriginals originals, FakeProjector projector) {
        RestoreReport r = new RestoreReport();
        originals.giveBack(projector, r);
        return r;
    }

    private static String states(RestoreReport r) {
        StringBuilder sb = new StringBuilder();
        for (RestoreReport.Step s : r.steps) sb.append(s.part).append('=').append(s.state).append(' ');
        return sb.toString().trim();
    }

    private static void testOriginalsAreGivenBack() {
        FakeProjector tv = new FakeProjector();
        MemoryStore store = new MemoryStore();
        tv.dble.put("3S", XgimiHardwareBridge.DBLE_TYPE_PAUSE);
        tv.tone.put("3S", 1);
        ProjectorOriginals o = new ProjectorOriginals(store);
        o.allowEngine();
        o.setDble(tv, XgimiHardwareBridge.DBLE_TYPE_OFF);
        o.setTone(tv, false);
        o.setDble(tv, XgimiHardwareBridge.DBLE_TYPE_ON);
        o.setDble(tv, XgimiHardwareBridge.DBLE_TYPE_OFF);
        check("The engine's own DBLE and tone mapping writes reach the projector",
                tv.dble.get("3S") == 0 && tv.tone.get("3S") == 0);

        ProjectorOriginals afterKill = new ProjectorOriginals(store);
        RestoreReport r = giveBack(afterKill, tv);
        check("Originals survive a killed app and are given back: " + states(r),
                tv.dble.get("3S") == XgimiHardwareBridge.DBLE_TYPE_ON && tv.tone.get("3S") == 1
                        && "dble=OK tone=OK".equals(states(r)) && r.complete() && store.text.isEmpty());

        int writes = tv.writes;
        check("Giving back twice changes nothing more",
                "dble=UNCHANGED tone=UNCHANGED".equals(states(giveBack(afterKill, tv))) && tv.writes == writes);
        check("Nothing can write after the originals are back, until the engine starts again",
                !afterKill.setDble(tv, 0) && !afterKill.setTone(tv, false) && tv.writes == writes);

        FakeProjector untouched = new FakeProjector();
        MemoryStore empty = new MemoryStore();
        ProjectorOriginals p = new ProjectorOriginals(empty);
        p.allowEngine();
        p.setDble(untouched, XgimiHardwareBridge.DBLE_TYPE_OFF);
        check("DBLE that was already off is nothing to remember",
                empty.text.isEmpty() && giveBack(p, untouched).complete());
    }

    /** On 30.12.2026 the first of these texts kept the app from starting on the real projector. */
    private static void testStoredOriginalsNeverStopTheStart() {
        for (String text : new String[] {"dble 3 SDR 1\n     ", "\n dble 3 SDR 1 \r\n\n", "dble 3 SDR 1\ndble 3\nx y z 1\ntone 3 SDR ?\n99999999999\ndble 3 HDR 99999999999"}) {
            FakeProjector tv = new FakeProjector();
            MemoryStore store = new MemoryStore();
            store.text = text;
            tv.dble.put("3S", 0);
            RestoreReport r = giveBack(new ProjectorOriginals(store), tv);
            check("What was stored is read and given back, whatever surrounds it: " + states(r),
                    tv.dble.get("3S") == 1 && "dble=OK tone=UNCHANGED".equals(states(r)) && store.text.isEmpty());
        }
        for (String text : new String[] {"", " ", "\n", "\n     ", "dble", "dble 3 SDR", "dble 3 SDR ", "null", "\u0000 1"}) {
            MemoryStore store = new MemoryStore();
            store.text = text;
            check("Without a readable original there is nothing to give back",
                    "dble=UNCHANGED tone=UNCHANGED".equals(states(giveBack(new ProjectorOriginals(store), new FakeProjector()))));
        }
    }

    private static void testOriginalsPerPictureMode() {
        FakeProjector tv = new FakeProjector();
        MemoryStore store = new MemoryStore();
        tv.dble.put("3S", 1);
        tv.dble.put("5S", 1);
        ProjectorOriginals o = new ProjectorOriginals(store);
        o.allowEngine();
        o.setDble(tv, 0);
        tv.pictureMode = 5;
        o.setDble(tv, 0);
        RestoreReport r = giveBack(o, tv);
        check("A picture mode that is not active is named, not forgotten: " + states(r),
                tv.dble.get("5S") == 1 && tv.dble.get("3S") == 0 && !r.complete()
                        && "dble=OK dble=OTHER_MODE tone=UNCHANGED".equals(states(r))
                        && "3 on".equals(r.steps.get(1).detail));
        tv.pictureMode = 3;
        r = giveBack(o, tv);
        check("Switching to that picture mode and trying again completes it: " + states(r),
                tv.dble.get("3S") == 1 && r.complete() && store.text.isEmpty());
    }

    private static void testOriginalsPerSignal() {
        FakeProjector tv = new FakeProjector();
        MemoryStore store = new MemoryStore();
        tv.tone.put("3H", 1);
        tv.hdr = true;
        ProjectorOriginals o = new ProjectorOriginals(store);
        o.allowEngine();
        o.setTone(tv, false);
        tv.hdr = false;
        RestoreReport r = giveBack(o, tv);
        check("What belongs to HDR asks for HDR, not for a picture mode: " + states(r),
                "dble=UNCHANGED tone=OTHER_MODE".equals(states(r)) && "HDR on".equals(r.steps.get(1).detail));
        tv.hdr = true;
        check("While HDR plays it is given back", giveBack(o, tv).complete() && tv.tone.get("3H") == 1);
    }

    private static void testOriginalsRefuseWhatCannotBeUndone() {
        FakeProjector tv = new FakeProjector();
        MemoryStore store = new MemoryStore();
        tv.dble.put("3S", 1);
        ProjectorOriginals o = new ProjectorOriginals(store);
        o.allowEngine();
        tv.unreadable = true;
        check("A setting that cannot be read is not changed",
                !o.setDble(tv, 0) && !o.setTone(tv, true) && tv.writes == 0);
        tv.unreadable = false;
        tv.pictureMode = -1;
        check("With the picture mode unknown nothing is changed",
                !o.setDble(tv, 0) && tv.writes == 0 && store.text.isEmpty());
        tv.pictureMode = 3;
        o.setDble(tv, 0);
        tv.pictureMode = -1;
        RestoreReport unknown = giveBack(o, tv);
        check("With the picture mode unknown giving back is reported as failed: " + states(unknown),
                "dble=FAILED tone=UNCHANGED".equals(states(unknown)) && !store.text.isEmpty());
        tv.pictureMode = 3;
        tv.ignoresWrites = true;
        RestoreReport r = giveBack(o, tv);
        check("A write the projector ignores is reported and kept for the next try: " + states(r),
                !r.complete() && r.steps.get(0).state == RestoreReport.State.FAILED && !store.text.isEmpty());
        tv.ignoresWrites = false;
        check("The next try succeeds", giveBack(o, tv).complete() && tv.dble.get("3S") == 1);
    }

    private static final class FakeBackend implements WebControlServer.Backend {
        byte[] received;
        ConfigStore.Settings settings = new ConfigStore.Settings();
        PresetBook presets = PresetBook.starter(settings);
        ProfilePresets profilePresets = ProfilePresets.defaults(settings);
        RestoreReport report = new RestoreReport();
        String calls = "";

        @Override public ConfigStore.Settings getSettings() { return settings; }
        @Override public void updateSettings(ConfigStore.Settings next) { settings = next; }
        @Override public DynamicEngineService.TelemetrySnapshot getTelemetry() {
            DynamicEngineService.TelemetrySnapshot t = new DynamicEngineService.TelemetrySnapshot();
            t.mode = EngineMode.REFERENCE;
            t.revision = 41;
            t.outputWritten = true;
            t.lightPct = 12.5;
            t.floorLightPct = new double[] {40.0, 21.5, 9.25};
            return t;
        }
        @Override public boolean isBypassActive() { return false; }
        @Override public void setBypassActive(boolean bypass) {}
        @Override public PresetBook getPresets() { return presets; }
        @Override public void updatePresets(PresetBook book) { presets = book; }
        @Override public ProfilePresets getProfilePresets() { return profilePresets; }
        @Override public void updateProfilePresets(ProfilePresets next) { profilePresets = next; }
        @Override public long setDynamics(boolean on) { calls += on ? "on " : "off "; return 42; }
        @Override public RestoreReport shutDown() { calls += "shutDown "; return report; }
        @Override public boolean openUninstallDialog() { calls += "dialog "; return true; }
        @Override public String receiveUpdate(java.io.InputStream in, int length) throws java.io.IOException {
            received = in.readNBytes(length);
            if (received.length < length) throw new java.io.EOFException();
            if (received[0] != 'P') throw new IllegalArgumentException("This file belongs to another app.");
            return "2.0";
        }
        @Override public void installUpdate() { calls += "install "; }
    }

    /** HttpURLConnection drops an Origin header, so this speaks HTTP itself. Returns the status code. */
    private static int postFrom(int port, String path, String origin) throws Exception {
        return post(port, path, "127.0.0.1:" + port, origin);
    }

    private static int post(int port, String path, String host, String origin) throws Exception {
        String body = "{\"on\":true,\"uninstall\":true}";
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write(("POST " + path + " HTTP/1.1\r\nHost: " + host + "\r\nOrigin: " + origin
                    + "\r\nContent-Length: " + body.length() + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
            byte[] status = new byte[12]; // "HTTP/1.1 200"
            new DataInputStream(s.getInputStream()).readFully(status);
            return Integer.parseInt(new String(status, 9, 3, StandardCharsets.US_ASCII));
        }
    }

    private static void testEndpoints() throws Exception {
        FakeBackend b = new FakeBackend();
        WebControlServer server = new WebControlServer(0, b);
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getPort();
            DynamicEngineUnitTests.HttpResp r = DynamicEngineUnitTests.httpCall(url, "POST", "/api/dynamics", "{\"on\":false}", null);
            check("The A/B switch answers with the revision to wait for",
                    r.code == 200 && r.body.contains("\"revision\":42") && "off ".equals(b.calls));
            check("A missing or wrong flag changes nothing",
                    DynamicEngineUnitTests.httpCall(url, "POST", "/api/dynamics", "{\"on\":1}", null).code == 400
                            && DynamicEngineUnitTests.httpCall(url, "POST", "/api/remove", "{}", null).code == 400
                            && "off ".equals(b.calls));
            String t = DynamicEngineUnitTests.httpCall(url, "GET", "/api/telemetry", null, null).body;
            check("Telemetry carries mode, confirmation, revision and light",
                    t.contains("\"mode\":\"reference\"") && t.contains("\"written\":true")
                            && t.contains("\"revision\":41") && t.contains("\"lightPct\":12.50")
                            && t.contains("\"floorLight\":{\"100\":40.00,\"50\":21.50,\"25\":9.25}"));

            b.calls = "";
            b.report.add("laser", RestoreReport.State.OK, "300");
            b.report.add("dble", RestoreReport.State.FAILED, "on");
            r = DynamicEngineUnitTests.httpCall(url, "POST", "/api/remove", "{\"uninstall\":true}", null);
            check("With something left on the projector the uninstall question is not shown",
                    r.body.contains("\"complete\":false") && r.body.contains("\"dialog\":\"none\"")
                            && r.body.contains("{\"part\":\"dble\",\"state\":\"failed\",\"detail\":\"on\"}")
                            && "shutDown ".equals(b.calls));
            b.calls = "";
            b.report = new RestoreReport();
            b.report.add("laser", RestoreReport.State.OK, "300");
            r = DynamicEngineUnitTests.httpCall(url, "POST", "/api/remove", "{\"uninstall\":false}", null);
            check("Ending the app only restores", r.body.contains("\"complete\":true") && "shutDown ".equals(b.calls));
            b.calls = "";
            r = DynamicEngineUnitTests.httpCall(url, "POST", "/api/remove", "{\"uninstall\":true}", null);
            check("With everything restored the uninstall question is requested after it",
                    r.body.contains("\"dialog\":\"requested\"") && "shutDown dialog ".equals(b.calls));

            b.calls = "";
            check("Another website cannot switch or remove anything",
                    postFrom(server.getPort(), "/api/dynamics", "http://example.com") == 403
                            && postFrom(server.getPort(), "/api/remove", "http://example.com") == 403
                            && b.calls.isEmpty() && postFrom(server.getPort(), "/api/dynamics", url) == 200);

            int port = server.getPort();
            boolean refused = true;
            for (String path : new String[] {"/api/config", "/api/measure", "/api/pin", "/api/reset", "/api/backup"}) {
                refused &= postFrom(port, path, "http://example.com") == 403 && postFrom(port, path, "null") == 403;
            }
            check("Nor change a setting, the PIN or a measurement", refused);
            check("A foreign name that resolves to the projector is refused",
                    post(port, "/api/dynamics", "example.com:" + port, "http://example.com:" + port) == 403
                            && post(port, "/api/dynamics", "localhost:" + port, "http://localhost:" + port) == 200
                            && WebControlServer.isLocalHost("[fe80::1]:8787") && !WebControlServer.isLocalHost("1.2.3.4.example"));

            check("The page and its files are served, and nothing else",
                    DynamicEngineUnitTests.httpCall(url, "GET", "/", null, null).body.contains("Dynamic Engine")
                            && DynamicEngineUnitTests.httpCall(url, "GET", "/ui/app.css", null, null).code == 200
                            && DynamicEngineUnitTests.httpCall(url, "GET", "/ui/jost-latin.woff2", null, null).code == 200
                            && DynamicEngineUnitTests.httpCall(url, "GET", "/ui/Jost-OFL.txt", null, null).code == 404
                            && DynamicEngineUnitTests.httpCall(url, "GET", "/ui/../AndroidManifest.xml", null, null).code == 404);

            b.settings.webUiPinEnabled = true;
            b.settings.webUiPin = "2468";
            b.calls = "";
            check("With a PIN set, switching and removing need a login",
                    DynamicEngineUnitTests.httpCall(url, "POST", "/api/dynamics", "{\"on\":true}", null).code == 401
                            && DynamicEngineUnitTests.httpCall(url, "POST", "/api/remove", "{\"uninstall\":true}", null).code == 401
                            && b.calls.isEmpty());
        } finally {
            server.stop();
        }
    }

    /**
     * Sends a request with these headers and this much of its body, and returns the status code, 0 without an answer.
     * What the server refuses by its headers goes without a body: it hangs up at once, which breaks off a body on its way.
     */
    private static int send(int port, String headers, byte[] body) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write(("POST " + headers + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().write(body);
            s.shutdownOutput();
            byte[] status = new byte[12];
            new DataInputStream(s.getInputStream()).readFully(status);
            return Integer.parseInt(new String(status, 9, 3, StandardCharsets.US_ASCII));
        }
    }

    private static void testUpdateEndpoints() throws Exception {
        FakeBackend b = new FakeBackend();
        WebControlServer server = new WebControlServer(0, b);
        server.start();
        try {
            int port = server.getPort();
            String url = "http://127.0.0.1:" + port, to = "/api/update HTTP/1.1\r\nContent-Length: ";
            byte[] file = new byte[300_000];
            new java.util.Random(1).nextBytes(file);
            file[0] = 'P';
            check("An update file arrives byte for byte", send(port, to + file.length, file) == 200 && java.util.Arrays.equals(b.received, file));
            check("Half a file, the wrong one, none or a huge one is refused",
                    send(port, to + (file.length + 1), file) == 400 && send(port, to + 3, new byte[3]) == 400
                            && send(port, to + 0, new byte[0]) == 413 && send(port, to + (33 << 20), new byte[0]) == 413);
            check("The reason is passed on", DynamicEngineUnitTests.httpCall(url, "POST", "/api/update", "abc", null).body
                    .equals("{\"error\":\"This file belongs to another app.\"}"));
            b.received = null;
            check("Another website can neither send nor install one",
                    send(port, to + file.length + "\r\nOrigin: http://example.com", new byte[0]) == 403
                            && postFrom(port, "/api/install", "http://example.com") == 403 && b.received == null && b.calls.isEmpty());
            try (Socket slow = new Socket("127.0.0.1", port)) {
                slow.getOutputStream().write(("POST " + to + file.length + "\r\n\r\nP").getBytes(StandardCharsets.US_ASCII));
                Thread.sleep(100L);
                check("While a file comes in slowly, the switch still works",
                        DynamicEngineUnitTests.httpCall(url, "POST", "/api/dynamics", "{\"on\":true}", null).code == 200);
            }
            b.calls = "";
            check("Installing is a step of its own",
                    DynamicEngineUnitTests.httpCall(url, "POST", "/api/install", "{}", null).code == 200 && b.calls.equals("install "));
            b.settings.webUiPinEnabled = true;
            b.settings.webUiPin = "2468";
            b.received = null;
            check("With a PIN set, both need a login", send(port, to + file.length, new byte[0]) == 401
                    && DynamicEngineUnitTests.httpCall(url, "POST", "/api/install", "{}", null).code == 401
                    && b.received == null && b.calls.equals("install "));
        } finally {
            server.stop();
        }
    }

    /** Settings, reset, presets and backups must not flip the A/B switch behind the viewer's back. */
    private static void testSwitchSurvivesOtherWrites() throws Exception {
        FakeBackend b = new FakeBackend();
        b.settings.enabled = true;
        b.settings.dynamicsOn = false;
        WebControlServer server = new WebControlServer(0, b);
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getPort();
            String backup = DynamicEngineUnitTests.httpCall(url, "GET", "/api/backup", null, null).body;
            String preset = b.presets.names().iterator().next();
            String[][] writes = {
                    { "/api/config", "{\"sdrDimmingFloor\":50}" },
                    { "/api/presets", "{\"action\":\"apply\",\"name\":\"" + preset + "\"}" },
                    { "/api/profile-presets", "{\"action\":\"apply\",\"profile\":\"sdr\",\"slot\":1}" },
                    { "/api/backup", backup },
                    { "/api/reset", "{}" },
            };
            for (String[] w : writes) {
                int code = DynamicEngineUnitTests.httpCall(url, "POST", w[0], w[1], null).code;
                check(w[0] + " keeps the A/B switch off (HTTP " + code + ")", code == 200 && !b.settings.dynamicsOn);
            }
        } finally {
            server.stop();
        }
    }
}
