package calcite.world;

// The current(k, covered) filter in pinned Calcite server/level.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Owner-side light replies for bodies sent to light, not chunk status or readiness. */
final class CurrentLightAcks {
    record Step(long covered, List<ChunkPos> initialized, List<ChunkPos> lit) {
        Step {
            initialized = List.copyOf(initialized);
            lit = List.copyOf(lit);
        }
    }

    record Accepted(List<TerrainHandoff.Unlit> initialized, List<TerrainHandoff.Unlit> lit) {}
    private record Arrival(long sent, TerrainHandoff.Unlit body) {}
    private final Map<ChunkPos, Arrival> arrivals = new HashMap<>();

    /** Once the owner actually sends Came, not when it swaps sections or requests a holder. */
    void came(TerrainHandoff.Unlit body, long sent) {
        arrivals.put(body.position(), new Arrival(sent, body));
    }

    void went(ChunkPos position) {
        arrivals.remove(position);
    }

    Accepted takeIn(Step step) {
        return new Accepted(current(step.initialized(), step.covered()), current(step.lit(), step.covered()));
    }

    private List<TerrainHandoff.Unlit> current(List<ChunkPos> positions, long covered) {
        var bodies = new ArrayList<TerrainHandoff.Unlit>();
        for (var position : positions) {
            var arrival = arrivals.get(position);
            if (arrival != null && Long.compareUnsigned(arrival.sent(), covered) <= 0) bodies.add(arrival.body());
        }
        return List.copyOf(bodies);
    }
}
