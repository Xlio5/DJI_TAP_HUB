package com.tunnathub.app.guard.core;

import java.util.Collection;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public final class NetworkController implements NetworkControl {
    private static final String IPTABLES = "/system/bin/iptables";
    private static final String IP6TABLES = "/system/bin/ip6tables";
    private static final long ROOT_READY_TIMEOUT_MS = 10_000L;
    private static final long COMMAND_TIMEOUT_MS = 5_000L;
    private static final Object FIREWALL_TRANSACTION_LOCK = new Object();

    private final RootTransport transport;

    public NetworkController(RootTransport transport) {
        this.transport = transport;
    }

    @Override
    public CommandResult setBlocked(Collection<Integer> requestedUids, boolean blocked) {
        synchronized (FIREWALL_TRANSACTION_LOCK) {
            return setBlockedLocked(requestedUids, blocked);
        }
    }

    private CommandResult setBlockedLocked(Collection<Integer> requestedUids, boolean blocked) {
        TreeSet<Integer> uids = normalizeUids(requestedUids);
        CommandResult ready = transport.ensureReady(ROOT_READY_TIMEOUT_MS);
        if (!ready.isSuccess()) {
            return ready;
        }

        CommandResult cleanup = cleanupOwnedRules();
        if (!cleanup.isSuccess()) {
            return cleanup;
        }
        if (!blocked) {
            return verifyUnblocked();
        }

        CommandResult ipv4 = runRequiredPlan(FirewallPlan.installIpv4(uids));
        if (!ipv4.isSuccess()) {
            return rollbackAfterInstallFailure(ipv4);
        }
        CommandResult ipv6 = runRequiredPlan(FirewallPlan.installIpv6(uids));
        if (!ipv6.isSuccess()) {
            return rollbackAfterInstallFailure(ipv6);
        }
        CommandResult verified = readStatusLocked(uids);
        if (!verified.isSuccess()) {
            return rollbackAfterInstallFailure(verified);
        }
        return CommandResult.success("Block all DJI public network",
                "IPv4 and IPv6 rules installed and observed for "
                        + uids.size() + " UIDs: " + uids + "\n" + verified.getOutput());
    }

    private CommandResult verifyUnblocked() {
        CommandResult output4 = transport.run(
                new String[]{IPTABLES, "-S", "OUTPUT"}, COMMAND_TIMEOUT_MS);
        CommandResult output6 = transport.run(
                new String[]{IP6TABLES, "-S", "OUTPUT"}, COMMAND_TIMEOUT_MS);
        if (!output4.isSuccess()) return output4;
        if (!output6.isSuccess()) return output6;
        boolean jumpsRemain = OwnedJumpParser.hasAnyJump(output4.getOutput(), FirewallPlan.IPV4_CHAIN)
                || OwnedJumpParser.hasAnyJump(output4.getOutput(), FirewallPlan.LEGACY_IPV4_CHAIN)
                || OwnedJumpParser.hasAnyJump(output6.getOutput(), FirewallPlan.IPV6_CHAIN)
                || OwnedJumpParser.hasAnyJump(output6.getOutput(), FirewallPlan.LEGACY_IPV6_CHAIN);
        if (jumpsRemain) {
            return CommandResult.failure("Restore DJI public network", 1,
                    "RC Guard OUTPUT jumps remain after cleanup");
        }
        for (String[] chain : new String[][]{
                {IPTABLES, FirewallPlan.IPV4_CHAIN},
                {IPTABLES, FirewallPlan.LEGACY_IPV4_CHAIN},
                {IP6TABLES, FirewallPlan.IPV6_CHAIN},
                {IP6TABLES, FirewallPlan.LEGACY_IPV6_CHAIN}}) {
            CommandResult exists = transport.run(
                    new String[]{chain[0], "-S", chain[1]}, COMMAND_TIMEOUT_MS);
            if (exists.isSuccess() || !isMissingChain(exists)) {
                return CommandResult.failure("Restore DJI public network", 1,
                        "RC Guard chain still exists or cannot be verified: " + chain[1]
                                + "\n" + exists.format());
            }
        }
        return CommandResult.success("Restore DJI public network",
                "RC Guard IPv4 and IPv6 jumps and chains are absent");
    }

    public CommandResult readStatus(Collection<Integer> requestedUids) {
        synchronized (FIREWALL_TRANSACTION_LOCK) {
            return readStatusLocked(requestedUids);
        }
    }

    private CommandResult readStatusLocked(Collection<Integer> requestedUids) {
        TreeSet<Integer> uids = normalizeUids(requestedUids);
        CommandResult ready = transport.ensureReady(ROOT_READY_TIMEOUT_MS);
        if (!ready.isSuccess()) {
            return ready;
        }
        CommandResult output4 = transport.run(
                new String[]{IPTABLES, "-S", "OUTPUT"}, COMMAND_TIMEOUT_MS);
        CommandResult output6 = transport.run(
                new String[]{IP6TABLES, "-S", "OUTPUT"}, COMMAND_TIMEOUT_MS);
        if (!output4.isSuccess()) {
            return output4;
        }
        if (!output6.isSuccess()) {
            return output6;
        }
        List<Integer> expected = new ArrayList<>(uids);
        List<Integer> observed4 = OwnedJumpParser.observedUids(
                output4.getOutput(), FirewallPlan.IPV4_CHAIN);
        List<Integer> observed6 = OwnedJumpParser.observedUids(
                output6.getOutput(), FirewallPlan.IPV6_CHAIN);
        boolean legacy = OwnedJumpParser.hasAnyJump(
                output4.getOutput(), FirewallPlan.LEGACY_IPV4_CHAIN)
                || OwnedJumpParser.hasAnyJump(
                output6.getOutput(), FirewallPlan.LEGACY_IPV6_CHAIN);
        boolean nonStandard = OwnedJumpParser.hasNonStandardJump(
                output4.getOutput(), FirewallPlan.IPV4_CHAIN)
                || OwnedJumpParser.hasNonStandardJump(
                output6.getOutput(), FirewallPlan.IPV6_CHAIN);
        if (!expected.equals(observed4) || !expected.equals(observed6)
                || legacy || nonStandard) {
            return CommandResult.failure("DJI public network rules differ from expected", 1,
                    "expected=" + expected + ", IPv4=" + observed4
                            + ", IPv6=" + observed6 + ", legacy=" + legacy
                            + ", nonStandard=" + nonStandard);
        }
        CommandResult counters4 = listChain(IPTABLES, FirewallPlan.IPV4_CHAIN);
        CommandResult counters6 = listChain(IP6TABLES, FirewallPlan.IPV6_CHAIN);
        if (!counters4.isSuccess()) {
            return counters4;
        }
        if (!counters6.isSuccess()) {
            return counters6;
        }
        return CommandResult.success("DJI public network blocked for " + uids.size() + " UIDs",
                "uids=" + uids + "\n" + counters4.getOutput() + "\n" + counters6.getOutput());
    }

    private CommandResult cleanupOwnedRules() {
        CommandResult ipv4 = cleanupFamily(IPTABLES,
                new String[]{FirewallPlan.IPV4_CHAIN, FirewallPlan.LEGACY_IPV4_CHAIN});
        if (!ipv4.isSuccess()) {
            return ipv4;
        }
        return cleanupFamily(IP6TABLES,
                new String[]{FirewallPlan.IPV6_CHAIN, FirewallPlan.LEGACY_IPV6_CHAIN});
    }

    private CommandResult cleanupFamily(String binary, String[] chains) {
        CommandResult rules = transport.run(
                new String[]{binary, "-S", "OUTPUT"}, COMMAND_TIMEOUT_MS);
        if (!rules.isSuccess()) {
            return rules;
        }
        for (String[] delete : OwnedJumpParser.deleteCommands(binary, rules.getOutput())) {
            CommandResult deleted = transport.run(delete, COMMAND_TIMEOUT_MS);
            if (!deleted.isSuccess()) {
                return deleted;
            }
        }
        for (String chain : chains) {
            CommandResult exists = transport.run(
                    new String[]{binary, "-S", chain}, COMMAND_TIMEOUT_MS);
            if (!exists.isSuccess()) {
                if (isMissingChain(exists)) {
                    continue;
                }
                return exists;
            }
            CommandResult flush = transport.run(
                    new String[]{binary, "-F", chain}, COMMAND_TIMEOUT_MS);
            if (!flush.isSuccess()) {
                return flush;
            }
            CommandResult delete = transport.run(
                    new String[]{binary, "-X", chain}, COMMAND_TIMEOUT_MS);
            if (!delete.isSuccess()) {
                return delete;
            }
        }
        return CommandResult.success("Clean RC Guard firewall family", binary);
    }

    private CommandResult rollbackAfterInstallFailure(CommandResult installFailure) {
        CommandResult rollback = cleanupOwnedRules();
        if (rollback.isSuccess()) {
            return installFailure;
        }
        return CommandResult.failure(installFailure.getDescription(), installFailure.getExitCode(),
                installFailure.getOutput() + "\nRollback failed:\n" + rollback.format());
    }

    private static boolean isMissingChain(CommandResult result) {
        String output = result.getOutput().toLowerCase(java.util.Locale.US);
        return result.getExitCode() == 1
                && (output.contains("no chain/target/match by that name")
                || output.contains("chain does not exist"));
    }

    private CommandResult runRequiredPlan(List<String[]> commands) {
        for (String[] command : commands) {
            CommandResult result = transport.run(command, COMMAND_TIMEOUT_MS);
            if (!result.isSuccess()) {
                return result;
            }
        }
        return CommandResult.success("Install firewall family", "ok");
    }

    private CommandResult listChain(String binary, String chain) {
        return transport.run(new String[]{binary, "-L", chain, "-n", "-v", "-x"},
                COMMAND_TIMEOUT_MS);
    }

    private static TreeSet<Integer> normalizeUids(Collection<Integer> requestedUids) {
        if (requestedUids == null || requestedUids.isEmpty()) {
            throw new IllegalArgumentException("At least one UID is required");
        }
        TreeSet<Integer> uids = new TreeSet<>();
        for (Integer uid : requestedUids) {
            if (uid == null || uid < 0 || uid > 999999) {
                throw new IllegalArgumentException("Invalid UID: " + uid);
            }
            uids.add(uid);
        }
        return uids;
    }
}
