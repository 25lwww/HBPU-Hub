package edu.fjjxu.hub.diag;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DiagModule implements IXposedHookLoadPackage {
    private static final String TAG = "JXDIAG";
    private static final SimpleDateFormat FMT = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.CHINA);

    private static void log(Context c, String msg) {
        String line = FMT.format(new Date()) + " " + msg;
        Log.i(TAG, line);
        XposedBridge.log(TAG + " " + line);
        if (c != null) {
            try {
                File f = new File(c.getFilesDir(), "jxdiag.log");
                FileWriter w = new FileWriter(f, true);
                w.write(line + "\n");
                w.close();
            } catch (Throwable ignored) {}
        }
    }

    private static String pi(PendingIntent p) {
        if (p == null) return "null";
        return "pi@" + Integer.toHexString(System.identityHashCode(p));
    }

    @Override public void handleLoadPackage(LoadPackageParam lp) {
        if (!"edu.fjjxu.hub".equals(lp.packageName)) return;
        log(null, "==== module loaded in " + lp.packageName + " process=" + lp.processName + " sdk=" + Build.VERSION.SDK_INT + " ====");

        // 课程提醒广播接收器
        try {
            XposedHelpers.findAndHookMethod("edu.fjjxu.hub.Alerts", lp.classLoader, "onReceive",
                Context.class, Intent.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        Context c = (Context) p.args[0]; Intent i = (Intent) p.args[1];
                        log(c, "Alerts.onReceive action=" + (i == null ? "null" : i.getAction())
                            + " title=" + (i == null ? "" : i.getStringExtra("title"))
                            + " key=" + (i == null ? "" : i.getStringExtra("notifyKey")));
                    }
                });
        } catch (Throwable t) { log(null, "hook Alerts failed: " + t); }

        // 重排入口
        try {
            XposedHelpers.findAndHookMethod("edu.fjjxu.hub.AlertsKt", lp.classLoader, "reschedule",
                Context.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) { log((Context) p.args[0], "reschedule() called"); }
                });
        } catch (Throwable t) {
            try {
                XposedHelpers.findAndHookMethod("edu.fjjxu.hub.Alerts", lp.classLoader, "reschedule", Context.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) { log((Context) p.args[0], "reschedule() called (Alerts)"); }
                });
            } catch (Throwable t2) { log(null, "hook reschedule failed: " + t + " / " + t2); }
        }

        // ReminderTicker.schedule / KeepAliveService.updateNotification
        try {
            XposedHelpers.findAndHookMethod("edu.fjjxu.hub.ReminderTicker", lp.classLoader, "schedule", Context.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { log((Context) p.args[0], "ReminderTicker.schedule() called"); }
            });
        } catch (Throwable t) { log(null, "hook ReminderTicker failed: " + t); }

        // AlarmManager 调用（App 进程内的代理）
        String[] amNames = {"setExactAndAllowWhileIdle", "setAndAllowWhileIdle", "setAlarmClock", "cancel", "set"};
        for (String name : amNames) {
            try {
                if ("setAlarmClock".equals(name)) {
                    XposedHelpers.findAndHookMethod(AlarmManager.class, name, AlarmManager.AlarmClockInfo.class, PendingIntent.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            AlarmManager.AlarmClockInfo info = (AlarmManager.AlarmClockInfo) p.args[0];
                            log(null, "AlarmManager.setAlarmClock at=" + (info == null ? "null" : info.getTriggerTime() + " (" + FMT.format(new Date(info.getTriggerTime())) + ")") + " " + pi((PendingIntent) p.args[1]) + " ok=" + (p.getThrowable() == null));
                        }
                    });
                } else if ("cancel".equals(name)) {
                    XposedHelpers.findAndHookMethod(AlarmManager.class, name, PendingIntent.class, new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam p) { log(null, "AlarmManager.cancel " + pi((PendingIntent) p.args[0])); }
                    });
                } else {
                    XposedHelpers.findAndHookMethod(AlarmManager.class, name, int.class, long.class, PendingIntent.class, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            log(null, "AlarmManager." + name + " type=" + p.args[0] + " at=" + p.args[1] + " (" + FMT.format(new Date((Long) p.args[1])) + ") " + pi((PendingIntent) p.args[2]) + " throw=" + p.getThrowable());
                        }
                    });
                }
            } catch (Throwable t) { log(null, "hook AlarmManager." + name + " failed: " + t); }
        }

        // NotificationManager.notify 调用
        try {
            XposedHelpers.findAndHookMethod(NotificationManager.class, "notify", int.class, android.app.Notification.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) { log(null, "NotificationManager.notify id=" + p.args[0]); }
            });
        } catch (Throwable t) { log(null, "hook notify failed: " + t); }
    }
}
