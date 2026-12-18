package calcite.pack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class PackFormatTest {
    public static void main(String[] args) throws Exception {
        int rows = 0;
        try (var in = PackFormatTest.class.getResourceAsStream("/calcite/pack/pack-format-native.tsv")) {
            if (in == null) throw new AssertionError("pack format vectors missing");
            var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = lines.readLine()) != null;) {
                check(line.split("\t", -1));
                rows++;
            }
        }
        if (rows != 32) throw new AssertionError("expected 32 native pack format rows, got " + rows);
    }

    private static void check(String[] fields) {
        if (fields.length != 7) throw new AssertionError(List.of(fields));
        PackFormat from = format(fields[2]), to = format(fields[3]);
        Integer primary = fields[4].equals("-") ? null : Integer.valueOf(fields[4]);
        PackFormat.MajorRange old = majorRange(fields[5]);
        String got;
        try {
            var bounds = switch (fields[1]) {
                case "pack" -> PackFormat.validatePack(from, to, primary, old);
                case "overlay", "required" ->
                        PackFormat.validateOverlay("layer", from, to, old, fields[1].equals("required"));
                default -> throw new AssertionError(fields[1]);
            };
            got = bounds.min() + "/" + bounds.max() + "/" + bounds.compatibility();
        } catch (IllegalArgumentException badDeclaration) {
            got = badDeclaration.getMessage();
        }
        if (!got.equals(fields[6])) {
            throw new AssertionError(fields[0] + ": expected " + fields[6] + ", got " + got);
        }
    }

    private static PackFormat format(String text) {
        if (text.equals("-")) return null;
        var parts = text.split("\\.");
        int minor = parts[1].equals("*") ? Integer.MAX_VALUE : Integer.parseInt(parts[1]);
        return new PackFormat(Integer.parseInt(parts[0]), minor);
    }

    private static PackFormat.MajorRange majorRange(String text) {
        if (text.equals("-")) return null;
        var parts = text.split(",");
        return new PackFormat.MajorRange(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }
}
