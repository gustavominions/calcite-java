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
import java.util.regex.Pattern;

/** Original manifest digest over captured loader facts. Not a signature or code attestation. */
public final class CalciteV1ManifestDigest {
    private static final HexFormat HEX = HexFormat.of();
    private CalciteV1ManifestDigest() {}

    /** A parsed version: unsigned component bits and prerelease only, without build metadata. */
    public record Version(long major, long minor, long patch, String preRelease) {
        private static final Pattern DIGITS = Pattern.compile("[0-9]+");
        private static final Pattern IDENTIFIER = Pattern.compile("[0-9A-Za-z-]+");

        public Version { Objects.requireNonNull(preRelease); }

        /** Canonical version from a detached manifest value. The raw declaration is kept by the caller. */
        public static Version parse(String declaration) {
            int start = 0, end = declaration.length();
            while (start < end && whitespace(declaration.charAt(start))) start++;
            while (end > start && whitespace(declaration.charAt(end - 1))) end--;
            if (start < end && declaration.charAt(start) == 'v') start++;
            String value = declaration.substring(start, end);
            int plus = value.indexOf('+');
            if (plus >= 0) {
                checkIdentifiers(value.substring(plus + 1), false);
                value = value.substring(0, plus);
            }
            int dash = value.indexOf('-');
            String pre = "";
            if (dash >= 0) {
                pre = value.substring(dash + 1);
                checkIdentifiers(pre, true);
                value = value.substring(0, dash);
            }
            String[] parts = value.split("\\.", 4);
            if (parts.length > 3) throw invalidVersion();
            var numbers = new long[3];
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                if (!DIGITS.matcher(part).matches() || part.length() > 1 && part.charAt(0) == '0')
                    throw invalidVersion();
                try {
                    numbers[i] = Long.parseUnsignedLong(part);
                } catch (NumberFormatException overflow) {
                    throw invalidVersion();
                }
            }
            return new Version(numbers[0], numbers[1], numbers[2], pre);
        }

        private static void checkIdentifiers(String text, boolean prerelease) {
            for (String part : text.split("\\.", -1)) {
                if (!IDENTIFIER.matcher(part).matches() || prerelease && part.length() > 1 && part.charAt(0) == '0'
                        && DIGITS.matcher(part).matches()) throw invalidVersion();
            }
        }

        // Calx trim uses Unicode White_Space, not Java trim or strip.
        private static boolean whitespace(char c) {
            return c >= 0x09 && c <= 0x0d || c >= 0x2000 && c <= 0x200a
                    || c == 0x20 || c == 0x85 || c == 0xa0 || c == 0x1680 || c == 0x2028 || c == 0x2029
                    || c == 0x202f || c == 0x205f || c == 0x3000;
        }

        private static IllegalArgumentException invalidVersion() { return new IllegalArgumentException("invalid plugin version"); }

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
