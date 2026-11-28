package com.tunnathub.app.guard.overlay;

import android.view.WindowManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PowerOverlayPlacementTest {
    @Test
    public void rc701TelemetryUsesFullStatusBarAndClearsSystemIconCluster() {
        assertEquals(48, PowerOverlayPlacement.statusBarHeightDp());
        assertEquals(168, PowerOverlayPlacement.endOffsetDp());
    }

    @Test
    public void overlayNeverTakesFocusOrTouchInput() {
        int flags = PowerOverlayPlacement.windowFlags();
        assertTrue((flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
        assertTrue((flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
        assertTrue((flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
    }
}
