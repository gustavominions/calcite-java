package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import com.dylibso.chicory.runtime.ByteArrayMemory;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.types.FunctionType;
import com.dylibso.chicory.wasm.types.MemoryLimits;
import com.dylibso.chicory.wasm.types.ValType;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Separate test-only entry point: accepts no module bytes, file path or engine configuration. */
public final class ChicoryOwnedTaskFixture {
    private static final long OLD = 0x0100_0001_0000_0042L, NEW = 0x0100_0002_0000_0042L, FIRST = 4_294_967_305L;
    private static final long COMMITTED = 4_294_967_318L, PROVISIONAL = 8_589_934_614L,
            COMMITTED_HANDLE = 0x0700_0002_0000_0016L, PROVISIONAL_HANDLE = 0x0700_0003_0000_0016L;
    private static final int PAGE = 65_536, INPUT_LIMIT = 32;
    private static final String ID = "task-fixture";
    private static final HexFormat HEX = HexFormat.of();
    // This private exact-byte profile is separate from the default endpoint's eleven imports.
    private static final List<String> ONLY = List.of("invocation_input", "invocation_output", "task_schedule", "task_cancel");
    private static final byte[] MODULE = HEX.parseHex("""
            0061736d01000000012c0660037e7f7f017f60097e7f7e7f7f7f7f7f7f017f60027e7e017f60
            00017f60017e017f60047e7f7e7f017f0272040a63616c636974655f763110696e766f636174
            696f6e5f696e70757400000a63616c636974655f763111696e766f636174696f6e5f6f757470
            757400000a63616c636974655f76310d7461736b5f7363686564756c6500010a63616c636974
            655f76310b7461736b5f63616e63656c0002030403030405050401010101074c04066d656d6f
            727902001563616c636974655f76315f706c7567696e5f61626900041263616c636974655f76
            315f6f6e5f6c6f616400051263616c636974655f76315f6f6e5f63616c6c00060a9601030600
            418180040b040041000b870101017f2001410146200141034672044020002002100321042001
            410346200445710440417f0f0b20040f0b20004110412010001a2001410246047f4108200237
            030020004108200341086a10010520004101200241004100417f411020034108100222044504
            40200141044604402000410829030010030f0b20004108410810011a0b20040b0b0051046e61
            6d6501220400047265616401077075626c69736802087363686564756c65030663616e63656c
            0226010605000363747801046b696e64020674617267657403066c656e677468040673746174
            7573
            """.replace("\n", "").strip());

    private final Thread owner = Thread.currentThread();
    private final byte[] transfer = new byte[PAGE];
    private final Instance instance;
    private CalciteV1Core active;
    private CalciteV1.ContextToken context;
    private boolean closed;

    private ChicoryOwnedTaskFixture() throws NoSuchAlgorithmException {
        verify(HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(MODULE)).equals(
                "1a01782d6565f5824f3b4a073da1978b2a9bf89e1e7a4e33613d604300d28450"), "fixture digest");
        var functions = new ArrayList<String>();
        for (var f : ((CalciteV1WasmImports.Complete) CalciteV1WasmImports.scan(MODULE)).imports()) {
            verify(f.module().equals("calcite_v1") && f.kind() == CalciteV1WasmImports.Kind.FUNCTION,
                    "ambient import");
            functions.add(f.name());
        }
        verify(functions.equals(ONLY), "different imports");
        var imports = ImportValues.builder();
        for (String name : ONLY) {
            var e = CalciteV1WasmImportContract.byName("calcite_v1", name).orElseThrow();
            var params = new ArrayList<ValType>();
            for (char c : e.signature().parameters().toCharArray()) params.add(c == 'I' ? ValType.I64 : ValType.I32);
            imports.addFunction(new HostFunction("calcite_v1", name, FunctionType.of(params, List.of(ValType.I32)),
                    (caller, args) -> new long[] {imported(caller, e.id(), args)}));
        }
        instance = Instance.builder(Parser.parse(MODULE)).withStart(false).withMemoryFactory(ByteArrayMemory::new)
                .withMemoryLimits(new MemoryLimits(1, 1)).withImportValues(imports.build()).build();
        verify(instance.memory().pages() == 1 && instance.memory().maximumPages() == 1, "fixed page");
    }

    private int imported(Instance caller, int id, long[] raw) {
        if (Thread.currentThread() != owner || closed || active == null || caller != instance || raw[0] != context.raw())
            return CalciteV1.STALE_CONTEXT;
        long[] args = new long[raw.length - 1];
        for (int i = 0; i < args.length; i++)
            args[i] = id == 91 || (id == 90 && i == 1) ? raw[i + 1] : Integer.toUnsignedLong((int) raw[i + 1]);
        if (id == 91) return active.dispatch(id, context, transfer, args);
        long ptr = args[id == 90 ? 5 : 0], n = args[id == 90 ? 6 : 1];
        if (id != 6 && n != 0 && fits(ptr, n)) {
            byte[] data = caller.memory().readBytes((int) ptr, (int) n);
            System.arraycopy(data, 0, transfer, (int) ptr, data.length);
        }
        int status = active.dispatch(id, context, transfer, args);
        if (id == 6 && status > 0 && status <= n && fits(ptr, n))
            caller.memory().write((int) ptr, transfer, (int) ptr, status);
        if (id == 90 && status >= 0 && fits(args[7], Long.BYTES))
            caller.memory().write((int) args[7], transfer, (int) args[7], Long.BYTES);
        return status;
    }

    private static boolean fits(long ptr, long length) {
        return length <= PAGE && ptr <= PAGE - length;
    }

    private record Result(int status, byte[] output) {}

    private Result invoke(String export, CalciteV1.ContextToken ctx, CalciteV1Core core, long... params) {
        verify(Thread.currentThread() == owner && !closed && active == null, "wrong thread/state");
        active = core;
        context = ctx;
        try {
            return new Result((int) instance.export(export).apply(params)[0], core.output());
        } catch (RuntimeException e) {
            closed = true;
            throw e;
        } finally {
            active = null;
            context = null;
        }
    }

    private Result execute(CalciteV1.ContextToken ctx, CalciteV1Core core, int kind, long target, int n) {
        verify(n >= 0 && n <= INPUT_LIMIT, "detached input limit");
        return invoke("calcite_v1_on_call", ctx, core, ctx.raw(), kind, target, n);
    }

    private static void verify(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void scheduled(String what, Result got, int status, String output) {
        verify(got.status == status && HEX.formatHex(got.output).equals(output), what);
        System.out.printf("%s status=%d handle=%s%n", what, status, output.isEmpty() ? "-" : output);
    }

    private static void ready(CalciteV1TaskRehearsal rehearsal, String label, boolean configuring, List<Long> expected) {
        ready(rehearsal, label, 101, configuring, expected);
    }

    private static void ready(CalciteV1TaskRehearsal rehearsal, String label, long tick, boolean configuring,
                              List<Long> expected) {
        var next = rehearsal.ready(tick, configuring);
        verify(next.equals(expected), label);
        System.out.printf("%s ready=%s%n", label, next.isEmpty() ? "-" : next.getFirst());
    }

    private static void cancellation(String label, Result result, int expect) {
        verify(result.status == expect && result.output.length == 0, label);
        System.out.printf("%s status=%d%n", label, result.status);
    }

    private void edit(CalciteV1TaskRehearsal host, String label, int kind, long handle, int expect) {
        verify(host.lend(104, (ctx, core) -> {
            var got = execute(ctx, core, kind, handle, 0);
            cancellation(label, got, expect);
            return got.status;
        }) == expect, label);
    }

    private void schedule(CalciteV1TaskRehearsal host, String label, byte capture, String handle) {
        verify(host.lend(104, new byte[] {capture}, (ctx, core) -> {
            var got = execute(ctx, core, 0, OLD, 1);
            scheduled(label, got, CalciteV1.OK, handle);
            return got.status;
        }) == CalciteV1.OK, label);
    }

    private static void barrier(CalciteV1TaskRehearsal host, String label) {
        var refused = host.barrier();
        verify(refused.isEmpty(), label);
        System.out.printf("%s rejected=%d%n", label, refused.size());
    }

    private static void noFiring(CalciteV1TaskRehearsal host, String label, long id) {
        var reply = host.take(105, id, false, (delivery, token, core) -> { throw new AssertionError(label); });
        verify(reply.isEmpty(), label);
        System.out.printf("%s fired=0%n", label);
    }

    public static void main(String[] args) throws NoSuchAlgorithmException {
        if (args.length != 0) throw new IllegalArgumentException("this test has no arguments");
        try {
            new ChicoryEndpoint(ID, MODULE).close();
            throw new AssertionError("default endpoint admitted isolated fixture");
        } catch (IllegalArgumentException expected) {
            verify(expected.getMessage().startsWith("Wasm profile: "), "baseline denial was preflight");
        }

        var engine = new ChicoryOwnedTaskFixture();
        var host = new CalciteV1TaskRehearsal(ID, new UUID(0, 1), 4);
        host.publish(new CalciteV1TaskRehearsal.Binding(OLD, 9));
        int marker = (int) engine.instance.export("calcite_v1_plugin_abi").apply()[0];
        var load = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, true, 1, 0);
        var noLoan = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 2, 1);
        try (var core = new CalciteV1Core(new CalciteV1.Invocation(load, 0, 1), ID, new byte[0])) {
            int status = engine.invoke("calcite_v1_on_load", load, core, load.raw()).status;
            verify(marker == 65537 && status == 0, "load");
            System.out.printf("abi=%d load=%d%n", marker, status);
        }
        try (var core = new CalciteV1Core(new CalciteV1.Invocation(noLoan, 0, 1), ID, new byte[] {8})) {
            var result = engine.execute(noLoan, core, 0, OLD, 1);
            scheduled("no-loan", result, CalciteV1.UNSUPPORTED, "");
        }
        verify(host.lend(100, new byte[] {9}, (ctx, core) -> {
            var got = engine.execute(ctx, core, 0, NEW, 1);
            scheduled("stale-player", got, -3, "");
            return got.status;
        }) == -3, "stale return");
        verify(host.lend(100, new byte[] {0, (byte) 255, 66}, (ctx, core) -> {
            var got = engine.execute(ctx, core, 0, OLD, 3);
            scheduled("scheduled", got, 0, "0900000002000007");
            return got.status;
        }) == 0, "accepted return");
        ready(host, "before-barrier", false, List.of());
        var refused = host.barrier();
        verify(refused.isEmpty(), "barrier");
        System.out.printf("barrier rejected=%d%n", refused.size());
        ready(host, "configuration", true, List.of());
        ready(host, "ready", false, List.of(FIRST));
        host.publish(new CalciteV1TaskRehearsal.Binding(OLD, 22));
        verify(host.take(101, FIRST, false, (delivery, ctx, core) -> {
            verify(delivery.kind() == 2 && delivery.target() == 0xffff_ffffL && delivery.region() == 22
                    && delivery.sessionHandle() == OLD, "owner and callback");
            var result = engine.execute(ctx, core, delivery.kind(), delivery.target(), delivery.inputLength());
            String reply = HEX.formatHex(result.output);
            verify(result.status == 0 && reply.equals("ffffffff0000000000ff42"), "actual guest reply");
            System.out.printf("task kind=%d region=%d session=%d status=%d reply=%s%n", delivery.kind(),
                    delivery.region(), delivery.sessionHandle(), result.status, reply);
            return result.status;
        }).orElseThrow() == 0, "firing");
        ready(host, "once", false, List.of());

        var detached = CalciteV1.ContextToken.make(CalciteV1.Scope.REGION, false, 6, 1);
        try (var core = new CalciteV1Core(new CalciteV1.Invocation(detached, 0, 1), ID, new byte[0])) {
            cancellation("cancel-no-loan", engine.execute(detached, core, 1, COMMITTED_HANDLE, 0), -4);
            cancellation("cancel-wrong-kind", engine.execute(detached, core, 1, OLD, 0), -2);
        }
        engine.schedule(host, "cancel-committed-schedule", (byte) 5, "1600000002000007");
        barrier(host, "commit");
        engine.edit(host, "cancel-stale", 1, 0x0700_0007_0000_0016L, -3);
        engine.edit(host, "cancel-rollback", 3, COMMITTED_HANDLE, -1);
        ready(host, "rollback-still-ready", 105, false, List.of(COMMITTED));
        engine.edit(host, "cancel-accepted", 1, COMMITTED_HANDLE, 0);
        engine.edit(host, "cancel-duplicate", 1, COMMITTED_HANDLE, -3);
        ready(host, "cancel-still-listed", 105, false, List.of(COMMITTED));
        noFiring(host, "cancel-before-barrier", COMMITTED);
        barrier(host, "cancel-barrier");
        ready(host, "cancel-removed", 105, false, List.of());
        noFiring(host, "cancel-after-barrier", COMMITTED);

        engine.schedule(host, "cancel-provisional-schedule", (byte) 7, "1600000003000007");
        host.publish(new CalciteV1TaskRehearsal.Binding(OLD, 9));
        engine.edit(host, "cancel-provisional-after-move", 1, PROVISIONAL_HANDLE, 0);
        engine.edit(host, "cancel-in-same-loan", 4, OLD, 0);
        barrier(host, "provisional-barrier");
        ready(host, "provisional-removed", 105, false, List.of());
        noFiring(host, "provisional-never-fired", PROVISIONAL);
    }
}
