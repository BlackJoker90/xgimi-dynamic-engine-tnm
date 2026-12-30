package com.xgimi.dynamicengine;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;

/**
 * Keeps the app running while it is off the screen. Its permanent service alone does not: this projector ranks the app
 * as unused seconds after it is left and ends it about a minute later. Android never ranks an app that low while its
 * accessibility service is connected. A window of one pixel does not replace it: it was gone after a restart.
 */
final class Anchor {
    private static volatile boolean refused;

    private Anchor() {}

    static boolean holds() {
        return RemoteHotkeyService.isConnected();
    }

    /**
     * Switches the accessibility service on, also after a forced stop or a restart took it out of the projector's
     * list. Does nothing without the right to, which comes from the set-up from a computer or from the projector itself.
     * Android takes the entry off again at once if the app came from a file and nobody lifted the lock on such apps.
     */
    static void switchOn(Context ctx) {
        if (refused || !maySwitchOn(ctx)) return;
        try {
            ContentResolver settings = ctx.getContentResolver();
            String list = Settings.Secure.getString(settings, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String wanted = withService(list, ctx.getPackageName());
            if (wanted.equals(list) && Settings.Secure.getInt(settings, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1) return;
            Settings.Secure.putString(settings, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, wanted);
            Settings.Secure.putInt(settings, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            RunLog.add("asked for the accessibility service");
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (holds()) return; // it has written its own line
                refused = true;
                RunLog.add("it did not connect within 10 s, the projector's list: "
                        + Settings.Secure.getString(settings, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES));
            }, 10_000L);
        } catch (RuntimeException e) {
            RunLog.add("the accessibility service could not be switched on: " + e);
        }
    }

    private static boolean maySwitchOn(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    /** The projector's list of accessibility services with this app's in it and all others kept. */
    static String withService(String list, String pkg) {
        String own = pkg + "/" + pkg + ".RemoteHotkeyService";
        if (list == null || list.isEmpty() || list.equals("null")) return own;
        for (String entry : list.split(":")) {
            if (entry.equals(own) || entry.equals(pkg + "/.RemoteHotkeyService")) return list;
        }
        return list + ":" + own;
    }

    /** The projector's page with the accessibility switches, or null: XGIMI's own settings leave it out. */
    static Intent switchPage(Context ctx) {
        Intent page = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        return realPage(ctx, page) == null ? null : page;
    }

    /** What opens for a settings page, or null if this projector does not have it. */
    static ComponentName realPage(Context ctx, Intent page) {
        ComponentName target = page.resolveActivity(ctx.getPackageManager());
        // Android TV answers for pages it does not have with an empty one from this package
        return target == null || target.getPackageName().equals("com.android.tv.frameworkpackagestubs") ? null : target;
    }

    static void openSwitchPage(Activity from) {
        try {
            from.startActivity(switchPage(from));
            RunLog.add("settings opened");
        } catch (RuntimeException e) {
            RunLog.add("settings page refused: " + e);
        }
    }

    /** What this projector lets the app do, for the log. */
    static String allowed(Context ctx) {
        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        Intent page = switchPage(ctx);
        ComponentName updates = Updater.permissionPage(ctx);
        return "allowed: background " + (Build.VERSION.SDK_INT < 28 ? "?" : am.isBackgroundRestricted() ? "no" : "yes")
                + ", permanent service " + permanentService(ctx)
                + ", window " + (OverlayController.hasSystemOverlayPermission(ctx) ? "yes" : "no")
                + ", own switch " + (maySwitchOn(ctx) ? "yes" : "no")
                + ", own updates " + (Updater.allowed(ctx) ? "yes" : "no") + ", page for them "
                + (updates == null ? "none" : updates.flattenToShortString())
                + ", switch page " + (page == null ? "none" : page.resolveActivity(ctx.getPackageManager()).flattenToShortString())
                + ", accessibility list " + Settings.Secure.getString(ctx.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    }

    private static String permanentService(Context ctx) {
        if (Build.VERSION.SDK_INT < 29) return "?";
        int mode = ctx.getSystemService(AppOpsManager.class)
                .unsafeCheckOpNoThrow("android:start_foreground", Process.myUid(), ctx.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT ? "yes" : "no";
    }

    /** How Android ranks the app right now. 125 or less: in use. 400: unused, and about to be ended. */
    static String rank() {
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        return "rank " + me.importance + ", " + (holds() ? "kept" : "not kept");
    }
}
