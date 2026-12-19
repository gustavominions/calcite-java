package calcite.plugin;

import java.util.Objects;

/** Exact wire bits and gate ordering used by upstream ABI, not a native or Wasm runtime. */
public final class CalciteV1 {
    public static final int OK = 0;
    public static final int UNSUPPORTED = -4;
    public static final int WRONG_SCOPE = -5;
    public static final int WRONG_PHASE = -6;
    public static final int MISSING_CAPABILITY = -7;
    public static final int STALE_CONTEXT = -8;
    private static final long U32 = 0xffff_ffffL;
    private static final int U24 = 0xff_ffff;

    private CalciteV1() {}

    public enum Scope {
        REGION(1), GLOBAL(2), WORLDGEN(3), NET(4), STORAGE(5);
        final int code;
        Scope(int code) { this.code = code; }
        public int code() { return code; }
        public int bit() { return 1 << (code - 1); }
    }

    public record Handle(long raw) {
        /** Mirrors the upstream bit masking for unsigned 32-bit source arguments. */
        public static Handle make(int kind, long index, int generation) {
            return new Handle(((kind & 0xffL) << 56) | ((generation & (long) U24) << 32) | (index & U32));
        }

        public int kind() { return (int) (raw >>> 56); }
        public int generation() { return (int) ((raw >>> 32) & U24); }
        public long index() { return raw & U32; }
        public boolean isNull() { return raw == 0; }
        public boolean isKind(int expected) { return expected != 0 && kind() == expected; }
    }

    public record ContextToken(long raw) {
        public static ContextToken make(Scope scope, boolean load, int serial, long slot) {
            return make(Objects.requireNonNull(scope).code, load, serial, slot);
        }

        public static ContextToken make(int scope, boolean load, int serial, long slot) {
            return new ContextToken((load ? 1L << 60 : 0)
                    | ((scope & 0xfL) << 56) | ((serial & (long) U24) << 32) | (slot & U32));
        }

        public int scope() { return (int) ((raw >>> 56) & 0xf); }
        public int serial() { return (int) ((raw >>> 32) & U24); }
        public int flags() { return (int) (raw >>> 60); }
        public boolean inLoad() { return (flags() & 1) != 0; }
        public long slot() { return raw & U32; }
    }

    public record Invocation(ContextToken token, long granted, long features) {
        public Invocation {
            Objects.requireNonNull(token);
        }
    }

    public static int scopeBit(int scope) { return scope >= 1 && scope <= 5 ? 1 << (scope - 1) : 0; }

    /**
     * Gate order from src/plugin/abi_v1.calx. The caller must supply the exact invocation
     * already looked up in live host state. A success only permits the registered dispatch,
     * and does not mean the Java port implements the function.
     */
    public static int checkCall(int id, ContextToken offered, Invocation invocation) {
        if (id >= 199 && id <= 204) {
            var f = CalciteV1SyncedCatalog.FUNCTIONS.get(id);
            if (offered == null || invocation == null || !offered.equals(invocation.token())) return STALE_CONTEXT;
            var token = invocation.token();
            if ((f.scopesMask() & scopeBit(token.scope())) == 0) return WRONG_SCOPE;
            if (f.loadOnly() && !token.inLoad()) return WRONG_PHASE;
            if ((invocation.features() & (1L << f.featureBit())) == 0) return UNSUPPORTED;
            if (f.capabilityBit() >= 0 && (invocation.granted() & (1L << f.capabilityBit())) == 0)
                return MISSING_CAPABILITY;
            return OK;
        }
        var f = CalciteV1Catalog.function(id);
        if (f == null) return UNSUPPORTED;
        if (offered == null || invocation == null || !offered.equals(invocation.token())) return STALE_CONTEXT;
        var token = invocation.token();
        if ((f.scopesMask() & scopeBit(token.scope())) == 0) return WRONG_SCOPE;
        if (f.loadOnly() && !token.inLoad()) return WRONG_PHASE;
        if ((invocation.features() & (1L << f.featureBit())) == 0) return UNSUPPORTED;
        if (f.capabilityBit() >= 0 && (invocation.granted() & (1L << f.capabilityBit())) == 0)
            return MISSING_CAPABILITY;
        return OK;
    }
}
