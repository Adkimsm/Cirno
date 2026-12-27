package io.github.adkimsm.cirno.threads;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.log.Log;

public class Handlers {
    private static final List<HandlerThread> THREADS = new CopyOnWriteArrayList<>();

    public static final Handler alarms = makeHandler("Alarms");
    public static final Handler network = makeHandler("Network");
    public static final Handler audio = makeHandler("Audio");
    public static final Handler audioQuery = makeHandlerBackground("AudioQuery");
    public static final Handler camera = makeHandler("Camera");
    public static final Handler overlay = makeHandler("Overlay");
    public static final Handler location = makeHandler("Location");
    public static final Handler notification = makeHandler("Notification");
    public static final Handler rekernel = makeHandler("ReKernel");
    public static final Handler cgroup = makeHandlerBackground("CgroupReap");
    public static final Handler binder = makeHandler("Binder");
    public static final Handler log = makeHandlerBackground("Log");
    public static final Handler config = makeHandlerBackground("Config");
    public static final Handler broadcast = makeHandlerBackground("Broadcast");

    public static Handler makeHandlerForeground(String str) {
        return makeHandlerForeground(str, false);
    }

    public static Handler makeHandlerForeground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperForeground(str));
        else
            return new Handler(makeLooperForeground(str));
    }

    public static Handler makeHandler(String str) {
        return makeHandler(str, false);
    }

    public static Handler makeHandler(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooper(str));
        else
            return new Handler(makeLooper(str));
    }

    public static Handler makeHandlerBackground(String str) {
        return makeHandlerBackground(str, false);
    }

    public static Handler makeHandlerBackground(String str, boolean async) {
        if (async)
            return Handler.createAsync(makeLooperBackground(str));
        else return new Handler(makeLooperBackground(str));
    }

    public static Looper makeLooperForeground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_FOREGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static Looper makeLooperBackground(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str, Process.THREAD_PRIORITY_BACKGROUND);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static Looper makeLooper(String str) {
        HandlerThread handlerThread = new HandlerThread(GlobalVars.TAG + "-" + str);
        handlerThread.setUncaughtExceptionHandler((t, e) -> Log.e("线程 " + t.getName() + " 出现异常: " + e));
        handlerThread.start();
        THREADS.add(handlerThread);
        return handlerThread.getLooper();
    }

    public static void shutdownForHotReload() {
        for (HandlerThread thread : THREADS) {
            try {
                thread.getLooper().quitSafely();
            } catch (Throwable ignored) {
            }
        }
        THREADS.clear();
    }
}
