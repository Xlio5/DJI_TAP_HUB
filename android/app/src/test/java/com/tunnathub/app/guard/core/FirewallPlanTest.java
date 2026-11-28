package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class FirewallPlanTest {
    @Test
    public void installPlanAddsEveryUidExactlyOnce() {
        String plan = stringify(FirewallPlan.installIpv4(
                Arrays.asList(10110, 0, 1000, 10110)));

        assertEquals(1, occurrences(plan, "--uid-owner 0 -j RCGUARD_DJI4"));
        assertEquals(1, occurrences(plan, "--uid-owner 1000 -j RCGUARD_DJI4"));
        assertEquals(1, occurrences(plan, "--uid-owner 10110 -j RCGUARD_DJI4"));
    }

    @Test
    public void rootDnsExceptionPrecedesPublicReject() {
        String plan = stringify(FirewallPlan.installIpv4(Arrays.asList(0, 1000)));

        assertTrue(plan.indexOf("--uid-owner 0 -p udp --dport 53 -j RETURN")
                < plan.indexOf("-j REJECT"));
        assertTrue(plan.contains("--uid-owner 0 -p tcp --dport 53 -j RETURN"));
    }

    @Test
    public void ipv4PlanPreservesEveryLocalRange() {
        String plan = stringify(FirewallPlan.installIpv4(Arrays.asList(0, 1000)));
        for (String range : new String[]{
                "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12",
                "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4",
                "255.255.255.255/32"}) {
            assertTrue(plan.contains(range));
        }
    }

    @Test
    public void ipv6PlanPreservesLocalRangesAndRejectsPublic() {
        String plan = stringify(FirewallPlan.installIpv6(Arrays.asList(0, 1000)));
        for (String range : new String[]{"::1/128", "fe80::/10", "fc00::/7", "ff00::/8"}) {
            assertTrue(plan.contains(range));
        }
        assertTrue(plan.contains("REJECT"));
        assertTrue(plan.contains("RCGUARD_DJI6"));
    }

    @Test
    public void removePlansReferenceOnlyOwnedChains() {
        String plan = stringify(FirewallPlan.removeIpv4())
                + stringify(FirewallPlan.removeIpv6());
        assertTrue(plan.contains("RCGUARD_DJI4"));
        assertTrue(plan.contains("RCGUARD_DJI6"));
        assertFalse(plan.contains("fw_OUTPUT"));
        assertFalse(plan.contains("oem_out"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNegativeUid() {
        FirewallPlan.installIpv4(Collections.singletonList(-1));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsEmptyUidSet() {
        FirewallPlan.installIpv4(Collections.emptyList());
    }

    private static String stringify(List<String[]> commands) {
        StringBuilder text = new StringBuilder();
        for (String[] command : commands) {
            text.append(String.join(" ", command)).append('\n');
        }
        return text.toString();
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }
}


