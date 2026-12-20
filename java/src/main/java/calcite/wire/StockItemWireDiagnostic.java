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

    static ProtocolException unknownId(int id) {
        return failure("java.lang.IllegalArgumentException: No value with id " + id);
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
        int at = reader.position();
        return failure("java.lang.IndexOutOfBoundsException: readerIndex(" + at + ") + length(1) exceeds writerIndex("
                + at + "): UnpooledHeapByteBuf(ridx: " + at + ", widx: " + at + ", cap: " + at + "/" + at + ")");
    }

    public static String message(ProtocolException failure) {
        return failure.getCause() instanceof Detail detail ? detail.getMessage() : null;
    }
}
