package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class SavedDataFixBinaryTest {
    public static void main(String[] args) throws IOException {
        binaryData();
        System.out.println("Saved datafix: migration from bounded compressed NBT");
    }

    private static void binaryData() throws IOException {
        String worldBorder = "saved_data_world_border";
        var header = Map.<String, Object>of("type", worldBorder);
        var root = parse("{DataVersion:5141,data:{warning_time:7L}}");
        byte[] named = NbtCodec.writeNamed(new NbtCodec.Named("legacy", root));
        byte[] compressed = gzip(named);
        check(header, List.of(compressed), "{DataVersion:5141,data:{warning_time:7L}}");
        check(Map.of("type", worldBorder, "version", "4294971952"), List.of(compressed),
                "{DataVersion:5141,data:{warning_time:140}}");

        var orphanedVersion = Map.<String,Object>of("type", "saved_data_forced_chunks");
        byte[] forced = gzip(NbtCodec.writeNamed(new NbtCodec.Named("", parse("{data:{Forced:[L;4294967298L]}}"))));
        check(orphanedVersion, List.of(forced),
                "{data:{tickets:[{chunk_pos:[I;2,1],level:31,ticks_left:0L,type:\"minecraft:forced\"}]}}");
        var larger = new CompoundTag(Map.of("DataVersion", new IntTag(5141),
                "data", new CompoundTag(Map.of("warning_time", new LongTag(7))), "payload", new StringTag("w".repeat(20_000))));
        var decoded = SavedDataFixOracle.decode(header,List.of(gzip(NbtCodec.writeNamed(new NbtCodec.Named("",larger)))));
        if (!larger.equals(decoded.root()) || decoded.version() != 5141)
            throw new AssertionError("compressed root did not survive multiple reads");

        byte[] withTail = Arrays.copyOf(named, named.length + 128 * 1024);
        check(header, List.of(gzip(withTail)), "{DataVersion:5141,data:{warning_time:7L}}");
        byte[] badFooter = compressed.clone();
        badFooter[badFooter.length-1] ^= 1;
        check(header, List.of(badFooter), "{DataVersion:5141,data:{warning_time:7L}}");
        check(Map.of("type", worldBorder, "snbt", "{DataVersion:5141,data:{warning_time:7L}}"),
                List.of(new byte[]{1}), "{DataVersion:5141,data:{warning_time:7L}}");

        invalid(header, List.of(), "the data is one blob");
        invalid(header, List.of(compressed,compressed), "the data is one blob");
        invalid(header, List.of(new byte[]{1,2,3}), "Not in GZIP format");
        invalid(header, List.of(gzip(Arrays.copyOf(named,named.length-1))), "the blob doesn't read:");
        invalid(header, List.of(gzip(NbtCodec.writeNamed(new NbtCodec.Named("",new IntTag(4))))),
                "Root tag must be a named compound tag");
    }

    private static byte[] gzip(byte[] body) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(bytes)) { gzip.write(body); }
        return bytes.toByteArray();
    }

    private static CompoundTag parse(String text) {
        return (CompoundTag)CommandSnbtPrefix.read(text,0).orElseThrow().value();
    }

    private static void invalid(Map<String,Object> input,List<byte[]> blobs,String expected) {
        try {
            SavedDataFixOracle.run(input,blobs);
            throw new AssertionError("accepted invalid input " + input);
        } catch (IllegalArgumentException malformed) {
            if (!malformed.getMessage().contains(expected)) throw malformed;
        }
    }

    private static void check(Map<String, Object> input,List<byte[]> blobs,String snbt) {
        var actual = SavedDataFixOracle.run(input, blobs);
        if (!Map.of("snbt", snbt).equals(actual)) throw new AssertionError("expected " + snbt + ", got " + actual);
    }

}
