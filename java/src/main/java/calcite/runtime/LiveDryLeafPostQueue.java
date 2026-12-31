package calcite.runtime;

// Native Calcite post-processing and scheduled-tick semantics (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedPostProcessing;
import calcite.world.StockDryLeafPostMarks;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;

/**
 * Native Level.check_ticks: a FULL container first owns its saved pending
 * rows, then dry post-processing schedules into the real queue, then the
 * pending rows unpack with negative subTickOrder. Only this existing ordinary
 * held stock source may issue the leaf distance calls.
 */
final class LiveDryLeafPostQueue {
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final SavedChunkTicks codec;
    private record Place(int kind,BlockPos position) {}
    private record Attempt(int kind,BlockPos position) {}

    LiveDryLeafPostQueue(TicketedStockLevel level,LivePlayWorld world,LiveBlockUpdates blocks,SavedChunkTicks codec){
        this.level=level;this.world=world;this.blocks=blocks;this.codec=codec;
    }

    void beforeUnpack(BlockPos.ChunkPos at,long time,ScheduledBlockTicks blockTicks,ScheduledBlockTicks fluidTicks)throws IOException{
        var pos=new ChunkPos(at.x(),at.z());
        var full=level.full(pos).orElse(null);
        if(full==null||full.document()==null||!SavedPostProcessing.hasMarks(full.document()))return;
        if(!level.stockLeafPostQueueReady(pos)||!blockTicks.loaded(at)||!fluidTicks.loaded(at))return;
        var held=level.editable(pos).orElse(null);
        if(held==null||held.originalDocument()!=full.document())return;
        var source=full.document();
        var prepared=StockDryLeafPostMarks.prepare(source,held.world());
        if(prepared.isEmpty())return;
        // No historical/normalized/unknown saved queue is silently dropped.
        var canonical=codec.pack(time,full.ticks()).children();
        for(String key:java.util.List.of("block_ticks","fluid_ticks"))
            if(!canonical.get(key).equals(source.tag().children().get(key)))return;
        var base=blockTicks.save(at,time).orElseThrow();
        var fluids=fluidTicks.save(at,time).orElseThrow();
        long first=world.nextScheduledOrder();
        var calls=prepared.orElseThrow().calls();
        if(first<0||first>Long.MAX_VALUE-calls.size()||time==Long.MAX_VALUE)return;

        // Native pack keeps saved pending rows first and then live rows by
        // subTickOrder. Appending is exact only if these new live orders
        // follow the actual current live queue. A foreign/cloned order
        // that would interleave is not reconstructed by this bounded cut.
        for(var queued:blockTicks.scheduled(at))if(queued.order()>=first)return;
        var next=new ArrayList<ScheduledBlockTicks.Saved>(base);
        var accepted=new HashSet<Place>();
        var attempts=new ArrayList<Attempt>(calls.size());
        for(var call:calls){
            int kind=blocks.blockKind(call.state());var target=call.position();
            if(kind<0||!target.chunk().equals(at))return;
            attempts.add(new Attempt(kind,target));
            var key=new Place(kind,target);
            if(!blockTicks.has(kind,target)&&accepted.add(key))
                next.add(new ScheduledBlockTicks.Saved(kind,target,1,0));
        }
        var expected=new SavedChunkTicks.Queues(next,fluids);

        // The physical compare/save includes both the complete prospective
        // native pack and the cleared marks. If it fails, neither the global
        // subTickOrder nor the live queue has been touched.
        var doc=SavedPostProcessing.clear(source,held.world());
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.putAll(codec.pack(time,expected).children());
        if(level.full(pos).orElse(null)!=full||world.nextScheduledOrder()!=first)
            throw new IOException("dry leaf post-process source changed");
        level.saveAt(pos,new FreshStockLighting.Full(full.packet(),expected,doc.withTag(new CompoundTag(fields))),time);

        // Consume the actual existing global scheduling sequence once per
        // original invocation, including duplicates. Do not make the new
        // requests saved-pending rows in the active container.
        for(var attempt:attempts)world.scheduleBlockAt(attempt.kind(),attempt.position(),time+1,0);
        if(world.nextScheduledOrder()!=first+attempts.size()
                ||!blockTicks.save(at,time).orElseThrow().equals(expected.blocks())
                ||!fluidTicks.save(at,time).orElseThrow().equals(expected.fluids()))
            throw new IOException("dry leaf post-process queue receipt changed");
    }
}
