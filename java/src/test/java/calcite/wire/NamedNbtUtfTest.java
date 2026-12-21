package calcite.wire;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import calcite.wire.NbtCodec.ByteArrayTag;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntArrayTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.io.UTFDataFormatException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;

public final class NamedNbtUtfTest {
    public static void main(String[] args) throws Exception {
        var fields = new LinkedHashMap<String, Tag>();
        fields.put("modified", new StringTag("mixed\0 \u00e9 \u0800 \ud83d\ude00 \ud800"));
        fields.put("long", new StringTag("q".repeat(65_535)));
        fields.put("", new StringTag(""));
        fields.put("short", new StringTag("ordinary ASCII"));
        fields.put("modified after ASCII", new StringTag("\u0800".repeat(327)));
        fields.put("\udfff", new StringTag("\0"));
        int[] ints = new int[65];
        long[] longs = new long[96];
        for (int i = 0; i < ints.length; i++) ints[i] = Integer.rotateLeft(0x9f756411, i);
        for (int i = 0; i < longs.length; i++) longs[i] = Long.rotateLeft(0x92753649fe16048aL, i);
        fields.put("packed ints", new IntArrayTag(ints));
        fields.put("packed longs", new LongArrayTag(longs));
        var expected = new Named("named\u0800", new CompoundTag(fields));
        byte[] binary = NbtCodec.writeNamed(expected);
        var decoded = NbtCodec.readNamed(binary, NbtCodec.DEFAULT_LIMITS);
        if (!decoded.equals(expected) || !Arrays.equals(binary, NbtCodec.writeNamed(decoded)))
            throw new AssertionError("modified UTF round trip changed");

        var decodedFields = ((CompoundTag) decoded.tag()).children();
        if (!decodedFields.keySet().stream().toList().equals(fields.keySet().stream().toList()))
            throw new AssertionError("compound iteration order changed");
        try {
            decodedFields.entrySet().iterator().next().setValue(new StringTag("illegal"));
            throw new AssertionError("decoded entry was mutable");
        } catch (UnsupportedOperationException expectedFailure) {}
        try {
            decodedFields.remove("absent");
            throw new AssertionError("decoded compound exposed a mutable map");
        } catch (UnsupportedOperationException expectedFailure) {}

        // The JDK readUTF accepts an unescaped zero byte, even though writeUTF emits c0 80.
        byte[] rawNul = {8, 0, 1, 0, 0, 1, 0};
        var raw = NbtCodec.readNamed(rawNul, NbtCodec.DEFAULT_LIMITS);
        if (!raw.equals(new Named("\0",new StringTag("\0")))) throw new AssertionError("raw NUL was rejected");

        byte[] broken = {8, 0, 0, 0, 1, (byte)0xC0};
        try {
            NbtCodec.readNamed(broken, NbtCodec.DEFAULT_LIMITS);
            throw new AssertionError("truncated two-byte sequence was accepted");
        } catch (UTFDataFormatException expectedFailure) {
            if (!expectedFailure.getMessage().equals("malformed input: partial character at end")) throw expectedFailure;
        }
        try {
            NbtCodec.readNamed(binary, new NbtCodec.Limits(64, 65_536, binary.length-1, 1_048_576));
            throw new AssertionError("byte budget ignored");
        } catch (ProtocolException expectedFailure) {}
        if (!Arrays.equals(binary, NbtCodec.writeNamedChecked(expected)))
            throw new AssertionError("checked writer changed bytes");
        assertSameCheckedFailure(new Named("",new ByteArrayTag(new byte[1_048_577])));
        assertSameCheckedFailure(new Named("",new LongArrayTag(new long[1_048_576])));
        assertSameCheckedFailure(new Named("",new ListTag(1,
                Collections.nCopies(65_536,new ByteTag((byte)0)))));
        System.out.println("NamedNbtUtfTest: exact ASCII, modified UTF, bulk numbers and binary validation");
    }

    private static void assertSameCheckedFailure(Named named) throws Exception {
        String reference;
        try {
            NbtCodec.readNamed(NbtCodec.writeNamed(named),NbtCodec.DEFAULT_LIMITS);
            throw new AssertionError("reader should reject invalid bound");
        } catch (ProtocolException expected) {
            reference = expected.getMessage();
        }
        try {
            NbtCodec.writeNamedChecked(named);
            throw new AssertionError("checked writer should reject invalid bound");
        } catch (ProtocolException expected) {
            if (!reference.equals(expected.getMessage())) throw expected;
        }
    }
}
