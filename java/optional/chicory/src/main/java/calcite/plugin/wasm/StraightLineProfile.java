package calcite.plugin.wasm;

import calcite.plugin.CalciteV1WasmImportContract;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Strict, bounded binary preflight BEFORE handing bytes to the general Wasm parser.
 * This is a deliberately small guest language, not a replacement for Wasm type validation.
 * Chicory still type-checks the operand stack and validates the completed module.
 */
final class StraightLineProfile {
    static final int MAX_MODULE_BYTES = 8192, MAX_OPS = 128, PAGE = 65536;
    private static final List<Integer> BASE_IDS = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 135);
    // Additional imports require an explicitly bound endpoint session.
    private static final List<Integer> SERVICE_IDS = List.of(18, 19, 21, 22, 51, 52, 72, 73, 74, 83, 84, 85, 86, 87, 90, 91, 170, 171,
            199, 200, 201);
    private static final List<Integer> HOST_IDS = java.util.stream.Stream.concat(BASE_IDS.stream(), SERVICE_IDS.stream()).toList();
    static final List<CalciteV1WasmImportContract.Entry> HOST = HOST_IDS.stream()
            .map(id -> CalciteV1WasmImportContract.byId(id).orElseThrow()).toList();
    static final String ABI = "calcite_v1_plugin_abi", LOAD = "calcite_v1_on_load",
            CALL = "calcite_v1_on_call", UNLOAD = "calcite_v1_on_unload";
    private static final Map<String, String> EXPORTS =
            Map.of(ABI, "", LOAD, "I", CALL, "IiIi", UNLOAD, "I");
    private StraightLineProfile() {}
    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException("Wasm profile: " + message);
    }

    static boolean check(byte[] bytes, boolean services) {
        require(bytes.length <= MAX_MODULE_BYTES, "module byte limit");
        var file = new Cursor(bytes, 0, bytes.length);
        for (int x : new int[] {0, 97, 115, 109, 1, 0, 0, 0}) file.expect(x);
        var ts = file.section(1);
        int typeCount = ts.u(16);
        var types = new ArrayList<String>();
        for (int i = 0; i < typeCount; i++) {
            ts.expect(0x60);
            int arity = ts.u(services ? 9 : 6);
            var args = new StringBuilder(arity);
            for (int j = 0; j < arity; j++) {
                int t = ts.next();
                require(t == 0x7e || t == 0x7f, "integer parameter required");
                args.append(t == 0x7e ? 'I' : 'i');
            }
            ts.expect(1); ts.expect(0x7f);  // one i32 result
            types.add(args.toString());
        }
        ts.done();
        int nImports = 0;
        if (file.peek() == 2) {
            var im = file.section(2);
            nImports = im.u(HOST.size());
            var names = new HashSet<String>();
            for (int i = 0; i < nImports; i++) {
                require(im.name().equals("calcite_v1"), "foreign module");
                String name = im.name();
                require(names.add(name), "duplicate import");
                var host = HOST.stream().filter(h -> h.name().equals(name)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Wasm profile: unsupported import " + name));
                require(BASE_IDS.contains(host.id()) || services, "unsupported import " + name);
                im.expect(0);
                require(types.get(im.u(typeCount - 1)).equals(host.signature().parameters()), "host signature");
            }
            im.done();
        }
        var fun = file.section(3);
        int nFunctions = fun.u(4);
        require(nFunctions >= 3, "missing entry points");
        int[] functionTypes = new int[nFunctions];
        for (int i = 0; i < nFunctions; i++) functionTypes[i] = fun.u(typeCount - 1);
        fun.done();
        var mem = file.section(5);
        mem.expect(1); mem.expect(1); mem.expect(1); mem.expect(1);  // one unshared fixed page
        mem.done();
        var ex = file.section(7);
        int nExports = ex.u(5);
        var names = new HashSet<String>();
        for (int i = 0; i < nExports; i++) {
            String name = ex.name();
            require(names.add(name), "duplicate export");
            if (name.equals("memory")) { ex.expect(2); ex.expect(0); }
            else {
                require(EXPORTS.containsKey(name), "unexpected export");
                ex.expect(0);
                int index = ex.u(nImports + nFunctions - 1) - nImports;
                require(index >= 0, "re-exported host function");
                require(types.get(functionTypes[index]).equals(EXPORTS.get(name)), "export signature");
            }
        }
        ex.done();
        require(names.containsAll(Set.of("memory", ABI, LOAD, CALL)), "required exports");
        var code = file.section(10);
        require(code.u(4) == nFunctions, "function/code count");
        for (int i = 0; i < nFunctions; i++) {
            var body = code.slice(code.u(MAX_MODULE_BYTES));
            body.expect(0);  // no additional local variables, hence no decoded local expansion
            int arity = types.get(functionTypes[i]).length();
            for (int n = 1; ; n++) {
                require(n <= MAX_OPS, "instruction budget");
                int op = body.next();
                if (op == 0x0b) break;
                switch (op) {
                    case 0x1a -> { }                   // drop
                    case 0x20 -> body.u(arity - 1);    // local.get parameter
                    case 0x10 -> body.u(nImports - 1); // direct calls to host only
                    case 0x41 -> body.signed(32);     // i32.const
                    case 0x42 -> body.signed(64);     // i64.const
                    default -> throw new IllegalArgumentException("Wasm profile: unsupported opcode " + op);
                }
            }
            body.done();
        }
        code.done(); file.done();  // rejects start, tables, elements, custom/data/other sections
        return names.contains(UNLOAD);
    }

    private static final class Cursor {
        final byte[] data; final int end; int pos;
        Cursor(byte[] data, int start, int end) { this.data = data; this.pos = start; this.end = end; }
        int peek() { require(pos < end, "truncated input"); return data[pos] & 255; }
        int next() { int b = peek(); pos++; return b; }
        void expect(int x) { require(next() == x, "unexpected wire value"); }
        void done() { require(pos == end, "trailing bytes or unsupported section"); }
        // All allowed lengths/indices are tiny. Forbid overlong/noncanonical unsigned encodings.
        int u(int max) {
            int acc = 0;
            for (int shift = 0; shift <= 14; shift += 7) {
                int b = next();
                acc |= (b & 127) << shift;
                require(acc <= max, "length or index out of range");
                if (b < 128) {
                    require(shift == 0 || b > 0, "overlong length or index");
                    return acc;
                }
            }
            throw new IllegalArgumentException("Wasm profile: oversized unsigned LEB");
        }
        void signed(int bits) {
            for (int shift = 0; shift < bits; shift += 7) {
                int b = next();
                if (b < 128) {
                    int remaining = bits - shift;
                    if (remaining < 7) {
                        int sign = 1 << (remaining - 1);
                        require(b < sign || b >= 128 - sign, "signed immediate overflow");
                    }
                    return;
                }
            }
            throw new IllegalArgumentException("Wasm profile: oversized signed LEB");
        }
        Cursor slice(int length) {
            require(length <= end - pos, "truncated section");
            var c = new Cursor(data, pos, pos + length); pos += length; return c;
        }
        Cursor section(int id) { expect(id); return slice(u(MAX_MODULE_BYTES)); }
        String name() {
            var c = slice(u(40));
            for (int i = c.pos; i < c.end; i++)
                require(c.data[i] >= 32 && c.data[i] <= 126, "non-ASCII name");
            return new String(data, c.pos, c.end - c.pos, StandardCharsets.US_ASCII);
        }
    }
}
