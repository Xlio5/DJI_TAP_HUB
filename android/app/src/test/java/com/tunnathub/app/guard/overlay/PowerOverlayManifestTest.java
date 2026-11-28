package com.tunnathub.app.guard.overlay;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class PowerOverlayManifestTest {
    @Test
    public void declaresAccessibilityOverlayService() throws Exception {
        String manifest = new String(
                Files.readAllBytes(Paths.get("src/main/AndroidManifest.xml")),
                StandardCharsets.UTF_8);

        assertTrue(manifest.contains(".guard.overlay.PowerOverlayAccessibilityService"));
        assertTrue(manifest.contains("android.permission.BIND_ACCESSIBILITY_SERVICE"));
        assertTrue(manifest.contains("android.accessibilityservice.AccessibilityService"));
        assertTrue(manifest.contains("@xml/power_overlay_accessibility_service"));
    }
}
