package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class NetworkControllerTest {
    private static final TreeSet<Integer> DJI_UIDS =
            new TreeSet<>(Arrays.asList(0, 1000, 10110));

    @Test
    public void readinessFailurePreventsFirewallMutation() {
        FakeRootTransport transport = new FakeRootTransport(false);

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, true);

        assertFalse(result.isSuccess());
        assertTrue(transport.commands.isEmpty());
    }

    @Test
    public void blockInstallsRulesForRootSystemAndDjiApp() {
        FakeRootTransport transport = new FakeRootTransport(true);

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, true);
        String commands = transport.joinedCommands();

        assertTrue(result.isSuccess());
        assertTrue(commands.contains("--uid-owner 0 -j RCGUARD_DJI4"));
        assertTrue(commands.contains("--uid-owner 1000 -j RCGUARD_DJI4"));
        assertTrue(commands.contains("--uid-owner 10110 -j RCGUARD_DJI4"));
        assertTrue(commands.contains("--uid-owner 0 -j RCGUARD_DJI6"));
        assertTrue(commands.contains("-L RCGUARD_DJI4 -n -v -x"));
        assertTrue(commands.contains("-L RCGUARD_DJI6 -n -v -x"));
    }

    @Test
    public void blockRemovesOldAndNewOwnedJumpsWithoutTouchingAndroidChains() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.ipv4Rules = "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD_OUT\n"
                + "-A OUTPUT -m owner --uid-owner 0 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -j fw_OUTPUT\n";
        transport.ipv6Rules = "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD6_OUT\n";

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, true);
        String commands = transport.joinedCommands();

        assertTrue(result.isSuccess());
        assertTrue(commands.contains("-D OUTPUT -m owner --uid-owner 10110 -j RCGUARD_OUT"));
        assertTrue(commands.contains("-D OUTPUT -m owner --uid-owner 0 -j RCGUARD_DJI4"));
        assertTrue(commands.contains("-D OUTPUT -m owner --uid-owner 10110 -j RCGUARD6_OUT"));
        assertFalse(commands.contains("-D OUTPUT -j fw_OUTPUT"));
    }

    @Test
    public void unblockIsIdempotentWhenOwnedRulesAreAbsent() {
        FakeRootTransport transport = new FakeRootTransport(true);

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, false);
        String commands = transport.joinedCommands();

        assertTrue(result.isSuccess());
        assertTrue(commands.contains("-F RCGUARD_DJI4"));
        assertTrue(commands.contains("-X RCGUARD_DJI6"));
        assertTrue(commands.contains("-F RCGUARD_OUT"));
        assertTrue(commands.contains("-X RCGUARD6_OUT"));
    }

    @Test
    public void requiredInstallFailureStopsAndReturnsFailure() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.failOnFragment = "-A RCGUARD_DJI4 -d 10.0.0.0/8";

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, true);

        assertFalse(result.isSuccess());
        assertFalse(transport.joinedCommands().contains("-N RCGUARD_DJI6"));
    }

    @Test
    public void cleanupFailureIsReportedInsteadOfClaimingUnblocked() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.failOnFragment = "-F RCGUARD_DJI4";

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, false);

        assertFalse(result.isSuccess());
    }

    @Test
    public void ipv6InstallFailureTriggersRollbackCleanup() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.failOnFragment = "-N RCGUARD_DJI6";

        CommandResult result = new NetworkController(transport).setBlocked(DJI_UIDS, true);

        assertFalse(result.isSuccess());
        assertTrue(transport.countCommands("-S OUTPUT") >= 4);
    }

    @Test
    public void separateControllersSerializeWholeFirewallTransactions() throws Exception {
        ConcurrencyTracker tracker = new ConcurrencyTracker();
        NetworkController first = new NetworkController(new SlowRootTransport(tracker));
        NetworkController second = new NetworkController(new SlowRootTransport(tracker));
        CountDownLatch start = new CountDownLatch(1);
        Thread one = new Thread(() -> runAfter(start, first));
        Thread two = new Thread(() -> runAfter(start, second));

        one.start();
        two.start();
        start.countDown();
        one.join();
        two.join();

        assertTrue("firewall transactions overlapped", tracker.maximum.get() == 1);
    }

    @Test
    public void statusRejectsLegacyStaleOrDuplicateJumps() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.ipv4Rules = expectedRules("RCGUARD_DJI4")
                + "-A OUTPUT -m owner --uid-owner 10199 -j RCGUARD_DJI4\n"
                + "-A OUTPUT -m owner --uid-owner 10110 -j RCGUARD_OUT\n";
        transport.ipv6Rules = expectedRules("RCGUARD_DJI6");

        CommandResult result = new NetworkController(transport).readStatus(DJI_UIDS);

        assertFalse(result.isSuccess());
    }

    @Test
    public void statusRejectsUnconditionalOwnedJump() {
        FakeRootTransport transport = new FakeRootTransport(true);
        transport.ipv4Rules = expectedRules("RCGUARD_DJI4")
                + "-A OUTPUT -j RCGUARD_DJI4\n";
        transport.ipv6Rules = expectedRules("RCGUARD_DJI6");

        assertFalse(new NetworkController(transport).readStatus(DJI_UIDS).isSuccess());
    }

    private static String expectedRules(String chain) {
        StringBuilder rules = new StringBuilder();
        for (Integer uid : DJI_UIDS) {
            rules.append("-A OUTPUT -m owner --uid-owner ")
                    .append(uid).append(" -j ").append(chain).append('\n');
        }
        return rules.toString();
    }

    private static void runAfter(CountDownLatch start, NetworkController controller) {
        try {
            start.await();
            controller.setBlocked(DJI_UIDS, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class FakeRootTransport implements RootTransport {
        private final boolean ready;
        private final List<String[]> commands = new ArrayList<>();
        private String ipv4Rules = "";
        private String ipv6Rules = "";
        private String failOnFragment;
        private final Set<String> chains = new HashSet<>(Arrays.asList(
                "RCGUARD_DJI4", "RCGUARD_DJI6", "RCGUARD_OUT", "RCGUARD6_OUT"));

        private FakeRootTransport(boolean ready) {
            this.ready = ready;
        }

        @Override
        public CommandResult ensureReady(long timeoutMs) {
            return ready
                    ? CommandResult.success("root ready", "uid=0")
                    : CommandResult.failure("root ready", 1, "not ready");
        }

        @Override
        public CommandResult run(String[] command, long timeoutMs) {
            commands.add(command);
            String text = String.join(" ", command);
            if (failOnFragment != null && text.contains(failOnFragment)) {
                return CommandResult.failure(text, 1, "forced failure");
            }
            if (command.length == 3 && "-N".equals(command[1])) {
                chains.add(command[2]);
            }
            if (command.length == 3 && "-X".equals(command[1])) {
                chains.remove(command[2]);
            }
            if (text.startsWith("/system/bin/iptables -D OUTPUT ")) {
                ipv4Rules = removeRule(ipv4Rules, text, "/system/bin/iptables -D OUTPUT ");
            }
            if (text.startsWith("/system/bin/ip6tables -D OUTPUT ")) {
                ipv6Rules = removeRule(ipv6Rules, text, "/system/bin/ip6tables -D OUTPUT ");
            }
            if (text.startsWith("/system/bin/iptables -I OUTPUT 1 ")) {
                ipv4Rules += "-A OUTPUT " + text.substring("/system/bin/iptables -I OUTPUT 1 ".length()) + "\n";
            }
            if (text.startsWith("/system/bin/ip6tables -I OUTPUT 1 ")) {
                ipv6Rules += "-A OUTPUT " + text.substring("/system/bin/ip6tables -I OUTPUT 1 ".length()) + "\n";
            }
            if (text.equals("/system/bin/iptables -S OUTPUT")) {
                return CommandResult.success(text, ipv4Rules);
            }
            if (text.equals("/system/bin/ip6tables -S OUTPUT")) {
                return CommandResult.success(text, ipv6Rules);
            }
            if (command.length == 3 && "-S".equals(command[1])
                    && command[2].startsWith("RCGUARD")) {
                return chains.contains(command[2])
                        ? CommandResult.success(text, "-N " + command[2])
                        : CommandResult.failure(text, 1,
                        "No chain/target/match by that name");
            }
            return CommandResult.success(text, "ok");
        }

        private static String removeRule(String rules, String command, String prefix) {
            String target = "-A OUTPUT " + command.substring(prefix.length()) + "\n";
            return rules.replace(target, "");
        }

        private String joinedCommands() {
            StringBuilder result = new StringBuilder();
            for (String[] command : commands) {
                result.append(String.join(" ", command)).append('\n');
            }
            return result.toString();
        }

        private int countCommands(String fragment) {
            int count = 0;
            for (String[] command : commands) {
                if (String.join(" ", command).contains(fragment)) {
                    count++;
                }
            }
            return count;
        }
    }

    private static final class ConcurrencyTracker {
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger maximum = new AtomicInteger();
    }

    private static final class SlowRootTransport implements RootTransport {
        private final ConcurrencyTracker tracker;

        private SlowRootTransport(ConcurrencyTracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public CommandResult ensureReady(long timeoutMs) {
            return CommandResult.success("ready", "uid=0");
        }

        @Override
        public CommandResult run(String[] command, long timeoutMs) {
            int active = tracker.active.incrementAndGet();
            tracker.maximum.accumulateAndGet(active, Math::max);
            try {
                Thread.sleep(4L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                tracker.active.decrementAndGet();
            }
            String text = String.join(" ", command);
            return CommandResult.success(text, "");
        }
    }
}
