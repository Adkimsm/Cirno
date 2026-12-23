package io.github.adkimsm.cirno.utils;

import android.os.Handler;

import com.topjohnwu.superuser.Shell;

import io.github.adkimsm.cirno.threads.Handlers;

public class EnvUtils {
    public static Handler makeHandler(String name) {
        return Handlers.makeHandler(name);
    }

    public static boolean checkRoot() {
        try {
            return Shell.getShell().isRoot();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
