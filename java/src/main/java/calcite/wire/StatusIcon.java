package calcite.wire;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.function.Consumer;

/** A server-list PNG validated the same way as the original status codec. */
public final class StatusIcon {
    private static final byte[] SIGNATURE = {(byte) 0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10};
    private static final int MAX_PNG_BYTES = 24_576;
    private static final String ERROR = "Couldn't load server icon: ";
    private static final HexFormat HEX = HexFormat.of().withUpperCase();
    private final String base64;

    private StatusIcon(String base64) { this.base64 = base64; }

    /** Prefer the server icon; a present but invalid primary never falls back to the world. */
    public static Optional<StatusIcon> load(Path serverIcon, Optional<Path> worldIcon, Consumer<String> report) {
        var path = Files.isRegularFile(serverIcon) ? Optional.of(serverIcon) : worldIcon.filter(Files::isRegularFile);
        if (path.isEmpty()) return Optional.empty();
        byte[] png;
        try (var in = Files.newInputStream(path.get())) {
            png = in.readNBytes(MAX_PNG_BYTES + 1);
        } catch (IOException unreadable) {
            report.accept(ERROR + "java.nio.file.AccessDeniedException: " + path.get());
            return Optional.empty();
        }
        try {
            return Optional.of(fromPng(png));
        } catch (ProtocolException invalid) {
            report.accept(invalid.getMessage());
            return Optional.empty();
        }
    }

    /** Check the original's PNG header contract; do not decode image data or load any files. */
    public static StatusIcon fromPng(byte[] png) throws ProtocolException {
        if (png.length < 8) throw failure("EOFException");
        if (!Arrays.equals(SIGNATURE, 0, 8, png, 0, 8)) {
            throw failure("Bad PNG Signature: " + HEX.formatHex(png, 0, 8));
        }
        if (png.length < 26) throw failure("EOFException");
        var header = ByteBuffer.wrap(png);
        int length = header.getInt(8);
        if (length != 13) throw failure("Bad length for IHDR chunk: " + length);
        if (header.getInt(12) != 0x49484452) throw failure("Bad type for IHDR chunk: " + HEX.formatHex(png, 12, 16));
        int width = header.getInt(16);
        int height = header.getInt(20);
        int depth = png[24];
        int color = png[25];
        if (depth != 1 && depth != 2 && depth != 4 && depth != 8 && depth != 16) throw failure("Invalid bit depth: " + depth);
        if (color != 0 && color != 2 && color != 3 && color != 4 && color != 6) throw failure("Invalid color type: " + color);
        if (depth == 16) {
            long estimate = 4L * width * height * 2;
            if (estimate != (int) estimate) {
                throw failure("Bounds check failed, " + width + "x" + height + "@16, type: " + color);
            }
        }
        if (width != 64 || height != 64) {
            throw failure("Invalid world icon size [" + width + ", " + height + "], but expected [64, 64]");
        }
        if (png.length > MAX_PNG_BYTES) throw new ProtocolException("status icon exceeds string budget");
        return new StatusIcon(Base64.getEncoder().encodeToString(png));
    }

    private static ProtocolException failure(String reason) { return new ProtocolException(ERROR + reason); }
    String base64() { return base64; }
    byte[] png() { return Base64.getDecoder().decode(base64); }

    @Override public boolean equals(Object other) {
        return other instanceof StatusIcon icon && base64.equals(icon.base64);
    }

    @Override public int hashCode() { return base64.hashCode(); }
}
