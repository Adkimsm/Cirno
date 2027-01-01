package io.github.adkimsm.cirno;

import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;

public class GlobalVars {
    public static final String TAG = "Cirno";
    public static final String PACKAGE_NAME = "io.github.adkimsm.cirno";
    public static final String CONFIG = "Cirno";
    public final static String CONFIG_DIR = "/data/system/" + GlobalVars.CONFIG;
    public final static String LOG_DIR = CONFIG_DIR + "/log";
    public static ClassLoader classLoader;
    public static volatile boolean fileLogEnabled = false;
    public static volatile GlobalSettings globalSettings = null;
    public static volatile ApplicationSettings applicationSettings = null;
}
