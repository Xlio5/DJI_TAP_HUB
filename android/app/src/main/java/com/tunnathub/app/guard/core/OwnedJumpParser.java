package com.tunnathub.app.guard.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public final class OwnedJumpParser {
    private OwnedJumpParser() {
    }

    public static List<String[]> deleteCommands(String binary, String rules) {
        List<String[]> commands = new ArrayList<>();
        if (rules == null || rules.trim().isEmpty()) {
            return commands;
        }
        for (String line : rules.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("-A OUTPUT ")) {
                continue;
            }
            String[] rule = trimmed.split("\\s+");
            if (!targetsOwnedChain(rule)) {
                continue;
            }
            String[] command = new String[rule.length + 1];
            command[0] = binary;
            command[1] = "-D";
            System.arraycopy(rule, 1, command, 2, rule.length - 1);
            commands.add(command);
        }
        return Collections.unmodifiableList(commands);
    }

    public static List<Integer> observedUids(String rules, String chain) {
        List<Integer> uids = new ArrayList<>();
        if (rules == null || rules.trim().isEmpty()) {
            return uids;
        }
        for (String line : rules.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("-A OUTPUT ")) {
                continue;
            }
            String[] rule = trimmed.split("\\s+");
            Integer uid = null;
            boolean target = false;
            for (int index = 0; index + 1 < rule.length; index++) {
                if ("--uid-owner".equals(rule[index])) {
                    try {
                        uid = Integer.valueOf(rule[index + 1]);
                    } catch (NumberFormatException ignored) {
                        uid = null;
                    }
                }
                if ("-j".equals(rule[index]) && chain.equals(rule[index + 1])) {
                    target = true;
                }
            }
            if (target && uid != null) {
                uids.add(uid);
            }
        }
        Collections.sort(uids);
        return Collections.unmodifiableList(uids);
    }

    public static boolean hasAnyJump(String rules, String chain) {
        if (rules == null || rules.trim().isEmpty()) {
            return false;
        }
        for (String line : rules.split("\\r?\\n")) {
            String[] rule = line.trim().split("\\s+");
            if (rule.length >= 3 && "-A".equals(rule[0]) && "OUTPUT".equals(rule[1])
                    && targetsChain(rule, chain)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasNonStandardJump(String rules, String chain) {
        if (rules == null || rules.trim().isEmpty()) {
            return false;
        }
        Pattern standard = Pattern.compile("^-A OUTPUT -m owner --uid-owner [0-9]+ -j "
                + Pattern.quote(chain) + "$");
        for (String line : rules.split("\\r?\\n")) {
            String trimmed = line.trim();
            String[] rule = trimmed.split("\\s+");
            if (rule.length >= 3 && "-A".equals(rule[0]) && "OUTPUT".equals(rule[1])
                    && targetsChain(rule, chain) && !standard.matcher(trimmed).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean targetsOwnedChain(String[] rule) {
        for (int index = 0; index + 1 < rule.length; index++) {
            if ("-j".equals(rule[index]) && isOwnedChain(rule[index + 1])) {
                return true;
            }
        }
        return false;
    }

    private static boolean targetsChain(String[] rule, String chain) {
        for (int index = 0; index + 1 < rule.length; index++) {
            if ("-j".equals(rule[index]) && chain.equals(rule[index + 1])) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOwnedChain(String value) {
        return FirewallPlan.IPV4_CHAIN.equals(value)
                || FirewallPlan.IPV6_CHAIN.equals(value)
                || FirewallPlan.LEGACY_IPV4_CHAIN.equals(value)
                || FirewallPlan.LEGACY_IPV6_CHAIN.equals(value);
    }
}


