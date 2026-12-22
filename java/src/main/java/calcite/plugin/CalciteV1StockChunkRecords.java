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

    private final java.util.Set<Integer> epochs = new HashSet<>();
    private final java.security.SecureRandom epochSource = new java.security.SecureRandom();
    private int epoch, eventSerial;
    private Event active;

    final class Event implements AutoCloseable {
        final long handle;
        final CalciteV1ChunkView.Location at;
        final java.util.function.Supplier<calcite.world.ChunkNbtDocument> snapshot;
        Event(long handle,CalciteV1ChunkView.Location at,java.util.function.Supplier<calcite.world.ChunkNbtDocument> snapshot) {
            this.handle=handle;this.at=at;this.snapshot=snapshot;
        }
        public void close() { if(active==this)active=null; }
    }

    Event begin(CalciteV1ChunkView.Location at,java.util.function.Supplier<calcite.world.ChunkNbtDocument> snapshot) {
        if(active!=null)throw new IllegalStateException("nested chunk event");
        if(epochs.isEmpty()||eventSerial==0x7f_ffff) {
            do { epoch=epochSource.nextInt(); } while(!epochs.add(epoch));
            eventSerial=0;
        }
        long index=(Integer.toUnsignedLong(epoch)&0x1ff)<<23|++eventSerial;
        long raw=CalciteV1.Handle.make(4,index,(epoch>>>9)|0x80_0000).raw();
        return active=new Event(raw,at,snapshot);
    }

    void unloaded(CalciteV1ChunkView.Location at) { resident.remove(at); retired.add(at); }

    private boolean loaned(CalciteV1ChunkView.Location at) { return active!=null&&active.at.equals(at); }
    calcite.world.ChunkNbtDocument snapshot(CalciteV1ChunkView.Location at,TicketedStockLevel level) {
        return loaned(at)?active.snapshot.get():level.fullSnapshot(at.position()).orElse(null);
    }
    CalciteV1ChunkView.Location location(CalciteV1.Handle h) {
        return active!=null&&active.handle==h.raw()?active.at:handles.location(h);
    }
    boolean inWorld(long rawWorld, CalciteV1ChunkView.Location location) {
        return location.world().equals(worlds.get(rawWorld));
    }
    CalciteV1StockChunkRecords(Map<Long,String> worlds) { this.worlds = Map.copyOf(worlds); }

    private final Map<String, Runnable> watches = new HashMap<>();
    private final Set<CalciteV1ChunkView.Location> resident = new HashSet<>(), retired = new HashSet<>();

    long issue(long rawWorld, TicketedStockLevel level, ChunkPos pos) {
        String world = worlds.get(rawWorld);
        if (world == null) return -3;
        var location = new CalciteV1ChunkView.Location(world,pos);
        if (!loaned(location) && !level.fullResident(pos)) return -9;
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
        var location = location(new CalciteV1.Handle(raw));
        return location != null && location.world().equals(world) && (loaned(location) || resident.contains(location)
                && level.fullResident(location.position())) ? location : null;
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
