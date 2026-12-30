package com.xgimi.dynamicengine;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.os.Build;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Runs first in every process of the app, whatever Android starts it for. */
public final class DynamicEngineApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        RunLog.watchForCrashes();
        try {
            RunLog.processStarted(this, endsKnownToAndroid(),
                    getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime);
        } catch (Throwable t) { // An error here would keep the whole app from starting
            Log.w("XgimiDynApp", "The history of the app is not available", t);
        }
    }

    private List<RunLog.End> endsKnownToAndroid() {
        List<RunLog.End> ends = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 30) return ends;
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am == null) return ends;
        for (ApplicationExitInfo i : am.getHistoricalProcessExitReasons(null, 0, 12)) {
            String detail = i.getDescription();
            ends.add(new RunLog.End(i.getTimestamp(), i.getReason(), i.getStatus(), i.getImportance(),
                    (detail == null ? "" : detail + ", ") + i.getRss() / 1024 + " MB"));
        }
        return ends;
    }
}
