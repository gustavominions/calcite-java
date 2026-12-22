package calcite.plugin;

import calcite.runtime.TicketedStockLevel;
import calcite.world.ChunkPos;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One stock cohort owner; directory entries name locations, not tickets or permanently live chunks. */
final class CalciteV1StockChunkRecords implements AutoCloseable {
    private final CalciteV1ChunkView.Directory handles = new CalciteV1ChunkView.Directory(List.of());
    private final Map<Long,String> worlds;
    final CalciteV1Core.ScratchSequence scratch = new CalciteV1Core.ScratchSequence(0);

    CalciteV1ChunkView.Location location(CalciteV1.Handle h) { return handles.location(h); }
    boolean inWorld(long rawWorld, CalciteV1ChunkView.Location location) {
        return location.world().equals(worlds.get(rawWorld));
    }
    CalciteV1StockChunkRecords(Map<Long,String> worlds) { this.worlds = Map.copyOf(worlds); }

    private final Map<String, Runnable> watches = new HashMap<>();
    private final Set<CalciteV1ChunkView.Location> resident = new HashSet<>(), retired = new HashSet<>();

    long issue(long rawWorld, TicketedStockLevel level, ChunkPos pos) {
        String world = worlds.get(rawWorld);
        if (world == null) return -3;
        if (!level.fullResident(pos)) return -9;
        var location = new CalciteV1ChunkView.Location(world,pos);
        long handle = handles.remember(location);
        if (handle == 0) return -15;
        watches.computeIfAbsent(world, ignored -> level.onFullExit(at -> {
            var gone = new CalciteV1ChunkView.Location(world,at);
            if (resident.remove(gone)) retired.add(gone);
        }));
        resident.add(location);
        return handle;
    }

    CalciteV1ChunkView.Location resolve(long rawWorld, TicketedStockLevel level, long raw) {
        String world = worlds.get(rawWorld);
        var location = handles.location(new CalciteV1.Handle(raw));
        return location != null && location.world().equals(world) && resident.contains(location)
                && level.fullResident(location.position()) ? location : null;
    }

    void settle(CalciteV1DataService data) {
        for (var chunk : retired)
            data.forgetChunk(chunk.world(),chunk.position().x(),chunk.position().z());
        retired.clear();
    }

    @Override public void close() {
        watches.values().forEach(Runnable::run);
        watches.clear(); resident.clear(); retired.clear();
    }
}
