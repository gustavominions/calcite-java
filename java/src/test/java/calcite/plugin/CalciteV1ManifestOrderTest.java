package calcite.plugin;

import calcite.plugin.CalciteV1ManifestDigest.Version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static calcite.plugin.CalciteV1ManifestOrder.*;

public final class CalciteV1ManifestOrderTest {
    public static void main(String[] args) throws IOException {
        try (var stream = CalciteV1ManifestOrderTest.class.getResourceAsStream("manifest-order-vectors.tsv")) {
            if (stream == null) throw new AssertionError("missing pinned manifest order fixture");
            var lines = new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            int at = 0;
            while (at < lines.size()) {
                String name = lines.get(at++).split("\t", -1)[1];
                var candidates = new ArrayList<Manifest>();
                while (lines.get(at).startsWith("manifest\t")) candidates.add(manifest(lines.get(at++)));
                var expected = new ArrayList<String>();
                expected.add(lines.get(at++));
                while (at < lines.size() && lines.get(at).startsWith("failure\t")) expected.add(lines.get(at++));
                List<String> actual = snapshot(order(candidates));
                if (!expected.equals(actual)) throw new AssertionError(name + ": " + expected + " != " + actual);
            }
        }
    }

    private static Manifest manifest(String line) {
        String[] values = line.split("\t", -1);
        var dependencies = new ArrayList<Dependency>();
        for (int i = 3; i < values.length; i += 3) {
            dependencies.add(new Dependency(values[i], CalciteV1VersionRequirement.parse(values[i + 1]),
                    Boolean.parseBoolean(values[i + 2])));
        }
        return new Manifest(values[1], Version.parse(values[2]), dependencies);
    }

    private static List<String> snapshot(Ordered sorted) {
        var result = new ArrayList<String>();
        result.add("order\t" + (sorted.order().isEmpty() ? "-"
                : sorted.order().stream().map(Object::toString).collect(Collectors.joining(","))));
        for (Failure failure : sorted.failed()) {
            String problem = switch (failure.problem()) {
                case Missing m -> "missing\t" + m.dependency() + "\t" + m.requirement();
                case VersionMismatch v -> "version\t" + v.dependency() + "\t" + v.requirement() + "\t" + v.found();
                case DependencyFailed d -> "dependency_failed\t" + d.dependency();
                case Cycle c -> "cycle\t" + String.join(",", c.stuck());
            };
            result.add("failure\t" + failure.index() + "\t" + problem);
        }
        return result;
    }
}
