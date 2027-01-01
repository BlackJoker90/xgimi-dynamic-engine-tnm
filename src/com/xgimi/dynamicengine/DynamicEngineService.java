package com.xgimi.dynamicengine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Foreground control loop, paced by VSSCapture (about 80 ms per picture on MT5877).
 * DynEngineLoop reads the picture and decides (LightControl, BlackPicture), DynEngineOutput (OutputPump) writes laser
 * and curves (LightWriter), DynEngineStatus polls signal and brightness state.
 *
 * Strictly RAM-only; restores baseline laser, identity LUT, and PQ gamma on disable/destroy.
 */
public final class DynamicEngineService extends Service {
    private static final String TAG = "XgimiDynService";
    private static final String CHANNEL_ID = "xgimi_dynamic_engine";
    private static final int NOTIF_ID = 3101;

    public static final String ACTION_START = "com.xgimi.dynamicengine.START";
    public static final String ACTION_STOP = "com.xgimi.dynamicengine.STOP";
    public static final String ACTION_TOGGLE_PANEL = "com.xgimi.dynamicengine.TOGGLE_PANEL";

    private static final long TICK_STEADY_MS = 40L; // ~25 Hz cinema-matched cadence
    private static final int MAX_TRANSIENT_CAPTURE_FAILS = 3;
    private static final int HW_MIN_LASER = XgimiHardwareBridge.FINE_MIN_LASER;
    private static final long SIGNAL_CONFIRM_MS = 120L;
    private static final int MAX_LOOP_FAILURES = 5;
    private static final long LOOP_HEALTHY_MS = 60_000L;
    private static final long SHUT_DOWN_WAIT_MS = 12_000L;

    /** The laser pinned to one level, with identity or compensation LUT. RAM only. */
    public static final class MeasureHold {
        final int laser;
        final boolean compensated;

        MeasureHold(int laser, boolean compensated) {
            this.laser = laser;
            this.compensated = compensated;
        }
    }

    /** Lowest laser levels the web page offers. */
    static final int[] LASER_FLOORS = {100, 50, 25, 3};
    private static final MeasureHold REFERENCE_HOLD = new MeasureHold(XgimiHardwareBridge.FINE_MAX_LASER, false);

    public static final class TelemetrySnapshot {
        public EngineMode mode;              // null while the engine is off
        public boolean outputWritten;        // The hardware accepted laser and LUT of this mode
        public long revision;                // CONFIG_REVISION this tick worked with
        public double lightPct = -1.0;       // Light the laser gives now, 100 at the ceiling; negative = unknown
        public boolean lightMeasured;        // lightPct comes from the calibration, not from the laser currents
        public double[] floorLightPct;       // The same light at each of LASER_FLOORS; null = unknown
        public MeasureHold measure;
        public String calibrationState = "not active: the app is not running";
        public boolean serviceRunning;
        public boolean halDisplayReady;
        public boolean halTvReady;
        public boolean halLutReady;
        public boolean vssOpen;
        public String vssBackend = "none";
        public String lastError = "";

        public boolean isHdr;
        public int hdrType;
        public int pictureMode;
        public int hdrDyTone;
        public int nativeDbleType = -1;
        public int dbleSuppressCount = 0;
        public int hwIrisLevel = -1;
        public int dvTmaxSize = -1;
        public int dvTmaxGain = -1;
        public int dvPicMode = -1;

        public int ceilingLaser = 1000;
        public int appliedLaser = 1000;
        public double targetOpticalRatio = 1.0;
        public int[] hwCurrentRgb;

        public boolean lutCompActive;
        public double linearGain = 1.0;
        public double codeScale = 1.0;
        public int sdrLutMode = ConfigStore.SDR_LUT_KNEE_COMP;
        public int highlightKneePct = 75;
        public int kneeMode = ConfigStore.KNEE_MODE_ADAPTIVE;
        public int manualKneeInputPct = 50;
        public double effectiveKneeNorm = 0.75;
        public int measuredPeakNits = 170;
        public int[] lutSamples = new int[5]; // [0, 16, 64, 128, 255]
        public int[] lutCurve65 = DynamicLutSolver.sampleLutCurve65(null);
        public int[] lutLow16 = DynamicLutSolver.sampleLutLow16(null);
        public int[] baseLutCurve65 = DynamicLutSolver.sampleLutCurve65(null);
        public int[] baseLutLow16 = DynamicLutSolver.sampleLutLow16(null);
        public int lowEndLutLiftPct;
        public int toeMode = ConfigStore.TOE_MODE_CONSTANT;

        public String fftbState = "ARM";
        public boolean laserBlanked;
        public int maxRgb;
        public String lookaheadFilm = "";
        public int lookaheadPosSec;
        public int lookaheadDurationSec;
        public boolean lookaheadHasCover;
        public boolean lookaheadPaused;

        public double linearAplPct;
        public double p90Pct;
        public double p95Pct;
        public double p995Pct;
        public double p95PeakRgbPct;
        public double p995PeakRgbPct;
        public double nearBlackDetailFrac;
        public boolean bypassActive;
        public int[] lumaHist64 = new int[FrameMetrics.HIST_BINS];
        public int[] peakRgbHist64 = new int[FrameMetrics.HIST_BINS];
        public final byte[] wfDensity = new byte[FrameMetrics.WF_COLS * FrameMetrics.WF_BINS];
        public final int[] wfPeakRgb64 = new int[FrameMetrics.WF_COLS];
        public float loopLatencyMs;
        public long timestampMs;
    }

    public static final AtomicReference<TelemetrySnapshot> TELEMETRY =
            new AtomicReference<>(new TelemetrySnapshot());
    public static volatile long CONFIG_REVISION = 0L;

    private static volatile DynamicEngineService sInstance;

    public static DynamicEngineService getActiveInstance() {
        return sInstance;
    }

    public static boolean shouldRunService(ConfigStore.Settings cfg) {
        return cfg != null && (cfg.enabled || cfg.webUiEnabled);
    }

    public static boolean isWebServerRunning() {
        DynamicEngineService inst = sInstance;
        return inst != null && inst.webServer != null && inst.webServer.isRunning();
    }

    public static void invalidateWebSessions() {
        DynamicEngineService inst = sInstance;
        if (inst != null && inst.webServer != null) {
            inst.webServer.invalidateAllSessions();
        }
    }

    /** Notifies live overlay if RemoteHotkeyService unbinds so no dead A11y Context leaks. */
    public static void onAccessibilityUnbound() {
        DynamicEngineService inst = sInstance;
        if (inst != null && inst.overlay != null) {
            inst.overlay.onAccessibilityUnbound();
        }
    }

    private volatile boolean workerRunning;
    private volatile boolean bypassActive = false;
    private volatile MeasureHold measureHold; // null = normal operation
    private volatile Thread workerThread;

    private ConfigStore configStore;
    private ProjectorOriginals originals;
    private volatile ConfigStore.Settings activeSettings;

    private volatile XgimiHardwareBridge bridge;
    private volatile OutputPump pump;
    private volatile StatusPoller poller;
    private VssLumaCapture vssCapture;
    private OverlayController overlay;
    private WebControlServer webServer;
    private NsdManager nsdManager;
    private NsdManager.RegistrationListener nsdListener;
    private volatile int activeSignalProfile = ConfigStore.PROFILE_SDR;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LightControl lightControl = new LightControl();
    private final LaserCurrents currents = new LaserCurrents();
    private final BlackPicture blackPicture = new BlackPicture();
    private volatile LookaheadStore lookahead;
    private final LightWriter writer = new LightWriter(new LightWriter.Projector() {
        @Override
        public boolean laser(int level, Runnable onSend) { return sendLaser(level, onSend); }

        @Override
        public boolean curves(char[][] rgb) { return sendCurves(rgb); }

        @Override
        public boolean isReady() { return bridge.isDisplayReady() && bridge.isLutReady(); }

        @Override
        public int full() { return baselineCeilingLaser; }
    });
    private final FrameMetrics metrics = new FrameMetrics();
    private final LoopStats stats = new LoopStats();
    private long lastLaserWriteNs = 0L;

    private volatile int baselineCeilingLaser = 1000;
    private int baselineGammaLevel = -1;
    private boolean baselineGammaWasHdr = false;
    private volatile int lastEngineLaser = -1; // Last level this engine really wrote; survives writer.forget()
    private enum Gate { OPEN, CLOSED, UNKNOWN }
    private volatile Gate gate = Gate.UNKNOWN; // Laser output on or off, as the projector confirmed it
    private int dbleSuppressCount = 0;
    private long lastDbleSuppressAttemptMs = -1L;
    private volatile long irisWriteGraceUntilMs = 0L;
    private volatile int lastObservedHwIris = -1;

    public static boolean isBypassActive() {
        DynamicEngineService inst = sInstance;
        return inst != null && inst.bypassActive;
    }

    /** The A/B switch for the remote and the on-screen panel. Does nothing while the engine is off or measuring. */
    public static void toggleDynamics() {
        DynamicEngineService inst = sInstance;
        if (inst == null || !inst.activeSettings.enabled || inst.measureHold != null) return;
        inst.setDynamics(EngineMode.of(inst.activeSettings, inst.bypassActive, null) != EngineMode.DYNAMICS);
    }

    static String abLabel(ConfigStore.Settings cfg) {
        if (!cfg.enabled) return "A/B: ENGINE IS OFF";
        return cfg.dynamicsOn ? "A/B: DYNAMICS ON" : "A/B: DYNAMICS OFF (FULL LASER)";
    }

    /**
     * Switches the dynamics on, starting the engine if needed, or to the reference picture. Both end stock and
     * measure mode. Returns the revision a telemetry snapshot must have reached to confirm it.
     */
    private synchronized long setDynamics(boolean on) {
        ConfigStore.Settings next = activeSettings.copy();
        if (!on && !next.enabled) return CONFIG_REVISION; // The engine is off: nothing to compare with
        next.enabled = true;
        next.dynamicsOn = on;
        measureHold = null;
        bypassActive = false;
        configStore.save(next);
        activeSettings = next;
        long revision = ++CONFIG_REVISION;
        mainHandler.post(() -> applyConfigState(activeSettings));
        return revision;
    }

    private void setBypassDirect(boolean bypass) {
        if (bypass && measureHold != null) return; // Stock mode would measure a different picture
        if (bypass && !workerRunning) return;      // With the engine off the projector already runs as it came
        bypassActive = bypass;
        CONFIG_REVISION++;
    }

    private void applyHardwareDolbyTmaxAsync(final int screenSizeInches, final int screenGainPct) {
        final int dvSize = ConfigStore.screenSizeToDolbySize(screenSizeInches);
        final int dvGain = ConfigStore.screenGainToDolbyGain(screenGainPct);
        Thread t = new Thread(() -> {
            XgimiHardwareBridge cur = bridge;
            if (cur != null && cur.isTvReady()) {
                cur.setDolbyVisionTmax(dvGain, dvSize);
                return;
            }
            XgimiHardwareBridge tmp = new XgimiHardwareBridge();
            try {
                tmp.connect();
                if (tmp.isTvReady()) {
                    tmp.setDolbyVisionTmax(dvGain, dvSize);
                }
            } finally {
                tmp.disconnect();
            }
        }, "DynEngineDvTmax");
        t.setDaemon(true);
        t.start();
    }

    /** With the engine off nothing is written: the loop applies the setting when it starts. */
    private void applyHardwareHdrDtmAsync(final boolean enableDtm) {
        if (bypassActive || !workerRunning) return;
        Thread t = new Thread(() -> {
            XgimiHardwareBridge cur = bridge;
            if (cur != null && cur.isTvReady()) originals.setTone(cur, enableDtm);
        }, "DynEngineHdrDtm");
        t.setDaemon(true);
        t.start();
    }

    private boolean setDolbyVisionPicModeAsync(final int mode) {
        if (mode < 0 || mode > 2) return false;
        Thread t = new Thread(() -> {
            XgimiHardwareBridge cur = bridge;
            if (cur != null && cur.isTvReady()) {
                cur.setDolbyVisionPicMode(mode);
                return;
            }
            XgimiHardwareBridge tmp = new XgimiHardwareBridge();
            try {
                tmp.connect();
                if (tmp.isTvReady()) {
                    tmp.setDolbyVisionPicMode(mode);
                }
            } finally {
                tmp.disconnect();
            }
        }, "DynEngineDvMode");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private void applyHardwareIrisAsync(final int irisMode) {
        final int hwLevel = ConfigStore.irisModeToHardwareLevel(irisMode);
        irisWriteGraceUntilMs = SystemClock.elapsedRealtime() + 3000L;
        lastObservedHwIris = hwLevel;
        Thread t = new Thread(() -> {
            XgimiHardwareBridge cur = bridge;
            if (cur != null && cur.isTvReady()) {
                cur.setIrisLevel(hwLevel);
                int actual = cur.getIrisLevel();
                if (actual >= 0) lastObservedHwIris = actual;
                return;
            }
            XgimiHardwareBridge tmp = new XgimiHardwareBridge();
            try {
                tmp.connect();
                if (tmp.isTvReady()) {
                    tmp.setIrisLevel(hwLevel);
                    int actual = tmp.getIrisLevel();
                    if (actual >= 0) lastObservedHwIris = actual;
                    if (!workerRunning) {
                        TelemetrySnapshot prev = TELEMETRY.get();
                        TelemetrySnapshot next = new TelemetrySnapshot();
                        if (prev != null) {
                            next.isHdr = prev.isHdr;
                            next.ceilingLaser = prev.ceilingLaser;
                            next.appliedLaser = prev.appliedLaser;
                            next.bypassActive = prev.bypassActive;
                            next.fftbState = prev.fftbState;
                            next.nativeDbleType = prev.nativeDbleType;
                            next.hdrDyTone = prev.hdrDyTone;
                        }
                        next.serviceRunning = false;
                        next.hwIrisLevel = actual;
                        next.timestampMs = SystemClock.elapsedRealtime();
                        TELEMETRY.set(next);
                    }
                }
            } finally {
                tmp.disconnect();
            }
        }, "DynEngineIrisSet");
        t.setDaemon(true);
        t.start();
    }

    public static void toggleHud(Context ctx) {
        DynamicEngineService inst = sInstance;
        if (inst != null) {
            inst.toggleHudDirect();
            return;
        }
        ConfigStore store = new ConfigStore(ctx);
        ConfigStore.Settings cfg = store.load();
        cfg.hudEnabled = !cfg.hudEnabled;
        store.save(cfg);
        CONFIG_REVISION++;
        if (cfg.enabled) syncFromConfig(ctx);
    }

    public void toggleHudDirect() {
        ConfigStore.Settings cfg = configStore.load();
        cfg.hudEnabled = !cfg.hudEnabled;
        configStore.save(cfg);
        activeSettings = cfg;
        CONFIG_REVISION++;
        if (overlay != null) {
            overlay.setHudVisible(cfg.enabled && cfg.hudEnabled);
        }
    }

    private final WebControlServer.Backend webBackend = new WebControlServer.Backend() {
        @Override
        public PresetBook getPresets() {
            return configStore.loadPresets();
        }

        @Override
        public void updatePresets(PresetBook book) {
            configStore.savePresets(book);
            CONFIG_REVISION++;
        }

        @Override
        public ProfilePresets getProfilePresets() {
            return configStore.loadProfilePresets();
        }

        @Override
        public void updateProfilePresets(ProfilePresets presets) {
            configStore.saveProfilePresets(presets);
            CONFIG_REVISION++;
        }

        @Override
        public ConfigStore.Settings getSettings() {
            ConfigStore.Settings cur = activeSettings;
            return cur != null ? cur : configStore.load();
        }

        @Override
        public void updateSettings(ConfigStore.Settings next) {
            ConfigStore.Settings prev = activeSettings;
            boolean irisChanged = (prev == null || prev.irisMode != next.irisMode);
            boolean dvScreenChanged = (prev == null
                    || prev.dvScreenSizeInches != next.dvScreenSizeInches
                    || prev.dvScreenGainPct != next.dvScreenGainPct);
            boolean dtmChanged = (prev == null || prev.hdr10UseNativeDtm != next.hdr10UseNativeDtm);
            int curProf = activeSignalProfile;
            if (irisChanged && prev != null
                    && prev.irisModeForProfile(curProf) == next.irisModeForProfile(curProf)) {
                next.setIrisModeForProfile(curProf, next.irisMode);
            }
            configStore.save(next);
            activeSettings = next;
            CONFIG_REVISION++;
            LookaheadStore la = lookahead;
            if (la != null) la.setNasUrl(next.lookaheadNasUrl);
            if (irisChanged) {
                applyHardwareIrisAsync(next.irisMode);
            }
            if (dvScreenChanged) {
                applyHardwareDolbyTmaxAsync(next.dvScreenSizeInches, next.dvScreenGainPct);
            }
            if (dtmChanged && !bypassActive) {
                applyHardwareHdrDtmAsync(next.hdr10UseNativeDtm);
            }
            mainHandler.post(() -> applyConfigState(activeSettings));
        }

        @Override
        public long setDynamics(boolean on) {
            return DynamicEngineService.this.setDynamics(on);
        }

        @Override
        public RestoreReport shutDown() {
            FutureTask<RestoreReport> task = new FutureTask<>(DynamicEngineService.this::shutDownEngine);
            mainHandler.post(task);
            try {
                return task.get(SHUT_DOWN_WAIT_MS, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                Log.w(TAG, "shutDown failed", e);
                return RestoreReport.failed("The projector did not answer in time.");
            }
        }

        @Override
        public boolean openUninstallDialog() {
            Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(i);
                return true;
            } catch (RuntimeException e) {
                Log.w(TAG, "Uninstall dialog not available", e);
                return false;
            }
        }

        @Override
        public String receiveUpdate(InputStream in, int length) throws IOException {
            return Updater.receive(DynamicEngineService.this, in, length);
        }

        /** The settings stay as they are, so the new version carries on where this one was, and so does this one if it fails. */
        @Override
        public void installUpdate() throws IOException {
            // Only then does it end the app at once. Until someone answers a question, dimming goes on
            boolean atOnce = Updater.allowed(DynamicEngineService.this);
            FutureTask<RestoreReport> stop = new FutureTask<>(() -> atOnce && workerRunning ? stopLoopAndRestore(true) : null);
            mainHandler.post(stop);
            try {
                stop.get(SHUT_DOWN_WAIT_MS, TimeUnit.MILLISECONDS);
                Updater.install(DynamicEngineService.this);
            } catch (Exception e) {
                syncFromConfig(DynamicEngineService.this);
                throw new IOException(e);
            }
        }

        @Override
        public boolean setDolbyVisionPicMode(int mode) {
            return setDolbyVisionPicModeAsync(mode);
        }

        @Override
        public TelemetrySnapshot getTelemetry() {
            return TELEMETRY.get();
        }

        @Override
        public String setMeasureHold(MeasureHold hold) {
            if (hold != null && !workerRunning) return "The app is idle. Switch it on first.";
            if (hold != null && hold.compensated) {
                String state = TELEMETRY.get().calibrationState;
                if (!"active".equals(state)) return "Calibration " + state;
            }
            if (hold != null && bypassActive) setBypassDirect(false);
            measureHold = hold;
            return null;
        }

        @Override
        public boolean isBypassActive() {
            return bypassActive;
        }

        @Override
        public void setBypassActive(boolean bypass) {
            setBypassDirect(bypass);
        }

        @Override
        public LookaheadStore.Status getLookaheadStatus() {
            LookaheadStore la = lookahead;
            return la != null ? la.status() : new LookaheadStore.Status(false, "", 0, 0, false, Collections.emptyList());
        }

        @Override
        public LookaheadStore.FilmInfo uploadLookahead(String name, byte[] data) throws IOException {
            LookaheadStore la = lookahead;
            if (la == null) throw new IllegalArgumentException("Not available");
            return la.upload(name, data);
        }

        @Override
        public boolean deleteLookahead(String name) {
            LookaheadStore la = lookahead;
            return la != null && la.delete(name);
        }

        @Override
        public byte[] getLookaheadCover(String name) {
            LookaheadStore la = lookahead;
            return la != null ? la.coverFor(name) : null;
        }
    };

    public static void syncFromConfig(Context ctx) {
        ConfigStore store = new ConfigStore(ctx);
        ConfigStore.Settings cfg = store.load();
        boolean run = shouldRunService(cfg);
        Intent i = new Intent(ctx, DynamicEngineService.class);
        i.setAction(run ? ACTION_START : ACTION_STOP);
        if (run) Anchor.switchOn(ctx);
        try {
            if (run) {
                ctx.startForegroundService(i);
                return;
            }
        } catch (IllegalStateException e) { // From the background Android may refuse the permanent kind only
            RunLog.add("permanent service refused: " + e);
        }
        try {
            ctx.startService(i);
        } catch (IllegalStateException e) {
            RunLog.add("service refused: " + e);
        }
    }

    private void stayInForeground(String text) {
        try {
            startForeground(NOTIF_ID, buildNotification(text));
        } catch (RuntimeException e) {
            RunLog.add("permanent service refused: " + e);
        }
    }

    public static void toggleOverlayPanel(Context ctx) {
        DynamicEngineService inst = sInstance;
        if (inst != null) {
            inst.toggleOverlayPanelDirect();
            return;
        }
        Intent i = new Intent(ctx, DynamicEngineService.class);
        i.setAction(ACTION_TOGGLE_PANEL);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public void toggleOverlayPanelDirect() {
        if (overlay != null) {
            overlay.togglePanel();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        configStore = new ConfigStore(this);
        originals = new ProjectorOriginals(configStore.originalsStore());
        activeSettings = configStore.load();
        File filesDir = getFilesDir();
        File laDir = (filesDir != null && !".".equals(filesDir.getPath())) ? new File(filesDir, "lookahead") : null;
        lookahead = new LookaheadStore(laDir);
        lookahead.setNasUrl(activeSettings.lookaheadNasUrl);
        ensureNotificationChannel();
        overlay = new OverlayController(this, configStore, new OverlayController.Callback() {
            @Override
            public void onConfigChanged() {
                ConfigStore.Settings prev = activeSettings;
                ConfigStore.Settings next = configStore.load();
                int curProf = activeSignalProfile;
                if (prev != null && prev.irisMode != next.irisMode
                        && prev.irisModeForProfile(curProf) == next.irisModeForProfile(curProf)) {
                    next.setIrisModeForProfile(curProf, next.irisMode);
                    configStore.save(next);
                }
                CONFIG_REVISION++;
                if (prev != null && prev.irisMode != next.irisMode) {
                    applyHardwareIrisAsync(next.irisMode);
                }
                if (prev != null && (prev.dvScreenSizeInches != next.dvScreenSizeInches
                        || prev.dvScreenGainPct != next.dvScreenGainPct)) {
                    applyHardwareDolbyTmaxAsync(next.dvScreenSizeInches, next.dvScreenGainPct);
                }
                if (prev != null && prev.hdr10UseNativeDtm != next.hdr10UseNativeDtm && !bypassActive) {
                    applyHardwareHdrDtmAsync(next.hdr10UseNativeDtm);
                }
                applyConfigState(next);
            }

            @Override
            public void onHudToggled(boolean enabled) {
                ConfigStore.Settings next = configStore.load();
                activeSettings = next;
                CONFIG_REVISION++;
                overlay.setHudVisible(next.enabled && enabled);
            }
        });
    }

    private void applyConfigState(ConfigStore.Settings next) {
        activeSettings = next;
        syncWebServerLocked(next);
        if (next.enabled) {
            stayInForeground("Active — Laser + 256-pt LUT + FFTB");
            startLoop();
            overlay.setHudVisible(next.hudEnabled);
        } else {
            overlay.setHudVisible(false);
            if (workerRunning) stopLoopAndRestore(false);
            if (next.webUiEnabled) {
                stayInForeground("Web Remote Active — port " + next.webUiPort);
            } else {
                stopForeground(true);
                stopSelf();
            }
        }
    }

    private synchronized void syncWebServerLocked(ConfigStore.Settings cfg) {
        if (cfg != null && cfg.webUiEnabled) {
            if (webServer == null || !webServer.isRunning() || webServer.getPort() != cfg.webUiPort) {
                if (webServer != null) {
                    webServer.stop();
                    webServer = null;
                }
                try {
                    webServer = new WebControlServer(cfg.webUiPort, webBackend);
                    webServer.start();
                    registerNsdLocked(webServer.getPort());
                    Log.i(TAG, "WebControlServer started on port " + webServer.getPort());
                } catch (Throwable t) {
                    Log.w(TAG, "Failed to start WebControlServer: " + t.getMessage());
                    RunLog.add("the page could not start: " + t);
                    webServer = null;
                }
            }
        } else if (webServer != null) {
            unregisterNsdLocked();
            webServer.stop();
            webServer = null;
            Log.i(TAG, "WebControlServer stopped");
        }
    }

    private void registerNsdLocked(int port) {
        unregisterNsdLocked();
        try {
            NsdManager mgr = (NsdManager) getSystemService(Context.NSD_SERVICE);
            if (mgr == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName("XGIMI Titan Noir Dynamic Engine");
            info.setServiceType("_xgimi-dyn._tcp.");
            info.setPort(port);
            NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo s) {}
                @Override public void onRegistrationFailed(NsdServiceInfo s, int err) {}
                @Override public void onServiceUnregistered(NsdServiceInfo s) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo s, int err) {}
            };
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
            nsdManager = mgr;
            nsdListener = listener;
        } catch (Throwable ignored) {}
    }

    private void unregisterNsdLocked() {
        NsdManager mgr = nsdManager;
        NsdManager.RegistrationListener l = nsdListener;
        nsdManager = null;
        nsdListener = null;
        if (mgr != null && l != null) {
            try { mgr.unregisterService(l); } catch (Throwable ignored) {}
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null) ? intent.getAction() : null;
        if (intent == null) RunLog.add("brought back by Android");
        ConfigStore.Settings prevStart = activeSettings;
        ConfigStore.Settings loadedStart = configStore.load();
        activeSettings = loadedStart;
        if (prevStart != null && prevStart.irisMode != loadedStart.irisMode) {
            int curProf = activeSignalProfile;
            if (prevStart.irisModeForProfile(curProf) == loadedStart.irisModeForProfile(curProf)) {
                loadedStart.setIrisModeForProfile(curProf, loadedStart.irisMode);
                configStore.save(loadedStart);
            }
            applyHardwareIrisAsync(loadedStart.irisMode);
        }
        if (prevStart != null && prevStart.hdr10UseNativeDtm != loadedStart.hdr10UseNativeDtm && !bypassActive) {
            applyHardwareHdrDtmAsync(loadedStart.hdr10UseNativeDtm);
        }

        if (ACTION_TOGGLE_PANEL.equals(action)) {
            syncWebServerLocked(activeSettings);
            if (!activeSettings.enabled && Build.VERSION.SDK_INT >= 26) {
                stayInForeground(activeSettings.webUiEnabled
                                ? ("Web Remote Active — port " + activeSettings.webUiPort)
                                : "Quick-Tune Overlay");
            }
            overlay.togglePanel();
            if (activeSettings.enabled) {
                stayInForeground("Active — Laser + 256-pt LUT + FFTB");
                startLoop();
                overlay.setHudVisible(activeSettings.hudEnabled);
            }
            return shouldRunService(activeSettings) ? START_STICKY : START_NOT_STICKY;
        }

        if (ACTION_STOP.equals(action) || !shouldRunService(activeSettings)) {
            overlay.setHudVisible(false);
            overlay.hidePanel();
            if (webServer != null) {
                webServer.stop();
                webServer = null;
            }
            stopLoopAndRestore(true);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        syncWebServerLocked(activeSettings);
        if (activeSettings.enabled) {
            stayInForeground("Active — Laser + 256-pt LUT + FFTB");
            startLoop();
            overlay.setHudVisible(activeSettings.hudEnabled);
        } else {
            overlay.setHudVisible(false);
            stayInForeground("Web Remote Active — port " + activeSettings.webUiPort);
            RunLog.state(RunLog.ENGINE_OFF, false);
            // A run that was killed or crashed may have left the laser dimmed
            if (workerRunning || configStore.isHardwareSessionDirty()) {
                stopLoopAndRestore(false);
            }
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        RunLog.add("start screen removed on the projector");
    }

    @Override
    public void onDestroy() {
        RunLog.add("service ended");
        sInstance = null;
        unregisterNsdLocked();
        if (webServer != null) {
            webServer.stop();
            webServer = null;
        }
        if (overlay != null) {
            overlay.hidePanel();
            overlay.setHudVisible(false);
        }
        stopLoopAndRestore(true);
        LookaheadStore la = lookahead;
        if (la != null) la.close();
        writer.close();
        RunLog.state(RunLog.UNUSED, false);
        super.onDestroy();
    }

    /** Timing diagnostics only (no PIN or network details). Optional argument: reset. */
    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter writer, String[] args) {
        if (args != null && args.length > 0 && "reset".equals(args[0])) {
            stats.reset();
            writer.println("XgimiDynTiming reset");
            return;
        }
        TelemetrySnapshot t = TELEMETRY.get();
        writer.println("XgimiDynState running=" + t.serviceRunning + " hdr=" + t.isHdr
                + " laser=" + t.appliedLaser + "/" + t.ceilingLaser + " fftb=" + t.fftbState
                + " vss=" + t.vssBackend + " error=" + t.lastError);
        writer.print(stats.format());
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** Turns the engine off for good, always restoring, even if the loop was not running. Main thread only. */
    private RestoreReport shutDownEngine() {
        ConfigStore.Settings next = activeSettings.copy();
        next.enabled = false;
        configStore.save(next);
        activeSettings = next;
        CONFIG_REVISION++;
        RestoreReport report = stopLoopAndRestore(true);
        applyConfigState(next);
        return report;
    }

    private synchronized void startLoop() {
        // A loop that gave up after repeated errors leaves a dead thread behind and may start again
        if (workerRunning && workerThread != null && workerThread.isAlive()) return;
        originals.allowEngine();
        workerRunning = true;
        measureHold = null; // A request that raced with the last stop must not pin this run
        workerThread = new Thread(this::runControlLoop, "DynEngineLoop");
        workerThread.start();
    }

    private synchronized RestoreReport stopLoopAndRestore(boolean hidePanelToo) {
        workerRunning = false;
        measureHold = null;
        bypassActive = false;
        Thread t = workerThread;
        workerThread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(1200L); } catch (InterruptedException ignored) {}
        }
        stopIoThreads(); // After this nothing else can write, so the restore below is final
        if (overlay != null) {
            overlay.setHudVisible(false);
            if (hidePanelToo) overlay.hidePanel();
        }
        RestoreReport report = restoreHardwareBaseline();
        for (int i = 0; i < 3 && !report.complete(); i++) {
            SystemClock.sleep(300L);
            report = restoreHardwareBaseline();
        }
        originals.giveBack(bridge, report);
        closeCaptureQuietly();
        LookaheadStore la = lookahead;
        if (la != null) la.resetTracking();
        RunLog.state(RunLog.ENGINE_OFF, false);
        if (bridge != null) {
            bridge.disconnect();
            bridge = null;
        }
        TelemetrySnapshot snap = new TelemetrySnapshot();
        snap.serviceRunning = false;
        snap.revision = CONFIG_REVISION;
        snap.timestampMs = SystemClock.elapsedRealtime();
        TELEMETRY.set(snap);
        if (overlay != null && overlay.isPanelVisible()) {
            overlay.updateTelemetry(snap);
        }
        return report;
    }

    private void stopIoThreads() {
        StatusPoller sp = poller;
        if (sp != null) sp.close();
        OutputPump op = pump;
        if (op != null) op.close();
    }

    /** One round of slow status reads. */
    private static final class Status {
        int hdrState;
        int[] lumens;       // null when skipped or unreadable
        int lumensMode;
        int hdrType;
        int pictureMode;
        int hdrDyTone;
        int dbleType;
        int hwIrisLevel = -1;
        int dvTmaxSize = -1;
        int dvTmaxGain = -1;
        int dvPicMode = -1;
        int[] hwRgb;
    }

    private final class StatusPoller extends Thread {
        final AtomicReference<Status> latest = new AtomicReference<>();
        private final XgimiHardwareBridge hw;
        private volatile boolean closed;
        private boolean fast;
        private Status last;

        StatusPoller(XgimiHardwareBridge hw) {
            super("DynEngineStatus");
            this.hw = hw;
        }

        synchronized void setFast(boolean on) {
            if (fast != on) {
                fast = on;
                notifyAll();
            }
        }

        synchronized void close() {
            closed = true;
            notifyAll();
        }

        /**
         * The currents together with their level. While the light glides the laser stands still between two pictures
         * only. After a larger step, or if somebody else may have moved it, the currents may still be those of before.
         */
        private void readCurrents(Status s) throws InterruptedException {
            boolean same = last != null && last.pictureMode == s.pictureMode && last.hdrType == s.hdrType
                    && last.lumensMode == s.lumensMode && last.lumens != null && s.lumens != null && last.lumens[2] == s.lumens[2];
            last = s;
            if (!same) return;
            int earlier = writer.laser();
            Thread.sleep(100L);
            for (int tries = 0; tries < 8; tries++, Thread.sleep(10L)) {
                int level = gate == Gate.OPEN ? writer.settledLaser() : -1;
                if (level <= 0) continue;
                int[] rgb = hw.getCurHwCurrentRgb();
                if (writer.settledLaser() != level) continue;
                if (Math.abs(level - earlier) <= 4) currents.read(level, baselineCeilingLaser, rgb);
                return;
            }
        }

        @Override
        public void run() {
            while (!closed) {
                long t0 = System.nanoTime();
                try {
                    Status s = new Status();
                    s.hdrState = hw.readHdrState();
                    s.lumens = hw.refreshDisplayBounds();
                    s.lumensMode = hw.getRawDlpLumensMode();
                    s.hdrType = hw.getHdrType();
                    s.pictureMode = hw.getPictureMode();
                    s.hdrDyTone = hw.getHdrDyToneStatus();
                    s.dbleType = hw.getDynamicBlackType();
                    s.hwIrisLevel = hw.getIrisLevel();
                    s.dvTmaxSize = hw.getDolbyVisionTmaxSize();
                    s.dvTmaxGain = hw.getDolbyVisionTmaxGain();
                    s.dvPicMode = hw.getDolbyVisionPicMode();
                    s.hwRgb = hw.getCurHwCurrentRgb();
                    if (!closed) latest.set(s);
                    if (!closed && !fast) readCurrents(s);
                } catch (Throwable t) {
                    Log.w(TAG, "Status poll failed: " + t);
                }
                stats.recordNs(LoopStats.STATUS_POLL, t0, System.nanoTime());
                synchronized (this) {
                    if (closed) return;
                    try {
                        wait(fast ? SIGNAL_CONFIRM_MS : 500L);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }
    }

    private boolean isCurrentWorker() {
        return workerRunning && Thread.currentThread() == workerThread;
    }

    /** Runs the loop; on an unexpected error, restores laser + LUT first, then retries a few times. */
    private void runControlLoop() {
        int failures = 0;
        while (isCurrentWorker()) {
            long startedMs = SystemClock.elapsedRealtime();
            try {
                try {
                    runControlLoopBody();
                } finally {
                    stopIoThreads();
                }
                return;
            } catch (Throwable t) {
                Log.e(TAG, "Control loop error; restoring laser and LUT", t);
                RunLog.add("engine error: " + RunLog.describe(t));
                if (!isCurrentWorker()) return; // stopLoopAndRestore() is already restoring hardware
                restoreHardwareBaseline();
                closeCaptureQuietly();
                TelemetrySnapshot snap = new TelemetrySnapshot();
                snap.lastError = "Engine error: " + t;
                snap.revision = CONFIG_REVISION;
                snap.timestampMs = SystemClock.elapsedRealtime();
                TELEMETRY.set(snap);
                if (snap.timestampMs - startedMs >= LOOP_HEALTHY_MS) failures = 0;
                if (++failures >= MAX_LOOP_FAILURES) {
                    Log.e(TAG, "Control loop failed " + failures + " times; leaving factory output until toggled");
                    originals.giveBack(bridge, new RestoreReport());
                    return;
                }
                try { Thread.sleep(1000L * failures); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void runControlLoopBody() {
        bridge = new XgimiHardwareBridge();
        bridge.connect();
        // Without the display service the ceiling would be a guess, and full laser could be far too bright.
        // Without the TV service HDR would be taken for SDR.
        while (!bridge.isDisplayReady() || !bridge.isTvReady()) {
            TelemetrySnapshot waiting = new TelemetrySnapshot();
            waiting.serviceRunning = true;
            waiting.mode = EngineMode.of(activeSettings, bypassActive, null);
            waiting.revision = CONFIG_REVISION;
            waiting.lastError = bridge.getLastError();
            waiting.timestampMs = SystemClock.elapsedRealtime();
            TELEMETRY.set(waiting);
            if (bridge.isDisplayReady()) openGate(); // The last run may have been killed during black
            try { Thread.sleep(500L); } catch (InterruptedException e) { return; }
            if (!isCurrentWorker()) return;
            bridge.connect();
        }

        int trackedLumensMode = -1;
        int trackedSysLvl = -1;
        gate = Gate.UNKNOWN; // The first light opens it

        if (bridge.isDisplayReady()) {
            int[] initInfo = bridge.refreshDisplayBounds();
            trackedLumensMode = bridge.getRawDlpLumensMode();
            trackedSysLvl = (initInfo != null) ? initInfo[2] : -1;
            // A session that never restored the laser may have left it dimmed: keep its ceiling
            boolean dirty = configStore.isHardwareSessionDirty()
                    && trackedLumensMode == configStore.getSavedLumensMode()
                    && trackedSysLvl == configStore.getSavedSysLevel();
            int previous = dirty ? configStore.getSavedCeilingLaser(bridge.getMaxLaser())
                    : (lastEngineLaser > 0 ? baselineCeilingLaser : bridge.getMaxLaser());
            baselineCeilingLaser = SignalState.ceiling(
                    initInfo, bridge.getMaxLaser(), previous, dirty || lastEngineLaser > 0);
            configStore.markHardwareSessionActive(baselineCeilingLaser, trackedLumensMode, trackedSysLvl);
        }

        boolean prevHdr = bridge.isTvReady() && bridge.isPlayingHdr();
        SignalState signal = new SignalState(prevHdr);
        if (bridge.isTvReady()) {
            baselineGammaLevel = bridge.getTvGammaLevel();
            baselineGammaWasHdr = prevHdr;
        } else {
            baselineGammaLevel = -1;
        }

        writer.startOver();
        dbleSuppressCount = 0;
        lastDbleSuppressAttemptMs = -1L;
        lightControl.reset();
        blackPicture.reset();

        ConfigStore.Settings initCfg = activeSettings;
        boolean prevBypass = false; // The loop hands over
        int hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
        int nativeDbleType;
        if (bypassActive) {
            nativeDbleType = bridge.isDisplayReady() ? bridge.getDynamicBlackType() : -1;
        } else {
            nativeDbleType = checkAndSuppressNativeDble(
                    needsDbleOff(EngineMode.of(initCfg, false, null), initCfg),
                    SystemClock.elapsedRealtime());
            boolean wantDtm = initCfg.hdr10UseNativeDtm;
            if (bridge.isTvReady() && (hdrDyTone > 0) != wantDtm) {
                originals.setTone(bridge, wantDtm);
                hdrDyTone = bridge.getHdrDyToneStatus();
            }
        }

        int hdrType = bridge.isTvReady() ? bridge.getHdrType() : 0;
        int prevProfile = ConfigStore.profileForSignal(prevHdr, hdrType);
        activeSignalProfile = prevProfile;
        int picMode = bridge.isTvReady() ? bridge.getPictureMode() : -1;
        int hwIris = bridge.isTvReady() ? bridge.getIrisLevel() : -1;
        int dvTmaxSize = bridge.isTvReady() ? bridge.getDolbyVisionTmaxSize() : -1;
        int dvTmaxGain = bridge.isTvReady() ? bridge.getDolbyVisionTmaxGain() : -1;
        int dvPicMode = bridge.isTvReady() ? bridge.getDolbyVisionPicMode() : -1;
        int[] cachedHwRgb = bridge.getCurHwCurrentRgb();
        if (hwIris >= 0) {
            lastObservedHwIris = hwIris;
            int hwMode = ConfigStore.hardwareLevelToIrisMode(hwIris);
            ConfigStore.Settings curStart = activeSettings;
            if (hwMode >= 0 && curStart != null && curStart.irisMode != hwMode
                    && SystemClock.elapsedRealtime() >= irisWriteGraceUntilMs) {
                ConfigStore.Settings synced = curStart.copy();
                synced.applyIrisPreset(hwMode);
                ConfigStore.applyScreenBaselineBoth(synced, false);
                configStore.save(synced);
                activeSettings = synced;
                CONFIG_REVISION++;
            }
        }

        final StatusPoller status = new StatusPoller(bridge);
        final OutputPump output = new OutputPump(f -> {
            if (!writer.holds(f.lut, f.laser)) writer.write(f.lut, f.laser);
        });
        final double[] horizonNeed = new double[LookaheadStore.HORIZON_BUCKETS];
        final double[] horizonApl = new double[LookaheadStore.HORIZON_BUCKETS];
        poller = status;
        pump = output;
        if (!isCurrentWorker()) return;
        status.start();
        output.start();

        long lastReconnectMs = 0L;
        CaptureRetry captureRetry = new CaptureRetry();
        int consecutiveCaptureFailures = 0;

        long prevTickStartNs = 0L;
        boolean prevHolding = false;
        EngineMode prevMode = null;
        while (isCurrentWorker()) {
            long tickStartNs = System.nanoTime();
            if (prevTickStartNs != 0L) stats.recordNs(LoopStats.TICK_PERIOD, prevTickStartNs, tickStartNs);
            prevTickStartNs = tickStartNs;
            long nowMs = SystemClock.elapsedRealtime();
            long curConfigRev = CONFIG_REVISION; // Read before the settings: a snapshot must never claim newer ones
            ConfigStore.Settings cfg = activeSettings;
            if (!cfg.enabled) break;
            // Read once per tick: all three inputs may change at any time
            final MeasureHold measureNow = measureHold;
            final EngineMode mode = EngineMode.of(cfg, bypassActive, measureNow);
            final MeasureHold hold = (mode == EngineMode.REFERENCE) ? REFERENCE_HOLD : measureNow;
            final boolean bypassNow = mode == EngineMode.STOCK;
            output.throwIfFailed();

            if ((!bridge.isDisplayReady() || !bridge.isLutReady() || !bridge.isTvReady())
                    && nowMs - lastReconnectMs >= 500L) {
                lastReconnectMs = nowMs;
                boolean outputLost = !bridge.isDisplayReady() || !bridge.isLutReady();
                bridge.connect();
                if (outputLost) {
                    gate = Gate.UNKNOWN; // Restarted without our laser and LUT, and perhaps with the laser off
                    output.runExclusive(writer::forget);
                    prevBypass = false; // Hands over again
                }
            }

            // Results of the status thread (~500 ms, faster while a signal switch is being confirmed)
            final Status st = status.latest.getAndSet(null);
            if (st != null) {
                boolean nowHdr = signal.update(st.hdrState);
                status.setFast(signal.isPending());
                if (nowHdr != prevHdr) {
                    // Signal mode changed (SDR <-> HDR10): pure RAM-only identity LUT reset (never touch NVRAM gamma)
                    blackPicture.reset();
                    currents.reset();
                    LookaheadStore laHdr = lookahead;
                    if (laHdr != null) laHdr.resetTracking();
                    final boolean stock = prevBypass; // Not before it was handed over
                    output.runExclusive(() -> {
                        lightControl.reset();
                        if (stock) {
                            if (bridge.isDisplayReady()) {
                                originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_ON);
                            }
                            if (bridge.isTvReady()) {
                                originals.setTone(bridge, true);
                            }
                        } else if (!bypassNow) {
                            writer.write(DynamicLutSolver.gray(DynamicLutSolver.sharedIdentityLut()), baselineCeilingLaser);
                            if (gate != Gate.OPEN) openGate();
                            boolean wantDtm = cfg.hdr10UseNativeDtm;
                            if (bridge.isTvReady() && (bridge.getHdrDyToneStatus() > 0) != wantDtm) {
                                originals.setTone(bridge, wantDtm);
                            }
                        }
                        writer.forget();
                    });
                    try { Thread.sleep(150L); } catch (InterruptedException ignored) { break; }
                    if (bridge.isDisplayReady()) {
                        int[] hdrInfo = bridge.refreshDisplayBounds();
                        int switchedMode = bridge.getRawDlpLumensMode();
                        if (!bypassNow) {
                            baselineCeilingLaser = SignalState.ceiling(
                                    hdrInfo, bridge.getMaxLaser(), baselineCeilingLaser, lastEngineLaser > 0);
                        }
                        trackedLumensMode = switchedMode;
                        if (hdrInfo != null) trackedSysLvl = hdrInfo[2];
                        configStore.markHardwareSessionActive(
                                baselineCeilingLaser, trackedLumensMode, trackedSysLvl);
                    }
                    if (bridge.isTvReady()) {
                        baselineGammaLevel = bridge.getTvGammaLevel();
                        baselineGammaWasHdr = nowHdr;
                        hdrDyTone = bridge.getHdrDyToneStatus();
                    }
                    prevHdr = nowHdr;
                } else if (!bypassNow && st.lumens != null) {
                    // Track user brightness / Eco mode / Eye-Protection changes dynamically
                    int ceiling = SignalState.ceiling(
                            st.lumens, bridge.getMaxLaser(), baselineCeilingLaser, lastEngineLaser > 0);
                    if (ceiling != baselineCeilingLaser || st.lumensMode != trackedLumensMode
                            || st.lumens[2] != trackedSysLvl) {
                        trackedLumensMode = st.lumensMode;
                        trackedSysLvl = st.lumens[2];
                        baselineCeilingLaser = ceiling;
                        output.runExclusive(writer::forget); // A mode change may have moved the DAC
                        configStore.markHardwareSessionActive(
                                baselineCeilingLaser, trackedLumensMode, trackedSysLvl);
                    }
                }
                hdrType = st.hdrType;
                if (st.pictureMode >= 0 && st.pictureMode != picMode) {
                    // The firmware loads laser, curve and tone mapping of the new picture mode
                    picMode = st.pictureMode;
                    currents.reset();
                    output.runExclusive(() -> {
                        writer.startOver();
                        if (!bypassNow && st.hdrDyTone >= 0 && (st.hdrDyTone > 0) != cfg.hdr10UseNativeDtm) {
                            originals.setTone(bridge, cfg.hdr10UseNativeDtm);
                        }
                    });
                }
                hdrDyTone = st.hdrDyTone;
                cachedHwRgb = st.hwRgb;
                nativeDbleType = st.dbleType;
                int curProfile = ConfigStore.profileForSignal(prevHdr, hdrType);
                activeSignalProfile = curProfile;
                if (curProfile != prevProfile) {
                    prevProfile = curProfile;
                    if (!bypassNow && cfg.autoIrisPerFormat) {
                        int wantedIris = cfg.irisModeForProfile(curProfile);
                        if (wantedIris != cfg.irisMode) {
                            ConfigStore.Settings synced = cfg.copy();
                            synced.applyIrisPreset(wantedIris);
                            ConfigStore.applyScreenBaselineBoth(synced, false);
                            configStore.save(synced);
                            activeSettings = synced;
                            CONFIG_REVISION++;
                            applyHardwareIrisAsync(wantedIris);
                        }
                    }
                }
                if (st.dvTmaxSize >= 0) dvTmaxSize = st.dvTmaxSize;
                if (st.dvTmaxGain >= 0) dvTmaxGain = st.dvTmaxGain;
                if (st.dvPicMode >= 0) dvPicMode = st.dvPicMode;
                if (st.hwIrisLevel >= 0) {
                    hwIris = st.hwIrisLevel;
                    if (hwIris != lastObservedHwIris && nowMs >= irisWriteGraceUntilMs) {
                        lastObservedHwIris = hwIris;
                        int hwMode = ConfigStore.hardwareLevelToIrisMode(hwIris);
                        if (hwMode >= 0 && hwMode != cfg.irisMode) {
                            ConfigStore.Settings synced = cfg.copy();
                            synced.applyIrisPreset(hwMode);
                            synced.setIrisModeForProfile(curProfile, hwMode);
                            ConfigStore.applyScreenBaselineBoth(synced, false);
                            configStore.save(synced);
                            activeSettings = synced;
                            CONFIG_REVISION++;
                        }
                    }
                }
                if (needsDbleOff(mode, cfg) && isNativeDbleActive(st.dbleType)) {
                    final int[] dble = { st.dbleType };
                    final long dbleNowMs = nowMs;
                    output.runExclusive(() -> dble[0] = checkAndSuppressNativeDble(true, dbleNowMs));
                    nativeDbleType = dble[0];
                }
            }
            // Only the dynamics need to see the picture. In every other mode nothing of the app touches it.
            if (mode != EngineMode.DYNAMICS) {
                closeCaptureQuietly();
                captureRetry = new CaptureRetry(); // Switching on asks for the picture at once
            } else if ((vssCapture == null || !vssCapture.isOpen()) && captureRetry.due(nowMs)) {
                captureRetry.attempt(nowMs);
                RunLog.state(RunLog.OPENING, true);
                if (openCapture()) {
                    consecutiveCaptureFailures = 0;
                    RunLog.state("On, reading the picture", false);
                } else {
                    RunLog.state("On, without access to the picture", false);
                    RunLog.add("no access to the picture: " + vssCapture.getLastError());
                }
            }

            boolean captured = false;
            final int hudSkipPx = (overlay != null) ? overlay.getHudExcludePx() : 0;
            boolean laserMayGoOff = cfg.fftbEnabled && !bypassNow && hold == null && hudSkipPx == 0
                    && (overlay == null || !overlay.isPanelVisible());
            if (vssCapture != null && vssCapture.isOpen()) {
                int activeProfileForCapture = ConfigStore.profileForSignal(prevHdr, hdrType);
                int effPeakNits = Math.max(ConfigStore.PEAK_NITS_MIN, Math.round(cfg.measuredPeakNits(activeProfileForCapture) * (baselineCeilingLaser / 1000.0f)));
                captured = vssCapture.capture(
                        metrics,
                        true,
                        cfg.subtitleMaskPct,
                        laserMayGoOff,
                        hudSkipPx,
                        prevHdr,
                        effPeakNits
                );
                if (captured) {
                    stats.record(LoopStats.CAPTURE, metrics.captureMs);
                    stats.record(LoopStats.ANALYZE, metrics.analyzeMs);
                    consecutiveCaptureFailures = 0;
                    captureRetry.captured(nowMs);
                } else {
                    consecutiveCaptureFailures++;
                    if (consecutiveCaptureFailures >= MAX_TRANSIENT_CAPTURE_FAILS) {
                        RunLog.add("picture access broke off: " + vssCapture.getLastError());
                        closeCaptureQuietly();
                    }
                }
            } else {
                metrics.reset();
                consecutiveCaptureFailures = MAX_TRANSIENT_CAPTURE_FAILS;
            }

            // The capture above blocks for several frames, so timing decisions use the time it finished
            nowMs = SystemClock.elapsedRealtime();
            final char[] idLutRef = DynamicLutSolver.sharedIdentityLut();
            final char[][] idRgb = DynamicLutSolver.gray(idLutRef);

            // Transition cleanly between App mode (DBLE+DTM OFF) and Stock mode (DBLE+DTM ON)
            // Handled before lightControl observes the next frame so leaving Stock mode starts fresh.
            if (bypassNow && !prevBypass) {
                blackPicture.reset();
                final boolean[] done = new boolean[1];
                output.runExclusive(() -> {
                    writer.write(idRgb, baselineCeilingLaser);
                    done[0] = openGate() && writer.holds(idRgb, baselineCeilingLaser);
                    if (!done[0]) return; // Refused: again with the next round
                    if (bridge.isDisplayReady()) {
                        originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_ON);
                    }
                    if (bridge.isTvReady()) {
                        originals.setTone(bridge, true);
                    }
                    writer.forget();
                });
                nativeDbleType = bridge.isDisplayReady() ? bridge.getDynamicBlackType() : -1;
                hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
                prevBypass = done[0];
            } else if (!bypassNow && prevMode == EngineMode.STOCK) {
                output.runExclusive(() -> {
                    if (bridge.isDisplayReady()) {
                        originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_OFF);
                    }
                    if (bridge.isTvReady()) {
                        originals.setTone(bridge, cfg.hdr10UseNativeDtm);
                    }
                    lightControl.reset();
                    blackPicture.reset();
                    writer.forget();
                });
                nativeDbleType = bridge.isDisplayReady() ? bridge.getDynamicBlackType() : -1;
                hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
                prevBypass = false;
            }

            if (mode.holdsLaser() != prevHolding) {
                prevHolding = mode.holdsLaser();
                blackPicture.reset();
                lightControl.reset();
                LookaheadStore laHold = lookahead;
                if (laHold != null) laHold.resetTracking();
            }

            final LaserCalibration calibration = LaserCalibration.active(cfg, prevHdr, hdrType, baselineCeilingLaser);
            final LaserCalibration dimming = LaserCalibration.forDimming(cfg, prevHdr, hdrType, baselineCeilingLaser, currents);
            final int lowestKnown = calibration != null ? calibration.floorLaser() : currents.lowest(baselineCeilingLaser);
            LightControl.Light light = null; // What the picture needs; null = unknown for now, leave everything as it is
            if (!bypassNow && hold == null) {
                boolean blind = consecutiveCaptureFailures >= MAX_TRANSIENT_CAPTURE_FAILS; // e.g. DRM: it may need everything
                if (captured || blind) {
                    boolean wasOff = blackPicture.isOff();
                    blackPicture.next(laserMayGoOff && captured && metrics.maxRgb <= BlackPicture.BLACK, nowMs);
                    // While the laser is off nobody sees the light change, so the first picture after it starts anew
                    if (wasOff || blackPicture.isOff()) lightControl.reset();
                    int floor = Math.max(cfg.dimmingFloor(ConfigStore.PROFILE_SDR), lowestKnown);
                    LookaheadStore la = lookahead;
                    int hLen = 0;
                    if (captured && !prevHdr && dimming != null && la != null) {
                        la.observe(metrics, nowMs);
                        if (!blackPicture.isOff()) {
                            hLen = la.fillHorizon(horizonNeed, horizonApl, dimming.gamma(), LookaheadStore.HORIZON_BUCKETS);
                        }
                    }
                    if (hLen >= 2) {
                        light = lightControl.next(dimming, metrics, nowMs, floor, baselineCeilingLaser,
                                horizonNeed, horizonApl, hLen, la.lockedBucketMs());
                    } else {
                        light = lightControl.next(dimming, captured ? metrics : null, nowMs, floor, baselineCeilingLaser);
                    }
                }
            }

            final char[][] onProjector = writer.curves();
            int outLaser = writer.laser() > 0 ? writer.laser() : baselineCeilingLaser;
            char[] outLut = onProjector != null ? onProjector[1] : idLutRef;
            char[][] heldRgb = null;
            double outGain = (light != null) ? light.curve.linearGain : 1.0;
            double outRatio = (light != null) ? light.curve.opticalLevel : 1.0;

            if (mode != prevMode) {
                prevMode = mode;
                if (mode != EngineMode.DYNAMICS) RunLog.state(mode.toString(), false);
                if (needsDbleOff(mode, cfg)) {
                    // Ask now: the last status round may be older than this switch
                    final int[] dble = new int[1];
                    lastDbleSuppressAttemptMs = -1L;
                    final long dbleNowMs = nowMs;
                    output.runExclusive(() -> dble[0] = checkAndSuppressNativeDble(true, dbleNowMs));
                    nativeDbleType = dble[0];
                }
            }

            boolean heldCompensated = false;
            if (hold != null) {
                outLaser = Math.max(HW_MIN_LASER, Math.min(baselineCeilingLaser, hold.laser));
                heldCompensated = hold.compensated && calibration != null;
                // Below the lowest measurement there is nothing to compensate from
                if (heldCompensated) outLaser = Math.max(outLaser, calibration.floorLaser());
                DynamicLutSolver.Result held = heldCompensated ? calibration.compensation(outLaser) : null;
                outLut = (held != null) ? held.lut : idLutRef;
                heldRgb = (held != null) ? held.rgb : idRgb;
                outGain = (held != null) ? held.linearGain : 1.0;
                outRatio = (held != null) ? held.opticalLevel : 1.0;
                show(output, heldRgb, outLaser);
            } else if (bypassNow) {
                // Leave laser and LUT untouched so native DBLE + Dynamic Tone Mapping run freely.
                outLaser = baselineCeilingLaser;
                outLut = idLutRef;
                outGain = 1.0;
                outRatio = 1.0;
            } else if (light != null) {
                if (!blackPicture.isOff()) {
                    show(output, light.curve.rgb, light.laser);
                    outLaser = light.laser;
                    outLut = light.curve.lut;
                    outGain = light.curve.linearGain;
                    outRatio = light.curve.opticalLevel;
                } else {
                    if (gate != Gate.CLOSED) {
                        final LightControl.Light lowest = light;
                        output.runExclusive(() -> {
                            writer.write(lowest.curve.rgb, lowest.laser); // What comes out of black is mostly dark
                            gate = bridge.setLaserOutputEnabled(false) ? Gate.CLOSED : Gate.UNKNOWN;
                        });
                    }
                    outLaser = HW_MIN_LASER;
                    outGain = 1.0;
                }
            }

            long tickElapsedNs = System.nanoTime() - tickStartNs;
            stats.record(LoopStats.TICK_WORK, tickElapsedNs / 1_000_000.0);

            // Publish telemetry snapshot
            TelemetrySnapshot snap = new TelemetrySnapshot();
            snap.serviceRunning = true;
            String inactive = LaserCalibration.inactiveReason(cfg, prevHdr, hdrType, baselineCeilingLaser);
            snap.calibrationState = (inactive == null) ? "active" : "not active: " + inactive;
            snap.mode = mode;
            snap.revision = curConfigRev;
            snap.measure = (mode == EngineMode.MEASURE) ? new MeasureHold(outLaser, heldCompensated) : null;
            snap.halDisplayReady = bridge.isDisplayReady();
            snap.halTvReady = bridge.isTvReady();
            snap.halLutReady = bridge.isLutReady();
            snap.outputWritten = bypassNow ? prevBypass : snap.halDisplayReady && snap.halLutReady && gate == (blackPicture.isOff() ? Gate.CLOSED : Gate.OPEN)
                    && !(needsDbleOff(mode, cfg) && isNativeDbleActive(nativeDbleType))
                    && (hold == null ? blackPicture.isOff() || writer.isComplete() : writer.holds(heldRgb, outLaser));
            snap.vssOpen = (vssCapture != null && vssCapture.isOpen());
            snap.vssBackend = (vssCapture != null) ? vssCapture.getBackendLabel() : "none";
            snap.lastError = (vssCapture != null && !snap.vssOpen)
                    ? vssCapture.getLastError()
                    : ((overlay != null && !overlay.getLastOverlayError().isEmpty())
                        ? overlay.getLastOverlayError()
                        : bridge.getLastError());
            snap.isHdr = prevHdr;
            snap.hdrType = hdrType;
            snap.pictureMode = picMode;
            snap.hdrDyTone = hdrDyTone;
            snap.nativeDbleType = nativeDbleType;
            snap.dbleSuppressCount = dbleSuppressCount;
            snap.hwIrisLevel = hwIris;
            snap.dvTmaxSize = dvTmaxSize;
            snap.dvTmaxGain = dvTmaxGain;
            snap.dvPicMode = dvPicMode;
            snap.ceilingLaser = baselineCeilingLaser;
            snap.appliedLaser = outLaser;
            if (!bypassNow) { // Native DBLE moves the laser itself
                snap.lightMeasured = calibration != null;
                snap.lightPct = blackPicture.isOff() ? 0.0 : lightPct(calibration, outLaser, baselineCeilingLaser);
                snap.floorLightPct = new double[LASER_FLOORS.length];
                for (int i = 0; i < LASER_FLOORS.length; i++) {
                    snap.floorLightPct[i] = lightPct(calibration, LASER_FLOORS[i], baselineCeilingLaser);
                }
            }
            snap.targetOpticalRatio = outRatio;
            snap.hwCurrentRgb = cachedHwRgb;
            int activeProf = ConfigStore.profileForSignal(prevHdr, hdrType);
            snap.lutCompActive = !bypassNow && !blackPicture.isOff() && !Arrays.equals(outLut, idLutRef);
            snap.linearGain = outGain;
            snap.codeScale = (!bypassNow && !blackPicture.isOff()
                    && light != null) ? light.curve.codeScale : 1.0;
            snap.sdrLutMode = cfg.sdrLutMode;
            snap.highlightKneePct = cfg.highlightKneePct(activeProf);
            snap.kneeMode = cfg.kneeMode(activeProf);
            snap.manualKneeInputPct = cfg.manualKneeInputPct(activeProf);
            snap.effectiveKneeNorm = (!bypassNow && !blackPicture.isOff()
                    && light != null) ? light.curve.effectiveKnee : (cfg.highlightKneePct(activeProf) / 100.0);
            snap.measuredPeakNits = cfg.measuredPeakNits(activeProf);
            snap.lowEndLutLiftPct = bypassNow ? 0 : cfg.lowEndLutLiftPct(activeProf);
            snap.toeMode = cfg.toeMode(activeProf);
            char[] activeLutForSnap = (outLut != null && outLut.length == 256)
                    ? outLut : DynamicLutSolver.buildIdentityLut();
            snap.lutSamples = new int[] {
                    activeLutForSnap[0], activeLutForSnap[16], activeLutForSnap[64],
                    activeLutForSnap[128], activeLutForSnap[255]
            };
            snap.lutCurve65 = DynamicLutSolver.sampleLutCurve65(activeLutForSnap);
            snap.lutLow16 = DynamicLutSolver.sampleLutLow16(activeLutForSnap);
            char[] baseLut = activeLutForSnap;
            boolean hasDtmShape = (activeProf == ConfigStore.PROFILE_HDR10 && cfg.hdr10UseNativeDtm
                    && (cfg.hdr10NativeDtmMidtonePct != 0 || cfg.hdr10NativeDtmHighlightPct != 0));
            if (!bypassNow && !blackPicture.isOff()
                    && cfg.lutCompEnabled(activeProf) && inactive != null
                    && (cfg.lowEndLutLiftPct(activeProf) != 0 || hasDtmShape)) {
                boolean effDynHdr = XgimiHardwareBridge.isDynamicHdrFormat(hdrType)
                        || (activeProf == ConfigStore.PROFILE_HDR10 && cfg.hdr10UseNativeDtm);
                boolean st2084Track = (activeProf == ConfigStore.PROFILE_HDR10
                        && !cfg.hdr10UseNativeDtm && cfg.hdr10St2084TrackEnabled);
                baseLut = DynamicLutSolver.solve(
                        outRatio,
                        true,
                        cfg.maxLinearGain(activeProf),
                        cfg.highlightKneePct(activeProf) / 100.0,
                        ConfigStore.SHADOW_OFF,
                        prevHdr,
                        0,
                        prevHdr ? ConfigStore.SDR_LUT_KNEE_COMP : cfg.sdrLutMode,
                        cfg.kneeMode(activeProf),
                        cfg.manualKneeInputPct(activeProf) / 100.0,
                        cfg.measuredPeakNits(activeProf),
                        ConfigStore.TOE_MODE_CONSTANT,
                        effDynHdr,
                        st2084Track,
                        0,
                        0
                ).lut;
            }
            snap.baseLutCurve65 = DynamicLutSolver.sampleLutCurve65(baseLut);
            snap.baseLutLow16 = DynamicLutSolver.sampleLutLow16(baseLut);
            snap.fftbState = bypassNow ? "STOCK" : (cfg.fftbEnabled ? blackPicture.label() : "OFF");
            snap.laserBlanked = !bypassNow && blackPicture.isOff();
            snap.maxRgb = captured ? metrics.maxRgb : 0;
            LookaheadStore laSnap = lookahead;
            snap.lookaheadFilm = (laSnap != null && mode == EngineMode.DYNAMICS && !prevHdr) ? laSnap.lockedFilmName() : "";
            snap.lookaheadPosSec = (laSnap != null && !snap.lookaheadFilm.isEmpty()) ? laSnap.lockedPositionSec() : 0;
            snap.lookaheadDurationSec = (laSnap != null && !snap.lookaheadFilm.isEmpty()) ? laSnap.lockedDurationSec() : 0;
            snap.lookaheadHasCover = (laSnap != null && !snap.lookaheadFilm.isEmpty()) && laSnap.lockedHasCover();
            snap.lookaheadPaused = (laSnap != null && !snap.lookaheadFilm.isEmpty()) && laSnap.isLockedPaused();
            snap.linearAplPct = captured ? metrics.linearAplPct : 0.0;
            snap.p90Pct = captured ? metrics.p90LumaPct : 0.0;
            snap.p95Pct = captured ? metrics.p95LumaPct : 0.0;
            snap.p995Pct = captured ? metrics.p995LumaPct : 0.0;
            snap.p95PeakRgbPct = captured ? metrics.p95PeakRgbPct : 0.0;
            snap.p995PeakRgbPct = captured ? metrics.p995PeakRgbPct : 0.0;
            snap.nearBlackDetailFrac = captured ? metrics.nearBlackDetailFrac : 0.0;
            snap.bypassActive = bypassNow;
            if (captured) {
                System.arraycopy(metrics.lumaHist64, 0, snap.lumaHist64, 0, FrameMetrics.HIST_BINS);
                System.arraycopy(metrics.peakRgbHist64, 0, snap.peakRgbHist64, 0, FrameMetrics.HIST_BINS);
                System.arraycopy(metrics.wfDensity, 0, snap.wfDensity, 0, FrameMetrics.WF_COLS * FrameMetrics.WF_BINS);
                System.arraycopy(metrics.wfPeakRgb64, 0, snap.wfPeakRgb64, 0, FrameMetrics.WF_COLS);
            }
            snap.loopLatencyMs = tickElapsedNs / 1_000_000f;
            snap.timestampMs = nowMs;
            TELEMETRY.set(snap);
            if (overlay != null) {
                overlay.updateTelemetry(snap);
            }

            long elapsedMs = tickElapsedNs / 1_000_000L;
            long sleepMs = Math.max(4L, TICK_STEADY_MS - elapsedMs);
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException ignored) {
                break;
            }
        }
    }

    private double lightPct(LaserCalibration measured, int laser, int ceiling) {
        LaserCalibration cal = measured != null ? measured : LaserCalibration.estimated(ceiling, currents);
        return cal == null ? 100.0 : 100.0 * cal.luminanceAt(laser);
    }

    private static boolean isNativeDbleActive(int type) {
        return type == XgimiHardwareBridge.DBLE_TYPE_ON || type == XgimiHardwareBridge.DBLE_TYPE_PAUSE;
    }

    /** The reference picture and a measurement need native DBLE off, whatever the expert page says. */
    private static boolean needsDbleOff(EngineMode mode, ConfigStore.Settings cfg) {
        return mode.holdsLaser() || mode == EngineMode.DYNAMICS && cfg.blockNativeDble;
    }

    private int checkAndSuppressNativeDble(boolean shouldBlock, long nowMs) {
        if (!bridge.isDisplayReady()) return -1;
        int curType = bridge.getDynamicBlackType();
        if (shouldBlock && (curType == XgimiHardwareBridge.DBLE_TYPE_ON
                || curType == XgimiHardwareBridge.DBLE_TYPE_PAUSE)) {
            if (lastDbleSuppressAttemptMs < 0L || (nowMs - lastDbleSuppressAttemptMs) >= 1000L) {
                lastDbleSuppressAttemptMs = nowMs;
                if (originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_OFF)) {
                    dbleSuppressCount++;
                    curType = bridge.getDynamicBlackType();
                    // Re-assert exact engine laser level on next commit in case DBLE-off touched DAC
                    writer.forget();
                }
            }
        }
        return curType;
    }

    private boolean sendLaser(int level, Runnable onSend) {
        long t0 = System.nanoTime();
        boolean sent = bridge.setLaserLevel(level, onSend);
        long t1 = System.nanoTime();
        stats.recordNs(LoopStats.LASER_WRITE, t0, t1);
        if (lastLaserWriteNs != 0L && t1 - lastLaserWriteNs < 1_000_000_000L) {
            stats.recordNs(LoopStats.OUTPUT_PERIOD, lastLaserWriteNs, t1);
        }
        lastLaserWriteNs = t1;
        if (sent) lastEngineLaser = level;
        return sent;
    }

    private boolean sendCurves(char[][] rgb) {
        long t0 = System.nanoTime();
        boolean sent = bridge.setGammaLut256Rgb(rgb[0], rgb[1], rgb[2]);
        stats.recordNs(LoopStats.LUT_WRITE, t0, System.nanoTime());
        return sent;
    }

    private boolean openGate() {
        gate = Gate.OPEN;
        if (bridge.setLaserOutputEnabled(true)) return true;
        Log.w(TAG, "setLaserOutputEnabled(true) failed; reconnecting HAL and retrying");
        bridge.connect();
        writer.forget(); // As above: a restart that only this call has noticed
        if (bridge.setLaserOutputEnabled(true)) return true;
        gate = Gate.UNKNOWN;
        return false;
    }

    /** With the laser off, first everything is put in place and then it goes on. */
    private void show(OutputPump output, char[][] rgb, int level) {
        if (gate == Gate.OPEN) {
            output.submit(new OutputPump.Frame(rgb, level));
            return;
        }
        output.runExclusive(() -> {
            writer.write(rgb, level);
            openGate();
        });
    }

    /** Gives laser and LUT back. Native DBLE and tone mapping are left alone: the loop also calls this to retry. */
    private RestoreReport restoreHardwareBaseline() {
        RestoreReport report = new RestoreReport();
        try {
            if (bridge == null) bridge = new XgimiHardwareBridge();
            bridge.connect(); // Any of the services may have restarted
            boolean gateOpen = openGate() && bridge.getScreenOnOffState() != 0;
            report.add("gate", gateOpen ? RestoreReport.State.OK : RestoreReport.State.FAILED, "");
            if (configStore.isHardwareSessionDirty()) {
                // The brightness slider may have moved since the engine last ran, so ask for it again
                int ceiling = SignalState.ceiling(bridge.refreshDisplayBounds(), bridge.getMaxLaser(),
                        configStore.getSavedCeilingLaser(bridge.getMaxLaser()), true);
                boolean written = bridge.setLaserLevel(ceiling);
                int now = written ? bridge.getLaserLevel() : -1;
                boolean back = written && (now < 0 || now >= ceiling * 0.7); // Reads back about 1.15x the level
                if (back) lastEngineLaser = ceiling;
                report.add("laser", back ? RestoreReport.State.OK : RestoreReport.State.FAILED, "" + ceiling);
            } else {
                report.add("laser", RestoreReport.State.UNCHANGED, "");
            }
            boolean lutBack = bridge.restoreIdentityLutAndGamma(baselineGammaLevel, baselineGammaWasHdr);
            report.add("lut", lutBack ? RestoreReport.State.OK : RestoreReport.State.FAILED, "");
            if (report.complete()) configStore.markHardwareSessionClean(); // Else the next start tries again
        } catch (Throwable t) {
            Log.w(TAG, "restoreHardwareBaseline err: " + t.getMessage());
            report.add("engine", RestoreReport.State.FAILED, "" + t.getMessage());
        }
        return report;
    }

    private boolean openCapture() {
        closeCaptureQuietly();
        vssCapture = new VssLumaCapture(this); // Stays when it refuses, for its error
        try {
            vssCapture.open();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "VSS open failed: " + t.getMessage());
            return false;
        }
    }

    private void closeCaptureQuietly() {
        VssLumaCapture cap = vssCapture;
        if (cap != null) {
            cap.closeQuietly();
            if (!cap.isOpen()) {
                vssCapture = null;
            }
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "XGIMI Dynamic Engine", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("XGIMI Dynamic Engine")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
