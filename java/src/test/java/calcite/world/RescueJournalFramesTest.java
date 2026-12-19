package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.CRC32C;

public final class RescueJournalFramesTest {
    // Original 2246d810 storage.rescue file_start, frame and read_journal on the pinned Calx compiler.
    private static final byte[] NATIVE = HexFormat.of().parseHex(
              "63616c636974652d7265736375650aae000000141d94dc000000000000000000000000000000000100000000000000000000"
            + "000000008b000000666f726d61743d320a6c6576656c3d776f726c640a646174612d76657273696f6e3d353134310a69643d"
            + "303031310a6c6576656c2d7368613235363d3030303130323033303430353036303730383039306130623063306430653066"
            + "31303131313231333134313531363137313831393161316231633164316531660a737461727465643d33353030300a520000"
            + "001741aca501000000000000001f0000000000000002000000011e000000000000001400726567696f6e2f632e2d332e3430"
            + "2e6368756e6b0300000000ff80011f0000000000000009006c6576656c2e646174000000002c0000008f0218810300000000"
            + "0000002a0000000000000001000000012a000000000000000800646f6e6ec3a965730100000011");
    private static final int MAGIC = 15, FIRST = 197, LAST = 287;

    public static void main(String[] args) {
        var read = RescueJournalFrames.read(NATIVE);
        require(read.problem() == null && read.torn() == 0, "native stream");
        require(read.header().equals(new RescueJournalFrames.Header("world", 5141, "0011",
                "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", 35000)), "native header");
        require(read.batches().size() == 2, "two complete batches");
        var first = read.batches().getFirst();
        var last = read.batches().getLast();
        require(first.sequence() == 1 && first.tick() == 31 && first.records().size() == 2, "first frame");
        var chunk = first.records().getFirst();
        require(chunk.kind() == 1 && chunk.tick() == 30 && chunk.key().equals("region/c.-3.40.chunk")
                && Arrays.equals(chunk.payload(), new byte[] {0, -1, -128}), "record fields");
        var changed = chunk.payload();
        changed[0] = 42;
        require(chunk.payload()[0] == 0, "detached record bytes");
        require(first.records().getLast().key().equals("level.dat") &&
                first.records().getLast().payload().length == 0, "empty payload");
        require(last.sequence() == 3 && last.tick() == 42
                && last.records().getFirst().key().equals("données"), "sequence gap and UTF-8 key");

        require(RescueJournalFrames.read(new byte[7]).torn() == 7, "zeroed magic is an empty torn file");
        require(RescueJournalFrames.read(Arrays.copyOf(NATIVE, 6)).torn() == 6, "partial magic is torn");
        require(RescueJournalFrames.read(new byte[] {1}).problem() != null, "invalid magic");
        for (int cut = LAST; cut < NATIVE.length; cut++) {
            var torn = RescueJournalFrames.read(Arrays.copyOf(NATIVE, cut));
            require(torn.batches().size() == 1 && torn.torn() == cut - LAST && torn.problem() == null,
                    "terminal cut at " + cut);
            byte[] zeroed = NATIVE.clone();
            Arrays.fill(zeroed, cut, zeroed.length, (byte) 0);
            var zero = RescueJournalFrames.read(zeroed);
            require(zero.batches().size() == 1 && zero.torn() == NATIVE.length - LAST && zero.problem() == null,
                    "zeroed terminal cut at " + cut);
        }

        byte[] interior = NATIVE.clone();
        interior[FIRST + 28] ^= 0x20;
        var damaged = RescueJournalFrames.read(interior);
        require(damaged.problem().equals("the batch at byte 197 is damaged, and more follows it")
                && damaged.batches().isEmpty() && damaged.torn() == 0, "interior corruption");
        byte[] malformed = NATIVE.clone();
        malformed[LAST + 8 + 16] = 2;
        checksum(malformed, LAST);
        var illegible = RescueJournalFrames.read(malformed);
        require(illegible.problem().contains("passes its checksum but doesn't read")
                && illegible.batches().size() == 1 && illegible.torn() == 0, "valid checksum is not structural admission");
        byte[] badKey = NATIVE.clone();
        badKey[LAST + 8 + 20 + 11] = (byte) 0xff;
        checksum(badKey, LAST);
        require(RescueJournalFrames.read(badKey).problem().contains("doesn't read"), "strict UTF-8");
        byte[] wrongFormat = NATIVE.clone();
        wrongFormat[MAGIC + 8 + 20 + 15 + 7] = (byte) '3';
        checksum(wrongFormat, MAGIC);
        require(RescueJournalFrames.read(wrongFormat).problem().equals("it has no header"), "format scope");
        byte[] spacedFormat = NATIVE.clone();
        spacedFormat[MAGIC + 8 + 20 + 15 + 8] = (byte) ' ';
        checksum(spacedFormat, MAGIC);
        require(RescueJournalFrames.read(spacedFormat).problem().equals("it has no header"), "no whitespace trimming");
        System.out.println("RescueJournalFramesTest: pinned format-2 frame, torn suffix, interior corruption and malformed CRC-valid frame");
    }

    private static void checksum(byte[] bytes, int at) {
        var in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        var crc = new CRC32C();
        crc.update(bytes, at + 8, in.getInt(at));
        in.putInt(at + 4, (int) crc.getValue());
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}
