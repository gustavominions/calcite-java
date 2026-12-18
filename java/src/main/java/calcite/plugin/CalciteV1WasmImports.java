package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Read-only directory import preview, mirroring the pinned upstream metadata reader. An import
 * list is not an engine validation, linkability result, capability grant or execution approval.
 */
public final class CalciteV1WasmImports {
    public static final int MAX_BYTES = 134_217_728; // original directory upload ceiling
    public static final int MAX_IMPORTS = 100_000;
    public static final int MAX_NAME_BYTES = 1024;
    public static final int MAX_TOTAL_NAME_BYTES = 1_048_576;
    private static final int IMPORT_SECTION = 2;

    private CalciteV1WasmImports() {}

    public enum Kind { FUNCTION, TABLE, MEMORY, GLOBAL, TAG }

    public enum Reason {
        MODULE_LIMIT, HEADER, VERSION, TRUNCATED, NUMBER_TOO_BIG, NUMBER_TOO_LONG,
        SECTION_OVERRUN, IMPORT_SECTION_DUPLICATE, IMPORT_COUNT, NAME_LENGTH, TOTAL_NAMES,
        NAME_UTF8, IMPORT_KIND, LIMITS_FLAGS, TABLE_TYPE, VALUE_TYPE, GLOBAL_MUTABILITY,
        TAG_ATTRIBUTE, TRAILING_IMPORT_BYTES
    }

    /** Decoded names are data supplied by the caller; escape them before display. */
    public record Import(String module, String name, Kind kind) {}

    public sealed interface Result permits Complete, Failure {}

    public record Complete(List<Import> imports) implements Result {
        public Complete { imports = List.copyOf(imports); }
    }

    /** Offset is zero-based (the first missing byte for truncation). Detail is unescaped. */
    public record Failure(Reason reason, int offset, String detail) implements Result {}

    /**
     * Inspects the header, section envelopes, and import section only. The caller must not modify
     * the array until this call returns; the array is neither copied nor retained. Section payloads
     * other than imports are skipped as in upstream. No partial list is returned on an error.
     */
    public static Result scan(byte[] bytes) {
        Objects.requireNonNull(bytes);
        if (bytes.length > MAX_BYTES)
            return new Failure(Reason.MODULE_LIMIT, 0, "module bytes exceed " + MAX_BYTES);
        if (bytes.length < 8 || bytes[0] != 0 || bytes[1] != 0x61 || bytes[2] != 0x73 || bytes[3] != 0x6d)
            return new Failure(Reason.HEADER, 0, "not a WebAssembly module");
        if (bytes[4] != 1 || bytes[5] != 0 || bytes[6] != 0 || bytes[7] != 0)
            return new Failure(Reason.VERSION, 4, "not a version 1 WebAssembly module");
        var module = new Cursor(bytes, 8, bytes.length);
        try {
            Complete found = null;
            while (module.left() != 0) {
                int id = module.readByte();
                long length = module.leb(32);
                if (length > module.left())
                    throw bad(Reason.SECTION_OVERRUN, module.at,
                            "section " + id + " at byte " + module.at + " runs past the end");
                int next = module.at + (int) length;
                if (id == IMPORT_SECTION) {
                    if (found != null)
                        throw bad(Reason.IMPORT_SECTION_DUPLICATE, module.at, "more than one import section");
                    found = imports(new Cursor(bytes, module.at, next));
                }
                module.at = next;
            }
            return found == null ? new Complete(List.of()) : found;
        } catch (BadInput e) {
            return new Failure(e.reason, e.offset, e.getMessage());
        }
    }

    private static Complete imports(Cursor section) throws BadInput {
        int start = section.at;
        long count = section.leb(32);
        if (count > MAX_IMPORTS)
            throw bad(Reason.IMPORT_COUNT, start, count + " imports, more than " + MAX_IMPORTS);
        var out = new ArrayList<Import>();
        for (int i = 0; i < count; i++) {
            String module = section.name();
            String name = section.name();
            int id = section.readByte();
            Kind kind = switch (id) {
                case 0 -> {
                    section.leb(32);
                    yield Kind.FUNCTION;
                }
                case 1 -> {
                    section.tableType();
                    section.limits();
                    yield Kind.TABLE;
                }
                case 2 -> {
                    section.limits();
                    yield Kind.MEMORY;
                }
                case 3 -> {
                    section.valueType();
                    int mutability = section.readByte();
                    if (mutability > 1)
                        throw bad(Reason.GLOBAL_MUTABILITY, section.at - 1,
                                "global import `" + module + "." + name + "` has mutability " + mutability);
                    yield Kind.GLOBAL;
                }
                case 4 -> {
                    int attribute = section.readByte();
                    if (attribute != 0)
                        throw bad(Reason.TAG_ATTRIBUTE, section.at - 1,
                                "tag import `" + module + "." + name + "` has attribute " + attribute);
                    section.leb(32);
                    yield Kind.TAG;
                }
                default -> throw bad(Reason.IMPORT_KIND, section.at - 1,
                        "import `" + module + "." + name + "` has unknown kind " + id);
            };
            out.add(new Import(module, name, kind));
        }
        if (section.left() != 0)
            throw bad(Reason.TRAILING_IMPORT_BYTES, section.at,
                    "the import section has " + section.left() + " bytes after its last import");
        return new Complete(out);
    }

    private static BadInput bad(Reason reason, int offset, String detail) {
        return new BadInput(reason, offset, detail);
    }

    private static final class BadInput extends Exception {
        private static final long serialVersionUID = 1L;
        private final Reason reason;
        private final int offset;
        BadInput(Reason reason, int offset, String detail) {
            super(detail, null, false, false);
            this.reason = reason;
            this.offset = offset;
        }
    }

    private static final class Cursor {
        private final byte[] bytes;
        private final int end;
        private CharsetDecoder decoder;
        private int at;
        private int names;

        Cursor(byte[] bytes, int start, int end) {
            this.bytes = bytes;
            this.at = start;
            this.end = end;
        }

        int left() { return end - at; }

        int readByte() throws BadInput {
            if (at == end) throw truncated();
            return Byte.toUnsignedInt(bytes[at++]);
        }

        BadInput truncated() { return bad(Reason.TRUNCATED, at, "ends early at byte " + at); }

        // Accepts width-valid padding; distinguish excess payload bits from continuation.
        long leb(int bits) throws BadInput {
            int start = at;
            long value = 0;
            for (int shift = 0; ; shift += 7) {
                int b = readByte();
                int low = b & 0x7f;
                int remaining = bits - shift;
                if (remaining < 7 && (low >>> remaining) != 0)
                    throw bad(Reason.NUMBER_TOO_BIG, start, "a number at byte " + start + " is too big");
                value |= (long) low << shift;
                if (b < 0x80) return value;
                if (remaining <= 7)
                    throw bad(Reason.NUMBER_TOO_LONG, start, "a number at byte " + start + " is too long");
            }
        }

        String name() throws BadInput {
            int start = at;
            long length = leb(32);
            if (length > MAX_NAME_BYTES)
                throw bad(Reason.NAME_LENGTH, start,
                        "a name at byte " + start + " is longer than " + MAX_NAME_BYTES + " bytes");
            if (length > left()) throw truncated();
            if (length > MAX_TOTAL_NAME_BYTES - names)
                throw bad(Reason.TOTAL_NAMES, start, "its import names are over " + MAX_TOTAL_NAME_BYTES + " bytes");
            if (length == 0) return "";
            int count = (int) length;
            names += count;
            if (decoder == null) decoder = StandardCharsets.UTF_8.newDecoder();
            try {
                var text = decoder.decode(ByteBuffer.wrap(bytes, at, count)).toString();
                at += count;
                return text;
            } catch (CharacterCodingException ex) {
                throw bad(Reason.NAME_UTF8, start, "a name at byte " + start + " isn't UTF-8");
            }
        }

        void limits() throws BadInput {
            int flags = readByte();
            if (flags > 7)
                throw bad(Reason.LIMITS_FLAGS, at - 1, "unknown limits flags " + flags + " at byte " + (at - 1));
            leb(64);
            if ((flags & 1) != 0) leb(64);
        }

        void valueType() throws BadInput {
            int type = readByte();
            // The contiguous range 0x7b..0x7f is v128, f64, f32, i64, i32.
            if ((type < 0x7b || type > 0x7f) && type != 0x70 && type != 0x6f)
                throw bad(Reason.VALUE_TYPE, at - 1, "unsupported value type " + type + " at byte " + (at - 1));
        }

        void tableType() throws BadInput {
            int type = readByte();
            if (type != 0x70 && type != 0x6f)
                throw bad(Reason.TABLE_TYPE, at - 1, "unsupported table type " + type + " at byte " + (at - 1));
        }
    }
}
