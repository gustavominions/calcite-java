package calcite.plugin;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;

import calcite.plugin.CalciteV1PlayerTaskReadiness.Snapshot;
import calcite.plugin.CalciteV1PlayerTaskReadiness.Task;
import static calcite.plugin.CalciteV1PlayerTaskReadiness.readyForPlay;
import static calcite.plugin.CalciteV1PlayerTaskReadiness.takeForPlay;

public final class CalciteV1PlayerTaskReadinessTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(9, 1);
    private static final Set<UUID> A_WAIT = Set.of(A), B_WAIT = Set.of(B), PLAY = Set.of();

    public static void main(String[] args) {
        var initial = new Snapshot(Map.of(
                1L, task(1, 1, 0, 10, null),
                2L, task(2, 1, 3, 20, A),
                3L, task(3, 1, 0, 21, A),
                4L, task(4, 2, 2, 30, B),
                5L, task(5, 1, 0, -1, B)));
        var s = ready("a-configuring", initial, 1, A_WAIT, "1:g,5:p");
        due("a-repeat-paused", s, 2, 4);
        due("a-once-still-due", s, 3, 1);
        s = take("global", s, 1, 1, A_WAIT, "1:g:10");
        s = take("b-configured-after-ready", s, 1, 5, B_WAIT, "-");
        due("b-once-still-due", s, 5, 1);
        s = take("a-repeat-not-ready-after-resume", s, 1, 2, PLAY, "-");

        s = ready("b-configuring", s, 2, B_WAIT, "3:p");
        due("b-repeat-paused", s, 4, 4);
        s = take("a-once-resumed", s, 2, 3, B_WAIT, "3:p:21");
        s = ready("both-play", s, 3, PLAY, "5:p");
        s = take("b-once-resumed", s, 3, 5, PLAY, "5:p:4294967295");
        s = take("b-once-consumed", s, 3, 5, PLAY, "-");

        s = ready("both-repeats", s, 4, PLAY, "2:p,4:p");
        s = take("a-reconfigured-after-ready", s, 4, 2, A_WAIT, "-");
        due("a-repeat-reconfigured", s, 2, 7);
        s = take("b-repeat", s, 4, 4, PLAY, "4:p:30");
        s = ready("no-catch-up", s, 4, PLAY, "-");
        s = ready("earliest-before-submission", s, 7, PLAY, "4:p,2:p");
        s = take("b-overdue-play", s, 9, 4, PLAY, "4:p:30");
        due("b-overdue-next", s, 4, 11);
        s = take("a-overdue-configuring", s, 9, 2, A_WAIT, "-");
        due("a-overdue-next", s, 2, 12);
        s = ready("still-not-due", s, 9, PLAY, "-");
        ready("b-before-a", s, 12, PLAY, "4:p,2:p");

        equal(1L, initial.tasks().get(2L).due());
        equal(5, initial.tasks().size());
        javaOnlyBoundary(initial);
    }

    private static Task task(long id, long due, int period, int callback, UUID player) {
        return new Task(id, id, due, period, callback, Optional.ofNullable(player));
    }

    private static Snapshot ready(String label, Snapshot s, long tick, Set<UUID> awaiting, String want) {
        var checked = readyForPlay(s, tick, awaiting);
        var found = new StringJoiner(",");
        for (var desc : checked.ready()) found.add(desc.id() + ":" + (desc.global() ? "g" : "p"));
        var text = found.length() == 0 ? "-" : found.toString();
        equal(want, text);
        System.out.printf("%s ready=%s%n", label, text);
        return checked.next();
    }

    private static Snapshot take(String label, Snapshot s, long tick, long id, Set<UUID> awaiting, String want) {
        var checked = takeForPlay(s, tick, id, awaiting);
        var text = checked.firing().map(row -> row.id() + ":" + (row.player().isEmpty() ? "g" : "p")
                + ":" + Integer.toUnsignedString(row.callbackBits())).orElse("-");
        equal(want, text);
        System.out.printf("%s take=%s%n", label, text);
        return checked.next();
    }

    private static void due(String label, Snapshot s, long id, long want) {
        long due = s.tasks().get(id).due();
        equal(want, due);
        System.out.printf("%s due=%d%n", label, due);
    }

    private static void javaOnlyBoundary(Snapshot initial) {
        var mutable = new HashMap<>(initial.tasks());
        var copied = new Snapshot(mutable);
        mutable.clear();
        equal(5, copied.tasks().size());
        var largePeriod = new Snapshot(Map.of(6L, task(6, 0, -1, 0, A)));
        var postponed = readyForPlay(largePeriod, 5, A_WAIT);
        equal(4294967300L, postponed.next().tasks().get(6L).due());
        equal(0L, largePeriod.tasks().get(6L).due());
        equal(Optional.empty(), takeForPlay(initial, 99, Long.MAX_VALUE, A_WAIT).firing());
        try {
            new Snapshot(Map.of(6L, task(7, 0, 1, 1, A)));
            throw new AssertionError("inconsistent queue snapshot");
        } catch (IllegalArgumentException expected) { /* not a coherent set of task facts */ }
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
