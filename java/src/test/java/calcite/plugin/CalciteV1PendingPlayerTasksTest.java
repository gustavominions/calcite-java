package calcite.plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import calcite.plugin.CalciteV1PendingPlayerTasks.Caller;
import calcite.plugin.CalciteV1PendingPlayerTasks.Pending;
import calcite.plugin.CalciteV1PendingPlayerTasks.PlayerSession;
import calcite.plugin.CalciteV1PendingPlayerTasks.Proposal;
import static calcite.plugin.CalciteV1PendingPlayerTasks.begin;

public final class CalciteV1PendingPlayerTasksTest {
    private static final UUID PLAYER = new UUID(0, 1), STRANGER = new UUID(9, 1);
    private static final int ORIGIN = 0x8000_0007, DESTINATION = 4;
    private static final long LIVE_SESSION = 0x0100_0002_0000_0042L, OLD_SESSION = 0x0100_0001_0000_0042L;
    private static final long FIRST = (1L << 32) | Integer.toUnsignedLong(ORIGIN);
    private static final long NO_SESSION = (2L << 32) | Integer.toUnsignedLong(ORIGIN);
    private static final long OTHER = (1L << 32) | 0xffff_ffffL;

    public static void main(String[] args) throws InterruptedException {
        var first = new Pending(FIRST, "a", PLAYER, OptionalLong.of(LIVE_SESSION));
        var second = new Pending(NO_SESSION, "a", PLAYER, OptionalLong.empty());
        var other = new Pending(OTHER, "b", STRANGER, OptionalLong.of(201));
        var rows = new ArrayList<>(List.of(first, second, other));
        rows.forEach(CalciteV1PendingPlayerTasksTest::reserved);

        var right = new PlayerSession(PLAYER, LIVE_SESSION);
        var oldSession = new PlayerSession(PLAYER, OLD_SESSION);
        var wrongPlayer = new PlayerSession(STRANGER, LIVE_SESSION);
        checkMiss("foreign-origin", rows, "b", ORIGIN, right, FIRST);
        checkMiss("foreign-destination", rows, "b", DESTINATION, right, FIRST);
        checkMiss("global-no-region", rows, "a", null, right, FIRST);
        checkMiss("remote-no-guard", rows, "a", DESTINATION, null, FIRST);
        checkMiss("remote-old-session", rows, "a", DESTINATION, oldSession, FIRST);
        checkMiss("remote-wrong-player", rows, "a", DESTINATION, wrongPlayer, FIRST);
        checkMiss("remote-no-submitted-session", rows, "a", DESTINATION, right, NO_SESSION);
        checkMiss("unknown-id", rows, "a", DESTINATION, right, FIRST + (4L << 32));

        var remote = caller("a", DESTINATION, right);
        var discarded = begin(remote, rows);
        status("remote-matching", discarded.stageCancel(FIRST), 0);
        status("duplicate-in-call", discarded.stageCancel(FIRST), -9);
        equal(List.of(), discarded.finish(-1));

        var accepted = begin(remote, rows);
        status("after-failed-call", accepted.stageCancel(FIRST), 0);
        var firstProposals = accepted.finish(1);
        equal(List.of(new Proposal("a", FIRST, ORIGIN)), firstProposals);
        // Only the test's local owner snapshot is updated: the reducer itself cannot cancel.
        rows.removeIf(p -> firstProposals.stream().anyMatch(c -> c.id() == p.id()));
        var near = begin(caller("a", ORIGIN, wrongPlayer), rows);
        status("origin-ignores-guard", near.stageCancel(NO_SESSION), 0);
        var nearProposals = near.finish(0);
        equal(List.of(new Proposal("a", NO_SESSION, ORIGIN)), nearProposals);
        rows.removeIf(p -> nearProposals.stream().anyMatch(c -> c.id() == p.id()));
        var postCancel = begin(remote, rows);
        status("after-accepted", postCancel.stageCancel(FIRST), -9);
        equal(List.of(), postCancel.finish(0));
        equal(List.of(other), rows);

        var queue = begin(caller("b", -1, null), rows);
        var rejected = new AtomicBoolean();
        var t = Thread.ofVirtual().start(() -> {
            try { queue.stageCancel(OTHER); }
            catch (IllegalStateException expected) { rejected.set(true); }
        });
        t.join();
        equal(true, rejected.get());
        equal(0, queue.stageCancel(OTHER));
        equal(List.of(new Proposal("b", OTHER, -1)), queue.finish(0));
        try {
            queue.stageCancel(OTHER);
            throw new AssertionError("finished preview remained lent");
        } catch (IllegalStateException expected) { /* owner phase ended */ }
        reject(() -> new Pending(1, "a", PLAYER, OptionalLong.empty()));
        reject(() -> begin(remote, List.of(first, first)));
    }

    private static void reject(Runnable action) {
        try {
            action.run();
            throw new AssertionError("malformed authoritative facts accepted");
        } catch (IllegalArgumentException expected) { /* descriptor boundary */ }
    }

    private static void checkMiss(String label, List<Pending> rows, String plugin, Integer region,
                                  PlayerSession guarded, long id) {
        var preview = begin(caller(plugin, region, guarded), rows);
        status(label, preview.stageCancel(id), -9);
        equal(List.of(), preview.finish(0));
    }

    private static Caller caller(String plugin, Integer region, PlayerSession guard) {
        return new Caller(plugin, region == null ? OptionalInt.empty() : OptionalInt.of(region), Optional.ofNullable(guard));
    }

    private static void reserved(Pending p) {
        System.out.printf("reserved %s id=%d origin=%s%n", p.plugin(), p.id(), Integer.toUnsignedString(p.originRegionBits()));
    }

    private static void status(String label, int got, int want) {
        equal(want, got);
        System.out.printf("%s status=%d%n", label, got);
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
