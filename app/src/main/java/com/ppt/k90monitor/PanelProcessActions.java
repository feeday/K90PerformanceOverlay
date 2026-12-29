package com.ppt.k90monitor;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Only an explicit, confirmed double tap can reach a stop request. Never target a list position. */
final class PanelProcessActions {
    private final Context context;
    private final BooleanSupplier enabled;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private AlertDialog confirmation;
    private boolean busy;
    private volatile boolean closed;
    private volatile int generation;

    PanelProcessActions(Context context, BooleanSupplier enabled) {
        this.context = context;
        this.enabled = enabled;
    }

    void dismiss() {
        if (confirmation != null) confirmation.dismiss();
        generation++;
    }

    void close() {
        closed = true;
        dismiss();
        worker.shutdownNow();
    }

    private void notifyUser(String text) {
        if (!closed) Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }

    private String restriction(PanelProcesses.Row row) {
        if (!row.hasIdentity()) return "系统进程或身份不完整，仅可查看";
        int appId = row.uid % 100000;
        if (row.uid == Process.myUid() || appId < Process.FIRST_APPLICATION_UID
                || appId > Process.LAST_APPLICATION_UID || row.uid / 100000 != Process.myUid() / 100000
                || row.pkg.equals(context.getPackageName())) return "已保护系统、其他用户和监控自身";
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(row.pkg, 0);
            if (info.uid != row.uid || !row.pkg.equals(info.packageName)) return "进程身份已改变，请刷新后重试";
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
                    | ApplicationInfo.FLAG_PERSISTENT)) != 0) return "系统应用受保护，仅可查看";
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo candidate : pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY))
                if (candidate.activityInfo != null && row.pkg.equals(candidate.activityInfo.packageName))
                    return "桌面进程受保护，仅可查看";
            String[] members = pm.getPackagesForUid(row.uid);
            if (members == null || members.length != 1 || !row.pkg.equals(members[0]))
                return "无法唯一确认应用身份，仅可查看";
        } catch (PackageManager.NameNotFoundException | RuntimeException denied) {
            return "无法核实应用身份，仅可查看";
        }
        return null;
    }

    void request(PanelProcesses.Row row, boolean app) {
        if (closed || busy || confirmation != null) return;
        if (!enabled.getAsBoolean()) { notifyUser("关闭进程需要有效的 Root 授权"); return; }
        String blocked = restriction(row);
        if (blocked != null) { notifyUser(blocked); return; }
        String target = app ? row.pkg : row.raw + "  ·  PID " + row.pid;
        String notice = app ? "这会停止该应用的全部进程，未保存的内容可能丢失。"
                : "仅结束该进程，未保存的内容可能丢失。系统可能重新启动它。";
        AlertDialog dialog = new AlertDialog.Builder(context, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(app ? "停止应用？" : "结束进程？")
                .setMessage(row.name + "\n" + target + "\n\n" + notice)
                .setNegativeButton("取消", null)
                .setPositiveButton(app ? "停止应用" : "结束进程", (d, which) -> confirm(row, app))
                .create();
        if (dialog.getWindow() == null) return;
        dialog.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        dialog.setOnDismissListener(d -> { if (confirmation == dialog) confirmation = null; });
        try {
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
            confirmation = dialog;
        } catch (RuntimeException unavailable) {
            notifyUser("无法显示确认窗口，未执行关闭");
        }
    }

    private void confirm(PanelProcesses.Row row, boolean app) {
        if (closed || busy || !enabled.getAsBoolean()) return;
        int token = generation;
        busy = true;
        worker.execute(() -> {
            String blocked = restriction(row);
            String message = blocked != null ? blocked : (token != generation || closed)
                    ? "操作已取消" : stop(row, app);
            main.post(() -> {
                busy = false;
                if (!closed && generation == token) notifyUser(message);
            });
        });
    }

    // Revalidate UID, argv[0] and Linux start ticks in the same privileged shell immediately
    // before acting. Never interpolate a presentation label or an unvalidated command line.
    static String command(PanelProcesses.Row row, boolean app) {
        if (!row.hasIdentity() || row.uid % 100000 < 10000 || row.uid % 100000 > 19999)
            throw new IllegalArgumentException("Unsafe target");
        String action = app ? "am force-stop --user " + (row.uid / 100000) + " " + row.pkg
                : "kill -TERM " + row.pid;
        return """
                PATH=/system/bin:/system/xbin
                export PATH
                set -f
                [ "$(id -u)" = 0 ] || exit 10
                dir=/proc/@PID@
                same_process() {
                  [ -r "$dir/status" ] || return 1
                  uid=$(sed -n 's/^Uid:[[:space:]]*\\([0-9]*\\).*/\\1/p' "$dir/status")
                  [ "$uid" = '@UID@' ] || return 1
                  name=$(tr '\\000' '\\n' < "$dir/cmdline" | head -n 1)
                  [ "$name" = '@RAW@' ] || return 1
                  IFS= read -r stat < "$dir/stat" || return 1
                  fields=${stat##*) }
                  set -- $fields
                  [ "${20}" = '@START@' ]
                }
                same_process || exit 11
                @ACTION@ || exit 12
                sleep 0.3
                if same_process; then exit 13; fi
                exit 0
                """.replace("@PID@", String.valueOf(row.pid)).replace("@UID@", String.valueOf(row.uid))
                .replace("@RAW@", row.raw).replace("@START@", String.valueOf(row.start)).replace("@ACTION@", action);
    }

    private static String stop(PanelProcesses.Row row, boolean app) {
        java.lang.Process proc = null;
        try {
            proc = new ProcessBuilder("su", "-c", command(row, app)).redirectErrorStream(true).start();
            if (!proc.waitFor(5, TimeUnit.SECONDS)) return "关闭请求超时，请查看列表";
            return switch (proc.exitValue()) {
                case 0 -> app ? "已停止应用" : "进程已结束";
                case 10 -> "Root 授权不可用";
                case 11 -> "进程已退出或身份已改变，未执行关闭";
                case 13 -> "请求已发出，进程仍在运行";
                default -> "关闭失败，请检查 Root 授权";
            };
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "已取消";
        } catch (Exception failed) {
            return "关闭失败，请刷新后重试";
        } finally {
            if (proc != null) proc.destroyForcibly();
        }
    }
}
