package com.rjq.foldpad;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.Log;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileDescriptor;
import java.io.PrintWriter;

/** An offline target for verifying input through the normal overlay entry point. */
public class GestureTestActivity extends Activity {
    private TextView counters;
    private TestSurface surface;
    private int clicks, doubleClicks, swipes, cancels, page = 1, source, moves;
    private float lastX, lastY;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(0xFFF3F5F9);
        getWindow().setNavigationBarColor(0xFFF3F5F9);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        if (state != null) {
            clicks = state.getInt("clicks");
            doubleClicks = state.getInt("doubleClicks");
            swipes = state.getInt("swipes");
            page = state.getInt("page", 1);
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setFocusableInTouchMode(true);
        layout.setPadding(dp(24), dp(16), dp(24), dp(20));
        layout.setBackgroundColor(0xFFF3F5F9);
        Button back = new Button(this);
        back.setText("返回 FoldPad");
        back.setAllCaps(false);
        back.setOnClickListener(view -> finish());
        layout.addView(back, new LinearLayout.LayoutParams(-2, dp(48)));
        TextView title = new TextView(this);
        title.setText("手势验证");
        title.setTextSize(24);
        title.setTextColor(0xFF18252D);
        layout.addView(title);
        TextView instructions = new TextView(this);
        instructions.setText("把光标移到色块内，轻点、双击，或长按后左右拖动换页。");
        instructions.setTextColor(0xFF69757E);
        instructions.setTextSize(14);
        instructions.setPadding(0, dp(8), 0, dp(16));
        layout.addView(instructions);
        EditText keyboard = new EditText(this);
        keyboard.setHint("点这里验证输入法让位");
        keyboard.setSingleLine(true);
        keyboard.setTextColor(0xFF18252D);
        layout.addView(keyboard, new LinearLayout.LayoutParams(-1, dp(48)));
        surface = new TestSurface();
        layout.addView(surface, new LinearLayout.LayoutParams(-1, 0, 1));
        counters = new TextView(this);
        counters.setTextSize(14);
        counters.setTextColor(0xFF18252D);
        counters.setPadding(0, dp(18), 0, 0);
        layout.addView(counters);
        setContentView(layout);
        layout.requestFocus();
        update();
    }

    private void update() {
        String summary = "页码 " + page + "/5   单击 " + clicks + "   双击 " + doubleClicks
                + "   换页 " + swipes + "   取消 " + cancels;
        counters.setText(summary);
        surface.setContentDescription(summary);
        surface.invalidate();
        Log.i("FoldPadTest", summary + " source=" + source + " position=" + lastX + "," + lastY);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("clicks", clicks);
        state.putInt("doubleClicks", doubleClicks);
        state.putInt("swipes", swipes);
        state.putInt("page", page);
        super.onSaveInstanceState(state);
    }

    @Override public void dump(String prefix, FileDescriptor descriptor, PrintWriter writer, String[] args) {
        super.dump(prefix, descriptor, writer, args);
        writer.println("FoldPadTest page=" + page + " clicks=" + clicks + " doubleClicks=" + doubleClicks
                + " swipes=" + swipes + " cancels=" + cancels + " moves=" + moves + " source=" + source);
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class TestSurface extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] colors = {0xFFDCE7F9, 0xFFD9EEE8, 0xFFF6E3CD, 0xFFE9E0F4, 0xFFF6DBDF};
        private float downX, downY, displacement;
        private boolean held, swiped;
        private final GestureDetector detector;

        TestSurface() {
            super(GestureTestActivity.this);
            detector = new GestureDetector(GestureTestActivity.this, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                    clicks++;
                    performClick();
                    update();
                    return true;
                }
                @Override public boolean onDoubleTap(MotionEvent event) {
                    doubleClicks++;
                    update();
                    return true;
                }
            });
            // A held mouse button should continue to drive the pager past the long-press timeout.
            detector.setIsLongpressEnabled(false);
        }

        @Override public boolean performClick() { super.performClick(); return true; }

        @Override public boolean onTouchEvent(MotionEvent event) {
            source = event.getSource();
            lastX = event.getX();
            lastY = event.getY();
            detector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX;
                    downY = lastY;
                    held = true;
                    swiped = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    moves++;
                    displacement = lastX - downX;
                    if (Math.abs(displacement) > dp(48)
                            && Math.abs(displacement) > Math.abs(lastY - downY)) swiped = true;
                    break;
                case MotionEvent.ACTION_UP:
                    if (swiped) {
                        page = Math.max(1, Math.min(5, page + (displacement < 0 ? 1 : -1)));
                        swipes++;
                    }
                    held = false;
                    displacement = 0;
                    update();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    held = false;
                    displacement = 0;
                    cancels++;
                    update();
                    break;
            }
            invalidate();
            return true;
        }

        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(colors[page - 1]);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), dp(20), dp(20), paint);
            paint.setColor(0xFF30465B);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(56));
            canvas.drawText(page + " / 5", getWidth() / 2f + displacement * 0.15f,
                    getHeight() / 2f, paint);
            paint.setTextSize(dp(14));
            canvas.drawText("左右拖动换页", getWidth() / 2f, getHeight() / 2f + dp(34), paint);
            if (held) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                canvas.drawCircle(lastX, lastY, dp(14), paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }
}
