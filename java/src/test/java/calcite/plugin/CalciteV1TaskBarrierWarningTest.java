package calcite.plugin;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class CalciteV1TaskBarrierWarningTest {
    private static final UUID PLAYER = new UUID(0, 1);
    private static final long HANDLE = 0x0100_0001_0000_0042L;
    private static final int HIGH = 0xffff_fffe, MIDDLE = 0x8000_0000, LOW = 9;

    public static void main(String[] args) throws Exception {
        var lane = new CalciteV1TaskRehearsal("fixture", PLAYER, 2);
        long hiFirst = propose(lane, HIGH, 0, 0);
        long hiSecond = propose(lane, HIGH, 1, 0);
        long failed = propose(lane, LOW, 2, -10);
        long lowFirst = propose(lane, LOW, 3, 0);
        long lowSecond = propose(lane, LOW, 4, 0);
        long middle = propose(lane, MIDDLE, 5, 0);

        var actual = new ArrayList<String>();
        actual.add("issued\t" + join(List.of(hiFirst, hiSecond, failed, lowFirst, lowSecond, middle)));
        actual.add("before\t" + join(lane.ready(11, false)));
        var warnings = lane.settleBarrier();
        for (var warning : warnings) {
            var log = warning.log();
            actual.add(warning.plugin() + "\t" + warning.id() + "\t" + warning.handle() + "\t"
                    + log.level() + "\t" + log.message());
        }
        actual.add("ready\t" + join(lane.ready(11, false)));
        actual.add("repeat\t" + lane.settleBarrier().size());
        actual.add("take-rejected\t" + take(lane, hiFirst) + "\t" + take(lane, hiSecond) + "\t" + take(lane, middle));
        actual.add("take-aborted\t" + take(lane, failed));

        try (InputStream in = CalciteV1TaskBarrierWarningTest.class.getResourceAsStream("/calcite/plugin/owned-task-barrier-native.tsv")) {
            if (in == null) throw new AssertionError("native task barrier vector missing");
            var expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            if (!actual.equals(expected)) throw new AssertionError("expected " + expected + ", got " + actual);
        }

        boolean[] fired = {false};
        var result = lane.take(11, lowFirst, false, (delivery, ctx, core) -> {
            if (delivery.target() != 3L || delivery.region() != MIDDLE || delivery.sessionHandle() != HANDLE)
                throw new AssertionError("winning task must follow its current owner");
            fired[0] = true;
            return 0;
        });
        if (!fired[0] || result.orElseThrow() != 0) throw new AssertionError("winning task did not fire");
    }

    private static long propose(CalciteV1TaskRehearsal lane, int region, int callback, int result) {
        lane.publish(new CalciteV1TaskRehearsal.Binding(HANDLE, region));
        byte[] memory = new byte[Long.BYTES];
        int status = lane.lend(10, (ctx, core) -> {
            if (core.dispatch(90, ctx, memory, 1, HANDLE, 0, 0, callback, 0, 0, 0) != 0)
                throw new AssertionError("provisional task refused before barrier");
            return result;
        });
        if (status != result) throw new AssertionError("wrong callback status");
        var handle = new CalciteV1.Handle(ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getLong());
        return ((long)(handle.generation() - 1) << 32) | handle.index();
    }

    private static boolean take(CalciteV1TaskRehearsal lane, long id) {
        return lane.take(11, id, false, (delivery, ctx, core) -> 0).isPresent();
    }

    private static String join(List<Long> list) {
        return list.isEmpty() ? "-" : String.join(",", list.stream().map(String::valueOf).toList());
    }
}
