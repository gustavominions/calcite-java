package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/** Keep the saved border's stage and metadata while returning its later block/tick/mark edits. */
final class LateProtoDecoration {
    private LateProtoDecoration(){}

    static Optional<StockWorldGeneration.LateDecoration> merge(ChunkNbtDocument before,FeatureRegion.Chunk made){
        // Entity and POI ownership needs its own handoff. Never publish a partial replacement.
        if(!made.blockEntities.isEmpty()||!made.entities.isEmpty()||!made.savedPois().isEmpty())
            throw new UnsupportedOperationException("late saved decoration requires an entity or POI handoff");
        var level=made.level;
        var original=SavedTerrainColumns.blocks(before,level);
        var queues=SavedChunkTicks.WORLDGEN.read(before.position(),before.tag());
        var changedQueues=new SavedChunkTicks.Queues(queued(made.blocksScheduled),queued(made.fluidsScheduled));
        var oldMarks=SavedPostProcessing.hasMarks(before)?SavedPostProcessing.offsets(before,level.minY(),level.height()/16)
                :java.util.Collections.nCopies(level.height()/16,List.<Integer>of());
        boolean blocksChanged=!Arrays.equals(original,made.blocks),ticksChanged=!queues.equals(changedQueues),
                marksChanged=!oldMarks.equals(made.post);
        if(!blocksChanged&&!ticksChanged&&!marksChanged)return Optional.empty();

        var updated=before;
        var blockRegistry=VanillaWorldRegistries.v26_4_1().blockStates();
        if(blocksChanged){
            for(int i=0;i<level.height()/16;i++){
                int start=i*4096,stop=start+4096;
                if(Arrays.equals(original,start,stop,made.blocks,start,stop))continue;
                int y=(level.minY()>>4)+i;
                var section=updated.section(y).orElseThrow();
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry.size(),made.blocks[start]);
                for(int j=start+1;j<stop;j++)palette.set(j-start,made.blocks[j]);
                updated=updated.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,blockRegistry,palette));
            }
        }
        var fields=new LinkedHashMap<>(updated.tag().children());
        if(blocksChanged){
            var heights=fields.get("Heightmaps") instanceof CompoundTag h?new LinkedHashMap<>(h.children()):new LinkedHashMap<String,Tag>();
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                    WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES)){
                var words=new BitStorage(32-Integer.numberOfLeadingZeros(level.height()),256);
                for(int z=0;z<16;z++)for(int x=0;x<16;x++)words.set((z<<4)|x,made.height(kind,x,z)-level.minY());
                heights.put(kind.name(),new LongArrayTag(words.words()));
            }
            fields.put("Heightmaps",new CompoundTag(heights));
        }
        if(ticksChanged){
            var packed=SavedChunkTicks.WORLDGEN.pack(0,changedQueues).children();
            if(!queues.blocks().equals(changedQueues.blocks()))fields.put("block_ticks",packed.get("block_ticks"));
            if(!queues.fluids().equals(changedQueues.fluids()))fields.put("fluid_ticks",packed.get("fluid_ticks"));
        }
        if(marksChanged){
            var post=new ArrayList<Tag>();
            for(var section:made.post){
                var offsets=new ArrayList<Tag>();
                for(int offset:section)offsets.add(new ShortTag((short)offset));
                post.add(new ListTag(offsets.isEmpty()?0:2,offsets));
            }
            fields.put("PostProcessing",new ListTag(9,post));
        }
        return Optional.of(new StockWorldGeneration.LateDecoration(before,updated.withTag(new CompoundTag(fields))));
    }

    /** The storage lease checks that no generator-supplied replacement alters save ownership. */
    static boolean retainsMetadata(ChunkNbtDocument before,ChunkNbtDocument after) {
        var a=new LinkedHashMap<>(before.tag().children());var b=new LinkedHashMap<>(after.tag().children());
        for(String key:List.of("sections","Heightmaps","PostProcessing","block_ticks","fluid_ticks")){a.remove(key);b.remove(key);}
        if(!a.equals(b))return false;
        var prior=before.sections();var next=after.sections();
        if(prior.size()!=next.size())return false;
        for(int i=0;i<prior.size();i++){
            var x=new LinkedHashMap<>(prior.get(i).tag().children());var y=new LinkedHashMap<>(next.get(i).tag().children());
            x.remove("block_states");y.remove("block_states");
            if(!x.equals(y))return false;
        }
        return true;
    }

    private static List<Saved> queued(FeatureRegion.TickQueue ticks){
        return ticks.values().stream().map(t->new Saved(t.kind(),new calcite.game.BlockPos(t.pos().x(),t.pos().y(),t.pos().z()),
                0,t.priority())).toList();
    }
}
