package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32C;

/** Detached format-2 framing only. No record admission, filesystem access, or recovery. */
final class RescueJournalFrames {
    private static final byte[] MAGIC = "calcite-rescue\n".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT = 2, FRAME = 8, BATCH = 20, RECORD = 15;

    private RescueJournalFrames() {}

    // D2654: retain the native optional name even where this reader cannot
    // use a time/size witness as exact content identity.
    record Header(String level, int dataVersion, String id, String levelHash, long startedMs,String levelTime) {
        Header(String level,int dataVersion,String id,String levelHash,long startedMs){
            this(level,dataVersion,id,levelHash,startedMs,"");
        }
        boolean named(){return !levelHash.isEmpty()||!levelTime.isEmpty();}
    }
    record Record(int kind, long tick, String key, byte[] payload) {
        Record { payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
        int payloadLength(){return payload.length;}
    }
    record Batch(long sequence, long tick, List<Record> records) {
        Batch { records = List.copyOf(records); }
    }
    record Read(Header header, List<Batch> batches, int torn, String problem) {
        Read { batches = List.copyOf(batches); }
    }

    static byte[] fileStart(Header header) {
        var payload = utf8("format=" + FORMAT + "\nlevel=" + headerValue(header.level)
                + "\ndata-version=" + header.dataVersion + "\nid=" + headerValue(header.id)
                + "\nlevel-sha256=" + headerValue(header.levelHash)
                + "\nstarted=" + header.startedMs + "\n"
                + (header.levelTime.isEmpty()?"":"level-time="+headerValue(header.levelTime)+"\n"));
        byte[] first = frame(new Batch(0, 0, List.of(new Record(0, 0, "", payload))));
        return ByteBuffer.allocate(Math.addExact(MAGIC.length, first.length)).put(MAGIC).put(first).array();
    }

    static byte[] frame(Batch batch) {
        var keys = new ArrayList<byte[]>(batch.records.size());
        long length = BATCH;
        for (Record record : batch.records) {
            byte[] key = utf8(record.key);
            if (record.kind < 0 || record.kind > 0xff || key.length > 0xffff)
                throw new IllegalArgumentException("rescue record kind or key is outside the wire range");
            length += RECORD + (long) key.length + record.payload.length;
            if (length > Integer.MAX_VALUE - FRAME)
                throw new IllegalArgumentException("rescue batch is too large");
            keys.add(key);
        }

        int body = (int) length;
        var out = ByteBuffer.allocate(FRAME + body).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(body).putInt(0).putLong(batch.sequence).putLong(batch.tick).putInt(batch.records.size());
        int i = 0;
        for (Record record : batch.records) {
            byte[] key = keys.get(i++);
            out.put((byte) record.kind).putLong(record.tick).putShort((short) key.length).put(key)
                    .putInt(record.payload.length).put(record.payload);
        }
        var crc = new CRC32C();
        crc.update(out.array(), FRAME, body);
        out.putInt(4, (int) crc.getValue());
        return out.array();
    }

    private static String headerValue(String value) {
        if (value.indexOf('\n') >= 0)
            throw new IllegalArgumentException("rescue header value spans multiple lines");
        return value;
    }

    private static byte[] utf8(String text) {
        try {
            var encoded = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
            var bytes = new byte[encoded.remaining()];
            encoded.get(bytes);
            return bytes;
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("invalid rescue journal text", invalid);
        }
    }

    static Read read(byte[] bytes) {
        if (bytes.length < MAGIC.length) {
            boolean zeros = true;
            for (byte b : bytes) zeros &= b == 0;
            if (zeros || Arrays.equals(bytes, 0, bytes.length, MAGIC, 0, bytes.length))
                return new Read(null, List.of(), bytes.length, null);
            return wrongMagic();
        }
        if (!Arrays.equals(bytes, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) return wrongMagic();

        var in = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        var crc = new CRC32C();
        var batches = new ArrayList<Batch>();
        Header header = null;
        long next = 0;
        for (int at = MAGIC.length; at < bytes.length;) {
            int size = frameSize(in, at);
            if (size == 0 || !matches(in, at, size, crc)) {
                for (int p = at + 1; p <= bytes.length - FRAME - BATCH; p++) {
                    int laterSize = frameSize(in, p);
                    if (laterSize == 0) continue;
                    long sequence = in.getLong(p + FRAME);
                    if (Long.compareUnsigned(sequence, next) >= 0 &&
                            Long.compareUnsigned(sequence - next, 1_000_000) < 0 &&
                            matches(in, p, laterSize, crc))
                        return new Read(header, batches, 0, "the batch at byte " + at + " is damaged, and more follows it");
                }
                return new Read(header, batches, bytes.length - at, null);
            }

            var batch = parse(in, at + FRAME, at + FRAME + size);
            if (batch == null)
                return new Read(header, batches, 0, "the batch at byte " + at + " passes its checksum but doesn't read");
            next = batch.sequence + 1;
            if (header == null) {
                header = header(batch);
                if (header == null) return new Read(null, batches, 0, "it has no header");
            } else batches.add(batch);
            at += FRAME + size;
        }
        return new Read(header, batches, 0, null);
    }

    private static Read wrongMagic() {
        return new Read(null, List.of(), 0, "it doesn't start as a rescue journal");
    }

    private static int frameSize(ByteBuffer in, int at) {
        int left = in.capacity() - at;
        if (left < FRAME + BATCH) return 0;
        int size = in.getInt(at);
        // An unsigned length outside the signed range also cannot fit in this byte array.
        return size >= BATCH && size <= left - FRAME ? size : 0;
    }

    private static boolean matches(ByteBuffer in, int at, int size, CRC32C crc) {
        crc.reset();
        crc.update(in.array(), at + FRAME, size);
        return (int) crc.getValue() == in.getInt(at + 4);
    }

    private static Batch parse(ByteBuffer in, int start, int end) {
        int count = in.getInt(start + 16), at = start + BATCH;
        if (count < 0 || count > (end - at) / RECORD) return null;
        var records = new ArrayList<Record>();
        for (int i = 0; i < count; i++) {
            if (end - at < RECORD) return null;
            int kind = Byte.toUnsignedInt(in.get(at));
            long tick = in.getLong(at + 1);
            int keyLength = Short.toUnsignedInt(in.getShort(at + 9));
            at += 11;
            if (end - at < keyLength + 4) return null;
            String key = utf8(in.array(), at, keyLength);
            if (key == null) return null;
            at += keyLength;
            int payloadLength = in.getInt(at);
            at += 4;
            if (payloadLength < 0 || end - at < payloadLength) return null;
            records.add(new Record(kind, tick, key, Arrays.copyOfRange(in.array(), at, at + payloadLength)));
            at += payloadLength;
        }
        return at == end ? new Batch(in.getLong(start), in.getLong(start + 8), records) : null;
    }

    private static Header header(Batch batch) {
        if (batch.sequence != 0 || batch.records.size() != 1 || batch.records.getFirst().kind != 0) return null;
        byte[] payload = batch.records.getFirst().payload;
        String text = utf8(payload, 0, payload.length);
        if (text == null) return null;

        String level = "", id = "", hash = "", time = "";
        int format = -1, version = -1;
        long started = 0;
        for (String line : text.split("\n")) {
            int equals = line.indexOf('=');
            if (equals < 0) continue;
            String value = line.substring(equals + 1);
            switch (line.substring(0, equals)) {
                case "format" -> format = integer(value);
                case "level" -> level = value;
                case "data-version" -> version = integer(value);
                case "id" -> id = value;
                case "level-sha256" -> hash = value;
                case "level-time" -> time = value;
                case "started" -> {
                    try { started = decimal(value) ? Long.parseLong(value) : 0; }
                    catch (NumberFormatException e) { started = 0; }
                }
            }
        }
        return format == FORMAT ? new Header(level, version, id, hash, started,time) : null;
    }

    private static int integer(String value) {
        try { return decimal(value) ? Integer.parseInt(value) : -1; }
        catch (NumberFormatException e) { return -1; }
    }

    private static boolean decimal(String value) {
        if (value.isEmpty()) return false;
        int at = value.charAt(0) == '+' || value.charAt(0) == '-' ? 1 : 0;
        if (at == value.length()) return false;
        for (; at < value.length(); at++) {
            char digit = value.charAt(at);
            if (digit < '0' || digit > '9') return false;
        }
        return true;
    }

    private static String utf8(byte[] bytes, int at, int length) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, at, length)).toString();
        } catch (CharacterCodingException invalid) {
            return null;
        }
    }
}
