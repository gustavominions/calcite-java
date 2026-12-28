package calcite.plugin.wasm;

import calcite.plugin.CalciteV1WasmImportContract;
import calcite.plugin.CalciteV1WasmImports;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;

/** Resource limits checked before instantiation of an operator-approved module. */
final class GeneralWasmProfile {
    static final int PAGE = 65536, MAX_PAGES = 256, MAX_BYTES = 16 * 1024 * 1024;
    static final long CALL_FUEL = 10_000_000;
    private GeneralWasmProfile() {}

    record Checked(boolean unload, List<CalciteV1WasmImportContract.Entry> imports) {}

    static Checked check(byte[] bytes){return check(bytes,false);}
    static Checked check(byte[] bytes,boolean menus){return check(bytes,menus,false);}
    static Checked check(byte[] bytes,boolean menus,boolean worldState) {
        var imports = CalciteV1WasmImports.scan(bytes);
        if (!(imports instanceof CalciteV1WasmImports.Complete complete))
            throw new IllegalArgumentException("invalid Wasm import section");
        var bindings = new LinkedHashSet<CalciteV1WasmImportContract.Entry>();
        for (var imp : complete.imports()) bindings.add(menus?CalciteV1WasmImportContract.requireStockMenuImport(imp):worldState?CalciteV1WasmImportContract.requireStockWorldStateImport(imp):CalciteV1WasmImportContract.requireHostImport(imp));
        var file = new Cursor(bytes, 8, bytes.length);
        boolean memory = false, unload = false;
        while (file.left() > 0) {
            int section = file.byteValue();
            var body = file.slice(file.u32());
            if (section == 8) throw new IllegalArgumentException("Wasm start section is forbidden");
            if (section == 4) {
                int count = body.u32();
                if (count > 1) throw new IllegalArgumentException("too many tables");
                for (int i = 0; i < count; i++) {
                    int type = body.byteValue(), flags = body.byteValue();
                    if ((type != 0x70 && type != 0x6f) || flags != 1)
                        throw new IllegalArgumentException("table requires a bounded maximum");
                    int min = body.u32(), max = body.u32();
                    if (min > max || max > 65536) throw new IllegalArgumentException("table limit");
                }
                body.done();
            } else if (section == 5) {
                if (body.u32() != 1) throw new IllegalArgumentException("one memory required");
                int flags = body.byteValue();
                if (flags != 0 && flags != 1) throw new IllegalArgumentException("unsupported memory type");
                int min = body.u32(), max = flags == 1 ? body.u32() : MAX_PAGES;
                if (min > max || min > MAX_PAGES) throw new IllegalArgumentException("memory limit");
                body.done();
                memory = true;
            } else if (section == 7) {
                int count = body.u32();
                var names = new HashSet<String>();
                for (int i = 0; i < count; i++) {
                    String name = body.name();
                    if (!names.add(name)) throw new IllegalArgumentException("duplicate export");
                    int kind = body.byteValue();
                    body.u32();
                    if (name.equals("calcite_v1_on_unload") && kind == 0) unload = true;
                }
                body.done();
            }
        }
        if (!memory) throw new IllegalArgumentException("memory required");
        return new Checked(unload, List.copyOf(bindings));
    }

    private static final class Cursor {
        private final byte[] bytes;
        private final int end;
        private int at;
        Cursor(byte[] bytes, int at, int end) { this.bytes = bytes; this.at = at; this.end = end; }
        int left() { return end - at; }
        int byteValue() {
            if (at == end) throw new IllegalArgumentException("truncated Wasm");
            return bytes[at++] & 255;
        }
        int u32() {
            long value = 0;
            for (int shift = 0; shift <= 28; shift += 7) {
                int b = byteValue();
                value |= (long)(b & 127) << shift;
                if (b < 128) {
                    if (value > Integer.MAX_VALUE) throw new IllegalArgumentException("oversized Wasm value");
                    return (int)value;
                }
            }
            throw new IllegalArgumentException("oversized Wasm value");
        }
        Cursor slice(int size) {
            if (size > left()) throw new IllegalArgumentException("truncated Wasm section");
            var result = new Cursor(bytes, at, at + size);
            at += size;
            return result;
        }
        String name() {
            var value = slice(u32());
            return new String(bytes, value.at, value.left(), StandardCharsets.UTF_8);
        }
        void done() {
            if (left() != 0) throw new IllegalArgumentException("trailing Wasm section bytes");
        }
    }
}
