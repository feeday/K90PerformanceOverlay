package com.ppt.k90monitor;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class BackupActivity extends UiKit {
    private static final int SAVE = 90;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<ApkArchive.App> apps = new ArrayList<>(), filtered = new ArrayList<>();
    private final Set<String> selected = new LinkedHashSet<>();
    private ArrayList<String> pending;
    private Button self, export, clear;
    private EditText search;
    private TextView status;
    private ProgressBar progress;
    private CheckBox system;
    private ArrayAdapter<ApkArchive.App> adapter;
    private ListView list;
    private boolean writing;
    private volatile boolean cancel;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) pending = saved.getStringArrayList("pending");
        LinearLayout root = column();
        setContentView(root);
        text(root, "APK 导出备份", 22);
        text(root, "单个应用导出 APK，分包应用导出含全部安装包的 APKS，多选导出 ZIP。仅备份安装文件，不含账号、密钥或应用数据。", 13);
        self = action(root, "直接导出 K90 当前安装包", true, v -> choose(Collections.singletonList(getPackageName())));
        search = input(root, "搜索系统可见的应用或包名", "");
        system = new CheckBox(this);
        system.setText("包含系统应用");
        system.setTextColor(MUTED);
        root.addView(system);
        list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        adapter = new ArrayAdapter<ApkArchive.App>(this, android.R.layout.simple_list_item_multiple_choice, filtered) {
            @Override public View getView(int position, View convert, ViewGroup parent) {
                CheckedTextView v = (CheckedTextView) super.getView(position, convert, parent);
                ApkArchive.App a = getItem(position);
                v.setSingleLine(false);
                v.setMaxLines(3);
                v.setTextSize(14);
                v.setTextColor(INK);
                v.setText(a.name + "  ·  " + a.version + "\n" + a.pkg + "  ·  " + size(a.size)
                        + (a.parts.length > 1 ? "  ·  " + a.parts.length + " 个分包" : ""));
                v.setChecked(selected.contains(a.pkg));
                return v;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            String pkg = filtered.get(i).pkg;
            if (!selected.add(pkg)) selected.remove(pkg);
            selection();
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, -2));
        status = text(root, "正在读取可见应用…", 13);
        LinearLayout actions = row(root);
        clear = action(actions, "清空选择", false, v -> {
            if (writing) { cancel = true; status.setText("正在取消…"); }
            else { selected.clear(); filter(); }
        });
        export = action(actions, "导出所选", true, v -> choose(new ArrayList<>(selected)));
        export.setEnabled(false);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { filter(); }
            public void afterTextChanged(Editable s) {}
        });
        system.setOnCheckedChangeListener((v, value) -> filter());
        worker.execute(() -> {
            List<ApkArchive.App> found = new ArrayList<>();
            try {
                for (PackageInfo p : getPackageManager().getInstalledPackages(0)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (p.applicationInfo == null || p.applicationInfo.sourceDir == null) continue;
                    try { found.add(entry(p)); } catch (RuntimeException ignored) { }
                }
                found.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            } catch (RuntimeException ignored) { }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                apps.addAll(found);
                filter();
            });
        });
    }

    private ApkArchive.App entry(PackageInfo p) {
        ApplicationInfo a = p.applicationInfo;
        return new ApkArchive.App(a.loadLabel(getPackageManager()).toString(), p.packageName,
                p.versionName == null ? String.valueOf(p.versionCode) : p.versionName,
                a.sourceDir, a.splitSourceDirs, (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        filtered.clear();
        for (ApkArchive.App app : apps) {
            if (app.system && !system.isChecked()) continue;
            if ((app.name + " " + app.pkg).toLowerCase(Locale.ROOT).contains(q)) filtered.add(app);
        }
        list.clearChoices();
        adapter.notifyDataSetChanged();
        for (int i = 0; i < filtered.size(); i++) if (selected.contains(filtered.get(i).pkg)) list.setItemChecked(i, true);
        if (!writing) selection();
    }

    private static String size(long bytes) { return String.format(Locale.US, "%.1f MiB", bytes / 1048576d); }

    private void selection() {
        long total = 0;
        for (ApkArchive.App app : apps) if (selected.contains(app.pkg)) total += app.size;
        status.setText("显示 " + filtered.size() + " 个应用，已选 " + selected.size() + " 个，共 " + size(total));
        export.setEnabled(!writing && !selected.isEmpty());
    }

    private List<ApkArchive.App> resolve(List<String> pkgs) throws Exception {
        List<ApkArchive.App> out = new ArrayList<>();
        for (String pkg : pkgs) out.add(entry(getPackageManager().getPackageInfo(pkg, 0)));
        return out;
    }

    private void choose(List<String> pkgs) {
        if (writing || pkgs.isEmpty()) return;
        try {
            pending = new ArrayList<>(pkgs);
            List<ApkArchive.App> targets = resolve(pkgs);
            String type = ApkArchive.singleApk(targets) ? "application/vnd.android.package-archive"
                    : targets.size() == 1 ? "application/octet-stream" : "application/zip";
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(type).putExtra(Intent.EXTRA_TITLE, ApkArchive.fileName(targets)), SAVE);
        } catch (Exception e) {
            pending = null;
            toast("无法读取安装包或打开系统保存窗口，请刷新后重试。");
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (pending != null) out.putStringArrayList("pending", pending);
    }

    private void busy(boolean active) {
        writing = active;
        self.setEnabled(!active);
        list.setEnabled(!active);
        system.setEnabled(!active);
        search.setEnabled(!active);
        export.setEnabled(!active && !selected.isEmpty());
        clear.setText(active ? "取消导出" : "清空选择");
        progress.setProgress(0);
        progress.setVisibility(active ? View.VISIBLE : View.GONE);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != SAVE || pending == null) return;
        List<String> pkgs = pending;
        pending = null;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri destination = data.getData();
        cancel = false;
        busy(true);
        status.setText("正在导出，请保持此页面打开…");
        worker.execute(() -> write(pkgs, destination));
    }

    private void write(List<String> pkgs, Uri destination) {
        String message;
        try {
            List<ApkArchive.App> targets = resolve(pkgs);
            long total = Math.max(1, targets.stream().mapToLong(app -> app.size).sum());
            long[] bytes = {0}, last = {0};
            try (OutputStream out = getContentResolver().openOutputStream(destination, "w")) {
                if (out == null) throw new IOException();
                ApkArchive.write(targets, out, (index, count) -> {
                    if (cancel) throw new InterruptedIOException();
                    bytes[0] += count;
                    long now = SystemClock.elapsedRealtime();
                    if (now - last[0] < 150) return;
                    last[0] = now;
                    int percent = (int) (bytes[0] * 100.0 / total);
                    runOnUiThread(() -> {
                        progress.setProgress(percent);
                        status.setText((index + 1) + "/" + targets.size() + "  " + targets.get(index).name + "  " + percent + "%");
                    });
                });
            }
            message = "已导出 " + targets.size() + " 个应用，共 " + size(bytes[0])
                    + (ApkArchive.singleApk(targets) ? "" : "。分包须用支持分包的安装器一并安装。");
        } catch (Exception e) {
            message = cancel ? "导出已取消" : "导出失败，请检查安装包访问权限和存储空间";
            try {
                if (getContentResolver().delete(destination, null, null) == 0) message += "，请清理未完成的文件";
            } catch (Exception ignored) { message += "，请清理未完成的文件"; }
        }
        String done = message;
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            busy(false);
            status.setText(done);
        });
    }

    @Override protected void onDestroy() {
        cancel = true;
        worker.shutdownNow();
        super.onDestroy();
    }
}
