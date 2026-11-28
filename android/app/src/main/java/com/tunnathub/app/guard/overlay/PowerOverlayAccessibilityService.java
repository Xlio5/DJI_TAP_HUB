package com.tunnathub.app.guard.overlay;

import com.tunnathub.app.guard.core.PowerTelemetry;
import com.tunnathub.app.guard.core.PowerTelemetryReader;
import com.tunnathub.app.guard.core.SysfsPowerValueSource;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PowerOverlayAccessibilityService extends AccessibilityService {
    private static final long POLL_INTERVAL_MS = 1_000L;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService powerExecutor = Executors.newSingleThreadExecutor();
    private final PowerTelemetryReader powerReader =
            new PowerTelemetryReader(new SysfsPowerValueSource());

    private WindowManager windowManager;
    private TextView powerText;
    private boolean active;

    private final Runnable powerTick = this::readPowerTelemetry;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        active = true;
        if (powerText == null) {
            addPowerOverlay();
        }
        scheduleRead(0L);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // This service only needs accessibility's trusted overlay window type.
    }

    @Override
    public void onInterrupt() {
        // A temporary interruption must not make the telemetry disappear.
    }

    @Override
    public void onDestroy() {
        active = false;
        mainHandler.removeCallbacks(powerTick);
        if (windowManager != null && powerText != null) {
            windowManager.removeView(powerText);
            powerText = null;
        }
        powerExecutor.shutdownNow();
        super.onDestroy();
    }

    private void addPowerOverlay() {
        windowManager = getSystemService(WindowManager.class);
        TextView view = new TextView(this);
        view.setText("--V  --A  --W  --°C");
        view.setTextColor(Color.WHITE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        view.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        view.setSingleLine(true);
        view.setShadowLayer(dp(1f), 0f, 0f, Color.BLACK);
        view.setContentDescription("电压、电流、功率和温度");

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                dp(PowerOverlayPlacement.statusBarHeightDp()),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                PowerOverlayPlacement.windowFlags(),
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = dp(PowerOverlayPlacement.endOffsetDp());
        params.y = 0;
        params.setTitle("RC Guard power telemetry");

        windowManager.addView(view, params);
        powerText = view;
    }

    private void readPowerTelemetry() {
        if (!active) {
            return;
        }
        powerExecutor.execute(() -> {
            PowerTelemetry telemetry = powerReader.read();
            mainHandler.post(() -> {
                if (!active || powerText == null) {
                    return;
                }
                powerText.setText(telemetry.statusBarText());
                scheduleRead(POLL_INTERVAL_MS);
            });
        });
    }

    private void scheduleRead(long delayMs) {
        mainHandler.removeCallbacks(powerTick);
        if (active) {
            mainHandler.postDelayed(powerTick, delayMs);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
