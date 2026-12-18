package calcite.plugin;

import java.io.ByteArrayOutputStream;
import java.util.HexFormat;
import java.util.List;
import static calcite.plugin.CalciteV1WasmImports.*;

public final class CalciteV1WasmImportsTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) {
        good("no_imports", "0061736d01000000", List.of());
        good("padded_zero", "0061736d010000000282008000", List.of());
        good("skip_payload", "0061736d01000000ff02ffff0a027fff", List.of());
        good("mixed", "0061736d01000000026a080a63616c636974655f7631036c6f6700ffffffff0f03656e760a63616c785f777269746500000178017401700102030178016d0207ffffffffffffffffff010001780167037b010178016504000002cf8004f09090b7000003656e760a63616c785f77726974650000", List.of(
                new Import("calcite_v1", "log", Kind.FUNCTION),
                new Import("env", "calx_write", Kind.FUNCTION),
                new Import("x", "t", Kind.TABLE),
                new Import("x", "m", Kind.MEMORY),
                new Import("x", "g", Kind.GLOBAL),
                new Import("x", "e", Kind.TAG),
                new Import("π", "𐐷", Kind.FUNCTION),
                new Import("env", "calx_write", Kind.FUNCTION)));
        error("no_header", HEX.parseHex("00"), Reason.HEADER, 0, "not a WebAssembly module");
        error("future_header", HEX.parseHex("0061736d02000000"), Reason.VERSION, 4, "not a version 1 WebAssembly module");
        error("section_cut", HEX.parseHex("0061736d010000000280"), Reason.TRUNCATED, 10, "ends early at byte 10");
        error("u32_high", HEX.parseHex("0061736d01000000028080808010"), Reason.NUMBER_TOO_BIG, 9, "a number at byte 9 is too big");
        error("u32_continuation", HEX.parseHex("0061736d01000000028080808080"), Reason.NUMBER_TOO_LONG, 9, "a number at byte 9 is too long");
        error("section_oversize", HEX.parseHex("0061736d010000000201"), Reason.SECTION_OVERRUN, 10, "section 2 at byte 10 runs past the end");
        error("section_unsigned", HEX.parseHex("0061736d01000000ffffffffff0f"), Reason.SECTION_OVERRUN, 14, "section 255 at byte 14 runs past the end");
        error("duplicate_section", HEX.parseHex("0061736d01000000020100020100"), Reason.IMPORT_SECTION_DUPLICATE, 13, "more than one import section");
        error("count_unsigned", HEX.parseHex("0061736d010000000205ffffffff0f"), Reason.IMPORT_COUNT, 10, "4294967295 imports, more than 100000");
        error("count_over", HEX.parseHex("0061736d010000000203a18d06"), Reason.IMPORT_COUNT, 10, "100001 imports, more than 100000");
        error("empty_section", HEX.parseHex("0061736d010000000200"), Reason.TRUNCATED, 10, "ends early at byte 10");
        error("trailing", HEX.parseHex("0061736d01000000020200ff"), Reason.TRAILING_IMPORT_BYTES, 11, "the import section has 1 bytes after its last import");
        error("name_over", HEX.parseHex("0061736d010000000203018108"), Reason.NAME_LENGTH, 11, "a name at byte 11 is longer than 1024 bytes");
        error("name_runs_past_section", HEX.parseHex("0061736d0100000002020101000100"), Reason.TRUNCATED, 12, "ends early at byte 12");
        error("bad_utf8", HEX.parseHex("0061736d0100000002070102c080000000"), Reason.NAME_UTF8, 11, "a name at byte 11 isn't UTF-8");
        error("bad_surrogate", HEX.parseHex("0061736d0100000002080103eda080000000"), Reason.NAME_UTF8, 11, "a name at byte 11 isn't UTF-8");
        error("unknown_kind", HEX.parseHex("0061736d0100000002060101780179ff"), Reason.IMPORT_KIND, 15, "import `x.y` has unknown kind 255");
        error("table_repr", HEX.parseHex("0061736d0100000002070101780179016e"), Reason.TABLE_TYPE, 16, "unsupported table type 110 at byte 16");
        error("limits_flags", HEX.parseHex("0061736d01000000020701017801790208"), Reason.LIMITS_FLAGS, 16, "unknown limits flags 8 at byte 16");
        error("u64_high", HEX.parseHex("0061736d0100000002110101780179020480808080808080808002"), Reason.NUMBER_TOO_BIG, 17, "a number at byte 17 is too big");
        error("u64_continuation", HEX.parseHex("0061736d0100000002110101780179020480808080808080808080"), Reason.NUMBER_TOO_LONG, 17, "a number at byte 17 is too long");
        error("value_type", HEX.parseHex("0061736d0100000002070101780179036e"), Reason.VALUE_TYPE, 16, "unsupported value type 110 at byte 16");
        error("mutability", HEX.parseHex("0061736d0100000002080101780179037f02"), Reason.GLOBAL_MUTABILITY, 17, "global import `x.y` has mutability 2");
        error("tag_attribute", HEX.parseHex("0061736d01000000020701017801790401"), Reason.TAG_ATTRIBUTE, 16, "tag import `x.y` has attribute 1");
        error("proper_stream_required", HEX.parseHex("0061736d010000000208010178017900001f"), Reason.TRAILING_IMPORT_BYTES, 17, "the import section has 1 bytes after its last import");
        bounded();
    }

    private static void good(String label, String hex, List<Import> expected) {
        byte[] input = HEX.parseHex(hex);
        var result = scan(input);
        if (!(result instanceof Complete complete) || !complete.imports().equals(expected))
            throw new AssertionError(label + ": " + result);
        java.util.Arrays.fill(input, (byte) 0);
        if (!complete.imports().equals(expected)) throw new AssertionError(label + ": retained input buffer");
        try {
            complete.imports().add(new Import("x", "y", Kind.GLOBAL));
            throw new AssertionError(label + ": mutable view");
        } catch (UnsupportedOperationException expectedException) { /* immutable */ }
        System.out.printf("%s ok %d%n", label, expected.size());
    }

    private static void error(String label, byte[] input, Reason reason, int offset, String message) {
        var result = scan(input);
        if (!new Failure(reason, offset, message).equals(result)) throw new AssertionError(label + ": " + result);
        System.out.printf("%s error %s%n", label, message);
    }

    private static void leb(ByteArrayOutputStream out, int number) {
        while (number >= 128) {
            out.write((number & 127) | 128);
            number >>>= 7;
        }
        out.write(number);
    }

    private static int lebLength(int number) {
        int length = 1;
        while ((number >>>= 7) != 0) length++;
        return length;
    }

    private static byte[] section(ByteArrayOutputStream payload) {
        var result = new ByteArrayOutputStream(payload.size() + 14);
        result.writeBytes(HEX.parseHex("0061736d0100000002"));
        leb(result, payload.size());
        result.writeBytes(payload.toByteArray());
        return result.toByteArray();
    }

    private static void bounded() {
        if (MAX_NAME_BYTES != 1024 || MAX_TOTAL_NAME_BYTES != 1048576 || MAX_IMPORTS != 100000
                || MAX_BYTES != 134217728) throw new AssertionError("limits");
        var dense = new ByteArrayOutputStream();
        leb(dense, 100000);
        dense.writeBytes(new byte[100000 * 4]);
        var result = scan(section(dense));
        if (!(result instanceof Complete zeros) || zeros.imports().size() != 100000
                || !zeros.imports().getFirst().module().isEmpty() || !zeros.imports().getLast().name().isEmpty())
            throw new AssertionError("exactly 100000 imports");
        System.out.println("count_boundary ok 100000");

        var name = "a".repeat(1024);
        byte[] rawName = name.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        for (boolean extra : new boolean[]{false, true}) {
            var payload = new ByteArrayOutputStream();
            leb(payload, extra ? 513 : 512);
            for (int index = 0; index < 512; index++) {
                for (int slot = 0; slot < 2; slot++) {
                    leb(payload, 1024);
                    payload.writeBytes(rawName);
                }
                payload.writeBytes(new byte[]{0, 0});
            }
            if (extra) {
                int finalName = payload.size();
                payload.writeBytes(new byte[]{1, 'a', 0, 0, 0});
                error("names_over", section(payload), Reason.TOTAL_NAMES,
                        9 + lebLength(payload.size()) + finalName, "its import names are over 1048576 bytes");
            } else {
                var exact = scan(section(payload));
                if (!(exact instanceof Complete full) || full.imports().size() != 512
                        || !full.imports().getFirst().module().equals(name) || !full.imports().getLast().name().equals(name))
                    throw new AssertionError("aggregate name ceiling allowed");
                System.out.println("names_boundary ok 512");
            }
        }
    }
}
