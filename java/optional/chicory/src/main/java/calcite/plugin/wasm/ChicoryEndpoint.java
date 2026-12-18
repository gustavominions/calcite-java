package calcite.plugin.wasm;

import calcite.plugin.CalciteV1;
import calcite.plugin.CalciteV1Catalog;
import calcite.plugin.CalciteV1Core;
import calcite.plugin.CalciteV1WasmExportPreview.AbiMarker;
import com.dylibso.chicory.runtime.ByteArrayMemory;
import com.dylibso.chicory.runtime.HostFunction;
import com.dylibso.chicory.runtime.ImportValues;
import com.dylibso.chicory.runtime.Instance;
import com.dylibso.chicory.wasm.Parser;
import com.dylibso.chicory.wasm.types.FunctionType;
import com.dylibso.chicory.wasm.types.MemoryLimits;
import com.dylibso.chicory.wasm.types.ValType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Experimental single-threaded endpoint for the bounded straight-line profile; not a server loader. */
public final class ChicoryEndpoint implements AutoCloseable {
    public record Result(int status, byte[] output, List<CalciteV1Core.Log> logs) {}
    private enum State { NEW, LOADED, CLOSED }
    private static final byte[] EMPTY = new byte[0];
    private final Thread owner = Thread.currentThread();
    private final String id;
    private final Instance instance;
    private final boolean canUnload;
    // Scratch is reused. Only the validated guest range is transferred across the ABI.
    private final byte[] scratch = new byte[StraightLineProfile.PAGE];
    private CalciteV1Core active;
    private CalciteV1.ContextToken token;
    private long serial;
    private State state = State.NEW;
    private byte[] targets = EMPTY;

    public ChicoryEndpoint(String id, byte[] bytes) {
        this.id = Objects.requireNonNull(id);
        if (id.isEmpty() || id.length() > 64) throw new IllegalArgumentException("plugin identifier limit");
        if (bytes.length > StraightLineProfile.MAX_MODULE_BYTES) throw new IllegalArgumentException("module byte limit");
        byte[] module = bytes.clone(); // validation and interpretation operate on the same snapshot
        canUnload = StraightLineProfile.check(module);
        var imports = ImportValues.builder();
        for (var h : StraightLineProfile.HOST) {
            var params = new ArrayList<ValType>();
            for (char c : h.signature().parameters().toCharArray()) params.add(c == 'I' ? ValType.I64 : ValType.I32);
            var type = FunctionType.of(params, List.of(ValType.I32));
            imports.addFunction(new HostFunction(CalciteV1Catalog.IMPORT_MODULE, h.name(), type,
                    (caller, args) -> new long[] {imported(caller, h.id(), args)}));
        }
        instance = Instance.builder(Parser.parse(module))
                .withStart(false).withMemoryFactory(ByteArrayMemory::new)
                .withMemoryLimits(new MemoryLimits(1, 1)).withImportValues(imports.build()).build();
        if (instance.memory().pages() != 1 || instance.memory().maximumPages() != 1)
            throw new IllegalStateException("incorrect engine page limit");
        int abi = (int) instance.export(StraightLineProfile.ABI).apply()[0];
        if (!new AbiMarker(abi).hasKnownMajor()) throw new IllegalArgumentException("unsupported ABI major");
    }

    public Result load(byte[] input) {
        check(State.NEW);
        var result = invoke(StraightLineProfile.LOAD, true, 0, 0, input);
        if (result.status() >= 0) {
            targets = result.output().clone();
            state = State.LOADED;
        } else state = State.CLOSED;
        return result;
    }

    public Result call(int kind, long target, byte[] input) {
        check(State.LOADED);
        return invoke(StraightLineProfile.CALL, false, kind, target, input);
    }

    public Result unload() {
        check(State.LOADED);
        try {
            if (!canUnload) return new Result(0, EMPTY, List.of());
            var result = invoke(StraightLineProfile.UNLOAD, false, 0, 0, EMPTY);
            return result.status() == CalciteV1.UNSUPPORTED ? new Result(0, result.output(), result.logs()) : result;
        } finally { targets = EMPTY; state = State.CLOSED; }
    }

    private void check(State required) {
        if (Thread.currentThread() != owner || state != required || active != null)
            throw new IllegalStateException("wrong thread, endpoint state, or re-entry");
    }

    private Result invoke(String export, boolean loading, int kind, long target, byte[] input) {
        Objects.requireNonNull(input);
        if (input.length > StraightLineProfile.PAGE) throw new IllegalArgumentException("input exceeds one page");
        if (++serial > 0xffff_ffffL) { state = State.CLOSED; throw new IllegalStateException("token budget exhausted"); }
        token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL, loading, (int)serial, serial);
        // Core dispatch requires the core gate; this partial profile must not advertise a full feature to guests.
        try (var ctx = new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), id, input, targets)) {
            active = ctx;
            long[] args = export.equals(StraightLineProfile.CALL)
                    ? new long[] {token.raw(), Integer.toUnsignedLong(kind), target, input.length}
                    : new long[] {token.raw()};
            int status = (int) instance.export(export).apply(args)[0];
            return new Result(status, ctx.output(), ctx.logs());
        } catch (RuntimeException e) {
            state = State.CLOSED; // an engine error poisons this experimental instance
            throw e;
        } finally { active = null; token = null; }
    }

    private int imported(Instance caller, int fid, long[] args) {
        if (Thread.currentThread() != owner || active == null || caller != instance || args[0] != token.raw())
            return CalciteV1.STALE_CONTEXT;
        if (fid == 1) return 0; // no complete official feature, including "core", is implemented
        long[] flat = new long[args.length - 1];
        for (int i = 0; i < flat.length; i++) {
            boolean wide = (fid == 8 && i < 2) || fid == 9;
            flat[i] = wide ? args[i + 1] : Integer.toUnsignedLong((int) args[i + 1]);
        }
        long ptr = 0, size = 0;
        if (fid == 0) { ptr = flat[0]; size = 4; }
        else if (fid >= 3 && fid != 9) {
            int idx = switch (fid) { case 4 -> 1; case 8 -> 3; default -> 0; };
            ptr = flat[idx]; size = flat[idx + 1];
        }
        boolean fits = size == 0 || (size <= scratch.length && ptr <= scratch.length - size);
        if (fits && size > 0 && (fid == 7 || fid == 4)) {
            byte[] data = caller.memory().readBytes((int)ptr, (int)size);
            System.arraycopy(data, 0, scratch, (int)ptr, (int)size);
        }
        int status = active.dispatch(fid, token, scratch, flat);
        if (fits && size > 0) {
            int n = switch (fid) {
                case 0 -> status == 0 ? 4 : 0;
                case 3, 5, 6, 8, 135 -> status > 0 && status <= size ? status : 0;
                default -> 0;
            };
            if (n > 0) caller.memory().write((int)ptr, scratch, (int)ptr, n);
        }
        return status;
    }

    /** Discard without executing guest code. Call unload() explicitly for the optional callback. */
    @Override public void close() {
        if (Thread.currentThread() != owner || active != null) throw new IllegalStateException("endpoint is busy or foreign");
        targets = EMPTY;
        state = State.CLOSED;
    }
}
