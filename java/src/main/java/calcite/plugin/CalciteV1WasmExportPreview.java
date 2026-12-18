package calcite.plugin;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Detached view of the pinned Calcite v1 Wasm export contract. It does not open an engine or
 * validate or execute a module, and its results are not permission to load or trust one.
 */
public final class CalciteV1WasmExportPreview {
    private static final List<Expected> CONTRACT = List.of(
            new Expected("calcite_v1_plugin_abi", new Signature("", "i"), true),
            new Expected("calcite_v1_on_load", new Signature("I", "i"), true),
            new Expected("calcite_v1_on_unload", new Signature("I", "i"), false),
            new Expected("calcite_v1_on_call", new Signature("IiIi", "i"), true));
    public static final String MEMORY_EXPORT = "memory";
    public static final int HOST_ABI_BITS = (CalciteV1Catalog.ABI_MAJOR << 16) | CalciteV1Catalog.ABI_MINOR;

    private CalciteV1WasmExportPreview() {}

    public sealed interface ExportType permits Signature, OtherExport {}

    /**
     * Ordered value types from an already decoded declaration, in the pinned table's notation:
     * i = i32, I = i64, f = f32, F = f64. Other codes do not match the Calcite export contract.
     * This is not an implementation of WebAssembly's validation rules.
     */
    public record Signature(String parameters, String results) implements ExportType {
        public Signature {
            Objects.requireNonNull(parameters);
            Objects.requireNonNull(results);
        }
    }

    public enum OtherExport implements ExportType { MEMORY, TABLE, GLOBAL, TAG }

    public record Expected(String symbol, Signature signature, boolean required) {}

    /** In pinned lookup order, independently of the module's export declaration order. */
    public static List<Expected> expected() { return CONTRACT; }

    public sealed interface Result permits Matching, Rejected {}

    /** Matching known signatures only. Memory and unload are optional in the original lookup. */
    public record Matching(boolean hasUnloadFunction, boolean hasExportedMemory) implements Result {}

    public enum Problem { MISSING_EXPORT, EXPORT_SHAPE }

    public record Rejected(Problem problem, String exportName) implements Result {}

    /**
     * Checks exact-case keys of caller-supplied export descriptions, not bytes or handles. The
     * map must remain stable during inspection. Unrelated exported names are not examined.
     */
    public static Result inspect(Map<String, ? extends ExportType> declarations) {
        Objects.requireNonNull(declarations);
        boolean unload = false;
        for (Expected want : CONTRACT) {
            // Upstream export_func returns false both for missing exports and for non-functions.
            if (!(declarations.get(want.symbol()) instanceof Signature actual)) {
                if (want.required()) return new Rejected(Problem.MISSING_EXPORT, want.symbol());
            } else if (!want.signature().equals(actual)) {
                return new Rejected(Problem.EXPORT_SHAPE, want.symbol());
            } else if (!want.required()) {
                unload = true;
            }
        }
        return new Matching(unload, declarations.get(MEMORY_EXPORT) == OtherExport.MEMORY);
    }

    /**
     * Decodes supplied bits as an observed/synthetic i32 marker result, not a manifest claim.
     * The original checks only its major version after it calls the separate marker export.
     * Constructing this value does not obtain, authenticate or run that marker.
     */
    public record AbiMarker(int bits) {
        public int major() { return bits >>> 16; }
        public int minor() { return bits & 0xffff; }
        public boolean hasKnownMajor() { return major() == CalciteV1Catalog.ABI_MAJOR; }
    }
}
