package calcite.plugin;

import calcite.plugin.CalciteV1ManifestDigest.Version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

public final class CalciteV1VersionRequirementTest {
    private static final HexFormat HEX = HexFormat.of();

    public static void main(String[] args) throws IOException {
        try (var stream = CalciteV1VersionRequirementTest.class.getResourceAsStream("manifest-requirement-vectors.tsv")) {
            if (stream == null) throw new AssertionError("missing pinned version requirement vectors");
            var lines = new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            var versions = Arrays.stream(lines.getFirst().split("\t"))
                    .map(CalciteV1VersionRequirementTest::unhex).map(Version::parse).toList();
            for (String row : lines.subList(1, lines.size())) {
                String[] fields = row.split("\t", -1);
                String raw = unhex(fields[0]);
                CalciteV1VersionRequirement requirement;
                try {
                    requirement = CalciteV1VersionRequirement.parse(raw);
                } catch (IllegalArgumentException invalid) {
                    if (fields.length == 2 && fields[1].equals("invalid")) continue;
                    throw new AssertionError("version requirement should be valid: " + raw, invalid);
                }
                if (fields.length != 3) throw new AssertionError("version requirement should be rejected: " + raw);
                if (!unhex(fields[1]).equals(requirement.text())) throw new AssertionError("different requirement text: " + raw);
                if (fields[2].length() != versions.size()) throw new AssertionError("wrong match mask size: " + raw);
                for (int i = 0; i < versions.size(); i++) {
                    Version version = versions.get(i);
                    boolean expected = fields[2].charAt(i) == '1';
                    if (requirement.matches(version) != expected) {
                        throw new AssertionError("version requirement " + raw + " on " + version + " expected " + expected);
                    }
                }
            }
        }
    }

    private static String unhex(String text) { return new String(HEX.parseHex(text), StandardCharsets.UTF_8); }
}
