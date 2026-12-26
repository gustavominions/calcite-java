package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.VanillaWorldRegistries;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.LongSupplier;

/** NoteBlock's tick-owned block events and the seven instruments which play from above. */
final class LiveNoteBlocks {
    private static final Set<String> HEADS=Set.of("minecraft:zombie_head","minecraft:skeleton_skull",
            "minecraft:creeper_head","minecraft:dragon_head","minecraft:wither_skeleton_skull",
            "minecraft:piglin_head","minecraft:player_head");
    private static final Set<String> TOP=Set.of("zombie","skeleton","creeper","dragon","wither_skeleton","piglin","custom_head");
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    static boolean head(String item){return HEADS.contains(item);}
    private final LiveBlockUpdates blocks;
    private final LivePlayWorld world;
    private final LinkedHashSet<BlockPos> events=new LinkedHashSet<>();
    private LiveBlockPublications output;
    private String dimension;
    private LongSupplier seeds;
    private java.util.function.Consumer<BlockPos> poweredVibrations=at->{};

    LiveNoteBlocks(LiveBlockUpdates blocks,LivePlayWorld world){this.blocks=blocks;this.world=world;}
    void feedback(LiveBlockPublications out,String dim,LongSupplier seeds){
        this.output=out;this.dimension=dim;this.seeds=seeds;
    }
    void poweredVibrations(java.util.function.Consumer<BlockPos> sink){poweredVibrations=java.util.Objects.requireNonNull(sink);}
    void play(BlockPos p,int state){queue(p,state);}
    void playPowered(BlockPos p,int state){if(queue(p,state))poweredVibrations.accept(p);}
    private boolean queue(BlockPos p,int state){
        var instrument=blocks.prop(state,"instrument");
        var above=world.state(p.offset(0,1,0));
        if(TOP.contains(instrument)||above.isPresent()&&blocks.isAir(above.getAsInt())){
            // Native posts on every admitted powered play even if its block event coalesces.
            events.add(p);return true;
        }
        return false;
    }
    void runEvents(Set<BlockPos.ChunkPos> ticking){
        for(var it=events.iterator();it.hasNext();){
            var p=it.next();
            if(!ticking.contains(p.chunk()))continue;
            it.remove();
            var state=world.state(p);
            if(state.isEmpty()||!blocks.name(state.getAsInt()).equals("minecraft:note_block"))continue;
            int s=state.getAsInt();
            String instrument=blocks.prop(s,"instrument");
            boolean base=!TOP.contains(instrument);
            float pitch=base?(float)Math.pow(2.0,(Integer.parseInt(blocks.prop(s,"note"))-12)/12.0):1;
            String sound=base?"minecraft:block.note_block."+instrument:
                    "minecraft:block.note_block.imitate."+(instrument.equals("dragon")?"ender_dragon":instrument);
            boolean direct=instrument.equals("custom_head");
            if(direct){
                var custom=world.blockEntity(p.offset(0,1,0)).map(e->e.children().get("note_block_sound"));
                if(custom.isEmpty()||!(custom.get() instanceof StringTag id))continue;
                sound=id.value();
            }
            if(output!=null)output.note(dimension,p,REGISTRY.blockType(s),sound,direct,pitch,seeds.getAsLong());
        }
    }
    void unload(BlockPos.ChunkPos p){events.removeIf(at->at.chunk().equals(p));}
}
