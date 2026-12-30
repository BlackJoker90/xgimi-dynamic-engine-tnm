package com.xgimi.dynamicengine;

import android.app.ActivityManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.Settings;

import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Installs a newer version of this app that came in over the page. Android itself makes sure that it is this app and
 * signed with the same key, and ends the app; the new version starts through {@link SafetyRecoveryReceiver}. This
 * receiver only hears what Android says until then. Without the right to install apps Android asks on the projector.
 * If the projector has no page to give that right or cannot show the question, the file goes to its Download folder
 * instead: its own file manager may install it.
 */
public final class Updater extends BroadcastReceiver {
    /** Where an update stands, and why it failed. A success needs no word: the new version answers instead. */
    enum State { NONE, INSTALLING, QUESTION, SAVED, FAILED }

    private static volatile State state = State.NONE;
    private static volatile String reason = "";
    private static volatile int current; // the session that counts, others were given up

    static State state() { return state; }

    static String reason() { return reason; }

    private static void set(State next, String why) {
        reason = why;
        state = next;
    }

    private static File file(Context ctx) {
        return new File(ctx.getCacheDir(), "update.apk");
    }

    /** Keeps the file until {@link #install} and returns the name of its version. */
    static synchronized String receive(Context ctx, InputStream in, int length) throws IOException {
        File file = file(ctx);
        set(State.NONE, "");
        boolean good = false;
        try {
            try (OutputStream out = new FileOutputStream(file)) {
                copy(in, out, length);
            }
            PackageInfo app = ctx.getPackageManager().getPackageArchiveInfo(file.getPath(), 0);
            PackageInfo own;
            try {
                own = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            } catch (PackageManager.NameNotFoundException e) {
                throw new IOException(e);
            }
            if (app == null) throw new IllegalArgumentException("This is not an app file, or it is damaged.");
            if (!app.packageName.equals(own.packageName)) throw new IllegalArgumentException("This file belongs to another app.");
            if (app.versionCode == own.versionCode) throw new IllegalArgumentException("This version is already installed.");
            if (app.versionCode < own.versionCode) {
                throw new IllegalArgumentException("Version " + app.versionName + " is older than the installed one.");
            }
            good = true;
            RunLog.add("update received: " + app.versionName);
            return app.versionName;
        } finally {
            if (!good) file.delete();
        }
    }

    private static void copy(InputStream in, OutputStream out, int length) throws IOException {
        byte[] buf = new byte[16 * 1024];
        for (int left = length; left > 0; ) {
            int n = in.read(buf, 0, Math.min(buf.length, left));
            if (n < 0) throw new EOFException(left + " of " + length + " bytes missing");
            out.write(buf, 0, n);
            left -= n;
        }
    }

    /** Whether Android lets the app install at all, from version 12 on without a question. A projector that refuses to say does not. */
    static boolean allowed(Context ctx) {
        try {
            return ctx.getPackageManager().canRequestPackageInstalls();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The projector's page where the app can be allowed to install, or null. */
    static ComponentName permissionPage(Context ctx) {
        try {
            return Anchor.realPage(ctx, new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName())));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Whether a question of Android would get onto the screen. From an app out of sight it is dropped without a word. */
    private static boolean canAsk(Context ctx) {
        ActivityManager.RunningAppProcessInfo me = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(me);
        return OverlayController.hasSystemOverlayPermission(ctx) || Anchor.holds()
                || me.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    /** Passes the received file on, to Android or to the Download folder. {@link #state} tells which. */
    static synchronized void install(Context ctx) throws IOException {
        File file = file(ctx);
        try {
            if (allowed(ctx) || permissionPage(ctx) != null && canAsk(ctx)) handToAndroid(ctx, file); else save(ctx, file);
        } finally {
            file.delete();
        }
    }

    private static void save(Context ctx, File file) throws IOException {
        if (Build.VERSION.SDK_INT < 29) throw new IOException("no way to install on this Android version");
        Uri downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        String name = MediaStore.Downloads.DISPLAY_NAME;
        ctx.getContentResolver().delete(downloads, name + " LIKE 'XgimiDynamicEngine%'", null); // earlier updates
        ContentValues entry = new ContentValues();
        entry.put(name, "XgimiDynamicEngine.apk1"); // the projector's file manager opens only this ending
        entry.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
        Uri saved = ctx.getContentResolver().insert(downloads, entry);
        if (saved == null) throw new IOException("no Download folder");
        try (InputStream in = new FileInputStream(file); OutputStream out = ctx.getContentResolver().openOutputStream(saved)) {
            copy(in, out, (int) file.length());
        }
        RunLog.add("update saved to the Download folder");
        set(State.SAVED, "");
    }

    /** Android ends this process soon after, or tells {@link #onReceive} why not. */
    private static void handToAndroid(Context ctx, File file) throws IOException {
        PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
        current = 0;
        for (PackageInstaller.SessionInfo old : installer.getMySessions()) installer.abandonSession(old.getSessionId());
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(file); OutputStream out = session.openWrite("app", 0, file.length())) {
                copy(in, out, (int) file.length());
                session.fsync(out);
            }
            current = id;
            set(State.INSTALLING, "");
            // Mutable, because Android adds its answer to it
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(ctx, id, new Intent(ctx, Updater.class), flags).getIntentSender());
        } catch (IOException | RuntimeException e) {
            set(State.NONE, "");
            installer.abandonSession(id);
            throw e;
        }
    }

    @Override
    public void onReceive(Context ctx, Intent answer) {
        int status = answer.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        RunLog.add("update: Android says " + status + " " + answer.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        if (answer.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0) != current) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && !canAsk(ctx)) {
            set(State.FAILED, "The projector has a question but cannot show it. Open the app there and try again.");
        } else if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            try {
                Intent question = answer.getParcelableExtra(Intent.EXTRA_INTENT);
                // Without the second flag an earlier question that nobody answered comes up instead
                ctx.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                set(State.QUESTION, "");
            } catch (RuntimeException e) {
                RunLog.add("update: the question could not be shown: " + e);
                set(State.FAILED, "This projector does not let the app install updates.");
            }
        } else {
            set(State.FAILED, sentence(status));
        }
        DynamicEngineService.syncFromConfig(ctx); // It was stopped for the update and goes on as before
    }

    static String sentence(int status) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: return "The installation was cancelled on the projector.";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "The projector blocked the installation.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return "The file is signed with another key than the installed app.";
            case PackageInstaller.STATUS_FAILURE_STORAGE: return "The projector has too little free space.";
            default: return "The projector refused the file.";
        }
    }
}
