package com.tunnathub.app.guard.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

public final class FirewallPlan {
    public static final String IPV4_CHAIN = "RCGUARD_DJI4";
    public static final String IPV6_CHAIN = "RCGUARD_DJI6";
    public static final String LEGACY_IPV4_CHAIN = "RCGUARD_OUT";
    public static final String LEGACY_IPV6_CHAIN = "RCGUARD6_OUT";

    private static final String IPTABLES = "/system/bin/iptables";
    private static final String IP6TABLES = "/system/bin/ip6tables";

    private static final String[] IPV4_LOCAL_RANGES = {
            "127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
            "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32"
    };

    private static final String[] IPV6_LOCAL_RANGES = {
            "::1/128", "fe80::/10", "fc00::/7", "ff00::/8"
    };

    private FirewallPlan() {
    }

    public static List<String[]> installIpv4(Collection<Integer> uids) {
        return installPlan(IPTABLES, IPV4_CHAIN, IPV4_LOCAL_RANGES, uids,
                "icmp-port-unreachable");
    }

    public static List<String[]> installIpv6(Collection<Integer> uids) {
        return installPlan(IP6TABLES, IPV6_CHAIN, IPV6_LOCAL_RANGES, uids,
                "icmp6-port-unreachable");
    }

    public static List<String[]> removeIpv4() {
        return removePlan(IPTABLES, IPV4_CHAIN);
    }

    public static List<String[]> removeIpv6() {
        return removePlan(IP6TABLES, IPV6_CHAIN);
    }

    // Compatibility methods retained until the controller migration is complete.
    public static List<String[]> blockIpv4(int uid) {
        return installIpv4(Collections.singletonList(uid));
    }

    public static List<String[]> blockIpv6(int uid) {
        return installIpv6(Collections.singletonList(uid));
    }

    public static List<String[]> unblockIpv4(int uid) {
        return legacyUnblockPlan(IPTABLES, IPV4_CHAIN, uid);
    }

    public static List<String[]> unblockIpv6(int uid) {
        return legacyUnblockPlan(IP6TABLES, IPV6_CHAIN, uid);
    }

    private static List<String[]> installPlan(String binary, String chain, String[] localRanges,
                                               Collection<Integer> requestedUids,
                                               String rejectWith) {
        TreeSet<Integer> uids = normalizeUids(requestedUids);
        List<String[]> commands = new ArrayList<>();
        commands.add(command(binary, "-N", chain));
        commands.add(command(binary, "-F", chain));
        if (uids.contains(0)) {
            commands.add(command(binary, "-A", chain, "-m", "owner", "--uid-owner", "0",
                    "-p", "udp", "--dport", "53", "-j", "RETURN"));
            commands.add(command(binary, "-A", chain, "-m", "owner", "--uid-owner", "0",
                    "-p", "tcp", "--dport", "53", "-j", "RETURN"));
        }
        for (String range : localRanges) {
            commands.add(command(binary, "-A", chain, "-d", range, "-j", "RETURN"));
        }
        commands.add(command(binary, "-A", chain, "-j", "REJECT", "--reject-with",
                rejectWith));
        for (Integer uid : uids) {
            commands.add(command(binary, "-I", "OUTPUT", "1", "-m", "owner",
                    "--uid-owner", Integer.toString(uid), "-j", chain));
        }
        return Collections.unmodifiableList(commands);
    }

    private static List<String[]> removePlan(String binary, String chain) {
        List<String[]> commands = new ArrayList<>();
        commands.add(command(binary, "-F", chain));
        commands.add(command(binary, "-X", chain));
        return Collections.unmodifiableList(commands);
    }

    private static List<String[]> legacyUnblockPlan(String binary, String chain, int uid) {
        validateUid(uid);
        List<String[]> commands = new ArrayList<>();
        commands.add(command(binary, "-D", "OUTPUT", "-m", "owner", "--uid-owner",
                Integer.toString(uid), "-j", chain));
        commands.addAll(removePlan(binary, chain));
        return Collections.unmodifiableList(commands);
    }

    private static TreeSet<Integer> normalizeUids(Collection<Integer> requestedUids) {
        if (requestedUids == null || requestedUids.isEmpty()) {
            throw new IllegalArgumentException("At least one UID is required");
        }
        TreeSet<Integer> uids = new TreeSet<>();
        for (Integer uid : requestedUids) {
            if (uid == null) {
                throw new IllegalArgumentException("UID must not be null");
            }
            validateUid(uid);
            uids.add(uid);
        }
        return uids;
    }

    private static void validateUid(int uid) {
        if (uid < 0 || uid > 999999) {
            throw new IllegalArgumentException("Invalid application UID: " + uid);
        }
    }

    private static String[] command(String... arguments) {
        return arguments;
    }
}


