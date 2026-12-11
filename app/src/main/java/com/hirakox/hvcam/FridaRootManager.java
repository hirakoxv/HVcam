package com.hirakox.hvcam;

import android.content.Context;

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

/**
 * Root-only injection engine (no LSPosed anywhere):
 *  - extracts frida-inject + hvcam.js from APK assets,
 *  - copies them to /data/adb/hvcam/ via su,
 *  - runs a root watcher shell script that waits for the target app
 *    process and attaches frida-inject with hvcam.js into it,
 *  - records the last injected package into the shared status file the
 *    settings UI reads.
 *
 * su is invoked through several candidate paths (the app process PATH
 * does not always contain /system/bin on every ROM), with a small
 * `id` preflight so a missing/denied su is distinguishable from a
 * failing payload script. The watcher script is generated as a file
 * (no heredoc inside the su -c argument).
 */
public final class FridaRootManager {

    public enum Result {
        SUCCESS,
        ROOT_FAILED,
        ASSETS_MISSING,
        FAILED
    }

    private static final String ADB_DIR = "/data/adb/hvcam";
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

    public static Result start(Context context, List<String> targets, HVcamConfig.Data cfg) {
        if (targets == null || targets.isEmpty()) {
            return Result.FAILED;
        }
        File inject = extractAsset(context, "frida/frida-inject", "frida-inject");
        File script = extractAsset(context, "frida/hvcam.js", "hvcam.js");
        if (inject == null || script == null) {
            return Result.ASSETS_MISSING;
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
        File watch = writeWatcherScript(context, targetsArg.toString(), cfg);
        if (watch == null) {
            return Result.FAILED;
        }

        // Preflight: root shell must actually answer with uid=0.
        Result idCheck = runSu("id; echo HVFRIDA_IDOK", "HVFRIDA_IDOK");
        if (idCheck != Result.SUCCESS || !lastOutput.contains("uid=0")) {
            return idCheck == Result.FAILED ? Result.FAILED : Result.ROOT_FAILED;
        }

        StringBuilder s = new StringBuilder();
        s.append("mkdir -p ").append(ADB_DIR).append(" || { echo HVFRIDA_MKDIRFAIL; exit 31; }\n");
        s.append("cp '").append(inject.getAbsolutePath()).append("' ")
                .append(ADB_DIR).append("/frida-inject && ")
                .append("cp '").append(script.getAbsolutePath()).append("' ")
                .append(ADB_DIR).append("/hvcam.js && ")
                .append("cp '").append(watch.getAbsolutePath()).append("' ")
                .append(ADB_DIR).append("/watch.sh || { echo HVFRIDA_CPFAIL; exit 31; }\n");
        s.append("chmod 755 ").append(ADB_DIR).append("/frida-inject ").append(ADB_DIR).append("/watch.sh\n");
        s.append("chmod 644 ").append(ADB_DIR).append("/hvcam.js\n");
        s.append("if [ -f ").append(ADB_DIR).append("/watch.pid ]; then ")
                .append("kill $(cat ").append(ADB_DIR).append("/watch.pid) 2>/dev/null; fi\n");
        s.append("pkill -f '[f]rida-inject' 2>/dev/null\n");
        s.append("sleep 1\n");
        s.append(": > ").append(ADB_DIR).append("/injected.txt\n");
        s.append("if command -v setsid >/dev/null 2>&1; then ")
                .append("setsid nohup sh ").append(ADB_DIR).append("/watch.sh >")
                .append(ADB_DIR).append("/watch.log 2>&1 & ")
                .append("else nohup sh ").append(ADB_DIR).append("/watch.sh >")
                .append(ADB_DIR).append("/watch.log 2>&1 & fi\n");
        s.append("echo $! > ").append(ADB_DIR).append("/watch.pid\n");
        s.append("sleep 1\n");
        s.append("if kill -0 $(cat ").append(ADB_DIR).append("/watch.pid 2>/dev/null) 2>/dev/null; then ")
                .append("echo HVFRIDA_OK; exit 0; else echo HVFRIDA_WATCHFAIL; exit 32; fi\n");
        return runSu(s.toString(), "HVFRIDA_OK");
    }

    public static Result stop() {
        StringBuilder script = new StringBuilder();
        script.append("if [ -f ").append(ADB_DIR).append("/watch.pid ]; then ")
                .append("kill $(cat ").append(ADB_DIR).append("/watch.pid) 2>/dev/null; fi\n");
        script.append("pkill -f '[w]atch.sh' 2>/dev/null\n");
        script.append("pkill -f '[f]rida-inject' 2>/dev/null\n");
        script.append("echo HVFRIDA_STOPPED; exit 0\n");
        return runSu(script.toString(), "HVFRIDA_STOPPED");
    }

    private static File writeWatcherScript(Context context, String targets, HVcamConfig.Data cfg) {
        String cfgTarget = cfg != null && cfg.targetPackage != null ? cfg.targetPackage : "";
        int w = cfg != null ? cfg.resWidth : HVcamConfig.DEFAULT_WIDTH;
        int h = cfg != null ? cfg.resHeight : HVcamConfig.DEFAULT_HEIGHT;
        StringBuilder s = new StringBuilder();
        s.append("#!/system/bin/sh\n");
        s.append("TARGETS=\"").append(targets).append("\"\n");
        s.append("CFG_TARGET=\"").append(cfgTarget).append("\"\n");
        s.append("CFG_W=\"").append(w).append("\"\n");
        s.append("CFG_H=\"").append(h).append("\"\n");
        s.append("INJECT=").append(ADB_DIR).append("/frida-inject\n");
        s.append("SCRIPT=").append(ADB_DIR).append("/hvcam.js\n");
        s.append("LOG=").append(ADB_DIR).append("/inject.log\n");
        s.append("STATE=").append(ADB_DIR).append("/injected.txt\n");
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
        s.append("      echo \"inject $T pid=$PID $(date)\" >> $LOG\n");
        s.append("      $INJECT --runtime=v8 -p \"$PID\" -s \"$SCRIPT\" >> $LOG 2>&1 &\n");
        s.append("      INJ=$!\n");
        s.append("      sleep 2\n");
        s.append("      if ! kill -0 $INJ 2>/dev/null; then\n");
        s.append("        if grep -qiE 'unknown option|unrecognized option|invalid option' $LOG; then ")
                .append("echo \"retry without --runtime\" >> $LOG; ")
                .append("$INJECT -p \"$PID\" -s \"$SCRIPT\" >> $LOG 2>&1 & fi\n");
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
            File dir = new File(context.getFilesDir(), "frida");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File dest = new File(dir, "watch.sh");
            Files.write(dest.toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            return dest;
        } catch (IOException e) {
            return null;
        }
    }

    private static File extractAsset(Context context, String assetPath, String fileName) {
        try {
            File dir = new File(context.getFilesDir(), "frida");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File dest = new File(dir, fileName);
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
            if (fileName.equals("frida-inject")) {
                dest.setExecutable(true, false);
            }
            return dest.length() > 0 ? dest : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static Result runSu(String script, String okMarker) {
        for (String su : SU_CANDIDATES) {
            Process process;
            try {
                process = new ProcessBuilder(su, "-c", script)
                        .redirectErrorStream(true)
                        .start();
            } catch (IOException e) {
                // Binary not found at this path; try the next candidate.
                continue;
            }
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
                // A su binary ran but produced no marker: denied or broken
                // shell. Do not prompt again through other candidates.
                return Result.ROOT_FAILED;
            } catch (Exception e) {
                lastOutput = output.toString();
                return Result.ROOT_FAILED;
            } finally {
                process.destroy();
            }
        }
        lastOutput = "";
        return Result.ROOT_FAILED;
    }
}
