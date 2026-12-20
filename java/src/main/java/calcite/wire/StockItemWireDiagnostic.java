package calcite.wire;

/** A known native decode error in the detached stock-item codec. */
public final class StockItemWireDiagnostic {
    private StockItemWireDiagnostic() {}

    private static final class Detail extends Exception {
        private static final long serialVersionUID = 1L;
        Detail(String message) { super(message); }
    }

    static ProtocolException failure(String message) {
        return new ProtocolException("invalid detached stock item", new Detail(message));
    }

    private static final class CustomData extends Exception {
        private static final long serialVersionUID = 1L;
        final NbtCodec.Tag rejected;
        CustomData(NbtCodec.Tag rejected) { this.rejected = rejected; }
    }

    static ProtocolException rejectedCustomData(NbtCodec.Tag tag) {
        return new ProtocolException("stock item metadata must be a compound", new CustomData(tag));
    }

    public static NbtCodec.Tag customData(ProtocolException failure) {
        return failure.getCause() instanceof CustomData detail ? detail.rejected : null;
    }

    static ProtocolException unknownId(int id) {
        return failure("java.lang.IllegalArgumentException: No value with id " + id);
    }

    static ProtocolException nbtFailure(java.io.IOException cause) {
        if(cause instanceof ProtocolException p && message(p)!=null)return p;
        String message=cause.getMessage();
        String prefix="NBT collection exceeds configured limit: ";
        if(message!=null && message.startsWith(prefix)) {
            String[] parts=message.substring(prefix.length()).split(" x ");
            try {
                long count=Long.parseLong(parts[0]),width=Long.parseLong(parts[1]);
                long bytes=count*width;
                if(count>=0 && width>0 && bytes>2097152)
                    return failure("net.minecraft.nbt.NbtAccounterException: Tried to read NBT tag that was too big; tried to allocate: 24 + "
                            +bytes+" bytes where max allowed: 2097152");
            } catch(RuntimeException ignored) { }
        }
        return failure("net.minecraft.nbt.ReportedNbtException: Loading NBT data");
    }

    static int varInt(PacketReader reader) throws ProtocolException {
        try { return reader.varInt(); }
        catch (ProtocolException failure) { throw forByteRead(reader, failure); }
    }

    static boolean flag(PacketReader reader) throws ProtocolException {
        try { return reader.bool(); }
        catch (ProtocolException failure) { throw forByteRead(reader, failure); }
    }

    private static ProtocolException forByteRead(PacketReader reader, ProtocolException failure) {
        return reader.remaining() == 0 && failure.getMessage().equals("Not enough bytes in buffer, expected 1, but got 0")
                ? endOfInput(reader) : failure;
    }

    static ProtocolException endOfInput(PacketReader reader) {
        return shortField(reader, 1);
    }

    static int color(PacketReader reader) throws ProtocolException {
        if (reader.remaining() < 4) throw shortField(reader, 4);
        return reader.i32();
    }

    static int count(PacketReader reader, int max) throws ProtocolException {
        try { return reader.count(max); }
        catch (ProtocolException failure) { throw forByteRead(reader, failure); }
    }

    private static ProtocolException shortField(PacketReader reader, int width) {
        int at = reader.position(), end = at + reader.remaining();
        return failure("java.lang.IndexOutOfBoundsException: readerIndex(" + at + ") + length(" + width
                + ") exceeds writerIndex(" + end + "): UnpooledHeapByteBuf(ridx: " + at + ", widx: " + end
                + ", cap: " + end + "/" + end + ")");
    }

    public static String message(ProtocolException failure) {
        return failure.getCause() instanceof Detail detail ? detail.getMessage() : null;
    }
}
