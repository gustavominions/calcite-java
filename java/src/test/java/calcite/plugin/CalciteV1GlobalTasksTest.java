package calcite.plugin;

import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import calcite.plugin.CalciteV1GlobalTasks.Firing;
import calcite.plugin.CalciteV1GlobalTasks.Reservation;
import calcite.plugin.CalciteV1GlobalTasks.SavedTask;
import calcite.plugin.CalciteV1GlobalTasks.Snapshot;

public final class CalciteV1GlobalTasksTest {
    private static final byte[] EMPTY = new byte[0];
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws InterruptedException {
        ordinary();
        unsigned();
        restore();
        owner();
    }

    private static void ordinary() {
        var s = new CalciteV1GlobalTasks(2);
        byte[] captures = {0, (byte) 0xff};
        try (var a = s.begin("a", 100)) {
            ticket("a-repeat", a.schedule(0, 3, 11, captures), 0, 1);
            captures[0] = 5;
            ticket("a-late", a.schedule(2, 0, 12, EMPTY), 0, 2);
            ticket("a-limit", a.schedule(1, 0, 90, EMPTY), -1, 0);
            a.accept();
        }
        try (var b = s.begin("b", 100)) {
            status("foreign-cancel", b.cancel(1), -9);
            ticket("b-first", b.schedule(1, 0, 21, EMPTY), 0, 3);
            b.accept();
        }
        try (var aborted = s.begin("a", 100)) {
            status("abort-cancel", aborted.cancel(2), 0);
            ticket("abort-replacement", aborted.schedule(0, 0, 91, EMPTY), 0, 4);
        }
        ready("zero-delay", s, 100);
        ready("one-tick", s, 101, 1L, 3L);
        ready("still-kept", s, 102, 1L, 3L, 2L);
        absent("not-yet-due", s.takeDue(100, 1));
        try (var replacement = s.begin("a", 100)) {
            status("commit-cancel", replacement.cancel(2), 0);
            status("duplicate-cancel", replacement.cancel(2), -9);
            ticket("replacement", replacement.schedule(0, 0, 13, new byte[]{(byte) 0xaa}), 0, 5);
            ticket("replacement-limit", replacement.schedule(0, 0, 92, EMPTY), -1, 0);
            replacement.accept();
        }
        try (var pending = s.begin("b", 100)) {
            ticket("pending", pending.schedule(1, 0, 93, EMPTY), 0, 6);
            status("cancel-pending", pending.cancel(6), 0);
            ticket("next-pending", pending.schedule(1, 0, -1, EMPTY), 0, 7);
            pending.accept();
        }
        ready("ordered", s, 101, 1L, 3L, 5L, 7L);
        try (var b = s.begin("b", 101)) {
            status("cancel-after-ready", b.cancel(3), 0);
            b.accept();
        }
        absent("canceled-before-take", s.takeDue(101, 3));
        absent("aborted-id", s.takeDue(101, 4));
        ready("overdue", s, 103, 1L, 5L, 7L);
        var repeat = firing("take-repeat", s.takeDue(103, 1), "a", 1, 11, "00ff");
        repeat.captures()[0] = 99;
        firing("take-replacement", s.takeDue(103, 5), "a", 5, 13, "aa");
        firing("take-unsigned-callback", s.takeDue(103, 7), "b", 7, -1, "-");
        absent("take-once", s.takeDue(103, 5));
        ready("no-catch-up", s, 105);
        ready("next-repeat", s, 106, 1L);
        firing("repeat-keeps-id", s.takeDue(106, 1), "a", 1, 11, "00ff");
    }

    private static void unsigned() {
        var big = new CalciteV1GlobalTasks(1);
        try (var c = big.begin("c", 0)) {
            ticket("unsigned-delay", c.schedule(-1, -1, 99, EMPTY), 0, 1);
            c.accept();
        }
        ready("unsigned-before", big, 4294967294L);
        firing("unsigned-take", big.takeDue(4294967295L, 1), "c", 1, 99, "-");
        ready("unsigned-repeat", big, 8589934590L, 1L);
        var zero = new CalciteV1GlobalTasks(0);
        try (var c = zero.begin("c", 0)) {
            ticket("zero-limit", c.schedule(0, 0, 0, EMPTY), -1, 0);
            c.accept();
        }
    }

    private static void restore() {
        var old = new CalciteV1GlobalTasks(2);
        try (var batch = old.begin("clock", 20)) {
            ticket("saved-repeat", batch.schedule(0, 3, -1, new byte[]{(byte) 0xa5}), 0, 1);
            ticket("saved-once", batch.schedule(6, 0, 7, EMPTY), 0, 2);
            batch.accept();
        }
        firing("saved-take", old.takeDue(23, 1), "clock", 1, -1, "a5");
        Snapshot saved;
        try (var unaccepted = old.begin("clock", 23)) {
            status("saved-stage-cancel", unaccepted.cancel(2), 0);
            ticket("saved-stage-spent", unaccepted.schedule(1, 0, 8, EMPTY), 0, 3);
            saved = old.snapshot();
        }
        equal(2, saved.perPluginLimit());
        equal(4L, saved.nextId());
        equal(3L, saved.order());
        equal(List.of(1L, 2L), saved.tasks().stream().map(SavedTask::id).toList());
        System.out.printf("saved limit=%d next=%d order=%d rows=%d%n",
                saved.perPluginLimit(), saved.nextId(), saved.order(), saved.tasks().size());

        saved.tasks().getFirst().captures()[0] = 0;
        var restored = CalciteV1GlobalTasks.restore(saved).orElseThrow();
        ready("restored-before", restored, 25);
        ready("restored-order", restored, 26, 1L, 2L);
        absent("restored-no-uncommitted", restored.takeDue(26, 3));
        firing("restored-repeat", restored.takeDue(26, 1), "clock", 1, -1, "a5");
        firing("restored-once", restored.takeDue(26, 2), "clock", 2, 7, "-");
        ready("restored-independent-original", old, 26, 1L, 2L);
        ready("restored-period", restored, 29, 1L);
        try (var batch = restored.begin("clock", 26)) {
            ticket("restored-next", batch.schedule(0, 0, 9, EMPTY), 0, 4);
            batch.accept();
        }

        refused("restore-limit", new Snapshot(1, 4, 3, saved.tasks()));
        refused("restore-limit-range", new Snapshot(65537, 4, 3, saved.tasks()));
        refused("restore-next-range", new Snapshot(2, 0x1_0000_0001L, 0x1_0000_0000L, List.of()));
        refused("restore-next-before-task", new Snapshot(2, 2, 1, saved.tasks()));
        refused("restore-order", new Snapshot(2, 4, 4, saved.tasks()));
        refused("restore-no-issues-at-zero-limit", new Snapshot(0, 2, 1, List.of()));
        var first = saved.tasks().getFirst();
        refused("restore-duplicate-id", new Snapshot(2, 4, 3, List.of(first, first)));
        var wrongOrder = new SavedTask(first.id(), 2, first.due(), first.plugin(), first.periodBits(),
                first.callbackBits(), first.captures());
        refused("restore-impossible-gap", new Snapshot(2, 4, 3, List.of(wrongOrder)));
        var exhausted = CalciteV1GlobalTasks.restore(new Snapshot(2, 0xffff_ffffL, 0xffff_fffeL, List.of())).orElseThrow();
        try (var batch = exhausted.begin("clock", 29)) {
            ticket("restored-last-id", batch.schedule(0, 0, 10, EMPTY), 0, 0xffff_ffffL);
        }
        exhausted = CalciteV1GlobalTasks.restore(exhausted.snapshot()).orElseThrow();
        try (var batch = exhausted.begin("clock", 29)) {
            ticket("restored-exhausted", batch.schedule(0, 0, 10, EMPTY), -1, 0);
        }
        equal(0, CalciteV1GlobalTasks.restore(new Snapshot(0, 1, 0, List.of())).orElseThrow().snapshot().perPluginLimit());
    }

    private static void refused(String label, Snapshot saved) {
        equal(Optional.empty(), CalciteV1GlobalTasks.restore(saved));
        System.out.printf("%s refused%n", label);
    }

    private static void owner() throws InterruptedException {
        var s = new CalciteV1GlobalTasks(2);
        var failed = new AtomicBoolean();
        var thread = Thread.ofVirtual().start(() -> {
            try {
                s.begin("other", 0);
            } catch (IllegalStateException rejected) {
                failed.set(true);
            }
        });
        thread.join();
        equal(true, failed.get());
        var a = s.begin("a", 0);
        try (a) {
            equal(new Reservation(-1, 0), a.schedule(0, 0, 0, new byte[65_537]));
            equal(new Reservation(0, 1), a.schedule(0, 0, 0, new byte[65_536]));
            try {
                s.takeDue(1, 1);
                throw new AssertionError("consumed a task while a batch is lent");
            } catch (IllegalStateException rejected) { /* owner boundary */ }
        }
        equal(List.of(), s.ready(1));
        try {
            a.cancel(1);
            throw new AssertionError("used an expired task batch");
        } catch (IllegalStateException rejected) { /* never edits another call's batch */ }
    }

    private static void ticket(String label, Reservation got, int status, long id) {
        equal(new Reservation(status, id), got);
        System.out.printf("%s status=%d id=%d%n", label, got.status(), got.id());
    }

    private static void status(String label, int got, int want) {
        equal(want, got);
        System.out.printf("%s status=%d%n", label, got);
    }

    private static void ready(String label, CalciteV1GlobalTasks s, long tick, Long... want) {
        var got = s.ready(tick);
        equal(List.of(want), got);
        String joined = got.isEmpty() ? "-" : String.join(",", got.stream().map(Object::toString).toList());
        System.out.printf("%s ready=%s%n", label, joined);
    }

    private static void absent(String label, Optional<Firing> got) {
        equal(Optional.empty(), got);
        System.out.printf("%s absent%n", label);
    }

    private static Firing firing(String label, Optional<Firing> got, String plugin, long id, int callback, String captures) {
        var f = got.orElseThrow();
        equal(plugin, f.plugin());
        equal(id, f.id());
        equal(callback, f.callbackBits());
        var bytes = f.captures();
        var encoded = bytes.length == 0 ? "-" : HEX.formatHex(bytes);
        equal(captures, encoded);
        System.out.printf("%s firing=%s:%d:%s:%s%n", label, f.plugin(), f.id(), Integer.toUnsignedString(f.callbackBits()), encoded);
        return f;
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
