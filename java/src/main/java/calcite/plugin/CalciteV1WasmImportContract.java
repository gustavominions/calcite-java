package calcite.plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import calcite.plugin.CalciteV1WasmExportPreview.Signature;

/**
 * The pinned calcite_v1 Wasm host import signatures, lowered from the generated logical catalog.
 * This describes declarations and scalar carriers only; it does not dispatch or grant any import.
 */
public final class CalciteV1WasmImportContract {
    public static final String MODULE = CalciteV1Catalog.IMPORT_MODULE;
    private static final List<Entry> IMPORTS = lower();
    private static final Map<String, Entry> NAMES = index();

    private CalciteV1WasmImportContract() {}

    public static final class Entry {
        private final int id;
        private final String name;
        private final Signature signature;
        private final long wideMask;

        private Entry(int id, String name, String parameters) {
            if (parameters.length() > 63) throw new IllegalStateException("oversized ABI declaration");
            this.id = id;
            this.name = name;
            signature = new Signature(parameters, "i");
            long wide = 0;
            for (int slot = 0; slot < parameters.length(); slot++) {
                char kind = parameters.charAt(slot);
                if (kind == 'I' || kind == 'F') wide |= 1L << slot;
            }
            wideMask = wide;
        }

        public int id() { return id; }
        public String name() { return name; }
        public Signature signature() { return signature; }

        /** Bit k is set iff parameter k occupies a 64-bit scalar carrier, including the context. */
        public long wideMask() { return wideMask; }

        /**
         * Projects one already supplied scalar slot to dispatch argument bits: zero-extend the
         * low 32 bits for i32/f32, otherwise preserve all bits. No conversion of floats, pointer
         * lookup, array reads, token acceptance, or authorization is done here.
         */
        public long argumentBits(int slot, long raw) {
            Objects.checkIndex(slot, signature.parameters().length());
            return ((wideMask >>> slot) & 1L) == 0 ? Integer.toUnsignedLong((int) raw) : raw;
        }
    }

    /** Known imports only, in ABI ID order. Not a set of implemented or allowed functions. */
    public static List<Entry> all() { return IMPORTS; }

    public static Optional<Entry> byId(int id) {
        return id < 0 || id >= IMPORTS.size() ? Optional.empty() : Optional.of(IMPORTS.get(id));
    }

    /** Only the exact calcite_v1 module and exact known name match this catalog. */
    public static Optional<Entry> byName(String module, String name) {
        return MODULE.equals(module) && name != null ? Optional.ofNullable(NAMES.get(name)) : Optional.empty();
    }

    private static List<Entry> lower() {
        var out = new ArrayList<Entry>(CalciteV1Catalog.FUNCTIONS.size());
        for (var f : CalciteV1Catalog.FUNCTIONS) {
            if (f.id() != out.size()) throw new IllegalStateException("non-dense ABI function identifiers");
            var parameters = new StringBuilder("I"); // ctx as u64
            for (var p : f.parameters()) parameters.append(wire(p.type(), false));
            if (!f.resultType().isEmpty()) parameters.append(wire(f.resultType(), true));
            out.add(new Entry(f.id(), f.name(), parameters.toString()));
        }
        // The separately pinned synced extension keeps the base generated catalog stable.
        for (int id = out.size(); id < CalciteV1SyncedCatalog.FUNCTIONS.size(); id++) {
            var f = CalciteV1SyncedCatalog.FUNCTIONS.get(id);
            if (f.id() != out.size()) throw new IllegalStateException("non-dense synced ABI identifiers");
            var parameters = new StringBuilder("I");
            for (var p : f.parameters()) parameters.append(wire(p.type(), false));
            if (!f.resultType().isEmpty()) parameters.append(wire(f.resultType(), true));
            out.add(new Entry(f.id(), f.name(), parameters.toString()));
        }
        return List.copyOf(out);
    }

    private static Map<String, Entry> index() {
        var table = new HashMap<String, Entry>();
        for (var entry : IMPORTS)
            if (table.putIfAbsent(entry.name(), entry) != null)
                throw new IllegalStateException("duplicate ABI import name");
        return Map.copyOf(table);
    }

    private static String wire(String type, boolean output) {
        // A scalar result in linear memory adds an i32 out pointer, not a scalar return value.
        return switch (type) {
            case "i32", "u32", "bool" -> "i";
            case "i64", "u64" -> output ? "i" : "I";
            case "f32" -> output ? "i" : "f";
            case "f64" -> output ? "i" : "F";
            case "event", "provider" -> {
                if (output) throw new IllegalStateException("unsupported ABI output type " + type);
                yield "i";
            }
            case "str", "bytes" -> "ii";
            default -> {
                if (type.startsWith("enum:")) yield "i";
                if (type.startsWith("handle:")) yield output ? "i" : "I";
                if (type.startsWith("layout:") || type.startsWith("layouts:")) yield "ii";
                throw new IllegalStateException("unknown ABI declaration type " + type);
            }
        };
    }
}
