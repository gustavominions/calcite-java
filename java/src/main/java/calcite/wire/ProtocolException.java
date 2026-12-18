package calcite.wire;

import java.io.IOException;

/** A malformed or out-of-sequence Minecraft packet. */
public final class ProtocolException extends IOException {
    private static final long serialVersionUID = 1L;
    public ProtocolException(String message) { super(message); }
    public ProtocolException(String message, Throwable cause) { super(message, cause); }
}
