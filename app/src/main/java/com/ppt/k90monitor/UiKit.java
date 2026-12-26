package com.ppt.k90monitor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared controls for the export, settings and voice screens. */
abstract class UiKit extends Activity {
    static final int INK = 0xff15324a, MUTED = 0xff476379, TEAL = 0xff096a68, PALE = 0xffe6f2f4;
    int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }

    LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(Color.WHITE);
        column.setPadding(dp(16), dp(10), dp(16), dp(12));
        return column;
    }

    LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    TextView text(LinearLayout parent, String value, int size) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(size >= 16 ? INK : MUTED);
        if (size >= 16) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(2), dp(size >= 16 ? 10 : 4), dp(2), dp(4));
        parent.addView(t, new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    Button action(LinearLayout parent, String title, boolean primary, View.OnClickListener click) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(14);
        b.setTextColor(primary ? Color.WHITE : INK);
        b.setBackgroundTintList(ColorStateList.valueOf(primary ? TEAL : PALE));
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        b.setMinHeight(dp(48));
        b.setMinimumWidth(0);
        b.setOnClickListener(click);
        parent.addView(b, parent.getOrientation() == LinearLayout.HORIZONTAL
                ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2));
        return b;
    }

    EditText input(LinearLayout parent, String hint, String value) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setTextColor(INK);
        e.setHintTextColor(0xff708599);
        e.setText(value);
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        parent.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
    }
}
