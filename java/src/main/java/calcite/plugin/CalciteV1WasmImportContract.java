package calcite.plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import calcite.plugin.CalciteV1WasmExportPreview.Signature;

/**
 * The pinned Calx Wasm signatures, with a separate linkable table for this host's ABI.
 * This describes declarations and scalar carriers only; it does not dispatch or grant any import.
 */
public final class CalciteV1WasmImportContract {
    public static final String MODULE = CalciteV1Catalog.IMPORT_MODULE;
    private static final List<Entry> PUBLISHED = CalciteV1PublishedImports.ALL;
    private static final Map<String, Entry> NAMES = index();
    // Publishing a newer schema must not expand the dispatch table.
    private static final List<Entry> IMPORTS = PUBLISHED.subList(0, CalciteV1SyncedCatalog.FUNCTIONS.size());

    private CalciteV1WasmImportContract() {}

    public static final class Entry {
        private final int id, sinceMinor;
        private final String name;
        private final Signature signature;
        private final long wideMask;

        Entry(int id, String name, int sinceMinor, String parameters) {
            if (parameters.length() > 63) throw new IllegalStateException("oversized ABI declaration");
            this.id = id;
            this.sinceMinor = sinceMinor;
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
        public int sinceMinor() { return sinceMinor; }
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
        return declaredAt(CalciteV1Catalog.ABI_MAJOR, CalciteV1Catalog.ABI_MINOR, module, name)
                .filter(f -> f.id() < IMPORTS.size());
    }

    /** Source declarations at a specified ABI version, not a permission or a host binding. */
    public static Optional<Entry> declaredAt(int major, int minor, String module, String name) {
        if (major != CalciteV1PublishedImports.MAJOR || minor < 0 || minor > CalciteV1PublishedImports.MINOR
                || !MODULE.equals(module) || name == null) return Optional.empty();
        var f = NAMES.get(name);
        return f != null && f.sinceMinor() <= minor ? Optional.of(f) : Optional.empty();
    }

    /** Resolve a general guest import against the active host only; never link newer declarations. */
    public static Entry requireHostImport(CalciteV1WasmImports.Import request) {
        if (request.kind() == CalciteV1WasmImports.Kind.FUNCTION && MODULE.equals(request.module())) {
            var f = NAMES.get(request.name());
            if (f != null) {
                if (f.sinceMinor() <= CalciteV1Catalog.ABI_MINOR) {
                    if (f.id() < IMPORTS.size()) return f;
                    throw new IllegalArgumentException("unsupported Wasm import");
                }
                throw new IllegalArgumentException("Wasm import " + f.name() + " requires ABI "
                        + CalciteV1PublishedImports.MAJOR + "." + f.sinceMinor() + "; host is "
                        + CalciteV1Catalog.ABI_MAJOR + "." + CalciteV1Catalog.ABI_MINOR);
            }
        }
        throw new IllegalArgumentException("unsupported Wasm import");
    }

    private static Map<String, Entry> index() {
        var table = new HashMap<String, Entry>();
        for (var entry : PUBLISHED)
            if (table.putIfAbsent(entry.name(), entry) != null)
                throw new IllegalStateException("duplicate ABI import name");
        return Map.copyOf(table);
    }
}
