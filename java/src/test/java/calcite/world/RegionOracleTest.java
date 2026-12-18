package calcite.world;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class RegionOracleTest {
    public static void main(String[] args) throws Exception {
        // Original cases/region/edges.json::short-header, including the partial-header warning,
        // slot state, exact pad-on-close file bytes and timestamp masking.
        var ops = List.of(List.of("put", 0L), List.of("open"), List.of("has", 0L, 0L), List.of("close"));
        byte[] result = RegionOracle.run(Map.of("ops", ops), List.of(new byte[]{1}));
        var d = MessageDigest.getInstance("SHA-256");
        d.update(new byte[]{'{','}'});
        d.update(ByteBuffer.allocate(8).putLong(result.length).array());
        require(HexFormat.of().formatHex(d.digest(result)).equals(
                "74db362356565dde06e87e7bee7c194eb1a95109f003cac9408609724fa21034"), "recorded short-header result");

        var scratch = Files.createTempDirectory("calcite-strict-region");
        try {
            var path = scratch.resolve("r.0.0.mca");
            Files.write(path, new byte[]{1});
            var pos = new ChunkPos(0,0);
            try (var actual = AnvilRegionFile.open(scratch,0,0,false)) {
                require(!actual.hasChunk(pos) && !actual.diagnostics().isEmpty(), "ordinary strict header request");
                try { actual.write(pos,new byte[]{1},AnvilCompression.STORED,1); throw new AssertionError("unsafe production write"); }
                catch (IOException expected) { require(expected.getMessage().contains("damaged"), "strict refusal after fixture mode"); }
            }
            require(Arrays.equals(Files.readAllBytes(path),new byte[]{1}), "ordinary close never pads the corrupt existing file");
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (var p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }

        byte[] payload = new byte[]{12,34,56};
        byte[] lz4 = AnvilCompression.LZ4.compress(payload);
        require(Arrays.equals(AnvilCompression.LZ4.decompress(lz4),payload), "unchanged valid LZ4");
        for (int end : new int[]{18,22,lz4.length-1}) {
            try { AnvilCompression.LZ4.decompress(Arrays.copyOf(lz4,end)); throw new AssertionError("accepted truncated LZ4"); }
            catch (EOFException expected) { /* Native and vanilla distinguish truncation from corrupt content. */ }
        }
        byte[] corrupt = lz4.clone();
        corrupt[0] ^= 1;
        try { AnvilCompression.LZ4.decompress(corrupt); throw new AssertionError("accepted LZ4 with wrong signature"); }
        catch (EOFException wrongClass) { throw new AssertionError("corruption is not EOF",wrongClass); }
        catch (IOException expected) { /* must still reject corruption everywhere */ }
        System.out.println("RegionOracleTest: exact short-header golden, strict save refusal, and LZ4 errors");
    }
    private static void require(boolean ok,String why) { if (!ok) throw new AssertionError(why); }
}
