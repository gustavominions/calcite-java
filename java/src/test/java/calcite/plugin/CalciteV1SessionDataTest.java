package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static calcite.plugin.CalciteV1SessionData.*;

public final class CalciteV1SessionDataTest {
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] EMPTY = new byte[0], EMPTY_COMPOUND = {10, 0};
    private static final int READ = 85, WRITE = 86, REMOVE = 87, TAKE = 135;
    private CalciteV1SessionDataTest() {}

    public static void main(String[] args) {
        var cap = invocation(CalciteV1.Scope.GLOBAL, 16, false);
        var alpha = new Snapshot("alpha", Map.of());
        var first = replay(alpha, cap, List.of(get("count", 48), put("count", record(1)), get("count", 48)), 0);
        check(first, 0, 0, 10);
        wire(first, 2, 160, record(1));
        if (!alpha.records().isEmpty()) throw new AssertionError("rehearsal changed the original snapshot");
        var seeded = apply(alpha, first);

        byte[] badName = new byte[256];
        badName[80] = (byte) 255;
        var next = replay(seeded, cap, List.of(get("count", 48), put("", record(1)),
                put("count", new byte[]{3,0,0,0,2}), put("count", new byte[]{10,0,0}), remove("missing"),
                new Probe(WRITE, badName, 0,0,1,80,1,64,0),
                new Probe(WRITE, badName, 0x1_0000_0000L,0,1,80,1,64,0),
                new Probe(WRITE, badName, 0,0,0x1_0000_0001L,80,1,64,0),
                probe(READ, "count", EMPTY, 0,1,1,0,5,160,48),
                probe(READ, "count", EMPTY, 0,0,1,0,5,260,1),
                probe(WRITE, "count", EMPTY, 0,0,1,0,5,260,1),
                get("count", 48), put("count", record(2)), put("flag", EMPTY_COMPOUND), get("count", 1),
                probe(TAKE,"",EMPTY,160,1), probe(TAKE,"",EMPTY,160,48), probe(TAKE,"",EMPTY,160,48),
                get("flag",48)), 0);
        check(next, 10, -1, -14, -14, -9, -13, -1, -1, -1, -1, -1, 10, 0, 0, 10, 10, 10, -9, 2);
        wire(next, 11, 160, record(1));
        wire(next, 14, 160, new byte[]{90});
        wire(next, 15, 160, new byte[]{90});
        wire(next, 16, 160, record(2));
        wire(next, 18, 160, EMPTY_COMPOUND);
        if (!next.changes().stream().map(Change::name).toList().equals(List.of("count", "flag")))
            throw new AssertionError("proposal ordering");
        var committed = apply(seeded, next);

        var isolated = new Snapshot("beta", Map.of());
        var foreign = replay(isolated, cap, List.of(get("count",48), get("flag",48), put("count",record(6)), get("count",48)), 0);
        check(foreign, 0, 0, 0, 10);
        wire(foreign, 3, 160, record(6));
        reject(() -> apply(committed, foreign));

        var abort = replay(committed, cap, List.of(get("count",48), put("count",record(3)), remove("flag"),
                get("count",48), get("flag",48), remove("flag")), -1);
        check(abort, 10, 0, 0, 10, 0, -9);
        wire(abort, 3, 160, record(3));
        if (abort.status() != -1 || !abort.changes().isEmpty()) throw new AssertionError("failed call published a proposal");
        var remove = replay(apply(committed, abort), cap, List.of(get("count",48), get("flag",48), remove("count"),
                remove("count"), get("count",48)), 0);
        check(remove, 10, 2, 0, -9, 0);
        wire(remove, 0, 160, record(2));
        wire(remove, 1, 160, EMPTY_COMPOUND);
        if (remove.changes().size() != 1 || !remove.changes().getFirst().name().equals("count")
                || remove.changes().getFirst().replacement().isPresent()) throw new AssertionError("removal not represented explicitly");
        var settled = replay(apply(committed, remove), cap, List.of(get("count",48), get("flag",48)), 0);
        check(settled, 0, 2);

        var noCap = replay(new Snapshot("restrained", Map.of()), invocation(CalciteV1.Scope.GLOBAL, 0, false),
                List.of(get("count",48), put("count",record(5)), remove("count")), 0);
        check(noCap, -7, -7, -7);
        if (!noCap.changes().isEmpty()) throw new AssertionError("missing capability staged a change");

        var extra = replay(alpha, cap, List.of(
                probe(READ,"count",EMPTY,0,0,0,0,5,160,48),
                probe(READ,"count",EMPTY,4,0x0300_0001_0000_0000L,1,0,5,160,48),
                put("nested", HEX.parseHex("0a0a0001780000")), // valid NBT compound outside flat subset
                put("count",record(1)), put("count",record(2)), remove("count"), put("count",record(3)),
                get("count",48)), 0);
        check(extra, -4, -4, -4, 0, 0, 0, 0, 10);
        if (extra.changes().size() != 1) throw new AssertionError("record proposals not coalesced");
        wire(extra, 7, 160, record(3));
        var copied = record(4);
        var input = new Value(copied);
        copied[8] = 0;
        input.wire()[8] = 0;
        var unchanged = replay(new Snapshot("alpha", Map.of("count",input)), cap, List.of(get("count",48)), 0);
        wire(unchanged, 0, 160, record(4));

        try (var core = new CalciteV1Core(cap, "alpha", EMPTY)) {
            if (core.dispatch(READ, cap.token(), new byte[8], 0,0,1,0,0,0,0) != CalciteV1.UNSUPPORTED)
                throw new AssertionError("default core installed session records");
        }
        reject(() -> replay(alpha, invocation(CalciteV1.Scope.REGION, 16, false), List.of(), 0));
        reject(() -> replay(alpha, invocation(CalciteV1.Scope.GLOBAL, 16, true), List.of(), 0));
        reject(() -> replay(alpha, cap, Collections.nCopies(257,get("count",48)), 0));
        reject(() -> new Snapshot("Bad/owner", Map.of()));
        reject(() -> new Snapshot("alpha", Map.of("", input)));
        reject(() -> new Value(new byte[]{10,0,0}));
        System.out.println("CalciteV1SessionDataTest: ok (session capability, exact bytes, retention, namespace, coalescing and abort)");
    }

    private static CalciteV1.Invocation invocation(CalciteV1.Scope scope, long granted, boolean loading) {
        return new CalciteV1.Invocation(CalciteV1.ContextToken.make(scope, loading, 1, 0), granted, 1);
    }
    private static Snapshot apply(Snapshot input, Outcome output) {
        if (!input.plugin().equals(output.plugin())) throw new IllegalArgumentException("proposal belongs to another snapshot");
        var entries = new LinkedHashMap<>(input.records());
        for (Change c : output.changes()) {
            if (c.replacement().isPresent()) entries.put(c.name(),c.replacement().orElseThrow());
            else entries.remove(c.name());
        }
        return new Snapshot(input.plugin(), entries);
    }
    private static byte[] record(int n) { return new byte[]{10,3,0,1,110,0,0,0,(byte)n,0}; }
    private static Probe probe(int id, String name, byte[] nbt, long... args) {
        var memory = new byte[256];
        Arrays.fill(memory, (byte) 90);
        byte[] key = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(key,0,memory,0,key.length);
        System.arraycopy(nbt,0,memory,64,nbt.length);
        return new Probe(id,memory,args);
    }
    private static Probe get(String name, int cap) { return probe(READ,name,EMPTY,0,0,1,0,name.length(),160,cap); }
    private static Probe remove(String name) { return probe(REMOVE,name,EMPTY,0,0,1,0,name.length()); }
    private static Probe put(String name, byte[] bytes) { return probe(WRITE,name,bytes,0,0,1,0,name.length(),64,bytes.length); }
    private static void check(Outcome out, int... expected) {
        if (out.observations().size() != expected.length) throw new AssertionError("unexpected result count");
        for (int i = 0; i < expected.length; i++)
            if (out.observations().get(i).status() != expected[i]) throw new AssertionError("status at " + i + ": "
                    + out.observations().get(i).status() + " != " + expected[i]);
    }
    private static void wire(Outcome out, int step, int offset, byte[] expected) {
        byte[] memory = out.observations().get(step).memory();
        if (!Arrays.equals(expected, Arrays.copyOfRange(memory,offset,offset+expected.length)))
            throw new AssertionError("bad record bytes at " + step + ": " + HEX.formatHex(memory,offset,offset+expected.length));
    }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("invalid session probe or snapshot was accepted");
    }
}
