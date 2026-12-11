package com.hirakox.hvcam;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Writes HVcam's LSPosed scope directly into LSPosed's config database
 * using root (su), so the user does not have to tick apps manually in
 * the LSPosed Manager after picking a target inside HVcam.
 *
 * Database: /data/adb/lspd/config/modules_config.db
 *  modules(mid, module_pkg_name, apk_path, enabled[, auto_include])
 *  scope(mid, app_pkg_name|package_name, user_id)
 *
 * The script is deliberately tolerant across LSPosed versions: it detects
 * the scope column name, tries both modules-table shapes, and locates a
 * sqlite3 binary (system, Magisk/KernelSU/APatch ship locations, or a
 * busybox sqlite3 applet).
 */
public final class RootScopeHelper {

    public enum Result {
        SUCCESS,
        ROOT_FAILED,
        DB_NOT_FOUND,
        SQLITE_NOT_FOUND,
        FAILED
    }

    private static final String DB_PATH = "/data/adb/lspd/config/modules_config.db";
    private static final Pattern SAFE_PACKAGE = Pattern.compile("[A-Za-z0-9_.]+");

    private RootScopeHelper() {
    }

    /**
     * @param modulePackage this app's package name
     * @param targets       packages to put into LSPosed scope (replaces previous scope)
     * @param forceStop     package to force-stop afterwards, or "" / null for none
     */
    public static Result applyScope(String modulePackage, List<String> targets, String forceStop) {
        if (modulePackage == null || !SAFE_PACKAGE.matcher(modulePackage).matches()
                || targets == null || targets.isEmpty()) {
            return Result.FAILED;
        }
        StringBuilder script = new StringBuilder();
        script.append("DB=").append(DB_PATH).append("\n");
        script.append("if [ ! -f \"$DB\" ]; then echo HVCAM_NO_DB; exit 22; fi\n");
        script.append("SQLITE=\"\"\n");
        script.append("for c in /system/bin/sqlite3 /data/adb/magisk/sqlite3 /data/adb/ksu/bin/sqlite3 /data/adb/ap/bin/sqlite3; do ")
                .append("if [ -x \"$c\" ]; then SQLITE=\"$c\"; break; fi; done\n");
        script.append("if [ -z \"$SQLITE\" ]; then FOUND=$(command -v sqlite3 2>/dev/null); [ -n \"$FOUND\" ] && SQLITE=\"$FOUND\"; fi\n");
        script.append("if [ -z \"$SQLITE\" ]; then ")
                .append("for bb in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox; do ")
                .append("if [ -x \"$bb\" ] && [ \"$($bb sqlite3 :memory: 'select 1;' 2>/dev/null)\" = \"1\" ]; then SQLITE=\"$bb sqlite3\"; break; fi; ")
                .append("done; fi\n");
        script.append("if [ -z \"$SQLITE\" ]; then echo HVCAM_NO_SQLITE; exit 23; fi\n");
        script.append("APK=$(pm path ").append(modulePackage)
                .append(" 2>/dev/null | sed 's/package://' | head -n 1)\n");
        script.append("MID=$($SQLITE \"$DB\" \"SELECT mid FROM modules WHERE module_pkg_name='")
                .append(modulePackage).append("';\")\n");
        script.append("if [ -z \"$MID\" ]; then\n");
        script.append("  $SQLITE \"$DB\" \"INSERT INTO modules(module_pkg_name,apk_path,enabled,auto_include) ")
                .append("VALUES('").append(modulePackage).append("','$APK',1,0);\" 2>/dev/null\n");
        script.append("  MID=$($SQLITE \"$DB\" \"SELECT mid FROM modules WHERE module_pkg_name='")
                .append(modulePackage).append("';\")\n");
        script.append("  if [ -z \"$MID\" ]; then ")
                .append("$SQLITE \"$DB\" \"INSERT INTO modules(module_pkg_name,apk_path,enabled) ")
                .append("VALUES('").append(modulePackage).append("','$APK',1);\"; ")
                .append("MID=$($SQLITE \"$DB\" \"SELECT mid FROM modules WHERE module_pkg_name='")
                .append(modulePackage).append("';\"); fi\n");
        script.append("else\n");
        script.append("  $SQLITE \"$DB\" \"UPDATE modules SET enabled=1, apk_path='$APK' WHERE module_pkg_name='")
                .append(modulePackage).append("';\" 2>/dev/null ")
                .append("|| $SQLITE \"$DB\" \"UPDATE modules SET enabled=1 WHERE module_pkg_name='")
                .append(modulePackage).append("';\" 2>/dev/null\n");
        script.append("fi\n");
        script.append("if [ -z \"$MID\" ]; then echo HVCAM_NO_MID; exit 21; fi\n");
        script.append("COL=$($SQLITE \"$DB\" \"PRAGMA table_info(scope);\" | grep -oE 'app_pkg_name|package_name' | head -n 1)\n");
        script.append("if [ -z \"$COL\" ]; then COL=app_pkg_name; fi\n");
        script.append("$SQLITE \"$DB\" \"DELETE FROM scope WHERE mid=$MID;\"\n");
        for (String target : targets) {
            if (target == null || !SAFE_PACKAGE.matcher(target).matches()) {
                continue;
            }
            script.append("$SQLITE \"$DB\" \"INSERT OR IGNORE INTO scope(mid,$COL,user_id) ")
                    .append("VALUES($MID,'").append(target).append("',0);\"\n");
        }
        script.append("COUNT=$($SQLITE \"$DB\" \"SELECT COUNT(*) FROM scope WHERE mid=$MID;\")\n");
        script.append("if [ -z \"$COUNT\" ] || [ \"$COUNT\" = \"0\" ]; then echo HVCAM_NO_ROWS; exit 24; fi\n");
        script.append("SVC=$(getprop init.svc.lspd 2>/dev/null)\n");
        script.append("if [ \"$SVC\" = \"running\" ] || [ \"$SVC\" = \"stopped\" ]; then ")
                .append("stop lspd 2>/dev/null; start lspd 2>/dev/null; fi\n");
        if (forceStop != null && SAFE_PACKAGE.matcher(forceStop).matches()) {
            script.append("am force-stop ").append(forceStop).append(" 2>/dev/null\n");
        }
        script.append("echo HVCAM_SCOPE_OK MID=$MID COUNT=$COUNT\n");
        script.append("exit 0\n");
        return runSu(script.toString());
    }

    private static Result runSu(String script) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", script)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder output = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
            int exit = process.waitFor();
            String text = output.toString();
            if (text.contains("HVCAM_NO_DB")) {
                return Result.DB_NOT_FOUND;
            }
            if (text.contains("HVCAM_NO_SQLITE")) {
                return Result.SQLITE_NOT_FOUND;
            }
            if (exit == 0 && text.contains("HVCAM_SCOPE_OK")) {
                return Result.SUCCESS;
            }
            if (exit == 0 || text.contains("HVCAM_SCOPE_OK")) {
                return Result.SUCCESS;
            }
            // su itself failed (denied in root manager, or no su binary).
            if (!text.contains("HVCAM_")) {
                return Result.ROOT_FAILED;
            }
            return Result.FAILED;
        } catch (Exception e) {
            return Result.ROOT_FAILED;
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
