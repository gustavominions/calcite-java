package calcite.plugin;

import java.util.StringJoiner;
import static calcite.plugin.CalciteV1WasmImportContract.*;

public final class CalciteV1WasmImportContractTest {
    public static void main(String[] args) {
        equal(199, all().size());
        System.out.printf("module %s imports=%d%n", MODULE, all().size());
        for (int id = 0; id < all().size(); id++) {
            var f = all().get(id);
            if (f != byId(id).orElseThrow() || f != byName(MODULE, f.name()).orElseThrow())
                throw new AssertionError("inconsistent dense and named tables");
            equal(id, f.id());
            equal(CalciteV1Catalog.FUNCTIONS.get(id).name(), f.name());
            equal("i", f.signature().results());
            var raw = new StringJoiner(",");
            for (int slot = 0; slot < f.signature().parameters().length(); slot++) {
                long synthetic = 0xfedcba9889abcdefL ^ ((long) slot << 32) ^ slot;
                raw.add(Long.toUnsignedString(f.argumentBits(slot, synthetic)));
            }
            System.out.printf("%d %s (%s)->%s wide=%s raw=%s%n", f.id(), f.name(),
                    f.signature().parameters(), f.signature().results(), Long.toUnsignedString(f.wideMask()), raw);
        }

        equal(true, byId(-1).isEmpty());
        equal(true, byId(199).isEmpty());
        equal(true, byId(Integer.MAX_VALUE).isEmpty());
        equal(true, byName("env", "log").isEmpty());
        equal(true, byName("Calcite_v1", "log").isEmpty());
        equal(true, byName(MODULE, "LOG").isEmpty());
        equal(true, byName(MODULE, "calx_write").isEmpty());
        equal(true, byName(MODULE, "possible_future_import").isEmpty());
        equal(true, byName("calx", "registration").isEmpty());
        System.out.printf("first unknown id=%d upstream stub status=%d%n", all().size(), CalciteV1.UNSUPPORTED);
        simpleShapes();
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
