package com.ppt.k90monitor;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** View or move just this account's completed turns. File access is through the system picker. */
public final class ChatHistoryActivity extends UiKit {
    private static final int IMPORT = 41, EXPORT = 42;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ChatHistory history = new ChatHistory();
    private VoiceStore.Memory memory;
    private TextView summary;
    private Button backup, restore, clear;
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (prefs, key) -> {
        if (key == null || VoiceStore.REVISION.equals(key) || key.startsWith("chat.") && key.endsWith("data"))
            refresh();
    };

    private final BaseAdapter entries = new BaseAdapter() {
        @Override public int getCount() { return history.size(); }
        @Override public ChatHistory.Turn getItem(int position) { return history.get(getCount() - 1 - position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View convert, ViewGroup parent) {
            LinearLayout item = (LinearLayout) convert;
            if (item == null) {
                item = new LinearLayout(ChatHistoryActivity.this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(4), dp(8), dp(4), dp(10));
                TextView question = text(item, "", 16);
                question.setTextColor(TEAL);
                question.setTextIsSelectable(true);
                TextView answer = text(item, "", 15);
                answer.setTextColor(INK);
                answer.setTextIsSelectable(true);
                answer.setLineSpacing(dp(2), 1.05f);
            }
            ChatHistory.Turn turn = getItem(position);
            ((TextView) item.getChildAt(0)).setText(turn.question);
            ((TextView) item.getChildAt(1)).setText(turn.answer);
            return item;
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = column();
        text(root, "对话记录", 22);
        summary = text(root, "正在读取…", 14);
        text(root, "当前对话服务和密钥下最多保留 100 轮，共 12 万字符。追问最多使用最近 8 轮，共 2.4 万字符。", 13);
        ListView list = new ListView(this);
        list.setAdapter(entries);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        text(root, "导出的 JSON 是明文，包含问题和回答。请妥善保管，只导入可信文件。", 13);
        LinearLayout controls = row(root);
        restore = action(controls, "导入", false, v -> pick(IMPORT));
        backup = action(controls, "导出", true, v -> pick(EXPORT));
        clear = action(controls, "清空", false, v -> confirm(new ChatHistory()));
        clear.setTextColor(0xffa3372e);
        show(null, history, "正在读取…");
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        VoiceStore.prefs(this).registerOnSharedPreferenceChangeListener(changed);
        refresh();
    }

    @Override protected void onStop() {
        VoiceStore.prefs(this).unregisterOnSharedPreferenceChangeListener(changed);
        super.onStop();
    }

    private void refresh() {
        if (isFinishing() || isDestroyed()) return;
        io.execute(() -> {
            if (!VoiceStore.configured(this)) {
                ui(() -> show(null, new ChatHistory(), "请先在「语音与 API 设置」保存对话配置。"));
                return;
            }
            try {
                VoiceStore.Memory store = VoiceStore.memory(this, VoiceStore.load(this));
                try {
                    ChatHistory chats = store.read();
                    ui(() -> show(store, chats, chats.size() == 0 ? "还没有对话，在融合仪表发送第一条问题吧。"
                            : "已保存 " + chats.size() + " 轮，最新对话在上方"));
                } catch (Exception e) {
                    ui(() -> show(store, new ChatHistory(), "记录读取失败，可以导入备份或清空。"));
                }
            } catch (Exception e) {
                ui(() -> show(null, new ChatHistory(), "请在「语音与 API 设置」检查配置。"));
            }
        });
    }

    private void show(VoiceStore.Memory store, ChatHistory chats, String message) {
        memory = store;
        history = chats;
        entries.notifyDataSetChanged();
        summary.setText(message);
        restore.setEnabled(store != null);
        backup.setEnabled(store != null && chats.size() > 0);
        clear.setEnabled(store != null);
    }

    private void pick(int operation) {
        Intent file = new Intent(operation == IMPORT ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(operation == IMPORT ? "*/*" : "application/json");
        if (operation == EXPORT) file.putExtra(Intent.EXTRA_TITLE, "K90-chat.json");
        try { startActivityForResult(file, operation); }
        catch (RuntimeException e) { toast("系统文件选择器不可用。"); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if ((code != IMPORT && code != EXPORT) || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) { toast("请选择有效的文件。"); return; }
        io.execute(() -> {
            try {
                if (code == EXPORT) {
                    ChatHistory chats = VoiceStore.memory(this, VoiceStore.load(this)).read();
                    if (chats.size() == 0) { ui(() -> toast("没有可导出的记录。")); return; }
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                        out.write(chats.encode().getBytes(StandardCharsets.UTF_8));
                    }
                    ui(() -> toast("已导出 " + chats.size() + " 轮对话。"));
                } else {
                    ChatHistory chats;
                    try (InputStream in = getContentResolver().openInputStream(uri)) { chats = ChatHistory.readFile(in); }
                    if (chats.size() == 0) { ui(() -> toast("备份为空，原记录已保留。")); return; }
                    ui(() -> confirm(chats));
                }
            } catch (Exception e) {
                ui(() -> toast(code == IMPORT ? "无法导入，请选择 1 MB 以内的 K90 对话备份。原记录已保留。" : "导出失败，请检查保存位置。"));
            }
        });
    }

    private void confirm(ChatHistory replacement) {
        VoiceStore.Memory store = memory;
        if (store == null) { toast("请先保存对话配置，再重试。"); return; }
        boolean deleting = replacement.size() == 0;
        new AlertDialog.Builder(this).setTitle(deleting ? "清空当前对话？" : "导入 " + replacement.size() + " 轮？")
                .setMessage(deleting ? "将清除当前账号的对话记录和追问记忆，保留 API 设置。"
                        : "将替换当前账号的记录。下次提问会把近期对话作为上下文发送给当前对话服务。")
                .setNegativeButton("取消", null)
                .setPositiveButton(deleting ? "清空" : "替换", (dialog, which) -> io.execute(() -> {
                    try {
                        store.replace(replacement);
                        ui(() -> toast(deleting ? "已清空对话和记忆。" : "已导入对话记录。"));
                    } catch (Exception e) { ui(() -> toast("保存失败，请检查当前配置后重试。")); }
                })).show();
    }

    private void ui(Runnable action) {
        runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) action.run(); });
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}
