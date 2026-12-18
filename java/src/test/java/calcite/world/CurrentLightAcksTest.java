package calcite.world;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

public final class CurrentLightAcksTest {
    private static final ChunkPos CENTER = new ChunkPos(0, 0);

    public static void main(String[] args) throws Exception {
        var acks = new CurrentLightAcks();
        var arrived = new ArrayList<ChunkPos>();
        var trace = new StringBuilder();
        long sent = 0;
        TerrainHandoff.Unlit first = null;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var pos = new ChunkPos(x, z);
            var body = body(pos, 1);
            if (pos.equals(CENTER)) first = body;
            acks.came(body, ++sent);
            arrived.add(pos);
        }
        var init = new CurrentLightAcks.Step(9, arrived, List.of());
        var actualInit = report(acks, trace, "init", init);
        check(actualInit.initialized().get(4) == first && actualInit.lit().isEmpty(), "init became a lit reply");

        var replacement = body(CENTER, 88);
        acks.came(replacement, 10);
        var old = report(acks, trace, "replace-old-init", init);
        check(old.initialized().stream().noneMatch(body -> body.position().equals(CENTER)), "old reply reached replacement");
        var newInit = report(acks, trace, "replace-init", new CurrentLightAcks.Step(10, List.of(CENTER), List.of()));
        check(newInit.initialized().equals(List.of(replacement)), "replacement identity lost");
        var lit = new CurrentLightAcks.Step(11, List.of(), List.of(CENTER));
        check(report(acks, trace, "lit", lit).lit().equals(List.of(replacement)), "current lit missing");

        acks.went(CENTER);
        report(acks, trace, "went-old-lit", lit);
        var reentered = body(CENTER, 1);
        acks.came(reentered, 13);
        report(acks, trace, "reenter-old-lit", lit);
        // the service kept its holder request, so both lists contain the new center.
        var again = report(acks, trace, "reenter-init", new CurrentLightAcks.Step(13, List.of(CENTER), List.of(CENTER)));
        check(again.initialized().equals(List.of(reentered)) && again.lit().equals(List.of(reentered)), "reentry identity lost");
        report(acks, trace, "reenter-lit", new CurrentLightAcks.Step(14, List.of(), List.of()));

        try (var input = Objects.requireNonNull(CurrentLightAcksTest.class.getResourceAsStream("fresh-light-ack-26.4.1.txt"))) {
            var expected = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            check(expected.contentEquals(trace), trace.toString());
        }
        System.out.println("Current light acknowledgments: eight native trace rows, with stale replacement and unload replies rejected");
    }

    private static CurrentLightAcks.Accepted report(CurrentLightAcks acks, StringBuilder trace, String label,
                                                     CurrentLightAcks.Step step) {
        var result = acks.takeIn(step);
        trace.append(label).append(' ').append(step.covered()).append(' ')
                .append(keys(step.initialized())).append(' ').append(keys(step.lit())).append(" -> ")
                .append(keys(result.initialized().stream().map(TerrainHandoff.Unlit::position).toList())).append(' ')
                .append(keys(result.lit().stream().map(TerrainHandoff.Unlit::position).toList())).append('\n');
        return result;
    }

    private static String keys(List<ChunkPos> positions) {
        if (positions.isEmpty()) return "-";
        return String.join(",", positions.stream().map(p -> p.x() + ":" + p.z()).toList());
    }

    private static TerrainHandoff.Unlit body(ChunkPos at, int state) {
        var properties = ChunkProperties.vanilla26_4_1();
        var palette = new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES, properties.biomeCount(), properties.plainsBiome());
        var quarts = new HashMap<ChunkPos, List<RuntimePalette>>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            quarts.put(new ChunkPos(at.x() + x, at.z() + z), List.of(palette));
        var blocks = new int[4096];
        blocks[(8 << 8) | (9 << 4) | 7] = state;
        var chunk = new NoiseTerrain.Chunk(new NoiseTerrain.Level(0, 16), blocks, new int[256], new int[256], List.of(List.of()));
        return TerrainHandoff.assemble(at, chunk, 42, quarts);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
