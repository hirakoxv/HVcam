package com.hirakox.hvcam;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;

/**
 * Frida injection engine used by the no-root (Shizuku) mode, and kept
 * alongside the LSPosed engine used in root mode.
 *
 * Two executors launch the same watcher script:
 *  - su (root): binaries live in /data/adb/hvcam/
 *  - Shizuku.newProcess (shell or root Shizuku server): binaries are
 *    staged through the shared DCIM/Camera1/frida/ folder because the
 *    Shizuku server cannot read this app's private files, and the
 *    watcher lives in /data/local/tmp/hvcam/.
 *
 * The watcher waits for the target app process, attaches frida-inject
 * with hvcam.js, and records the injection in the shared status file.
 */
public final class FridaRootManager {

    public enum Result {
        SUCCESS,
        ROOT_FAILED,
        SHIZUKU_UNAVAILABLE,
        ASSETS_MISSING,
        FAILED
    }

    private static final String SU_DIR = "/data/adb/hvcam";
    private static final String SHIZUKU_DIR = "/data/local/tmp/hvcam";
    private static final Pattern SAFE_PACKAGE = Pattern.compile("[A-Za-z0-9_.]+");
    private static final String[] SU_CANDIDATES = {
            "su",
            "/system/bin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/magisk/su",
            "/sbin/su"
    };

    private static volatile String lastOutput = "";

    private FridaRootManager() {
    }

    public static String getLastOutput() {
        return lastOutput == null ? "" : lastOutput;
    }

    public static Result start(Context context, List<String> targets, HVcamConfig.Data cfg, boolean useShizuku) {
        if (targets == null || targets.isEmpty()) {
            return Result.FAILED;
        }
        StringBuilder targetsArg = new StringBuilder();
        for (String t : targets) {
            if (t == null || !SAFE_PACKAGE.matcher(t).matches()) {
                continue;
            }
            if (targetsArg.length() > 0) {
                targetsArg.append(' ');
            }
            targetsArg.append(t);
        }
        if (targetsArg.length() == 0) {
            return Result.FAILED;
        }
        String dir = useShizuku ? SHIZUKU_DIR : SU_DIR;

        File sourceInject;
        File sourceJs;
        File sourceWatch;
        if (useShizuku) {
            File stage = new File(HVcamConfig.sharedDir(), "frida");
            if (!stage.exists()) {
                stage.mkdirs();
            }
            sourceInject = copyAsset(context, "frida/frida-inject", new File(stage, "frida-inject"));
            sourceJs = copyAsset(context, "frida/hvcam.js", new File(stage, "hvcam.js"));
            File watchInFiles = writeWatcherScript(context, targetsArg.toString(), cfg, dir);
            sourceWatch = watchInFiles == null ? null
                    : copyFile(watchInFiles, new File(stage, "watch.sh"));
        } else {
            sourceInject = extractAsset(context, "frida/frida-inject", "frida-inject");
            sourceJs = extractAsset(context, "frida/hvcam.js", "hvcam.js");
            sourceWatch = writeWatcherScript(context, targetsArg.toString(), cfg, dir);
        }
        if (sourceInject == null || sourceJs == null || sourceWatch == null) {
            return Result.ASSETS_MISSING;
        }

        if (!useShizuku) {
            Result idCheck = runSu("id; echo HVFRIDA_IDOK", "HVFRIDA_IDOK");
            if (idCheck != Result.SUCCESS || !lastOutput.contains("uid=0")) {
                return idCheck == Result.FAILED ? Result.FAILED : Result.ROOT_FAILED;
            }
        }

        StringBuilder s = new StringBuilder();
        s.append("mkdir -p ").append(dir).append(" || { echo HVFRIDA_MKDIRFAIL; exit 31; }\n");
        s.append("cp '").append(sourceInject.getAbsolutePath()).append("' ")
                .append(dir).append("/frida-inject && ")
                .append("cp '").append(sourceJs.getAbsolutePath()).append("' ")
                .append(dir).append("/hvcam.js && ")
                .append("cp '").append(sourceWatch.getAbsolutePath()).append("' ")
                .append(dir).append("/watch.sh || { echo HVFRIDA_CPFAIL; exit 31; }\n");
        s.append("chmod 755 ").append(dir).append("/frida-inject ").append(dir).append("/watch.sh\n");
        s.append("chmod 644 ").append(dir).append("/hvcam.js\n");
        s.append("if [ -f ").append(dir).append("/watch.pid ]; then ")
                .append("kill $(cat ").append(dir).append("/watch.pid) 2>/dev/null; fi\n");
        s.append("pkill -x frida-inject 2>/dev/null\n");
        s.append("sleep 1\n");
        s.append(": > ").append(dir).append("/injected.txt\n");
        s.append("rm -f ").append(dir).append("/failcount\n");
        s.append("if command -v setsid >/dev/null 2>&1; then ")
                .append("setsid nohup sh ").append(dir).append("/watch.sh >")
                .append(dir).append("/watch.log 2>&1 & ")
                .append("else nohup sh ").append(dir).append("/watch.sh >")
                .append(dir).append("/watch.log 2>&1 & fi\n");
        s.append("sleep 2\n");
        s.append("if [ -f ").append(dir).append("/watch.pid ] && kill -0 $(cat ").append(dir).append("/watch.pid) 2>/dev/null; then ")
                .append("echo HVFRIDA_OK; exit 0; else echo HVFRIDA_WATCHFAIL; exit 32; fi\n");
        return runExecutor(s.toString(), "HVFRIDA_OK", useShizuku);
    }

    public static Result stop(boolean useShizuku) {
        String dir = useShizuku ? SHIZUKU_DIR : SU_DIR;
        StringBuilder script = new StringBuilder();
        script.append("if [ -f ").append(dir).append("/watch.pid ]; then ")
                .append("kill $(cat ").append(dir).append("/watch.pid) 2>/dev/null; fi\n");
        script.append("pkill -x frida-inject 2>/dev/null\n");
        script.append("echo HVFRIDA_STOPPED; exit 0\n");
        return runExecutor(script.toString(), "HVFRIDA_STOPPED", useShizuku);
    }

    private static File writeWatcherScript(Context context, String targets, HVcamConfig.Data cfg, String dir) {
        String cfgTarget = cfg != null && cfg.targetPackage != null ? cfg.targetPackage : "";
        int w = cfg != null ? cfg.resWidth : HVcamConfig.DEFAULT_WIDTH;
        int h = cfg != null ? cfg.resHeight : HVcamConfig.DEFAULT_HEIGHT;
        StringBuilder s = new StringBuilder();
        s.append("#!/system/bin/sh\n");
        s.append("echo $$ > ").append(dir).append("/watch.pid\n");
        s.append("TARGETS=\"").append(targets).append("\"\n");
        s.append("CFG_TARGET=\"").append(cfgTarget).append("\"\n");
        s.append("CFG_W=\"").append(w).append("\"\n");
        s.append("CFG_H=\"").append(h).append("\"\n");
        s.append("INJECT=").append(dir).append("/frida-inject\n");
        s.append("SCRIPT=").append(dir).append("/hvcam.js\n");
        s.append("LOG=").append(dir).append("/inject.log\n");
        s.append("STATE=").append(dir).append("/injected.txt\n");
        s.append("FAILFILE=").append(dir).append("/failcount\n");
        s.append("STATUS_DIR=/storage/emulated/0/DCIM/Camera1\n");
        s.append("STATUS=$STATUS_DIR/hvcam_status.properties\n");
        s.append("VIDEO=$STATUS_DIR/virtual.mp4\n");
        s.append("echo \"=== watcher start targets=$TARGETS $(date)\" >> $LOG\n");
        s.append("while true; do\n");
        s.append("  for T in $TARGETS; do\n");
        s.append("    PID=$(pidof \"$T\" 2>/dev/null | awk '{print $1}')\n");
        s.append("    [ -z \"$PID\" ] && continue\n");
        s.append("    OLD=$(grep \"^$T=\" \"$STATE\" 2>/dev/null | head -n 1 | cut -d= -f2)\n");
        s.append("    if [ \"$PID\" != \"$OLD\" ]; then\n");
        s.append("      grep -v \"^$T=\" \"$STATE\" 2>/dev/null > $STATE.tmp; mv $STATE.tmp $STATE; echo \"$T=$PID\" >> $STATE\n");
        s.append("      FAIL=$(cat $FAILFILE 2>/dev/null || echo 0)\n");
        s.append("      if [ \"$FAIL\" -lt 3 ]; then\n");
        s.append("        echo \"inject $T pid=$PID $(date)\" >> $LOG\n");
        s.append("        $INJECT -p \"$PID\" -s \"$SCRIPT\" >> $LOG 2>&1 &\n");
        s.append("        INJ=$!\n");
        s.append("        sleep 3\n");
        s.append("        if kill -0 $INJ 2>/dev/null; then echo 0 > $FAILFILE; else FAIL=$((FAIL+1)); echo $FAIL > $FAILFILE; echo \"inject exited quickly fail=$FAIL $T\" >> $LOG; fi\n");
        s.append("      else\n");
        s.append("        echo \"circuit open after $FAIL failures, skipping $T\" >> $LOG\n");
        s.append("      fi\n");
        s.append("      mkdir -p \"$STATUS_DIR\"\n");
        s.append("      if [ -f \"$VIDEO\" ]; then VEX=true; else VEX=false; fi\n");
        s.append("      NOW=$(date +%s)\n");
        s.append("      printf 'package=%s\\ntime=%s\\ntarget_package=%s\\nres_width=%s\\nres_height=%s\\nmodule_enabled=true\\nvideo_exists=%s\\n' ")
                .append("\"$T\" \"$((NOW*1000))\" \"$CFG_TARGET\" \"$CFG_W\" \"$CFG_H\" \"$VEX\" ")
                .append("> $STATUS.tmp && mv $STATUS.tmp $STATUS\n");
        s.append("    fi\n");
        s.append("  done\n");
        s.append("  sleep 2\n");
        s.append("done\n");
        try {
            File dirFile = new File(context.getFilesDir(), "frida");
            if (!dirFile.exists()) {
                dirFile.mkdirs();
            }
            File dest = new File(dirFile, "watch.sh");
            Files.write(dest.toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            return dest;
        } catch (IOException e) {
            return null;
        }
    }

    private static File extractAsset(Context context, String assetPath, String fileName) {
        File dir = new File(context.getFilesDir(), "frida");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return copyAsset(context, assetPath, new File(dir, fileName));
    }

    private static File copyAsset(Context context, String assetPath, File dest) {
        try {
            long assetLength = -1;
            try {
                assetLength = context.getAssets().openFd(assetPath).getLength();
            } catch (IOException ignored) {
            }
            if (dest.exists() && dest.length() == assetLength && assetLength > 0) {
                return dest;
            }
            InputStream in = context.getAssets().open(assetPath);
            OutputStream out = new FileOutputStream(dest);
            byte[] buffer = new byte[1024 * 64];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            out.close();
            in.close();
            if (dest.getName().equals("frida-inject")) {
                dest.setExecutable(true, false);
            }
            return dest.length() > 0 ? dest : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static File copyFile(File source, File dest) {
        try {
            InputStream in = Files.newInputStream(source.toPath());
            OutputStream out = new FileOutputStream(dest);
            byte[] buffer = new byte[1024 * 64];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            out.close();
            in.close();
            return dest.length() > 0 ? dest : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static Result runExecutor(String script, String okMarker, boolean useShizuku) {
        if (useShizuku) {
            return runShizuku(script, okMarker);
        }
        return runSu(script, okMarker);
    }

    private static Result runShizuku(String script, String okMarker) {
        Process process;
        try {
            if (!Shizuku.pingBinder()) {
                lastOutput = "";
                return Result.SHIZUKU_UNAVAILABLE;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                lastOutput = "";
                return Result.SHIZUKU_UNAVAILABLE;
            }
            // Shizuku.newProcess(String[], String[], String) is private in
            // API 13.1.5 (deprecated, forwards to IShizukuService). Call it
            // reflectively; the returned ShizukuRemoteProcess is a Process.
            java.lang.reflect.Method newProcess = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            newProcess.setAccessible(true);
            process = (Process) newProcess.invoke(null, new String[]{"sh", "-c", script}, null, null);
        } catch (Exception e) {
            lastOutput = e.toString();
            return Result.SHIZUKU_UNAVAILABLE;
        }
        return readProcess(process, okMarker, Result.FAILED);
    }

    private static Result runSu(String script, String okMarker) {
        for (String su : SU_CANDIDATES) {
            Process process;
            try {
                process = new ProcessBuilder(su, "-c", script)
                        .redirectErrorStream(true)
                        .start();
            } catch (IOException e) {
                continue;
            }
            Result result = readProcess(process, okMarker, Result.ROOT_FAILED);
            if (result != Result.ROOT_FAILED || lastOutput.contains("HVFRIDA_")) {
                return result;
            }
            return Result.ROOT_FAILED;
        }
        lastOutput = "";
        return Result.ROOT_FAILED;
    }

    private static Result readProcess(Process process, String okMarker, Result noMarkerResult) {
        StringBuilder output = new StringBuilder();
        try {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
            int exit = process.waitFor();
            lastOutput = output.toString();
            if (exit == 0 && lastOutput.contains(okMarker)) {
                return Result.SUCCESS;
            }
            if (lastOutput.contains("HVFRIDA_")) {
                return Result.FAILED;
            }
            return noMarkerResult;
        } catch (Exception e) {
            lastOutput = output.toString();
            return noMarkerResult;
        } finally {
            process.destroy();
        }
    }
}
