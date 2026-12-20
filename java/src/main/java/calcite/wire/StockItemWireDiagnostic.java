package calcite.wire;

/** A known native decode error in the detached stock-item codec. */
public final class StockItemWireDiagnostic {
    private StockItemWireDiagnostic() {}

    private static final class Detail extends Exception {
        private static final long serialVersionUID = 1L;
        Detail(String message) { super(message); }
    }

    static ProtocolException failure(String message) {
        return new ProtocolException("invalid detached stock item presentation", new Detail(message));
    }

    public static String message(ProtocolException failure) {
        return failure.getCause() instanceof Detail detail ? detail.getMessage() : null;
    }
}
