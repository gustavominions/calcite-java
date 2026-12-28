package calcite.plugin;

import java.util.StringJoiner;
import static calcite.plugin.CalciteV1WasmImportContract.*;

public final class CalciteV1WasmImportContractTest {
    public static void main(String[] args) {
        if (args.length > 1 || args.length == 1 && !args[0].equals("--synced") && !args[0].equals("--published") && !args[0].equals("--latest"))
            throw new IllegalArgumentException("expected no arguments, --synced, --published or --latest");
        equal(199, CalciteV1Catalog.FUNCTIONS.size());
        equal(205, CalciteV1SyncedCatalog.FUNCTIONS.size());
        equal(205, all().size());
        int referenceCount = args.length == 0 ? 199 : args[0].equals("--synced") ? 205 : args[0].equals("--published") ? 276 : 427;
        System.out.printf("module %s imports=%d%n", MODULE, referenceCount);
        for (int id = 0; id < CalciteV1PublishedImports.ALL.size(); id++) {
            var f = CalciteV1PublishedImports.ALL.get(id);
            if (id < 205 && (f != byId(id).orElseThrow() || f != byName(MODULE, f.name()).orElseThrow()))
                throw new AssertionError("inconsistent dense and named tables");
            equal(id, f.id());
            if (id < 199) equal(CalciteV1Catalog.FUNCTIONS.get(id).name(), f.name());
            if (id < 205) equal(CalciteV1SyncedCatalog.FUNCTIONS.get(id).name(), f.name());
            equal("i", f.signature().results());
            var raw = new StringJoiner(",");
            for (int slot = 0; slot < f.signature().parameters().length(); slot++) {
                long synthetic = 0xfedcba9889abcdefL ^ ((long) slot << 32) ^ slot;
                raw.add(Long.toUnsignedString(f.argumentBits(slot, synthetic)));
            }
            if (id < referenceCount) System.out.printf("%d %s (%s)->%s wide=%s raw=%s%n", f.id(), f.name(),
                    f.signature().parameters(), f.signature().results(), Long.toUnsignedString(f.wideMask()), raw);
        }

        equal(true, byId(-1).isEmpty());
        equal(true, CalciteV1Catalog.function(199) == null);
        equal(true, byId(205).isEmpty());
        equal(true, byId(Integer.MAX_VALUE).isEmpty());
        equal(true, byName("env", "log").isEmpty());
        equal(true, byName("Calcite_v1", "log").isEmpty());
        equal(true, byName(MODULE, "LOG").isEmpty());
        equal(true, byName(MODULE, "calx_write").isEmpty());
        equal(true, byName(MODULE, "possible_future_import").isEmpty());
        equal(true, byName("calx", "registration").isEmpty());
        System.out.printf("first unknown id=%d upstream stub status=%d%n", referenceCount, CalciteV1.UNSUPPORTED);
        simpleShapes();
        for (var f : CalciteV1PublishedImports.ALL) {
            equal(f, declaredAt(1, f.sinceMinor(), MODULE, f.name()).orElseThrow());
            equal(true, declaredAt(1, f.sinceMinor() - 1, MODULE, f.name()).isEmpty());
            equal(f.sinceMinor() <= 1, byId(f.id()).isPresent());
            equal(f.sinceMinor() <= 1, byName(MODULE, f.name()).isPresent());
        }
        equal(427, CalciteV1PublishedImports.ALL.size());
        equal(26,publishedMinor()); equal(82,publishedEvents().size()); equal(16,publishedProviders().size());
        var interactive=declaredAt(1,25,MODULE,"inventory_set_virtual_interactive").orElseThrow();
        equal(425,interactive.id());equal("IIII",interactive.signature().parameters());equal(97,interactive.scopesMask());
        equal(5,interactive.featureBit());equal(6,interactive.capabilityBit());equal(3,interactive.arity());equal("u64 u64 u64 u64",interactive.nativeWire());
        var event=publishedEvents().get(61);equal("virtual_menu",event.name());equal(4,event.sinceMinor());equal(1,event.scopesMask());
        equal(5,event.featureBit());equal(false,event.cancellable());equal(11,event.fields().size());
        equal(new CalciteV1Catalog.Field("inventory","handle:inventory",false,true),event.fields().getLast());
        equal(true,byId(425).isEmpty());equal(true,byName(MODULE,interactive.name()).isEmpty());
        equal("IIii", declaredAt(1, 3, MODULE, "connection_info").orElseThrow().signature().parameters());
        equal("IIiiIiii", declaredAt(1, 3, MODULE, "storage_file_read_at").orElseThrow().signature().parameters());
        equal(275, declaredAt(1, 17, MODULE, "event_flags").orElseThrow().id());
        equal(true, declaredAt(1, 27, MODULE, "log").isEmpty());
        equal(true, declaredAt(2, 0, MODULE, "log").isEmpty());
    }

    private static void simpleShapes() {
        check("log", "Iiii", 0b1);
        check("has_feature", "Ii", 0b1);
        check("server_tick", "Ii", 0b1); // i64 result goes to an i32 pointer
        check("player_name", "IIii", 0b11); // handle is i64; variable result supplies ptr+capacity
        check("entity_damage", "IIfII", 0b11011);
        check("worldgen_density", "IIiiii", 0b11); // f64 result also goes to an i32 pointer
        check("world_set_border_center", "IIFF", 0b1111);
        var damage = byName(MODULE, "entity_damage").orElseThrow();
        long snan = 0xfe01ab877f800001L;
        equal(0x7f800001L, damage.argumentBits(2, snan));  // preserve f32 payload bits
        equal(snan, damage.argumentBits(0, snan));
        var border = byName(MODULE, "world_set_border_center").orElseThrow();
        equal(0x7ff0000000000001L, border.argumentBits(2, 0x7ff0000000000001L)); // f64 payload
        var log = byName(MODULE, "log").orElseThrow();
        equal(0xffffffffL, log.argumentBits(2, -1L)); // guest pointer bits, not a memory access
        for (int invalid : new int[]{-1, log.signature().parameters().length(), 100}) {
            try {
                log.argumentBits(invalid, 0);
                throw new AssertionError("accepted invalid scalar slot");
            } catch (IndexOutOfBoundsException expected) { /* wrong arity index */ }
        }
    }

    private static void check(String name, String params, long mask) {
        var f = byName(MODULE, name).orElseThrow();
        equal(params, f.signature().parameters());
        equal(mask, f.wideMask());
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
