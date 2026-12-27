package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.StockBellShape;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Ordinary stock bell's transient, held, redstone-only ring owner. */
final class LiveBells {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private record Event(BlockPos pos,Direction facing){}
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final LiveFluidWorld fluids;
    private final LinkedHashSet<Event> events=new LinkedHashSet<>();
    private final Map<BlockPos,Integer> shaking=new LinkedHashMap<>();
    private LiveBlockPublications output;
    private String dimension;
    LiveBells(LivePlayWorld world,TicketedStockLevel level,LiveFluidWorld fluids){
        this.world=world;this.level=level;this.fluids=fluids;
    }
    void feedback(LiveBlockPublications out,String dimension){output=Objects.requireNonNull(out);this.dimension=dimension;}
    static boolean canonical(CompoundTag row,BlockPos p){
        if(row==null)return false;var f=row.children();
        return f.keySet().equals(Set.of("id","x","y","z"))&&new StringTag("minecraft:bell").equals(f.get("id"))&&
                new IntTag(p.x()).equals(f.get("x"))&&new IntTag(p.y()).equals(f.get("y"))&&new IntTag(p.z()).equals(f.get("z"));
    }
    boolean held(BlockPos p){
        var row=world.blockEntity(p).orElse(null);var state=world.state(p);
        return state.isPresent()&&StockBellShape.handles(state.getAsInt())&&canonical(row,p)&&world.uniqueBlockEntity(p,row);
    }
    void ring(BlockPos p,Direction facing){
        if(!held(p)||facing==null||facing.ordinal()<2)return;
        // Native onHit resets the shake even if this block event key is
        // already waiting; the event queue itself coalesces that exact key.
        shaking.put(p,0);events.add(new Event(p,facing));
        fluids.stockSound(p,"minecraft:block.bell.use",2F,1F);
    }
    void runEvents(Set<BlockPos.ChunkPos> ticking){
        for(var it=events.iterator();it.hasNext();){
            var event=it.next();if(!ticking.contains(event.pos.chunk()))continue;
            it.remove();if(!held(event.pos))continue;
            // Native triggerEvent/hear_bell resets the shake again when the
            // queued event actually runs, including a deferred event.
            shaking.put(event.pos,0);
            if(output!=null)output.bellEvent(dimension,event.pos,R.blockType(world.state(event.pos).orElseThrow()),event.facing.ordinal());
        }
    }
    /** Tick in the actual saved BE row order; this owner does not simulate raiders. */
    boolean tickRow(BlockPos.ChunkPos col,CompoundTag row){
        var f=row.children();if(!new StringTag("minecraft:bell").equals(f.get("id")))return false;
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var at=new BlockPos(x.value(),y.value(),z.value());
        if(!at.chunk().equals(col)||!shaking.containsKey(at))return true;
        if(!held(at)){forget(at);return true;}
        int ticks=shaking.get(at)+1;
        if(ticks>=50)shaking.remove(at);else shaking.put(at,ticks);
        return true;
    }
    void tick(Set<BlockPos.ChunkPos> columns){
        for(var col:columns){
            var full=level.full(new ChunkPos(col.x(),col.z()));
            if(full.isEmpty()||full.get().document()==null||
                    !(full.get().document().tag().children().get("block_entities") instanceof ListTag list))continue;
            for(var raw:list.elements())if(raw instanceof CompoundTag row)tickRow(col,row);
        }
    }
    OptionalInt shake(BlockPos at){var ticks=shaking.get(at);return ticks==null?OptionalInt.empty():OptionalInt.of(ticks);}
    void forget(BlockPos at){shaking.remove(at);events.removeIf(e->e.pos.equals(at));}
    void unload(BlockPos.ChunkPos col){shaking.keySet().removeIf(p->p.chunk().equals(col));events.removeIf(e->e.pos.chunk().equals(col));}
}
