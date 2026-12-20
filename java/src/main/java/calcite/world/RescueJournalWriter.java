package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.CRC32C;

/** Format-2 journal framing. Filesystem ownership and durable writes belong to the saver. */
final class RescueJournalWriter {
    private RescueJournalWriter() {}

    static byte[] start(RescueJournalFrames.Header header) {
        if (header.level().indexOf('\n') >= 0 || header.id().indexOf('\n') >= 0
                || header.levelHash().indexOf('\n') >= 0)
            throw new IllegalArgumentException("journal header contains a newline");
        String text = "format=2\nlevel=" + header.level() + "\ndata-version=" + header.dataVersion()
                + "\nid=" + header.id() + "\nlevel-sha256=" + header.levelHash()
                + "\nstarted=" + header.startedMs() + "\n";
        byte[] first = frame(0, 0, List.of(new RescueJournalFrames.Record(0, 0, "",
                text.getBytes(StandardCharsets.UTF_8))));
        byte[] magic = "calcite-rescue\n".getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(Math.addExact(magic.length, first.length)).put(magic).put(first).array();
    }

    static byte[] frame(long sequence, long tick, List<RescueJournalFrames.Record> records) {
        long size = 20;
        for (var record : records) {
            int keySize = record.key().getBytes(StandardCharsets.UTF_8).length;
            if (record.kind() < 0 || record.kind() > 255 || keySize > 65535)
                throw new IllegalArgumentException("journal record header exceeds format limits");
            size += 15L + keySize + record.payload().length;
        }
        if (size > Integer.MAX_VALUE - 8) throw new IllegalArgumentException("journal frame exceeds Java array limits");
        var out = ByteBuffer.allocate((int)size + 8).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt((int)size).putInt(0).putLong(sequence).putLong(tick).putInt(records.size());
        for (var record : records) {
            byte[] key = record.key().getBytes(StandardCharsets.UTF_8), payload = record.payload();
            out.put((byte)record.kind()).putLong(record.tick()).putShort((short)key.length)
                    .put(key).putInt(payload.length).put(payload);
        }
        var crc = new CRC32C();
        crc.update(out.array(), 8, (int)size);
        out.putInt(4, (int)crc.getValue());
        return out.array();
    }
}
