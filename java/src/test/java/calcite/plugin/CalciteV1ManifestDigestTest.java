package calcite.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import static calcite.plugin.CalciteV1ManifestDigest.*;

public final class CalciteV1ManifestDigestTest {
    private static final Version RELEASE = Version.parse("1.0.0");
    private static final CalciteV1LoaderPreview.Budgets DEFAULT = CalciteV1LoaderPreview.Budgets.defaults();

    public static void main(String[] args) throws IOException {
        versionVectors();
        String zetaSource = "id = \"zeta\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n";
        String appSource = "id = \"app\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n[dependencies]\nzeta = \"*\"\n";
        var zeta = entry(true, "zeta", zetaSource, false, 0, DEFAULT);
        var app = entry(true, "app", appSource, false, 0, DEFAULT);
        String original = digest(List.of(zeta, app));
        eq("v1:sha256:1de4f662505de14033d3ab466653779810f435533e1ef264b8f7c73a564e0b3c", original);
        neq(original, digest(List.of(app, zeta)));
        neq(original, digest(List.of(zeta, entry(true, "app", appSource + "# changed\n", false, 0, DEFAULT))));
        eq(original, digest(List.of(zeta, entry(false, "bad_load", null, true, 0, DEFAULT), app)));
        eq(digest(List.of()), digest(List.of(entry(false, "held", "", false, 0, DEFAULT))));

        var loose = entry(true, "demo", null, false, 0, DEFAULT);
        String baseline = digest(List.of(loose));
        neq(baseline, digest(List.of(entry(true, "other", null, false, 0, DEFAULT))));
        neq(baseline, digest(List.of(entry(true, "demo", "", false, 0, DEFAULT))));
        neq(baseline, digest(List.of(entry(true, "demo", null, true, 0, DEFAULT))));
        neq(baseline, digest(List.of(entry(true, "demo", null, false, 4, DEFAULT))));
        for (var budgets : List.of(new CalciteV1LoaderPreview.Budgets(20, 500, 256),
                new CalciteV1LoaderPreview.Budgets(10, 600, 256), new CalciteV1LoaderPreview.Budgets(10, 500, 64)))
            neq(baseline, digest(List.of(entry(true, "demo", null, false, 0, budgets))));

        var wide = new Entry(true, Optional.empty(), "demo", new Version(-1, 2, 3, "a.7"),
                "wásm:\n", -1, 19, true, Long.MIN_VALUE, new CalciteV1LoaderPreview.Budgets(20, 600, 64));
        eq("v1:sha256:802bd7ab8f3a2e72322003ecc54f9659ea77200fa1f8688dc0d652db2f2d5503", digest(List.of(wide)));
    }

    private static void versionVectors() throws IOException {
        var hex = HexFormat.of();
        try (var stream = CalciteV1ManifestDigestTest.class.getResourceAsStream("manifest-version-vectors.tsv")) {
            if (stream == null) throw new AssertionError("missing pinned manifest version vectors");
            for (String row : new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList()) {
                String[] fields = row.split("\t", 2);
                String declaration = new String(hex.parseHex(fields[0]), StandardCharsets.UTF_8);
                String parsed;
                try {
                    parsed = Version.parse(declaration).toString();
                } catch (IllegalArgumentException invalid) {
                    parsed = "invalid";
                }
                eq(row, fields[0] + "\t" + parsed);
            }
        }
    }

    private static Entry entry(boolean enabled, String id, String raw, boolean trusted, long granted,
                               CalciteV1LoaderPreview.Budgets budgets) {
        return new Entry(enabled, Optional.ofNullable(raw), id, RELEASE, "fake", 1, 0, trusted, granted, budgets);
    }

    private static void eq(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }

    private static void neq(String a, String b) {
        if (a.equals(b)) throw new AssertionError(a + " unexpectedly matches " + b);
    }
}
