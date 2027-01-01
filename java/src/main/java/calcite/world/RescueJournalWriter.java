package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32C;

/** Format-2 journal framing. Filesystem ownership and durable writes belong to the saver. */
final class RescueJournalWriter {
    private RescueJournalWriter() {}

    static byte[] start(RescueJournalFrames.Header header) {
        if (header.level().indexOf('\n') >= 0 || header.id().indexOf('\n') >= 0
                || header.levelHash().indexOf('\n') >= 0 || header.levelTime().indexOf('\n') >= 0)
            throw new IllegalArgumentException("journal header contains a newline");
        String text = "format=2\nlevel=" + header.level() + "\ndata-version=" + header.dataVersion()
                + "\nid=" + header.id() + "\nlevel-sha256=" + header.levelHash()
                + "\nstarted=" + header.startedMs() + "\n"
                + (header.levelTime().isEmpty()?"":"level-time="+header.levelTime()+"\n");
        byte[] first = frame(0, 0, List.of(new RescueJournalFrames.Record(0, 0, "",
                text.getBytes(StandardCharsets.UTF_8))));
        byte[] magic = "calcite-rescue\n".getBytes(StandardCharsets.US_ASCII);
        return ByteBuffer.allocate(Math.addExact(magic.length, first.length)).put(magic).put(first).array();
    }

    private static final int FRAME_OVERHEAD=28;
    static final int REWRITE_PIECE=8*1024*1024;

    private static long recordBytes(RescueJournalFrames.Record record) {
        int keySize=record.key().getBytes(StandardCharsets.UTF_8).length;
        if(record.kind()<0||record.kind()>255||keySize>65535)
            throw new IllegalArgumentException("journal record header exceeds format limits");
        return 15L+keySize+record.payloadLength();
    }

    /** Exact encoded size without copying a record's payload or allocating a frame. */
    static int frameBytes(List<RescueJournalFrames.Record> records) {
        long size=FRAME_OVERHEAD;
        for(var record:records){
            size+=recordBytes(record);
            if(size>Integer.MAX_VALUE)throw new IllegalArgumentException("journal frame exceeds Java array limits");
        }
        return (int)size;
    }

    /** CAL-2829: reframe the retained ordinary records in pieces; a large record stays whole. */
    static List<List<RescueJournalFrames.Record>> rewriteBatches(List<RescueJournalFrames.Record> records){
        var batches=new ArrayList<List<RescueJournalFrames.Record>>();
        int first=0;
        long bytes=FRAME_OVERHEAD;
        for(int next=0;next<records.size();next++){
            long more=recordBytes(records.get(next));
            if(next>first&&bytes+more>REWRITE_PIECE){
                batches.add(List.copyOf(records.subList(first,next)));
                first=next;bytes=FRAME_OVERHEAD;
            }
            bytes+=more;
            if(bytes>Integer.MAX_VALUE)throw new IllegalArgumentException("journal frame exceeds Java array limits");
        }
        if(first<records.size())batches.add(List.copyOf(records.subList(first,records.size())));
        return List.copyOf(batches);
    }

    static byte[] frame(long sequence, long tick, List<RescueJournalFrames.Record> records) {
        int bytes=frameBytes(records),size=bytes-8;
        var out=ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(size).putInt(0).putLong(sequence).putLong(tick).putInt(records.size());
        for (var record : records) {
            byte[] key = record.key().getBytes(StandardCharsets.UTF_8), payload = record.payload();
            out.put((byte)record.kind()).putLong(record.tick()).putShort((short)key.length)
                    .put(key).putInt(payload.length).put(payload);
        }
        var crc = new CRC32C();
        crc.update(out.array(),8,size);
        out.putInt(4, (int)crc.getValue());
        return out.array();
    }
}
