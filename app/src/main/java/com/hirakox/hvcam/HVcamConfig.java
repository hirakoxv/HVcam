package com.hirakox.hvcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Properties;

/**
 * Single source of truth for HVcam settings.
 *
 * The settings UI (running in the HVcam process) saves to three places:
 *  1. SharedPreferences named {@link #PREFS_NAME} (read back by the hook
 *     through XSharedPreferences under LSPosed).
 *  2. A plain properties file in the shared camera folder
 *     ({@code DCIM/Camera1/hvcam_config.properties}) so the hook can also
 *     read the configuration when XSharedPreferences is unavailable.
 *  3. The legacy marker files (disable.jpg, no-silent.jpg, ...) understood
 *     by older builds, so manually created markers keep working.
 *
 * The hook (running inside a target app) merges those sources with the
 * priority: defaults &lt; properties file &lt; XSharedPreferences, and a
 * present marker file always forces its meaning (e.g. a manually created
 * disable.jpg disables the module even if a stale properties file says
 * otherwise).
 */
public final class HVcamConfig {

    public static final String PREFS_NAME = "hvcam_config";

    public static final String KEY_TARGET_PACKAGE = "target_package";
    public static final String KEY_RES_WIDTH = "res_width";
    public static final String KEY_RES_HEIGHT = "res_height";
    public static final String KEY_VIDEO_PATH = "video_path";
    public static final String KEY_VIDEO_NAME = "video_name";
    public static final String KEY_AUDIO_ENABLED = "audio_enabled";
    public static final String KEY_MODULE_ENABLED = "module_enabled";
    public static final String KEY_TOAST_ENABLED = "toast_enabled";
    public static final String KEY_FORCE_SHOW = "force_show";
    public static final String KEY_PRIVATE_DIR = "private_dir";

    public static final String CONFIG_DIR_NAME = "Camera1";
    public static final String CONFIG_FILE_NAME = "hvcam_config.properties";
    public static final String STATUS_FILE_NAME = "hvcam_status.properties";
    public static final String VIDEO_FILE_NAME = "virtual.mp4";

    public static final String MARKER_DISABLE = "disable.jpg";
    public static final String MARKER_NO_TOAST = "no_toast.jpg";
    public static final String MARKER_PLAY_AUDIO = "no-silent.jpg";
    public static final String MARKER_FORCE_SHOW = "force_show.jpg";
    public static final String MARKER_PRIVATE_DIR = "private_dir.jpg";

    public static final int DEFAULT_WIDTH = 1280;
    public static final int DEFAULT_HEIGHT = 720;

    /** label, width, height — width/height 0 means custom entry. */
    public static final Object[][] RESOLUTION_PRESETS = {
            {"480p", 854, 480},
            {"720p", 1280, 720},
            {"1080p", 1920, 1080},
            {"1440p", 2560, 1440},
            {"4K", 3840, 2160},
    };

    private HVcamConfig() {
    }

    public static final class Data {
        public final String targetPackage;
        public final int resWidth;
        public final int resHeight;
        public final String videoPath;
        public final String videoName;
        public final boolean audioEnabled;
        public final boolean moduleEnabled;
        public final boolean toastEnabled;
        public final boolean forceShow;
        public final boolean privateDir;

        public Data(String targetPackage, int resWidth, int resHeight,
                    String videoPath, String videoName,
                    boolean audioEnabled, boolean moduleEnabled,
                    boolean toastEnabled, boolean forceShow, boolean privateDir) {
            this.targetPackage = targetPackage == null ? "" : targetPackage;
            this.resWidth = resWidth > 0 ? resWidth : DEFAULT_WIDTH;
            this.resHeight = resHeight > 0 ? resHeight : DEFAULT_HEIGHT;
            this.videoPath = videoPath == null ? "" : videoPath;
            this.videoName = videoName == null ? "" : videoName;
            this.audioEnabled = audioEnabled;
            this.moduleEnabled = moduleEnabled;
            this.toastEnabled = toastEnabled;
            this.forceShow = forceShow;
            this.privateDir = privateDir;
        }

        public static Data defaults() {
            return new Data("", DEFAULT_WIDTH, DEFAULT_HEIGHT, "", "",
                    false, true, true, false, false);
        }

        public Data withTargetPackage(String value) {
            return new Data(value, resWidth, resHeight, videoPath, videoName,
                    audioEnabled, moduleEnabled, toastEnabled, forceShow, privateDir);
        }

        public Data withResolution(int w, int h) {
            return new Data(targetPackage, w, h, videoPath, videoName,
                    audioEnabled, moduleEnabled, toastEnabled, forceShow, privateDir);
        }

        public Data withVideo(String path, String name) {
            return new Data(targetPackage, resWidth, resHeight, path, name,
                    audioEnabled, moduleEnabled, toastEnabled, forceShow, privateDir);
        }

        public Data withAudioEnabled(boolean v) {
            return new Data(targetPackage, resWidth, resHeight, videoPath, videoName,
                    v, moduleEnabled, toastEnabled, forceShow, privateDir);
        }

        public Data withModuleEnabled(boolean v) {
            return new Data(targetPackage, resWidth, resHeight, videoPath, videoName,
                    audioEnabled, v, toastEnabled, forceShow, privateDir);
        }

        public Data withToastEnabled(boolean v) {
            return new Data(targetPackage, resWidth, resHeight, videoPath, videoName,
                    audioEnabled, moduleEnabled, v, forceShow, privateDir);
        }

        public Data withForceShow(boolean v) {
            return new Data(targetPackage, resWidth, resHeight, videoPath, videoName,
                    audioEnabled, moduleEnabled, toastEnabled, v, privateDir);
        }

        public Data withPrivateDir(boolean v) {
            return new Data(targetPackage, resWidth, resHeight, videoPath, videoName,
                    audioEnabled, moduleEnabled, toastEnabled, forceShow, v);
        }
    }

    public static File sharedDir() {
        return new File(Environment.getExternalStorageDirectory().getPath()
                + "/DCIM/" + CONFIG_DIR_NAME);
    }

    public static File sharedConfigFile() {
        return new File(sharedDir(), CONFIG_FILE_NAME);
    }

    public static File sharedVideoFile() {
        return new File(sharedDir(), VIDEO_FILE_NAME);
    }

    public static File sharedStatusFile() {
        return new File(sharedDir(), STATUS_FILE_NAME);
    }

    /** Last injection reported by the hook running inside a target app. */
    public static final class Status {
        public final String packageName;
        public final long timeMs;
        public final String targetPackage;
        public final int resWidth;
        public final int resHeight;
        public final boolean moduleEnabled;
        public final boolean videoExists;

        public Status(String packageName, long timeMs, String targetPackage,
                      int resWidth, int resHeight, boolean moduleEnabled, boolean videoExists) {
            this.packageName = packageName == null ? "" : packageName;
            this.timeMs = timeMs;
            this.targetPackage = targetPackage == null ? "" : targetPackage;
            this.resWidth = resWidth;
            this.resHeight = resHeight;
            this.moduleEnabled = moduleEnabled;
            this.videoExists = videoExists;
        }
    }

    /**
     * Called from HookMain inside a scoped target process. Best effort:
     * silently does nothing when the target app cannot write to the shared
     * folder (the settings UI then simply keeps showing "not injected yet").
     */
    public static void writeStatusFromHook(String packageName, Data cfg, boolean videoExists) {
        if (packageName == null || packageName.isEmpty()
                || packageName.equals(BuildConfig.APPLICATION_ID)) {
            return;
        }
        try {
            File file = sharedStatusFile();
            File dir = file.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            Properties properties = new Properties();
            properties.setProperty("package", packageName);
            properties.setProperty("time", String.valueOf(System.currentTimeMillis()));
            properties.setProperty(KEY_TARGET_PACKAGE, cfg == null ? "" : cfg.targetPackage);
            properties.setProperty(KEY_RES_WIDTH, String.valueOf(cfg == null ? DEFAULT_WIDTH : cfg.resWidth));
            properties.setProperty(KEY_RES_HEIGHT, String.valueOf(cfg == null ? DEFAULT_HEIGHT : cfg.resHeight));
            properties.setProperty(KEY_MODULE_ENABLED, String.valueOf(cfg == null || cfg.moduleEnabled));
            properties.setProperty("video_exists", String.valueOf(videoExists));
            File tmp = new File(dir, STATUS_FILE_NAME + ".tmp");
            OutputStream out = new FileOutputStream(tmp);
            try {
                properties.store(out, "HVcam injection status (written by the hook)");
            } finally {
                out.close();
            }
            if (!tmp.renameTo(file)) {
                tmp.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static Status loadStatus() {
        File file = sharedStatusFile();
        if (!file.exists()) {
            return null;
        }
        try {
            Properties properties = new Properties();
            InputStream in = new FileInputStream(file);
            try {
                properties.load(in);
            } finally {
                in.close();
            }
            long time = parseLong(properties.getProperty("time"), 0L);
            String pkg = properties.getProperty("package", "");
            if (time <= 0L || pkg.isEmpty()) {
                return null;
            }
            return new Status(pkg, time,
                    properties.getProperty(KEY_TARGET_PACKAGE, ""),
                    parseInt(properties.getProperty(KEY_RES_WIDTH), DEFAULT_WIDTH),
                    parseInt(properties.getProperty(KEY_RES_HEIGHT), DEFAULT_HEIGHT),
                    parseBoolean(properties.getProperty(KEY_MODULE_ENABLED), true),
                    parseBoolean(properties.getProperty("video_exists"), false));
        } catch (Throwable e) {
            return null;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return value == null ? fallback : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------
    // UI side (own process)
    // ------------------------------------------------------------------

    public static Data loadFromPreferences(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.contains(KEY_MODULE_ENABLED) && !prefs.contains(KEY_RES_WIDTH)) {
            Data fromFile = loadFromPropertiesFile(sharedConfigFile());
            if (fromFile != null) {
                return fromFile;
            }
            return dataFromMarkers(Data.defaults());
        }
        return new Data(
                prefs.getString(KEY_TARGET_PACKAGE, ""),
                prefs.getInt(KEY_RES_WIDTH, DEFAULT_WIDTH),
                prefs.getInt(KEY_RES_HEIGHT, DEFAULT_HEIGHT),
                prefs.getString(KEY_VIDEO_PATH, ""),
                prefs.getString(KEY_VIDEO_NAME, ""),
                prefs.getBoolean(KEY_AUDIO_ENABLED, false),
                prefs.getBoolean(KEY_MODULE_ENABLED, true),
                prefs.getBoolean(KEY_TOAST_ENABLED, true),
                prefs.getBoolean(KEY_FORCE_SHOW, false),
                prefs.getBoolean(KEY_PRIVATE_DIR, false));
    }

    /**
     * Persists the configuration to SharedPreferences, the shared
     * properties file and the legacy marker files.
     *
     * @return true if the shared file/markers could be written as well
     */
    public static boolean save(Context context, Data data) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_TARGET_PACKAGE, data.targetPackage)
                .putInt(KEY_RES_WIDTH, data.resWidth)
                .putInt(KEY_RES_HEIGHT, data.resHeight)
                .putString(KEY_VIDEO_PATH, data.videoPath)
                .putString(KEY_VIDEO_NAME, data.videoName)
                .putBoolean(KEY_AUDIO_ENABLED, data.audioEnabled)
                .putBoolean(KEY_MODULE_ENABLED, data.moduleEnabled)
                .putBoolean(KEY_TOAST_ENABLED, data.toastEnabled)
                .putBoolean(KEY_FORCE_SHOW, data.forceShow)
                .putBoolean(KEY_PRIVATE_DIR, data.privateDir)
                .commit();

        boolean sharedOk = writePropertiesFile(sharedConfigFile(), data);
        sharedOk = applyMarker(MARKER_DISABLE, !data.moduleEnabled) && sharedOk;
        sharedOk = applyMarker(MARKER_NO_TOAST, !data.toastEnabled) && sharedOk;
        sharedOk = applyMarker(MARKER_PLAY_AUDIO, data.audioEnabled) && sharedOk;
        sharedOk = applyMarker(MARKER_FORCE_SHOW, data.forceShow) && sharedOk;
        sharedOk = applyMarker(MARKER_PRIVATE_DIR, data.privateDir) && sharedOk;
        invalidateHookCache();
        return sharedOk;
    }

    private static boolean applyMarker(String name, boolean shouldExist) {
        try {
            File dir = sharedDir();
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File marker = new File(dir, name);
            if (shouldExist) {
                if (!marker.exists()) {
                    return marker.createNewFile();
                }
                return true;
            }
            return !marker.exists() || marker.delete();
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean writePropertiesFile(File file, Data data) {
        try {
            File dir = file.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            Properties properties = new Properties();
            properties.setProperty(KEY_TARGET_PACKAGE, data.targetPackage);
            properties.setProperty(KEY_RES_WIDTH, String.valueOf(data.resWidth));
            properties.setProperty(KEY_RES_HEIGHT, String.valueOf(data.resHeight));
            properties.setProperty(KEY_VIDEO_PATH, data.videoPath);
            properties.setProperty(KEY_VIDEO_NAME, data.videoName);
            properties.setProperty(KEY_AUDIO_ENABLED, String.valueOf(data.audioEnabled));
            properties.setProperty(KEY_MODULE_ENABLED, String.valueOf(data.moduleEnabled));
            properties.setProperty(KEY_TOAST_ENABLED, String.valueOf(data.toastEnabled));
            properties.setProperty(KEY_FORCE_SHOW, String.valueOf(data.forceShow));
            properties.setProperty(KEY_PRIVATE_DIR, String.valueOf(data.privateDir));
            File tmp = new File(file.getParentFile(), CONFIG_FILE_NAME + ".tmp");
            OutputStream out = new FileOutputStream(tmp);
            try {
                properties.store(out, "HVcam configuration (written by the HVcam app)");
            } finally {
                out.close();
            }
            if (!tmp.renameTo(file)) {
                // Fall back to a direct write if rename is not possible.
                InputStream in = new FileInputStream(tmp);
                OutputStream fileOut = new FileOutputStream(file);
                try {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        fileOut.write(buffer, 0, read);
                    }
                } finally {
                    in.close();
                    fileOut.close();
                }
                tmp.delete();
            }
            return true;
        } catch (IOException e) {
            Log.w("HVcam", "Failed to write shared config", e);
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Hook side (target app process)
    // ------------------------------------------------------------------

    private static volatile Data cachedData;
    private static volatile String cachedSignature;

    public static Data loadForHook() {
        String signature = hookSignature();
        Data cached = cachedData;
        if (cached != null && signature.equals(cachedSignature)) {
            return cached;
        }
        synchronized (HVcamConfig.class) {
            cached = cachedData;
            if (cached != null && signature.equals(cachedSignature)) {
                return cached;
            }
            Data data = Data.defaults();

            Data fromFile = loadFromPropertiesFile(sharedConfigFile());
            if (fromFile != null) {
                data = fromFile;
            }

            Data fromPrefs = loadFromXSharedPreferences();
            if (fromPrefs != null) {
                data = fromPrefs;
            }

            data = dataFromMarkers(data);

            cachedData = data;
            cachedSignature = signature;
            return data;
        }
    }

    public static void invalidateHookCache() {
        cachedData = null;
        cachedSignature = null;
    }

    private static String hookSignature() {
        StringBuilder sb = new StringBuilder();
        sb.append(mtime(sharedConfigFile())).append(';');
        sb.append(markerBits()).append(';');
        sb.append(mtime(xSharedPreferencesFile()));
        return sb.toString();
    }

    private static long mtime(File file) {
        try {
            return file != null && file.exists() ? file.lastModified() : -1L;
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static String markerBits() {
        File dir = sharedDir();
        return (new File(dir, MARKER_DISABLE).exists() ? "1" : "0")
                + (new File(dir, MARKER_NO_TOAST).exists() ? "1" : "0")
                + (new File(dir, MARKER_PLAY_AUDIO).exists() ? "1" : "0")
                + (new File(dir, MARKER_FORCE_SHOW).exists() ? "1" : "0")
                + (new File(dir, MARKER_PRIVATE_DIR).exists() ? "1" : "0");
    }

    private static Data dataFromMarkers(Data base) {
        File dir = sharedDir();
        boolean moduleEnabled = base.moduleEnabled;
        boolean toastEnabled = base.toastEnabled;
        boolean audioEnabled = base.audioEnabled;
        boolean forceShow = base.forceShow;
        boolean privateDir = base.privateDir;
        if (new File(dir, MARKER_DISABLE).exists()) {
            moduleEnabled = false;
        }
        if (new File(dir, MARKER_NO_TOAST).exists()) {
            toastEnabled = false;
        }
        if (new File(dir, MARKER_PLAY_AUDIO).exists()) {
            audioEnabled = true;
        }
        if (new File(dir, MARKER_FORCE_SHOW).exists()) {
            forceShow = true;
        }
        if (new File(dir, MARKER_PRIVATE_DIR).exists()) {
            privateDir = true;
        }
        return new Data(base.targetPackage, base.resWidth, base.resHeight,
                base.videoPath, base.videoName, audioEnabled, moduleEnabled,
                toastEnabled, forceShow, privateDir);
    }

    private static Data loadFromPropertiesFile(File file) {
        if (file == null || !file.exists()) {
            return null;
        }
        try {
            Properties properties = new Properties();
            InputStream in = new FileInputStream(file);
            try {
                properties.load(in);
            } finally {
                in.close();
            }
            if (properties.isEmpty()) {
                return null;
            }
            return new Data(
                    properties.getProperty(KEY_TARGET_PACKAGE, ""),
                    parseInt(properties.getProperty(KEY_RES_WIDTH), DEFAULT_WIDTH),
                    parseInt(properties.getProperty(KEY_RES_HEIGHT), DEFAULT_HEIGHT),
                    properties.getProperty(KEY_VIDEO_PATH, ""),
                    properties.getProperty(KEY_VIDEO_NAME, ""),
                    parseBoolean(properties.getProperty(KEY_AUDIO_ENABLED), false),
                    parseBoolean(properties.getProperty(KEY_MODULE_ENABLED), true),
                    parseBoolean(properties.getProperty(KEY_TOAST_ENABLED), true),
                    parseBoolean(properties.getProperty(KEY_FORCE_SHOW), false),
                    parseBoolean(properties.getProperty(KEY_PRIVATE_DIR), false));
        } catch (IOException e) {
            Log.w("HVcam", "Failed to read shared config", e);
            return null;
        }
    }

    /**
     * XSharedPreferences is reached reflectively on purpose: this class is
     * also loaded by the HVcam settings UI in its own process, where the
     * Xposed API classes are not guaranteed to be present. In a hooked
     * target process LSPosed provides the class and it works as usual;
     * anywhere else every failure simply means "no remote preferences".
     */
    private static volatile java.lang.reflect.Constructor<?> xPrefsConstructor;
    private static volatile Method xPrefsGetFile;
    private static volatile Method xPrefsReload;

    private static Object newXSharedPreferences() {
        try {
            java.lang.reflect.Constructor<?> constructor = xPrefsConstructor;
            if (constructor == null) {
                Class<?> clazz = Class.forName("de.robv.android.xposed.XSharedPreferences");
                constructor = clazz.getConstructor(String.class, String.class);
                xPrefsConstructor = constructor;
            }
            return constructor.newInstance(BuildConfig.APPLICATION_ID, PREFS_NAME);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Method xPrefsMethod(String name) {
        try {
            if ("getFile".equals(name)) {
                if (xPrefsGetFile == null) {
                    Object probe = newXSharedPreferences();
                    if (probe != null) {
                        xPrefsGetFile = probe.getClass().getMethod("getFile");
                    }
                }
                return xPrefsGetFile;
            }
            if ("reload".equals(name)) {
                if (xPrefsReload == null) {
                    Object probe = newXSharedPreferences();
                    if (probe != null) {
                        xPrefsReload = probe.getClass().getMethod("reload");
                    }
                }
                return xPrefsReload;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static File xSharedPreferencesFile() {
        try {
            Object prefs = newXSharedPreferences();
            Method getFile = xPrefsMethod("getFile");
            if (prefs == null || getFile == null) {
                return null;
            }
            Object file = getFile.invoke(prefs);
            return file instanceof File ? (File) file : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static Data loadFromXSharedPreferences() {
        try {
            Object rawPrefs = newXSharedPreferences();
            if (!(rawPrefs instanceof SharedPreferences)) {
                return null;
            }
            SharedPreferences prefs = (SharedPreferences) rawPrefs;
            File file = xSharedPreferencesFile();
            if (file == null || !file.exists()) {
                return null;
            }
            try {
                Method reload = xPrefsMethod("reload");
                if (reload != null) {
                    reload.invoke(prefs);
                }
            } catch (Throwable ignored) {
            }
            if (!prefs.contains(KEY_MODULE_ENABLED) && !prefs.contains(KEY_RES_WIDTH)) {
                return null;
            }
            return new Data(
                    prefs.getString(KEY_TARGET_PACKAGE, ""),
                    prefs.getInt(KEY_RES_WIDTH, DEFAULT_WIDTH),
                    prefs.getInt(KEY_RES_HEIGHT, DEFAULT_HEIGHT),
                    prefs.getString(KEY_VIDEO_PATH, ""),
                    prefs.getString(KEY_VIDEO_NAME, ""),
                    prefs.getBoolean(KEY_AUDIO_ENABLED, false),
                    prefs.getBoolean(KEY_MODULE_ENABLED, true),
                    prefs.getBoolean(KEY_TOAST_ENABLED, true),
                    prefs.getBoolean(KEY_FORCE_SHOW, false),
                    prefs.getBoolean(KEY_PRIVATE_DIR, false));
        } catch (Throwable e) {
            Log.w("HVcam", "XSharedPreferences unavailable", e);
            return null;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String value, boolean fallback) {
        return value == null ? fallback : Boolean.parseBoolean(value.trim());
    }
}
