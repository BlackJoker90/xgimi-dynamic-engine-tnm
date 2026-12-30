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

import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Foreground control loop, paced by VSSCapture (~80 ms per frame on MT5877), coordinating:
 *  - Pre-LUT VSSCapture frame metrics (zero LUT feedback)
 *  - FftbEngine (Full-Frame Total Blackout with smoothstep fade & 1.5s failsafe)
 *  - JointLaserGammaEngine (phase-aligned laser write first, then 0.6ms 256-pt 12-bit LUT)
 *
 * Threads: DynEngineLoop captures and decides, DynEngineOutput (OutputPump) does every laser/LUT write
 * and fills in ramp steps between frames, DynEngineStatus polls signal and brightness state.
 *
 * Strictly RAM-only; restores baseline laser, identity LUT, and PQ gamma on disable/destroy.
 */
public final class DynamicEngineService extends Service {
    private static final String TAG = "XgimiDynService";
    private static final String CHANNEL_ID = "xgimi_dynamic_engine";
    private static final int NOTIF_ID = 3101;

    public static final String ACTION_START = "com.xgimi.dynamicengine.START";
    public static final String ACTION_STOP = "com.xgimi.dynamicengine.STOP";
    public static final String ACTION_RELOAD = "com.xgimi.dynamicengine.RELOAD";
    public static final String ACTION_TOGGLE_PANEL = "com.xgimi.dynamicengine.TOGGLE_PANEL";
    public static final String ACTION_TOGGLE_HUD = "com.xgimi.dynamicengine.TOGGLE_HUD";

    private static final long TICK_STEADY_MS = 40L; // ~25 Hz cinema-matched cadence
    private static final long TICK_FADE_MS = 25L;   // 40 Hz smooth perceptual FFTB fading
    private static final int MAX_TRANSIENT_CAPTURE_FAILS = 3;
    private static final int HW_MIN_LASER = XgimiHardwareBridge.FINE_MIN_LASER;
    private static final int FFTB_ENTRY_FRAMES = 2; // Live ticks take ~60-140 ms while the laser moves, so 2 is enough to skip a flash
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
    static final int[] LASER_FLOORS = {100, 50, 25};
    private static final MeasureHold REFERENCE_HOLD = new MeasureHold(XgimiHardwareBridge.FINE_MAX_LASER, false);

    public static final class TelemetrySnapshot {
        public EngineMode mode;              // null while the engine is off
        public boolean outputWritten;        // The hardware accepted laser and LUT of this mode
        public long revision;                // CONFIG_REVISION this tick worked with
        public double lightPct = -1.0;       // Light the laser gives now, 100 at the ceiling; negative = unknown
        public boolean lightMeasured;        // lightPct comes from the calibration, not from the laser model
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
        public double intraSceneScatterNits = 0.0;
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

        public double linearAplPct;
        public double p90Pct;
        public double p95Pct;
        public double p995Pct;
        public double p95PeakRgbPct;
        public double p995PeakRgbPct;
        public double nearBlackDetailFrac;
        public double varianceAntiPumpFactor;
        public boolean fastCutActive;
        public boolean dissolveActive;
        public boolean bypassActive;
        public boolean staticUiHold;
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
    private final JointLaserGammaEngine jointEngine = new JointLaserGammaEngine();
    private final FftbEngine fftbEngine = new FftbEngine();
    private final FrameMetrics metrics = new FrameMetrics();
    private final LoopStats stats = new LoopStats();
    private long lastLaserWriteNs = 0L;

    private volatile int baselineCeilingLaser = 1000;
    private int baselineGammaLevel = -1;
    private boolean baselineGammaWasHdr = false;
    private volatile int lastAppliedLaser = -1;
    private volatile int lastEngineLaser = -1; // Last level this engine really wrote; survives lastAppliedLaser resets
    private volatile boolean hasAppliedLut = false;
    private final char[][] lastAppliedLut = new char[3][256]; // R, G, B
    private volatile int[] invAppliedLut256 = new int[256]; // Replaced, never modified, after publishing
    private int lastResumeLaser = 200;
    private boolean laserGateNeedsOpenRetry = false;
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
        if (cfg.enabled) {
            Intent i = new Intent(ctx, DynamicEngineService.class);
            i.setAction(ACTION_TOGGLE_HUD);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        }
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
    };

    public static void syncFromConfig(Context ctx) {
        ConfigStore store = new ConfigStore(ctx);
        ConfigStore.Settings cfg = store.load();
        boolean run = shouldRunService(cfg);
        Intent i = new Intent(ctx, DynamicEngineService.class);
        i.setAction(run ? ACTION_START : ACTION_STOP);
        if (run) {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } else {
            ctx.startService(i);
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
            startForeground(NOTIF_ID, buildNotification("Active — Laser + 256-pt LUT + FFTB"));
            startLoop();
            overlay.setHudVisible(next.hudEnabled);
        } else {
            overlay.setHudVisible(false);
            if (workerRunning) stopLoopAndRestore(false);
            if (next.webUiEnabled) {
                startForeground(NOTIF_ID, buildNotification(
                        "Web Remote Active — port " + next.webUiPort));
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
                startForeground(NOTIF_ID, buildNotification(
                        activeSettings.webUiEnabled
                                ? ("Web Remote Active — port " + activeSettings.webUiPort)
                                : "Quick-Tune Overlay"));
            }
            overlay.togglePanel();
            if (activeSettings.enabled) {
                startForeground(NOTIF_ID, buildNotification("Active — Laser + 256-pt LUT + FFTB"));
                startLoop();
                overlay.setHudVisible(activeSettings.hudEnabled);
            }
            return shouldRunService(activeSettings) ? START_STICKY : START_NOT_STICKY;
        }

        if (ACTION_TOGGLE_HUD.equals(action)) {
            overlay.setHudVisible(activeSettings.enabled && activeSettings.hudEnabled);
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
            startForeground(NOTIF_ID, buildNotification("Active — Laser + 256-pt LUT + FFTB"));
            startLoop();
            overlay.setHudVisible(activeSettings.hudEnabled);
        } else {
            overlay.setHudVisible(false);
            startForeground(NOTIF_ID, buildNotification(
                    "Web Remote Active — port " + activeSettings.webUiPort));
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
        originals.giveBack(bridge, report);
        closeCaptureQuietly();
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

    private void setInverseLut(char[] lut) {
        int[] inv = new int[256];
        DynamicLutSolver.buildInverseLut256(lut, inv);
        invAppliedLut256 = inv;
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
        volatile boolean rampActive;
        private final XgimiHardwareBridge hw;
        private volatile boolean closed;
        private boolean fast;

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

        @Override
        public void run() {
            long lastLumensMs = 0L;
            while (!closed) {
                long t0 = System.nanoTime();
                long nowMs = SystemClock.elapsedRealtime();
                try {
                    Status s = new Status();
                    s.hdrState = hw.readHdrState();
                    // The lumens read shares a lock with laser writes, so do it less often during ramps
                    if (!rampActive || nowMs - lastLumensMs >= 2000L) {
                        lastLumensMs = nowMs;
                        s.lumens = hw.refreshDisplayBounds();
                    }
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
        // Without the display service the ceiling would be a guess, and full laser could be far too bright
        while (!bridge.isDisplayReady()) {
            TelemetrySnapshot waiting = new TelemetrySnapshot();
            waiting.serviceRunning = true;
            waiting.mode = EngineMode.of(activeSettings, bypassActive, null);
            waiting.revision = CONFIG_REVISION;
            waiting.lastError = bridge.getLastError();
            waiting.timestampMs = SystemClock.elapsedRealtime();
            TELEMETRY.set(waiting);
            try { Thread.sleep(500L); } catch (InterruptedException e) { return; }
            if (!isCurrentWorker()) return;
            bridge.connect();
        }

        int trackedLumensMode = -1;
        int trackedSysLvl = -1;

        if (bridge.isDisplayReady()) {
            // Ensure laser output is awake if recovered from blanked state
            if (bridge.getScreenOnOffState() == 0) {
                ensureLaserGateOpen();
            }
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

        lastAppliedLaser = -1;
        hasAppliedLut = false;
        laserGateNeedsOpenRetry = false;
        setInverseLut(null);
        dbleSuppressCount = 0;
        lastDbleSuppressAttemptMs = -1L;
        lastResumeLaser = Math.min(baselineCeilingLaser, Math.max(HW_MIN_LASER, baselineCeilingLaser / 3));
        jointEngine.reset();
        fftbEngine.reset();

        ConfigStore.Settings initCfg = activeSettings;
        boolean prevBypass = bypassActive;
        int hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
        int nativeDbleType;
        if (prevBypass) {
            if (bridge.isDisplayReady()) {
                ensureLaserGateOpen();
                bridge.setLaserLevel(baselineCeilingLaser);
                originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_ON);
            }
            if (bridge.isLutReady()) {
                bridge.restoreIdentityLutOnly();
            }
            if (bridge.isTvReady()) {
                originals.setTone(bridge, true);
                hdrDyTone = bridge.getHdrDyToneStatus();
            }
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
        final OutputPump output = new OutputPump(this::writeFrame, this::interpolateFrame);
        poller = status;
        pump = output;
        if (!isCurrentWorker()) return;
        status.start();
        output.start();

        long lastReconnectMs = 0L;
        CaptureRetry captureRetry = new CaptureRetry();
        int consecutiveCaptureFailures = 0;
        boolean activeRamp = false;

        long lastSeenConfigRev = CONFIG_REVISION;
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
            if (curConfigRev != lastSeenConfigRev) {
                lastSeenConfigRev = curConfigRev;
                jointEngine.releaseStaticHold();
            }

            output.throwIfFailed();

            if ((!bridge.isDisplayReady() || !bridge.isLutReady() || !bridge.isTvReady())
                    && nowMs - lastReconnectMs >= 500L) {
                lastReconnectMs = nowMs;
                boolean outputLost = !bridge.isDisplayReady() || !bridge.isLutReady();
                bridge.connect();
                if (outputLost) output.runExclusive(this::forgetApplied); // Restarted without our laser and LUT
            }

            // Results of the status thread (~500 ms, faster while a signal switch is being confirmed)
            final Status st = status.latest.getAndSet(null);
            if (st != null) {
                boolean nowHdr = signal.update(st.hdrState);
                status.setFast(signal.isPending());
                if (nowHdr != prevHdr) {
                    // Signal mode changed (SDR <-> HDR10): pure RAM-only identity LUT reset (never touch NVRAM gamma)
                    final boolean openGate = fftbEngine.isLaserBlanked() || laserGateNeedsOpenRetry;
                    fftbEngine.reset();
                    output.runExclusive(() -> {
                        if (openGate) ensureLaserGateOpen();
                        jointEngine.reset();
                        if (bypassNow) {
                            if (bridge.isDisplayReady()) {
                                originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_ON);
                            }
                            if (bridge.isTvReady()) {
                                originals.setTone(bridge, true);
                            }
                        } else {
                            bridge.restoreIdentityLutOnly();
                            boolean wantDtm = cfg.hdr10UseNativeDtm;
                            if (bridge.isTvReady() && (bridge.getHdrDyToneStatus() > 0) != wantDtm) {
                                originals.setTone(bridge, wantDtm);
                            }
                        }
                        lastAppliedLaser = -1;
                        hasAppliedLut = false;
                        setInverseLut(null);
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
                        output.runExclusive(() -> lastAppliedLaser = -1); // A mode change may have moved the DAC
                        configStore.markHardwareSessionActive(
                                baselineCeilingLaser, trackedLumensMode, trackedSysLvl);
                    }
                }
                hdrType = st.hdrType;
                if (st.pictureMode >= 0 && st.pictureMode != picMode) {
                    // The firmware loads laser, curve and tone mapping of the new picture mode
                    picMode = st.pictureMode;
                    output.runExclusive(() -> {
                        forgetApplied();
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
                if (openVssWithFallback()) {
                    consecutiveCaptureFailures = 0;
                    RunLog.state("On, reading the picture", false);
                } else {
                    RunLog.state("On, without access to the picture", false);
                    RunLog.add("no access to the picture: " + vssCapture.getLastError());
                }
            }

            if (laserGateNeedsOpenRetry && !fftbEngine.isLaserBlanked()) {
                ensureLaserGateOpen();
            }

            boolean captured = false;
            // With a calibration only true black may switch the laser off, never dark grey
            final int fftbSensitivity = LaserCalibration.active(cfg, prevHdr, hdrType, baselineCeilingLaser) != null
                    ? ConfigStore.FFTB_STRICT : cfg.fftbSensitivity;
            boolean fftbAllowed = cfg.fftbEnabled && !bypassNow && hold == null && (overlay == null || !overlay.isPanelVisible());
            if (vssCapture != null && vssCapture.isOpen()) {
                int sens = fftbSensitivity;
                int hudSkipPx = (overlay != null) ? overlay.getHudExcludePx() : 0;
                int activeProfileForCapture = ConfigStore.profileForSignal(prevHdr, hdrType);
                int effPeakNits = Math.max(ConfigStore.PEAK_NITS_MIN, Math.round(cfg.measuredPeakNits(activeProfileForCapture) * (baselineCeilingLaser / 1000.0f)));
                captured = vssCapture.capture(
                        metrics,
                        true,
                        cfg.subtitleMaskPct,
                        fftbAllowed,
                        FftbEngine.blackThresholdFor(sens),
                        FftbEngine.pixelLimitFor(sens),
                        FftbEngine.wakeThresholdFor(sens),
                        hudSkipPx,
                        prevHdr,
                        effPeakNits,
                        vssCapture.isPreLutPoint() ? null : invAppliedLut256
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

            // Fail-safe wake if frames went stale while blanked or capture dropped out
            if (fftbAllowed) {
                int failAction = fftbEngine.checkStaleFailsafe(nowMs);
                if (failAction != FftbEngine.ACTION_KEEP
                        || (!captured && consecutiveCaptureFailures >= MAX_TRANSIENT_CAPTURE_FAILS
                                && fftbEngine.isOwningLaser())) {
                    boolean wasBlanked = (failAction == FftbEngine.ACTION_OPEN_LASER)
                            || fftbEngine.isLaserBlanked();
                    fftbEngine.reset();
                    output.runExclusive(() -> {
                        commitLutAndLaserOrdered(idRgb, baselineCeilingLaser);
                        if (wasBlanked || laserGateNeedsOpenRetry) {
                            ensureLaserGateOpen();
                        }
                        jointEngine.reset();
                    });
                }
            } else if (fftbEngine.isOwningLaser()) {
                if (fftbEngine.isLaserBlanked() || laserGateNeedsOpenRetry) {
                    ensureLaserGateOpen();
                }
                fftbEngine.reset();
            }

            // Entering or leaving a held laser starts the engine and FFTB from scratch
            if (mode.holdsLaser() != prevHolding) {
                prevHolding = mode.holdsLaser();
                if (fftbEngine.isLaserBlanked() || laserGateNeedsOpenRetry) ensureLaserGateOpen();
                fftbEngine.reset();
                output.runExclusive(() -> {
                    jointEngine.reset();
                    lastAppliedLaser = -1;
                    hasAppliedLut = false;
                    setInverseLut(null);
                });
            }

            JointLaserGammaEngine.StepResult jointRes = null;
            if (!bypassNow && hold == null) {
                if (captured) {
                    jointRes = jointEngine.step(metrics, nowMs, prevHdr, hdrType, baselineCeilingLaser, cfg);
                    if (jointRes.targetLaser > HW_MIN_LASER) {
                        lastResumeLaser = jointRes.targetLaser;
                    }
                } else if (consecutiveCaptureFailures >= MAX_TRANSIENT_CAPTURE_FAILS) {
                    // Smoothly recover laser & LUT to 1.0 baseline when VSS is blocked (e.g. DRM/HDCP)
                    jointRes = jointEngine.step(null, nowMs, prevHdr, hdrType, baselineCeilingLaser, cfg);
                }
            }

            // Evaluate FFTB first if enabled (suppressed on bypass or static UI hold)
            boolean fftbTookOwnership = false;
            boolean allowFftbThisTick = fftbAllowed && (fftbEngine.isOwningLaser() || jointRes == null || !jointRes.staticUiHold);
            int outLaser = (lastAppliedLaser > 0) ? lastAppliedLaser : baselineCeilingLaser;
            char[] outLut = hasAppliedLut ? lastAppliedLut[1] : idLutRef;
            double outGain = (jointRes != null) ? jointRes.lutResult.linearGain : 1.0;
            double outRatio = (jointRes != null) ? jointRes.appliedOpticalRatio : 1.0;

            // Transition cleanly between App mode (DBLE+DTM OFF) and Stock mode (DBLE+DTM ON)
            if (bypassNow && !prevBypass) {
                fftbEngine.reset();
                output.runExclusive(() -> {
                    commitLutAndLaserOrdered(idRgb, baselineCeilingLaser);
                    ensureLaserGateOpen();
                    if (bridge.isDisplayReady()) {
                        originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_ON);
                    }
                    if (bridge.isTvReady()) {
                        originals.setTone(bridge, true);
                    }
                    lastAppliedLaser = -1;
                    hasAppliedLut = false;
                    setInverseLut(null);
                });
                nativeDbleType = bridge.isDisplayReady() ? bridge.getDynamicBlackType() : -1;
                hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
                prevBypass = true;
            } else if (!bypassNow && prevBypass) {
                output.runExclusive(() -> {
                    if (bridge.isDisplayReady()) {
                        originals.setDble(bridge, XgimiHardwareBridge.DBLE_TYPE_OFF);
                    }
                    if (bridge.isTvReady()) {
                        originals.setTone(bridge, cfg.hdr10UseNativeDtm);
                    }
                    jointEngine.reset();
                    fftbEngine.reset();
                    lastAppliedLaser = -1;
                    hasAppliedLut = false;
                    setInverseLut(null);
                });
                nativeDbleType = bridge.isDisplayReady() ? bridge.getDynamicBlackType() : -1;
                hdrDyTone = bridge.isTvReady() ? bridge.getHdrDyToneStatus() : -1;
                prevBypass = false;
            }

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
                LaserCalibration cal = LaserCalibration.active(cfg, prevHdr, hdrType, baselineCeilingLaser);
                heldCompensated = hold.compensated && cal != null;
                // Below the lowest measurement there is nothing to compensate from
                if (heldCompensated) outLaser = Math.max(outLaser, cal.floorLaser());
                DynamicLutSolver.Result held = heldCompensated ? cal.compensation(outLaser) : null;
                outLut = (held != null) ? held.lut : idLutRef;
                char[][] holdRgb = (held != null) ? held.rgb : idRgb;
                outGain = (held != null) ? held.linearGain : 1.0;
                outRatio = (held != null) ? held.opticalLevel : 1.0;
                output.submit(new OutputPump.Frame(holdRgb, outLaser, cfg, false));
            } else if (bypassNow) {
                // Leave laser and LUT untouched so native DBLE + Dynamic Tone Mapping run freely.
                outLaser = baselineCeilingLaser;
                outLut = idLutRef;
                outGain = 1.0;
                outRatio = 1.0;
            } else if (allowFftbThisTick && captured) {
                int curLaserForFade = (lastAppliedLaser > 0) ? lastAppliedLaser : baselineCeilingLaser;
                int resumeTarget = (jointRes != null) ? jointRes.targetLaser : lastResumeLaser;
                FftbEngine.Step fStep = fftbEngine.evaluateWithFade(
                        metrics,
                        nowMs,
                        fftbSensitivity,
                        FFTB_ENTRY_FRAMES,
                        cfg.fftbFadeMode,
                        curLaserForFade,
                        HW_MIN_LASER,
                        resumeTarget
                );

                if (fStep.action == FftbEngine.ACTION_CLOSE_LASER) {
                    fftbTookOwnership = true;
                    output.runExclusive(() -> {
                        commitLutAndLaserOrdered(idRgb, fStep.fadeBacklight);
                        bridge.setLaserOutputEnabled(false);
                    });
                    outLaser = fStep.fadeBacklight;
                    outLut = idLutRef;
                    outGain = 1.0;
                } else if (fStep.action == FftbEngine.ACTION_OPEN_LASER) {
                    fftbTookOwnership = true;
                    if (fStep.handoffToEngine) {
                        // Instant wake: snap JointEngine immediately to new frame so bright titles never clip
                        jointEngine.reset();
                        jointRes = jointEngine.step(metrics, nowMs, prevHdr, hdrType, baselineCeilingLaser, cfg);
                    }
                    final int wakeLaser = (fStep.handoffToEngine && jointRes != null)
                            ? jointRes.targetLaser : fStep.fadeBacklight;
                    char[][] baseLut = (jointRes != null) ? jointRes.lutResult.rgb : idRgb;
                    double baseGain = (jointRes != null) ? jointRes.lutResult.linearGain : 1.0;
                    final char[][] wakeLut = DynamicLutSolver.blendWithIdentity(baseLut, fStep.fadeCompScale);
                    output.runExclusive(() -> {
                        commitLutAndLaserOrdered(wakeLut, wakeLaser);
                        ensureLaserGateOpen();
                    });
                    outLaser = wakeLaser;
                    outLut = wakeLut[1];
                    outGain = 1.0 + (baseGain - 1.0) * fStep.fadeCompScale;
                } else if (fStep.action == FftbEngine.ACTION_FADE_STEP) {
                    fftbTookOwnership = true;
                    char[][] baseLut = (jointRes != null) ? jointRes.lutResult.rgb : idRgb;
                    double baseGain = (jointRes != null) ? jointRes.lutResult.linearGain : 1.0;
                    char[][] fadeLut = DynamicLutSolver.blendWithIdentity(baseLut, fStep.fadeCompScale);
                    output.submit(new OutputPump.Frame(fadeLut, fStep.fadeBacklight, cfg, false));
                    outLaser = fStep.fadeBacklight;
                    outLut = fadeLut[1];
                    outGain = 1.0 + (baseGain - 1.0) * fStep.fadeCompScale;
                } else if (fftbEngine.isLaserBlanked()) {
                    fftbTookOwnership = true;
                    outLaser = HW_MIN_LASER;
                    outGain = 1.0;
                }
            }

            // Normal Joint Engine commit (direction-aware laser/LUT ordering)
            if (!bypassNow && !fftbTookOwnership && jointRes != null) {
                output.submit(new OutputPump.Frame(jointRes.lutResult.rgb, jointRes.targetLaser, cfg, true));
                outLaser = jointRes.targetLaser;
                outLut = jointRes.lutResult.lut;
                outGain = jointRes.lutResult.linearGain;
                outRatio = jointRes.appliedOpticalRatio;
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
            snap.outputWritten = bypassNow || snap.halDisplayReady && snap.halLutReady && !laserGateNeedsOpenRetry
                    && !(needsDbleOff(mode, cfg) && isNativeDbleActive(nativeDbleType))
                    && lastAppliedLaser > 0 && hasAppliedLut
                    && (hold == null || lastAppliedLaser == outLaser && Arrays.equals(lastAppliedLut[1], outLut));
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
                LaserCalibration light = LaserCalibration.active(cfg, prevHdr, hdrType, baselineCeilingLaser);
                snap.lightMeasured = light != null;
                snap.lightPct = fftbEngine.isLaserBlanked() ? 0.0 : lightPct(light, outLaser, baselineCeilingLaser, cfg);
                snap.floorLightPct = new double[LASER_FLOORS.length];
                for (int i = 0; i < LASER_FLOORS.length; i++) {
                    snap.floorLightPct[i] = lightPct(light, LASER_FLOORS[i], baselineCeilingLaser, cfg);
                }
            }
            snap.targetOpticalRatio = outRatio;
            snap.intraSceneScatterNits = (jointRes != null) ? jointRes.intraSceneScatterNits : 0.0;
            snap.hwCurrentRgb = cachedHwRgb;
            int activeProf = ConfigStore.profileForSignal(prevHdr, hdrType);
            snap.lutCompActive = !bypassNow && cfg.lutCompEnabled(activeProf) && !fftbEngine.isLaserBlanked();
            snap.linearGain = outGain;
            snap.codeScale = (!bypassNow && !fftbTookOwnership && !fftbEngine.isLaserBlanked()
                    && jointRes != null) ? jointRes.lutResult.codeScale : 1.0;
            snap.sdrLutMode = cfg.sdrLutMode;
            snap.highlightKneePct = cfg.highlightKneePct(activeProf);
            snap.kneeMode = cfg.kneeMode(activeProf);
            snap.manualKneeInputPct = cfg.manualKneeInputPct(activeProf);
            snap.effectiveKneeNorm = (!bypassNow && !fftbTookOwnership && !fftbEngine.isLaserBlanked()
                    && jointRes != null) ? jointRes.lutResult.effectiveKnee : (cfg.highlightKneePct(activeProf) / 100.0);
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
            if (!bypassNow && !fftbTookOwnership && !fftbEngine.isLaserBlanked()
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
            snap.fftbState = bypassNow ? "STOCK" : (cfg.fftbEnabled ? fftbEngine.stateLabel() : "OFF");
            snap.laserBlanked = !bypassNow && fftbEngine.isLaserBlanked();
            snap.maxRgb = captured ? metrics.maxRgb : 0;
            snap.linearAplPct = captured ? metrics.linearAplPct : 0.0;
            snap.p90Pct = captured ? metrics.p90LumaPct : 0.0;
            snap.p95Pct = captured ? metrics.p95LumaPct : 0.0;
            snap.p995Pct = captured ? metrics.p995LumaPct : 0.0;
            snap.p95PeakRgbPct = captured ? metrics.p95PeakRgbPct : 0.0;
            snap.p995PeakRgbPct = captured ? metrics.p995PeakRgbPct : 0.0;
            snap.nearBlackDetailFrac = captured ? metrics.nearBlackDetailFrac : 0.0;
            snap.varianceAntiPumpFactor = jointRes != null ? jointRes.varianceAntiPumpFactor : 0.0;
            snap.fastCutActive = jointRes != null && jointRes.fastCutActive;
            snap.dissolveActive = jointRes != null && jointRes.dissolveActive;
            snap.bypassActive = bypassNow;
            snap.staticUiHold = jointRes != null && jointRes.staticUiHold;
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

            int fState = fftbEngine.getState();
            activeRamp = (!bypassNow && !fftbEngine.isLaserBlanked() && jointRes != null
                    && (jointRes.fastCutActive
                            || Math.abs(jointRes.targetOpticalRatio - jointRes.appliedOpticalRatio) > 0.04));
            status.rampActive = activeRamp;
            long targetTickMs = (fState == FftbEngine.STATE_FADING_OUT || fState == FftbEngine.STATE_FADING_IN)
                    ? TICK_FADE_MS : TICK_STEADY_MS;
            long elapsedMs = tickElapsedNs / 1_000_000L;
            long sleepMs = Math.max(4L, targetTickMs - elapsedMs);
            try {
                Thread.sleep(sleepMs);
            } catch (InterruptedException ignored) {
                break;
            }
        }
    }

    private static double lightPct(LaserCalibration measured, int laser, int ceiling, ConfigStore.Settings cfg) {
        return 100.0 * (measured != null ? measured.luminanceAt(laser)
                : DynamicLutSolver.laserToOptical(laser, ceiling, cfg.laserCurveMode));
    }

    private static boolean isNativeDbleActive(int type) {
        return type == XgimiHardwareBridge.DBLE_TYPE_ON || type == XgimiHardwareBridge.DBLE_TYPE_PAUSE;
    }

    /** The reference picture and a measurement need native DBLE off, whatever the expert page says. */
    private static boolean needsDbleOff(EngineMode mode, ConfigStore.Settings cfg) {
        return mode.holdsLaser() || mode == EngineMode.DYNAMICS && cfg.blockNativeDble;
    }

    /** Has the next frame written in full, because the projector may no longer hold the last one. */
    private void forgetApplied() {
        lastAppliedLaser = -1;
        hasAppliedLut = false;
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
                    lastAppliedLaser = -1;
                }
            }
        }
        return curType;
    }

    /** OutputPump sink; runs on the output thread. */
    private void writeFrame(OutputPump.Frame f) {
        commitLutAndLaserOrdered(f.lut, f.laser);
    }

    private OutputPump.Frame interpolateFrame(OutputPump.Frame last) {
        JointLaserGammaEngine.StepResult r = jointEngine.advance(SystemClock.elapsedRealtime());
        return r == null ? null : new OutputPump.Frame(r.lutResult.rgb, r.targetLaser, last.cfg, true);
    }

    private void commitLutAndLaserOrdered(char[][] lut, int targetLaser) {
        // Live MT5877 measurement: setLaserLevel (TX 116) blocks synchronously ~48.8 ms until HW settles,
        // while setGammaLut256 (TX 13) takes ~7.8 ms. Always write laser FIRST, then LUT SECOND in BOTH
        // directions so dark->bright transitions never stall 3 frames at (old dim laser * low-gain LUT).
        commitLaserIfChanged(targetLaser);
        commitLutIfChanged(lut);
    }

    private void commitLaserIfChanged(int targetLaser) {
        if (targetLaser < HW_MIN_LASER) return;
        if (targetLaser != lastAppliedLaser) {
            long t0 = System.nanoTime();
            boolean sent = bridge.setLaserLevel(targetLaser);
            long t1 = System.nanoTime();
            stats.recordNs(LoopStats.LASER_WRITE, t0, t1);
            if (lastLaserWriteNs != 0L && t1 - lastLaserWriteNs < 1_000_000_000L) {
                stats.recordNs(LoopStats.OUTPUT_PERIOD, lastLaserWriteNs, t1);
            }
            lastLaserWriteNs = t1;
            if (sent) {
                lastAppliedLaser = targetLaser;
                lastEngineLaser = targetLaser;
            }
        }
    }

    private void commitLutIfChanged(char[][] lut) {
        if (lut == null) return;
        if (!hasAppliedLut || !Arrays.equals(lastAppliedLut[0], lut[0])
                || !Arrays.equals(lastAppliedLut[1], lut[1]) || !Arrays.equals(lastAppliedLut[2], lut[2])) {
            long t0 = System.nanoTime();
            boolean sent = bridge.setGammaLut256Rgb(lut[0], lut[1], lut[2]);
            stats.recordNs(LoopStats.LUT_WRITE, t0, System.nanoTime());
            if (sent) {
                for (int c = 0; c < 3; c++) System.arraycopy(lut[c], 0, lastAppliedLut[c], 0, 256);
                setInverseLut(lut[1]); // Post-LUT capture fallback only; green carries most of the luma
                hasAppliedLut = true;
            }
        }
    }

    private boolean ensureLaserGateOpen() {
        if (bridge.setLaserOutputEnabled(true)) {
            laserGateNeedsOpenRetry = false;
            return true;
        }
        Log.w(TAG, "setLaserOutputEnabled(true) failed; reconnecting HAL and retrying");
        bridge.connect();
        if (bridge.setLaserOutputEnabled(true)) {
            laserGateNeedsOpenRetry = false;
            return true;
        }
        laserGateNeedsOpenRetry = true;
        return false;
    }

    /** Gives laser and LUT back. Native DBLE and tone mapping are left alone: the loop also calls this to retry. */
    private RestoreReport restoreHardwareBaseline() {
        RestoreReport report = new RestoreReport();
        try {
            if (bridge == null) {
                bridge = new XgimiHardwareBridge();
                bridge.connect();
            }
            boolean gateOpen = ensureLaserGateOpen() && bridge.getScreenOnOffState() != 0;
            report.add("gate", gateOpen ? RestoreReport.State.OK : RestoreReport.State.FAILED, "");
            if (configStore.isHardwareSessionDirty()) {
                // The brightness slider may have moved since the engine last ran, so ask for it again
                int ceiling = SignalState.ceiling(bridge.refreshDisplayBounds(), bridge.getMaxLaser(),
                        configStore.getSavedCeilingLaser(bridge.getMaxLaser()), true);
                boolean written = bridge.setLaserLevel(ceiling);
                int now = written ? bridge.getLaserLevel() : -1;
                boolean back = written && (now < 0 || now >= ceiling * 0.7); // Reads back about 1.15x the level
                if (back) {
                    lastEngineLaser = ceiling;
                    configStore.markHardwareSessionClean();
                }
                report.add("laser", back ? RestoreReport.State.OK : RestoreReport.State.FAILED, "" + ceiling);
            } else {
                report.add("laser", RestoreReport.State.UNCHANGED, "");
            }
            boolean lutBack = bridge.restoreIdentityLutAndGamma(baselineGammaLevel, baselineGammaWasHdr);
            report.add("lut", lutBack ? RestoreReport.State.OK : RestoreReport.State.FAILED, "");
        } catch (Throwable t) {
            Log.w(TAG, "restoreHardwareBaseline err: " + t.getMessage());
            report.add("engine", RestoreReport.State.FAILED, "" + t.getMessage());
        }
        lastAppliedLaser = -1;
        hasAppliedLut = false;
        setInverseLut(null);
        return report;
    }

    /** Prefers the point before the LUT. If both refuse, the last one stays in vssCapture for its error. */
    private boolean openVssWithFallback() {
        closeCaptureQuietly();
        int[] points = { ConfigStore.CAPTURE_POINT_MON_OUT, ConfigStore.CAPTURE_POINT_MAIN };
        for (int pt : points) {
            VssLumaCapture cap = new VssLumaCapture(this, pt);
            try {
                cap.open();
                vssCapture = cap;
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "VSS open point " + pt + " failed: " + t.getMessage());
                vssCapture = cap;
            }
        }
        return false;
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
