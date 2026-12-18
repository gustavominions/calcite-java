package calcite.plugin;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Original manifest digest over captured loader facts. Not a signature or code attestation. */
public final class CalciteV1ManifestDigest {
    private static final HexFormat HEX = HexFormat.of();
    private CalciteV1ManifestDigest() {}

    /** A parsed version: unsigned component bits and prerelease only, without build metadata. */
    public record Version(long major, long minor, long patch, String preRelease) {
        public Version { Objects.requireNonNull(preRelease); }
        @Override public String toString() {
            return Long.toUnsignedString(major) + "." + Long.toUnsignedString(minor)
                    + "." + Long.toUnsignedString(patch) + (preRelease.isEmpty() ? "" : "-" + preRelease);
        }
    }

    /** Already captured facts in actual load order, not a request to load or grant anything. */
    public record Entry(boolean enabled, Optional<String> capturedManifest, String id, Version version,
                        String runtime, int apiMajor, int apiMinor, boolean trusted, long granted,
                        CalciteV1LoaderPreview.Budgets budgets) {
        public Entry {
            Objects.requireNonNull(capturedManifest);
            Objects.requireNonNull(id);
            Objects.requireNonNull(version);
            Objects.requireNonNull(runtime);
            Objects.requireNonNull(budgets);
        }
    }

    public static String digest(List<Entry> loadOrder) {
        MessageDigest result = sha256();
        ascii(result, "calcite:plugin-manifests:v1\n");
        for (var entry : loadOrder) {
            if (!entry.enabled()) continue;
            if (entry.capturedManifest().isPresent()) {
                result.update((byte) '1');
                MessageDigest manifest = sha256();
                manifest.update(utf8(entry.capturedManifest().get()));
                ascii(result, HEX.formatHex(manifest.digest()));
            } else result.update((byte) '0');
            field(result, entry.id());
            field(result, entry.version().toString());
            field(result, entry.runtime());
            var b = entry.budgets();
            ascii(result, Integer.toUnsignedString(entry.apiMajor()) + "." + Integer.toUnsignedString(entry.apiMinor())
                    + " " + entry.trusted() + " " + Long.toUnsignedString(entry.granted()) + " "
                    + b.tickMillis() + " " + b.worldgenMillis() + " " + b.heapMiB() + "\n");
        }
        return "v1:sha256:" + HEX.formatHex(result.digest());
    }

    private static void field(MessageDigest digest, String value) {
        ByteBuffer bytes = utf8(value);
        ascii(digest, bytes.remaining() + ":");
        digest.update(bytes);
    }

    private static ByteBuffer utf8(String value) {
        try {
            return StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
        } catch (CharacterCodingException malformed) {
            throw new IllegalArgumentException("invalid manifest metadata unicode", malformed);
        }
    }

    private static void ascii(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new AssertionError("SHA-256 unavailable", missing);
        }
    }
}
