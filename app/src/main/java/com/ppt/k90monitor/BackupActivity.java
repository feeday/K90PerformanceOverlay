package com.ppt.k90monitor;

import android.content.Intent;
import android.provider.Settings;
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
    private static final int SAVE = 90, PICK = 91, PERMISSIONS = 92;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<ApkArchive.App> apps = new ArrayList<>(), filtered = new ArrayList<>();
    private final Set<String> selected = new LinkedHashSet<>();
    private ArrayList<String> pending;
    private Button self, export, clear, refresh, pick, exact, permissions;
    private AppCatalog catalog;
    private TextView coverage;
    private boolean reading;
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
        catalog = new AppCatalog(getPackageManager());
        getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout query = row(root);
        search = input(query, "搜索名称或输入完整包名", "");
        search.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 3));
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        exact = action(query, "查包名", false, v -> selectPackage(search.getText().toString().trim()));
        // Scroll the extra controls with the list to leave room for results in landscape and split screen.
        list = new ListView(this);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        text(header, "APK 导出备份", 20);
        text(header, "仅在本机读取应用列表。单包保存为 APK，分包保存为 APKS，多选导出 ZIP。不含应用数据和密钥。", 13);
        LinearLayout tools = row(header);
        pick = action(tools, "系统选应用", false, v -> pickApp());
        refresh = action(tools, "刷新", false, v -> scan());
        permissions = action(tools, "权限设置", false, v -> {
            try {
                startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())), PERMISSIONS);
            } catch (RuntimeException e) { toast("请在系统应用管理中查看本应用的权限。"); }
        });
        LinearLayout options = row(header);
        self = action(options, "直接导出 K90", false, v -> choose(Collections.singletonList(getPackageName())));
        system = new CheckBox(this);
        system.setText("包含系统应用");
        system.setTextColor(MUTED);
        options.addView(system, new LinearLayout.LayoutParams(0, -2, 1));
        coverage = text(header, "正在读取可见应用…", 13);
        list.addHeaderView(header, null, false);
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
            int index = i - list.getHeaderViewsCount();
            if (index < 0 || index >= filtered.size() || reading || writing) return;
            String pkg = filtered.get(index).pkg;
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
        if (pending == null) scan();
    }

    private void scan() {
        if (reading || writing) return;
        reading = true;
        enableControls(false);
        status.setText("正在读取应用和桌面图标…");
        worker.execute(() -> {
            AppCatalog.Result result = catalog.scan();
            String own = getPackageName();
            ApkArchive.App current = catalog.lookup(own);
            if (current != null) result.entries.put(own, current);
            List<ApkArchive.App> found = result.sorted();
            long others = found.stream().filter(a -> !a.system && !a.pkg.equals(own)).count();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                reading = false;
                apps.clear();
                apps.addAll(found);
                selected.retainAll(result.entries.keySet());
                boolean limited = others == 0 || result.partial;
                coverage.setTextColor(limited ? 0xff9b4c12 : TEAL);
                coverage.setText("可见其他用户应用 " + others + " 个，含系统应用共 " + apps.size() + " 个。"
                        + (limited ? "系统可能限制了「获取应用列表」。请检查权限后刷新，或试试系统选应用、查包名。系统拒绝时仍可能无法读取。"
                                   : "找不到时可用系统选择或检查「获取应用列表」权限。"));
                enableControls(true);
                filter();
            });
        });
    }

    private void pickApp() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_PICK_ACTIVITY)
                    .putExtra(Intent.EXTRA_INTENT, AppCatalog.launcher())
                    .putExtra(Intent.EXTRA_TITLE, "选择要导出的应用"), PICK);
        } catch (RuntimeException unavailable) {
            status.setText("本机没有系统应用选择器，请输入完整包名后点「查包名」。");
        }
    }

    private void selectPackage(String name) {
        if (reading || writing) return;
        if (name == null || name.length() > 255 || !name.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
            status.setText("请填写完整包名，例如 com.ppt.k90monitor");
            return;
        }
        for (ApkArchive.App a : apps) if (a.pkg.equals(name)) { mark(a); return; }
        reading = true;
        enableControls(false);
        status.setText("正在查找 " + name);
        worker.execute(() -> {
            ApkArchive.App found = catalog.lookup(name);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                reading = false;
                enableControls(true);
                if (found == null) {
                    status.setText("未找到此包或系统拒绝访问。请核对包名和「获取应用列表」权限。");
                    return;
                }
                apps.add(0, found);
                mark(found);
            });
        });
    }

    private void mark(ApkArchive.App app) {
        if (app.system) system.setChecked(true);
        selected.add(app.pkg);
        search.setText(app.pkg);
        search.setSelection(app.pkg.length());
        filter();
        list.setSelection(list.getHeaderViewsCount() + filtered.indexOf(app));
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
        for (int i = 0; i < filtered.size(); i++) if (selected.contains(filtered.get(i).pkg)) list.setItemChecked(i + list.getHeaderViewsCount(), true);
        if (!writing && !reading) selection();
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
        AppCatalog.Result visible = null;
        for (String pkg : pkgs) {
            ApkArchive.App item = catalog.lookup(pkg);
            if (item == null) {
                // A permitted launcher result can exist even when direct package lookup is filtered.
                if (visible == null) visible = catalog.scan();
                item = visible.entries.get(pkg);
            }
            if (item == null) throw new IOException();
            for (java.io.File part : item.parts)
                if (!part.canRead() || part.length() <= 0) throw new IOException();
            out.add(item);
        }
        return out;
    }

    private void choose(List<String> pkgs) {
        if (writing || reading || pkgs.isEmpty()) return;
        reading = true;
        enableControls(false);
        status.setText("正在核对安装包与分包权限…");
        worker.execute(() -> {
            List<ApkArchive.App> targets;
            try { targets = resolve(pkgs); }
            catch (Exception denied) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    reading = false;
                    enableControls(true);
                    status.setText("所选安装包不可读。请检查应用列表权限，刷新后重新选择。");
                });
                return;
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                reading = false;
                enableControls(true);
                selection();
                pending = new ArrayList<>(pkgs);
                String type = ApkArchive.singleApk(targets) ? "application/vnd.android.package-archive"
                        : targets.size() == 1 ? "application/octet-stream" : "application/zip";
                try {
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(type).putExtra(Intent.EXTRA_TITLE, ApkArchive.fileName(targets)), SAVE);
                } catch (RuntimeException e) {
                    pending = null;
                    status.setText("无法打开系统文件保存窗口。");
                }
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (pending != null) out.putStringArrayList("pending", pending);
    }

    private void enableControls(boolean enabled) {
        for (View v : new View[]{self, list, system, search, exact, refresh, pick, permissions}) v.setEnabled(enabled);
        export.setEnabled(enabled && !selected.isEmpty());
        clear.setEnabled(enabled || writing);
    }

    private void busy(boolean active) {
        writing = active;
        enableControls(!active);
        clear.setText(active ? "取消导出" : "清空选择");
        progress.setProgress(0);
        progress.setVisibility(active ? View.VISIBLE : View.GONE);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == PERMISSIONS) { scan(); return; }
        if (code == PICK) {
            if (result == RESULT_OK && data != null && data.getComponent() != null)
                selectPackage(data.getComponent().getPackageName());
            return;
        }
        if (code != SAVE || pending == null) return;
        List<String> pkgs = pending;
        pending = null;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (apps.isEmpty()) scan();
            return;
        }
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
            if (apps.isEmpty()) scan();
            status.setText(done);
        });
    }

    @Override protected void onDestroy() {
        cancel = true;
        worker.shutdownNow();
        super.onDestroy();
    }
}
