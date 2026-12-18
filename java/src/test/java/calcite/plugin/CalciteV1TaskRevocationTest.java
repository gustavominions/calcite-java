package calcite.plugin;

import calcite.plugin.CalciteV1TaskRehearsal.Binding;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CalciteV1TaskRevocationTest {
    private static final UUID PLAYER = new UUID(0, 1);
    private static final long OLD = 0x0100_0001_0000_0042L, NEW = 0x0100_0002_0000_0042L;
    private static final CalciteV1TaskRehearsal.TaskCode NO_FIRE = (d, ctx, core) -> {
        throw new AssertionError("revoked task delivered");
    };

    public static void main(String[] args) throws Exception {
        var lane = new CalciteV1TaskRehearsal("fixture", PLAYER, 4);
        require("not entered", List.of(), lane.ready(11, false));
        reject(() -> lane.lend(10, (ctx, core) -> 0));
        lane.publish(new Binding(OLD, 9));

        long committed = schedule(lane, 10, OLD, 7);
        String before = ready(lane, 11);
        int first = lane.barrier().size();
        String ready = ready(lane, 11);
        lane.publish(new Binding(OLD, 22));
        long pending = schedule(lane, 11, OLD, 8);
        String prior = ready(lane, 12);

        var wrongOwner = new AtomicBoolean();
        var wrongThread = Thread.ofPlatform().start(() -> {
            reject(lane::revokePlugin);
            wrongOwner.set(true);
        });
        wrongThread.join();
        require("wrong owner rejected", true, wrongOwner.get());
        require("can't revoke the current loan", 0, lane.lend(11, (ctx, core) -> {
            reject(lane::revokePlugin);
            return 0;
        }));

        lane.revokePlugin();
        String stopped = ready(lane, 12);
        boolean take = lane.take(12, committed, false, NO_FIRE).isPresent();
        int rejected = lane.barrier().size();
        String after = ready(lane, 12);
        boolean late = lane.take(12, pending, false, NO_FIRE).isPresent();
        lane.revokePlugin();
        String end = ready(lane, 20);

        List<String> observed = List.of(Long.toString(committed), Long.toString(pending), before, Integer.toString(first),
                ready, prior, stopped, Boolean.toString(take), Integer.toString(rejected), after, Boolean.toString(late), end);
        try (InputStream in = CalciteV1TaskRevocationTest.class.getResourceAsStream("/calcite/plugin/owned-task-revocation-native.tsv")) {
            if (in == null) throw new AssertionError("native task revocation vector missing");
            String nativeRow = new String(in.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
            require("native Scheduler revocation", List.of(nativeRow.split("\t")), observed);
        }
        reject(() -> lane.publish(new Binding(NEW, 22)));
        reject(() -> lane.lend(20, (ctx, core) -> 0));
        lane.finishQuit(OLD);
        require("late quit can't reopen stopped lane", List.of(), lane.ready(20, false));

        var quit = new CalciteV1TaskRehearsal("fixture", PLAYER, 4);
        quit.publish(new Binding(OLD, 9));
        long discarded = schedule(quit, 10, OLD, 7);
        quit.finishQuit(OLD);
        quit.barrier();
        require("quit discarded old proposals", Optional.empty(), quit.take(11, discarded, false, NO_FIRE));
        quit.publish(new Binding(NEW, 9));
        long fresh = schedule(quit, 11, NEW, 8);
        require("new owner does not reuse an old handle", false, fresh == discarded);
        quit.barrier();
        require("normal quit permits later entry", List.of(fresh), quit.ready(12, false));
    }

    private static long schedule(CalciteV1TaskRehearsal lane, long tick, long owner, int callback) {
        var bytes = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
        bytes.put(0, (byte)0).put(1, (byte)9);
        require("trusted schedule succeeds", 0, lane.lend(tick,
                (ctx, core) -> core.dispatch(90, ctx, bytes.array(), 1, owner, 0, 2, callback, 0, 2, 2)));
        var handle = new CalciteV1.Handle(bytes.getLong(2));
        return ((long)(handle.generation() - 1) << 32) | handle.index();
    }

    private static String ready(CalciteV1TaskRehearsal lane, long tick) {
        var list = lane.ready(tick, false);
        return list.isEmpty() ? "-" : String.join(",", list.stream().map(Object::toString).toList());
    }

    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("invalid owned-task lifecycle operation accepted");
    }

    private static void require(String label, Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
