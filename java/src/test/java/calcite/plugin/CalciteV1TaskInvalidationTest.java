package calcite.plugin;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import calcite.plugin.CalciteV1PendingPlayerTasks.Caller;
import calcite.plugin.CalciteV1PendingPlayerTasks.Pending;
import calcite.plugin.CalciteV1PendingPlayerTasks.PlayerSession;
import calcite.plugin.CalciteV1TaskInvalidation.Owners;
import calcite.plugin.CalciteV1TaskInvalidation.Session;
import calcite.plugin.CalciteV1TaskInvalidation.Task;
import calcite.plugin.CalciteV1TaskInvalidation.Transition;
import static calcite.plugin.CalciteV1TaskInvalidation.Phase.COMMITTED;
import static calcite.plugin.CalciteV1TaskInvalidation.Phase.PROVISIONAL;
import static calcite.plugin.CalciteV1TaskInvalidation.finishQuit;
import static calcite.plugin.CalciteV1TaskInvalidation.publish;
import static calcite.plugin.CalciteV1TaskInvalidation.survivingTasks;

public final class CalciteV1TaskInvalidationTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(9, 1);
    private static final long OLD = 0x0100_0001_0000_0042L, NEW = 0x0100_0002_0000_0042L, OTHER = 0x0100_0001_0000_0053L;

    public static void main(String[] args) {
        ordinary();
        carried();
    }

    private static void ordinary() {
        var both = Map.of(A, OLD, B, OTHER);
        var original = new Owners(both, Map.of());
        var rows = List.of(committed(1, "one", A), committed(2, "two", A), committed(3, "one", B),
                committed(4, "one", null), committed(5, "two", B), provisional(4294967305L, "one", A),
                provisional(8589934601L, "one", B), provisional(4294967307L, "two", B),
                provisional(8589934603L, "two", A));

        var transfer = publish(original, both, Set.of(), Set.of());
        checkStep("same-handle-transfer", transfer, false, false, OLD, null);
        rows = survivingTasks(rows, transfer.ended(), Set.of());
        tasks("transfer-keeps", rows, 1, 2, 3, 4, 5, 4294967305L, 4294967307L, 8589934601L, 8589934603L);
        var pending = List.of(new Pending(4294967305L, "one", A, OptionalLong.of(OLD)));
        var stale = CalciteV1PendingPlayerTasks.begin(new Caller("one", OptionalInt.of(6),
                Optional.of(new PlayerSession(A, NEW))), pending);
        var transferred = CalciteV1PendingPlayerTasks.begin(new Caller("one", OptionalInt.of(6),
                Optional.of(new PlayerSession(A, OLD))), pending);
        int denied = stale.stageCancel(4294967305L);
        int allowed = transferred.stageCancel(4294967305L);
        equal(-9, denied);
        equal(0, allowed);
        equal(List.of(), transferred.finish(-1));
        System.out.printf("provisional-new=%d provisional-moved=%d%n", denied, allowed);

        var closing = publish(transfer.next(), Map.of(B, OTHER), Set.of(), Set.of(new Session(A, OLD)));
        checkStep("closing-keeps-records", closing, false, false, OLD, null);
        var reconnect = publish(closing.next(), Map.of(A, NEW, B, OTHER), Set.of(OLD), Set.of(new Session(A, OLD)));
        checkStep("same-uuid-new-session", reconnect, true, true, NEW, null);
        rows = survivingTasks(rows, reconnect.ended(), Set.of());
        tasks("reconnect-drops-old", rows, 3, 4, 5, 4294967307L, 8589934601L);

        var replacement = new java.util.ArrayList<>(rows);
        replacement.add(committed(6, "two", A));
        replacement.add(provisional(12884901899L, "two", A));
        var late = finishQuit(reconnect.next(), new Session(A, OLD));
        checkStep("late-old-quit", late, false, false, NEW, null);
        rows = survivingTasks(replacement, late.ended(), Set.of());
        tasks("late-quit-keeps-new", rows, 3, 4, 5, 6, 4294967307L, 8589934601L, 12884901899L);
        var matching = finishQuit(late.next(), new Session(A, NEW));
        checkStep("matching-quit", matching, true, false, null, null);
        rows = survivingTasks(rows, matching.ended(), Set.of());
        tasks("quit-drops-new", rows, 3, 4, 5, 4294967307L, 8589934601L);
        rows = survivingTasks(rows, Set.of(), Set.of("one"));
        tasks("stopped-plugin", rows, 5, 4294967307L);

        equal(OLD, original.present().get(A)); // no mutation of the historical owner facts
        equal(true, rows.stream().anyMatch(t -> t.phase() == PROVISIONAL));
    }

    private static void carried() {
        var held = new Owners(Map.of(), Map.of(A, OLD));
        checkStep("held-configuring", publish(held, Map.of(), Set.of(OLD), Set.of()), false, false, null, OLD);
        checkStep("held-closing", publish(held, Map.of(), Set.of(), Set.of(new Session(A, OLD))), false, false, null, OLD);
        checkStep("held-stale-close", publish(held, Map.of(), Set.of(), Set.of(new Session(A, NEW))), true, false, null, null);
        checkStep("held-first-play", publish(held, Map.of(A, OLD), Set.of(), Set.of()), false, true, OLD, null);
        checkStep("held-new-session", publish(held, Map.of(A, NEW), Set.of(OLD), Set.of()), true, true, NEW, null);
        var earlier = new Owners(Map.of(A, OLD), Map.of(A, OLD));
        var duplicate = publish(earlier, Map.of(A, NEW), Set.of(), Set.of());
        equal(Set.of(A), duplicate.ended()); // at this scheduler-only boundary invalidation is idempotent
    }

    private static Task committed(long id, String plugin, UUID player) {
        return new Task(id, plugin, Optional.ofNullable(player), COMMITTED);
    }

    private static Task provisional(long id, String plugin, UUID player) {
        return new Task(id, plugin, Optional.of(player), PROVISIONAL);
    }

    private static void tasks(String label, List<Task> actual, long... want) {
        var ids = actual.stream().map(Task::id).sorted(Long::compareUnsigned).toList();
        equal(java.util.Arrays.stream(want).boxed().toList(), ids);
        System.out.printf("%s tasks=%s%n", label, String.join(",", ids.stream().map(Object::toString).toList()));
    }

    private static void checkStep(String label, Transition step, boolean ended, boolean began, Long present, Long waiting) {
        equal(ended, step.ended().contains(A));
        equal(began, step.began().contains(A));
        equal(present, step.next().present().get(A));
        equal(waiting, step.next().awaitingPlay().get(A));
        System.out.printf("%s ended=%d began=%d present=%s waiting=%s%n", label, ended ? 1 : 0, began ? 1 : 0,
                present == null ? "-" : Long.toUnsignedString(present), waiting == null ? "-" : Long.toUnsignedString(waiting));
    }

    private static void equal(Object wanted, Object actual) {
        if (!java.util.Objects.equals(wanted, actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
