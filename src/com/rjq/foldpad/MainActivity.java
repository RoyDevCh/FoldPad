package com.rjq.foldpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {
    private static final int INK = 0xFF18252D, MUTED = 0xFF69757E, BLUE = 0xFF315FDD;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences preferences;
    private TextView serviceStatus, connectionStatus;
    private Button toggle, overlayPermission, inputSetup, keyboardAccessibility;
    private Switch leftHand;
    private boolean resumed;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refresh();
            if (resumed) handler.postDelayed(this, 1000);
        }
    };
    private final Runnable inputChanged = this::refresh;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = PadSettings.preferences(this);
        getWindow().setStatusBarColor(0xFFF3F5F9);
        getWindow().setNavigationBarColor(0xFFF3F5F9);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        buildUi();
        InputBridge.addListener(inputChanged);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFFF3F5F9);
        LinearLayout page = column();
        page.setPadding(dp(24), dp(26), dp(24), dp(30));
        scroll.addView(page);
        TextView title = text("FoldPad", 32, INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        page.addView(title);
        TextView subtitle = text("折叠屏虚拟触控板", 15, MUTED);
        page.addView(subtitle, spaced(4));

        boolean wide = getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout columns = new LinearLayout(this);
        columns.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        columns.setGravity(Gravity.TOP);
        page.addView(columns, spaced(24));
        LinearLayout controls = column();
        LinearLayout settings = card();
        if (wide) {
            LinearLayout.LayoutParams controlLayout = new LinearLayout.LayoutParams(0, -2, 1f);
            controlLayout.rightMargin = dp(18);
            columns.addView(controls, controlLayout);
            columns.addView(settings, new LinearLayout.LayoutParams(0, -2, 1.12f));
        } else {
            columns.addView(controls, new LinearLayout.LayoutParams(-1, -2));
            columns.addView(settings, spaced(18));
        }

        LinearLayout service = card();
        controls.addView(service);
        serviceStatus = text("", 20, INK);
        serviceStatus.setTypeface(Typeface.DEFAULT_BOLD);
        service.addView(serviceStatus);
        connectionStatus = text("", 13, MUTED);
        connectionStatus.setLineSpacing(dp(4), 1f);
        service.addView(connectionStatus, spaced(10));
        toggle = button("", true);
        toggle.setOnClickListener(view -> toggleService());
        service.addView(toggle, spaced(22));
        overlayPermission = button("允许显示悬浮窗", false);
        overlayPermission.setOnClickListener(view -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        service.addView(overlayPermission, spaced(10));
        inputSetup = button("查看输入助手启动方式", false);
        inputSetup.setOnClickListener(view -> showInputSetup());
        service.addView(inputSetup, spaced(10));

        LinearLayout gestures = card();
        controls.addView(gestures, spaced(18));
        gestures.addView(text("手势", 17, INK));
        addGesture(gestures, "滑动", "移动光标，慢速微调、快速跨屏");
        addGesture(gestures, "轻点 / 连点两次", "单击 / 双击光标所在位置");
        addGesture(gestures, "长按后滑动", "按住目标拖动、左右切换图片");
        addGesture(gestures, "从内圈外左右滑", "收至对应屏幕边缘，从细条往内滑可展开");
        TextView direct = text("也可以直接滑动屏幕滚动页面。", 12, MUTED);
        gestures.addView(direct, spaced(20));
        Button test = button("验证点击与换页", false);
        test.setOnClickListener(view -> startActivity(new Intent(this, GestureTestActivity.class)));
        gestures.addView(test, spaced(16));

        settings.addView(text("外观与手感", 18, INK));
        settings.addView(text("调整后立即生效", 12, MUTED), spaced(5));
        leftHand = new Switch(this);
        leftHand.setText("左手操作");
        leftHand.setTextColor(INK);
        leftHand.setTextSize(14);
        leftHand.setChecked(preferences.getBoolean("left", false));
        leftHand.setOnCheckedChangeListener((view, checked) ->
                preferences.edit().putBoolean("left", checked).apply());
        settings.addView(leftHand, spaced(22));
        Switch unfolded = new Switch(this);
        unfolded.setText("仅展开时显示");
        unfolded.setTextSize(14);
        unfolded.setTextColor(INK);
        unfolded.setChecked(preferences.getBoolean("unfoldedOnly", true));
        unfolded.setOnCheckedChangeListener((view, checked) ->
                preferences.edit().putBoolean("unfoldedOnly", checked).apply());
        settings.addView(unfolded, spaced(14));
        Switch keyboard = new Switch(this);
        keyboard.setText("输入时隐藏触控板");
        keyboard.setTextSize(14);
        keyboard.setTextColor(INK);
        keyboard.setChecked(preferences.getBoolean("hideForKeyboard", true));
        keyboard.setOnCheckedChangeListener((view, checked) ->
                preferences.edit().putBoolean("hideForKeyboard", checked).apply());
        settings.addView(keyboard, spaced(14));
        settings.addView(text("自动识别输入法需要开启 FoldPad 光标形状服务。", 12, MUTED), spaced(5));
        keyboardAccessibility = button("打开辅助功能设置", false);
        keyboardAccessibility.setOnClickListener(view ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        settings.addView(keyboardAccessibility, spaced(8));
        slider(settings, "移动速度", "sens", 10, 50, 22, true, "×");
        slider(settings, "圆盘直径", "padSize", 84, 260, 112, false, " dp");
        slider(settings, "圆盘不透明度", "padAlpha", 8, 60, 24, false, "%");
        slider(settings, "底部距离", "padOffset", 0, 500, 166, false, " dp");
        slider(settings, "侧边距离", "padMargin", 0, 160, 42, false, " dp");
        slider(settings, "光标直径", "cursorSize", 12, 36, 18, false, " dp");
        Button reset = button("恢复视频同款预设", false);
        reset.setOnClickListener(view -> {
            PadSettings.reset(preferences);
            buildUi();
            toast("已恢复视频预设");
        });
        settings.addView(reset, spaced(24));
        setContentView(scroll);
        refresh();
    }

    private void slider(LinearLayout parent, String title, String key, int min, int max,
                        int defaultValue, boolean fractional, String suffix) {
        TextView label = text("", 13, INK);
        parent.addView(label, spaced(22));
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        int current = fractional ? Math.round(preferences.getFloat(key, defaultValue / 10f) * 10)
                : preferences.getInt(key, defaultValue);
        bar.setProgress(Math.max(0, Math.min(max - min, current - min)));
        bar.setProgressTintList(ColorStateList.valueOf(BLUE));
        bar.setThumbTintList(ColorStateList.valueOf(BLUE));
        Runnable updateLabel = () -> {
            int value = bar.getProgress() + min;
            String formatted = fractional ? String.format(Locale.ROOT, "%.1f", value / 10f)
                    : String.valueOf(value);
            label.setText(title + "   " + formatted + suffix);
        };
        updateLabel.run();
        bar.setContentDescription(title);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seek, int progress, boolean fromUser) {
                updateLabel.run();
                if (!fromUser) return;
                SharedPreferences.Editor editor = preferences.edit();
                if (fractional) editor.putFloat(key, (progress + min) / 10f);
                else editor.putInt(key, progress + min);
                editor.apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seek) { }
            @Override public void onStopTrackingTouch(SeekBar seek) { }
        });
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(36)));
    }

    private void addGesture(LinearLayout parent, String title, String description) {
        parent.addView(text(title, 14, INK), spaced(20));
        parent.addView(text(description, 12, MUTED), spaced(5));
    }

    private void toggleService() {
        if (PadService.running) {
            stopService(new Intent(this, PadService.class));
        } else {
            if (!Settings.canDrawOverlays(this)) { toast("请先允许显示悬浮窗"); return; }
            if (!InputBridge.ready()) { showInputSetup(); return; }
            try { startForegroundService(new Intent(this, PadService.class)); }
            catch (RuntimeException error) { toast("启动失败，请重新打开 FoldPad 后重试"); }
        }
        handler.postDelayed(this::refresh, 400);
    }

    private void showInputSetup() {
        new AlertDialog.Builder(this).setTitle("启动 FoldPad 输入助手")
                .setMessage("连接已授权 USB 调试的手机，在 FoldPad 项目目录运行 .\\start-input.ps1。"
                        + "\n\n助手连接后即可启动触控板。重启手机后请重新运行启动脚本。")
                .setPositiveButton("知道了", null).show();
    }

    private void refresh() {
        if (serviceStatus == null) return;
        boolean ready = InputBridge.ready();
        boolean overlays = Settings.canDrawOverlays(this);
        serviceStatus.setText(PadService.running ? PadService.state : "触控板已停止");
        serviceStatus.setTextColor(PadService.visible ? BLUE : INK);
        connectionStatus.setText((ready ? "FoldPad 输入助手已连接" : "等待启动输入助手")
                + "\n" + (overlays ? "悬浮窗已授权" : "需要悬浮窗权限"));
        overlayPermission.setVisibility(overlays ? View.GONE : View.VISIBLE);
        inputSetup.setVisibility(ready ? View.GONE : View.VISIBLE);
        keyboardAccessibility.setVisibility(preferences.getBoolean("hideForKeyboard", true)
                && !CursorShapeService.isReady() ? View.VISIBLE : View.GONE);
        toggle.setText(PadService.running ? "停止触控板" : "启动触控板");
        boolean left = preferences.getBoolean("left", false);
        if (leftHand.isChecked() != left) leftHand.setChecked(left);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card() {
        LinearLayout layout = column();
        layout.setPadding(dp(20), dp(22), dp(20), dp(22));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        background.setCornerRadius(dp(20));
        layout.setBackground(background);
        return layout;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setFontFeatureSettings("kern");
        return view;
    }

    private Button button(String value, boolean primary) {
        Button view = new Button(this);
        view.setText(value);
        view.setTextSize(14);
        view.setAllCaps(false);
        view.setMinHeight(dp(48));
        view.setMinimumHeight(dp(48));
        view.setTextColor(primary ? Color.WHITE : BLUE);
        GradientDrawable background = new GradientDrawable();
        background.setColor(primary ? BLUE : 0xFFEDF2FF);
        background.setCornerRadius(dp(12));
        view.setBackground(background);
        view.setPadding(dp(10), dp(10), dp(10), dp(10));
        return view;
    }

    private LinearLayout.LayoutParams spaced(int top) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(top);
        return layout;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        handler.removeCallbacks(poll);
        handler.post(poll);
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(poll);
        super.onPause();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        InputBridge.removeListener(inputChanged);
        super.onDestroy();
    }
}
