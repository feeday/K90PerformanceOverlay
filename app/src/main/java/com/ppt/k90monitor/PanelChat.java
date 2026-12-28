package com.ppt.k90monitor;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.util.function.Consumer;

/** The only chat controls. They live inside the monitor's own window. */
final class PanelChat extends LinearLayout implements VoiceSession.Listener {
    interface SessionFactory {
        VoiceSession create(VoiceSession.Listener listener) throws Exception;
    }

    private static final int MINT = 0xff54e2bc, MUTED = 0xff9bb1c8;
    private final EditText input;
    private final ActionButton send;
    private final Consumer<Boolean> changeFocus;
    private final SessionFactory factory;
    private VoiceSession session;
    private VoiceSession.State state = VoiceSession.State.IDLE;
    private String pending = "";
    private boolean editing, imeSeen, compact;
    private int rowWidth;

    PanelChat(Context context, Consumer<Boolean> changeFocus) {
        this(context, changeFocus, listener -> {
            if (!VoiceStore.configured(context)) throw new IllegalArgumentException("请先在首页「语音与 API 设置」保存对话密钥。");
            VoiceProfile profile = VoiceStore.load(context);
            profile.validate();
            return new VoiceSession(context, profile, listener, VoiceApi.HTTP, VoiceStore.memory(context, profile));
        });
    }

    PanelChat(Context context, Consumer<Boolean> changeFocus, SessionFactory factory) {
        super(context);
        this.changeFocus = changeFocus;
        this.factory = factory;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setVisibility(GONE);
        setPadding(dp(7), dp(2), dp(7), dp(3));
        input = new EditText(context) {
            @Override public void onWindowFocusChanged(boolean focused) {
                super.onWindowFocusChanged(focused);
                if (focused && editing) post(PanelChat.this::showKeyboard);
            }
            @Override public boolean onKeyPreIme(int key, KeyEvent event) {
                if (key == KeyEvent.KEYCODE_BACK && editing) {
                    if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) finishEditing();
                    return true;
                }
                return super.onKeyPreIme(key, event);
            }
        };
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setSaveEnabled(false);
        input.setFocusable(false);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        input.setTextColor(0xfff3f7fc);
        input.setHintTextColor(MUTED);
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setPadding(dp(8), 0, dp(7), 0);
        input.setMinHeight(0);
        input.setMinimumHeight(0);
        input.setMinWidth(0);
        input.setMinimumWidth(0);
        input.setBackground(field(false));
        input.setOnClickListener(v -> beginEditing());
        input.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE
                    || key != null && key.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                if (key == null || key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) submit();
                return true;
            }
            return false;
        });
        addView(input, new LayoutParams(0, dp(34), 1));

        send = new ActionButton(context);
        send.setAllCaps(false);
        send.setGravity(Gravity.CENTER);
        send.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        send.setTypeface(Typeface.DEFAULT_BOLD);
        // A horizontally scrolling TextView can keep its old scroll offset when
        // its centered label becomes an icon. Keep the action in local coordinates.
        send.setMaxLines(1);
        send.setHorizontallyScrolling(false);
        send.setIncludeFontPadding(false);
        send.setPadding(0, 0, 0, 0);
        send.setMinimumWidth(0);
        send.setMinWidth(0);
        send.setMinHeight(0);
        send.setMinimumHeight(0);
        send.setStateListAnimator(null);
        send.setBackgroundTintList(null);
        send.setOnClickListener(v -> {
            if (busy() && input.length() == 0) {
                finishEditing();
                session.stop();
            } else if (compact && input.length() == 0) {
                beginEditing();
            } else submit();
        });
        LayoutParams button = new LayoutParams(dp(62), dp(34));
        button.setMarginStart(dp(5));
        addView(send, button);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (busy() && (count == s.length() || s.length() == 0)) updateAction();
            }
            @Override public void afterTextChanged(Editable e) {}
        });
        status(VoiceSession.State.IDLE, "");
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    // Both modes use the same input, preserving the draft and the active turn on fold.
    void fit(boolean folded, int width) {
        // Size the control by the measured window, including small landscape screens.
        boolean slim = folded || width < dp(200);
        if (compact == slim && rowWidth == width) return;
        compact = slim;
        rowWidth = width;
        int height = compact ? Math.max(dp(20), Math.min(dp(24), Math.round(width * .11f)))
                : Math.min(dp(34), Math.round(width * .135f));
        input.setIncludeFontPadding(false);
        input.setTextSize(TypedValue.COMPLEX_UNIT_PX, compact
                ? Math.max(dp(9), Math.min(dp(11), height * .48f)) : Math.min(dp(12), height * .4f));
        input.getLayoutParams().height = height;
        LayoutParams action = (LayoutParams) send.getLayoutParams();
        action.width = compact ? Math.min(width / 3, height + dp(6)) : Math.min(dp(62), Math.round(width * .27f));
        send.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(dp(11), action.width / 5f));
        action.height = height;
        action.setMarginStart(compact ? 0 : dp(5));
        action.resolveLayoutDirection(getLayoutDirection());
        send.setLayoutParams(action);
        styleField();
        updateAction();
        requestLayout();
    }

    private void styleField() {
        if (compact) {
            // A single pill spans the four dials. The microphone sits inside its right end.
            int edge = Math.round(rowWidth * (float) PanelView.EDGE / PanelView.WIDTH);
            GradientDrawable pill = field(editing);
            pill.setCornerRadius(input.getLayoutParams().height / 2f);
            setBackground(new InsetDrawable(pill, edge, 0, edge, dp(5)));
            setPadding(edge, 0, edge, dp(5));
            input.setBackground(null);
            input.setPadding(dp(9), 0, dp(1), 0);
        } else {
            setBackground(null);
            int edge = Math.round(rowWidth * (float) PanelView.EDGE / PanelView.WIDTH);
            setPadding(edge, dp(1), edge, dp(3));
            input.setBackground(field(editing));
            input.setPadding(dp(8), 0, dp(7), 0);
        }
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Use the outer padding for taps without increasing the visible size of the icon.
        if (compact) {
            Rect target = getLayoutDirection() == LAYOUT_DIRECTION_RTL
                    ? new Rect(0, 0, input.getLeft(), getHeight())
                    : new Rect(input.getRight(), 0, getWidth(), getHeight());
            setTouchDelegate(new TouchDelegate(target, send));
        } else setTouchDelegate(null);
    }

    private GradientDrawable rounded(int color) {
        GradientDrawable box = new GradientDrawable();
        box.setColor(color);
        box.setCornerRadius(dp(8));
        return box;
    }

    private GradientDrawable field(boolean active) {
        GradientDrawable box = rounded(0xff1c2b3d);
        box.setStroke(Math.max(1, dp(1)), active ? MINT : 0xff374c63);
        return box;
    }

    private void beginEditing() {
        if (!editing) {
            editing = true;
            styleField();
            input.setFocusableInTouchMode(true);
            changeFocus.accept(true);
            input.requestFocus();
            input.setSelection(input.length());
        }
        input.post(this::showKeyboard);
    }

    private void showKeyboard() {
        if (!editing || !input.hasWindowFocus() || !input.hasFocus()) return;
        InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
        if (ime != null) ime.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30 && editing) {
            boolean visible = insets.isVisible(WindowInsets.Type.ime());
            if (!visible && imeSeen) post(() -> { if (editing && !imeSeen) finishEditing(); });
            imeSeen = visible;
        }
        return super.onApplyWindowInsets(insets);
    }

    boolean editing() { return editing; }

    void finishEditing() {
        if (!editing) return;
        editing = imeSeen = false;
        InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
        if (ime != null && input.getWindowToken() != null)
            ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
        input.setFocusable(false);
        styleField();
        changeFocus.accept(false);
    }

    private void submit() {
        String question = input.getText().toString().trim();
        if (!VoiceInput.valid(question)) {
            if (!busy()) notice("请输入有效问题，最多 5000 字。");
            return;
        }
        finishEditing();
        if (session == null) {
            try { session = factory.create(this); }
            catch (IllegalArgumentException e) { notice(e.getMessage()); return; }
            catch (Exception e) { notice("无法读取语音配置，请在首页检查设置。"); return; }
        }
        pending = question;
        input.setText("");
        session.send(question);
    }

    private boolean busy() { return state == VoiceSession.State.WAITING || state == VoiceSession.State.SPEAKING; }

    private void updateAction() {
        boolean stop = busy() && input.length() == 0;
        String title = !stop ? "语音发送" : pending.isEmpty() ? "停止朗读" : "取消请求";
        send.setText(compact ? "" : title);
        send.setContentDescription(compact ? title : null);
        send.setTextColor(stop ? 0xffffcd86 : compact ? MINT : 0xff0c2930);
        send.iconOnly = compact;
        send.stop = stop;
        if (compact) {
            send.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3554e2bc), null, rounded(0xffffffff)));
        } else send.setBackground(rounded(stop ? 0xff483728 : MINT));
        send.invalidate();
    }

    /** Draw a small, font-independent mic inside the field. Keep its touch area wider than the glyph. */
    private static final class ActionButton extends Button {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean iconOnly, stop;

        ActionButton(Context context) {
            super(context);
            setWillNotDraw(false);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(1.7f);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!iconOnly) { super.onDraw(canvas); return; }
            float unit = getHeight() / 24f;
            canvas.save();
            canvas.translate((getWidth() - getHeight()) / 2f, 0);
            canvas.scale(unit, unit);
            // A solid disc stays visible on ROMs which tint or dim an empty text button.
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(stop ? 0xffffcd86 : MINT);
            canvas.drawCircle(12, 12, 10.1f, paint);
            paint.setColor(0xff0c2930);
            if (stop) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(7, 7, 17, 17, 2, 2, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRoundRect(9.5f, 5, 14.5f, 13.5f, 2.5f, 2.5f, paint);
                canvas.drawArc(6.5f, 5.5f, 17.5f, 16.5f, 0, 180, false, paint);
                canvas.drawLine(12, 16.5f, 12, 19, paint);
            }
            canvas.restore();
        }
    }

    @Override public void answer(String text) { pending = ""; }

    @Override public void status(VoiceSession.State next, String message) {
        state = next;
        if (!busy() && !pending.isEmpty()) {
            if (input.length() == 0) input.setText(pending);
            pending = "";
        }
        if (next == VoiceSession.State.ERROR) notice(message);
        input.setHint(busy() ? (next == VoiceSession.State.SPEAKING ? "正在朗读…" : message) : "输入问题");
        updateAction();
    }

    @Override public void memoryWarning() { notice("本次回答未能保存，仍会继续朗读。"); }

    private void notice(String message) { Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show(); }

    void hideInput() {
        String draft = input.length() == 0 ? pending : input.getText().toString();
        reset();
        input.setText(draft);
        setVisibility(GONE);
    }

    void reset() {
        finishEditing();
        if (session != null) session.close();
        session = null;
        pending = "";
        input.setText("");
        status(VoiceSession.State.IDLE, "");
    }
}
