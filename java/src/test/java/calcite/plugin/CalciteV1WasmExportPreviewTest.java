package calcite.plugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import static calcite.plugin.CalciteV1WasmExportPreview.*;

public final class CalciteV1WasmExportPreviewTest {
    private static final String ABI = "calcite_v1_plugin_abi", LOAD = "calcite_v1_on_load",
            UNLOAD = "calcite_v1_on_unload", CALL = "calcite_v1_on_call";

    public static void main(String[] args) {
        goldenMetadata();
        lookupRules();
    }

    private static void goldenMetadata() {
        List<Expected> contract = expected();
        equal(List.of(ABI, LOAD, UNLOAD, CALL), contract.stream().map(Expected::symbol).toList());
        equal(CalciteV1Catalog.EXPORTS.stream().filter(e -> !e.nativeOnly())
                .map(CalciteV1Catalog.Export::symbol).toList(), contract.stream().map(Expected::symbol).toList());
        for (int index = 0; index < contract.size(); index++) {
            var e = contract.get(index);
            System.out.printf("export %d %s %s %s required=%d%n", index, e.symbol(), kinds(e.signature().parameters()),
                    kinds(e.signature().results()), e.required() ? 1 : 0);
        }
        System.out.println("numeric kinds " + kinds("iIfF"));
        var host = new AbiMarker(HOST_ABI_BITS);
        equal(0x00010001, host.bits());
        equal(true, host.hasKnownMajor());
        System.out.printf("host marker bits=%d major=%d minor=%d%n", host.bits(), host.major(), host.minor());
        int[] bits = {0, 0xffff, 0x10000, 0x10001, 0x1ffff, 0x20000, 0xffff0001, 0xffffffff};
        boolean[] accepted = {false, false, true, true, true, false, false, false};
        for (int index = 0; index < bits.length; index++) {
            var described = new AbiMarker(bits[index]);
            equal(accepted[index], described.hasKnownMajor());
            System.out.printf("candidate marker bits=%s major=%d minor=%d known=%d%n",
                    Integer.toUnsignedString(described.bits()), described.major(), described.minor(),
                    described.hasKnownMajor() ? 1 : 0);
        }
        equal(65535, new AbiMarker(-1).major());
        equal(65535, new AbiMarker(-1).minor());
    }

    private static String kinds(String spelling) {
        if (spelling.isEmpty()) return "-";
        var out = new StringJoiner(",");
        for (char k : spelling.toCharArray()) {
            out.add(switch (k) {
                case 'i' -> "0";
                case 'I' -> "1";
                case 'f' -> "2";
                case 'F' -> "3";
                default -> throw new AssertionError("not a numeric signature: " + k);
            });
        }
        return out.toString();
    }

    private static void lookupRules() {
        equal(new Rejected(Problem.MISSING_EXPORT, ABI), inspect(Map.of()));
        Map<String, ExportType> good = Map.of(
                ABI, new Signature("", "i"), LOAD, new Signature("I", "i"), CALL, new Signature("IiIi", "i"));
        equal(new Matching(false, false), inspect(good));
        var declared = new HashMap<>(good);
        declared.put("memory", OtherExport.MEMORY);
        declared.put(UNLOAD, new Signature("I", "i"));
        declared.put("calcite_v1_bind", OtherExport.GLOBAL);
        equal(new Matching(true, true), inspect(declared));

        declared = new HashMap<>(good);
        declared.put("memory", OtherExport.GLOBAL);
        declared.put("Memory", OtherExport.MEMORY);
        declared.put(UNLOAD, OtherExport.TABLE);
        equal(new Matching(false, false), inspect(declared));
        declared.put("memory", new Signature("", "i"));
        equal(new Matching(false, false), inspect(declared));

        for (String symbol : List.of(ABI, LOAD, CALL)) {
            declared = new HashMap<>(good);
            declared.remove(symbol);
            declared.put(symbol + " ", good.get(symbol));
            equal(new Rejected(Problem.MISSING_EXPORT, symbol), inspect(declared));
            declared.put(symbol, OtherExport.MEMORY);
            equal(new Rejected(Problem.MISSING_EXPORT, symbol), inspect(declared));
            declared.put(symbol, new Signature("r", "i"));
            equal(new Rejected(Problem.EXPORT_SHAPE, symbol), inspect(declared));
        }
        declared = new HashMap<>(good);
        declared.put(ABI, new Signature("", "ii"));
        declared.remove(LOAD);
        declared.put(UNLOAD, new Signature("i", "i"));
        declared.put(CALL, new Signature("iIIi", "i"));
        equal(new Rejected(Problem.EXPORT_SHAPE, ABI), inspect(declared));
        declared.put(ABI, good.get(ABI));
        equal(new Rejected(Problem.MISSING_EXPORT, LOAD), inspect(declared));
        declared.put(LOAD, good.get(LOAD));
        equal(new Rejected(Problem.EXPORT_SHAPE, UNLOAD), inspect(declared));
        declared.put(UNLOAD, OtherExport.TAG);
        equal(new Rejected(Problem.EXPORT_SHAPE, CALL), inspect(declared));

        declared.put(CALL, new Signature("IiIi", ""));
        equal(new Rejected(Problem.EXPORT_SHAPE, CALL), inspect(declared));
        declared.put(CALL, new Signature("IiIi", "I"));
        equal(new Rejected(Problem.EXPORT_SHAPE, CALL), inspect(declared));
        declared.put(CALL, good.get(CALL));
        equal(new Matching(false, false), inspect(declared));
    }

    private static void equal(Object wanted, Object actual) {
        if (!wanted.equals(actual)) throw new AssertionError("expected " + wanted + ", got " + actual);
    }
}
