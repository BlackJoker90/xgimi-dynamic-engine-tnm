package com.xgimi.dynamicengine;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Runs first in every process of the app, whatever Android starts it for. */
public final class DynamicEngineApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        RunLog.watchForCrashes();
        // An error here would keep the whole app from starting, and none may cost the log
        List<RunLog.End> ends = new ArrayList<>();
        long updatedMs = 0L;
        Throwable trouble = null;
        try {
            if (Build.VERSION.SDK_INT >= 30) readEnds(ends);
        } catch (Throwable t) {
            trouble = t;
        }
        try {
            updatedMs = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
        } catch (Throwable t) {
            trouble = t;
        }
        try {
            RunLog.processStarted(this, ends, updatedMs, System.currentTimeMillis() - SystemClock.elapsedRealtime());
            if (trouble != null) RunLog.add("Android does not tell everything: " + trouble);
        } catch (Throwable t) {
            Log.w("XgimiDynApp", "No log", t);
        }
        try {
            RunLog.add(Anchor.allowed(this));
            if (DynamicEngineService.shouldRunService(new ConfigStore(this).load())) Anchor.switchOn(this);
        } catch (Throwable t) {
            RunLog.add("Android does not tell everything: " + t);
        }
    }

    private void readEnds(List<RunLog.End> ends) {
        ActivityManager am = getSystemService(ActivityManager.class);
        for (ApplicationExitInfo i : am.getHistoricalProcessExitReasons(null, 0, 12)) {
            String detail = i.getDescription();
            ends.add(new RunLog.End(i.getTimestamp(), i.getReason(), i.getStatus(), i.getImportance(),
                    (detail == null ? "" : detail + ", ") + i.getRss() / 1024 + " MB"));
        }
    }
}
