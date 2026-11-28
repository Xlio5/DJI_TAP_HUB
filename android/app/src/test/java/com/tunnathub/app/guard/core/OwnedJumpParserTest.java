package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public final class OwnedJumpParserTest {
    @Test
    public void convertsOnlyOwnedOutputJumpsToDeletes() {
        String rules = "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD_OUT\n"
                + "-A OUTPUT -m owner --uid-owner 0 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -j fw_OUTPUT\n";

        List<String[]> deletes = OwnedJumpParser.deleteCommands(
                "/system/bin/iptables", rules);
        String joined = join(deletes);

        assertEquals(2, deletes.size());
        assertTrue(joined.contains("-D OUTPUT"));
        assertTrue(joined.contains("RCGUARD_OUT"));
        assertTrue(joined.contains("RCGUARD_DJI4"));
        assertFalse(joined.contains("fw_OUTPUT"));
    }

    @Test
    public void ignoresOwnedChainReferencesOutsideOutput() {
        List<String[]> deletes = OwnedJumpParser.deleteCommands(
                "/system/bin/iptables",
                "-A FORWARD -j RCGUARD_DJI4\n-A INPUT -j RCGUARD_OUT\n");
        assertTrue(deletes.isEmpty());
    }

    @Test
    public void reportsDuplicateAndStaleUidsWithoutCollapsingThem() {
        String rules = "-A OUTPUT -m owner --uid-owner 1000 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD_DJI4\n";

        assertEquals(java.util.Arrays.asList(1000, 10110, 10110),
                OwnedJumpParser.observedUids(rules, FirewallPlan.IPV4_CHAIN));
    }

    @Test
    public void flagsUnconditionalRangeAndExtraMatchJumpsAsNonStandard() {
        String rules = "-A OUTPUT -j RCGUARD_DJI4\n"
                + "-A OUTPUT -m owner --uid-owner 1000-1010 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -m owner --uid-owner 10110 -p tcp -j RCGUARD_DJI4\n";

        assertTrue(OwnedJumpParser.hasNonStandardJump(rules, FirewallPlan.IPV4_CHAIN));
    }

    private static String join(List<String[]> commands) {
        StringBuilder result = new StringBuilder();
        for (String[] command : commands) {
            result.append(String.join(" ", command)).append('\n');
        }
        return result.toString();
    }
}


