package com.tunnathub.app.guard.overlay;

import android.view.WindowManager;

final class PowerOverlayPlacement {
    private static final int RC701_STATUS_BAR_HEIGHT_DP = 48;
    private static final int RC701_SYSTEM_ICON_CLUSTER_WIDTH_DP = 168;

    private PowerOverlayPlacement() {
    }

    static int statusBarHeightDp() {
        return RC701_STATUS_BAR_HEIGHT_DP;
    }

    static int endOffsetDp() {
        return RC701_SYSTEM_ICON_CLUSTER_WIDTH_DP;
    }

    static int windowFlags() {
        return WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
    }
}
