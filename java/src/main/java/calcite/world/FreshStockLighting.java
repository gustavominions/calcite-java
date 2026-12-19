package calcite.world;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import calcite.wire.NbtCodec.*;

/** Complete the light stage for a decorated, entity-free stock neighborhood. */
public final class FreshStockLighting {
    private FreshStockLighting(){}

    public record Full(ChunkPacket packet,SavedChunkTicks.Queues ticks) {
        public Full {Objects.requireNonNull(packet);Objects.requireNonNull(ticks);}
    }
    public record Generated(Full full,ChunkNbtDocument document) {
        public Generated {Objects.requireNonNull(full);Objects.requireNonNull(document);}
    }

    public static Generated finish(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,boolean sky,
                                   SavedChunkTicks tickCodec,long gameTime) {
        Objects.requireNonNull(center);Objects.requireNonNull(decorated);
        var columns=new LinkedHashMap<ChunkPos,WorldChunk>();
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var at=new ChunkPos(Math.addExact(center.x(),dx),Math.addExact(center.z(),dz));
            var column=Objects.requireNonNull(decorated.get(at),"missing decorated neighbor");
            if(!at.equals(column.terrain().position()))throw new IllegalArgumentException("decorated column position mismatch");
            columns.put(at,column.terrain().column());
        }
        var light=WorldLighting.initializeFreshNeighborhood(center,columns,sky);
        light.propagateChunk(center);
        light.runLightUpdates();
        var column=decorated.get(center);
        if(!light.settledFreshCenter(column.terrain()))throw new IllegalStateException("fresh chunk lighting did not settle");
        var packet=ChunkPacket.fromWorld(center,columns.get(center),light.lightData(center),List.of());
        var document=save(column,light,Objects.requireNonNull(tickCodec),gameTime);
        return new Generated(new Full(packet,column.ticks()),document);
    }

    private static ChunkNbtDocument save(FreshStockDecoration.Column column,WorldLighting light,
                                         SavedChunkTicks ticks,long gameTime) {
        var terrain=column.terrain();var world=terrain.column();var pos=terrain.position();
        var registry=VanillaWorldRegistries.v26_4_1();
        var sections=new ArrayList<Tag>();
        int bottom=world.minY()>>4;
        for(int y=bottom-1;y<=bottom+world.sectionCount();y++){
            var at=new LightSectionTopology.Section(pos.x(),y,pos.z());
            var sky=light.dataForPacket(true,at).filter(layer->!layer.isEmpty()).orElse(null);
            var block=light.dataForPacket(false,at).filter(layer->!layer.isEmpty()).orElse(null);
            if(y>=bottom&&y<bottom+world.sectionCount()){
                var section=world.copySectionPalettes(ChunkSectionNbt.create(y),registry.blockStates(),registry.biomes());
                sections.add(section.withLight(true,sky).withLight(false,block).tag());
            }else if(sky!=null||block!=null){
                sections.add(ChunkSectionNbt.create(y).withLight(true,sky).withLight(false,block).tag());
            }
        }
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        var post=new ArrayList<Tag>();
        for(var offsets:terrain.postProcessing()){
            var values=new ArrayList<Tag>();
            for(int offset:offsets)values.add(new ShortTag((short)offset));
            post.add(new ListTag(values.isEmpty()?0:2,values));
        }
        var empty=new CompoundTag(Map.of());
        var fields=new LinkedHashMap<String,Tag>(ChunkNbtDocument.createFull(pos,bottom).tag().children());
        fields.put("structures",new CompoundTag(Map.of("starts",empty,"References",empty)));
        fields.put("Heightmaps",new CompoundTag(heights));
        fields.put("sections",new ListTag(10,sections));
        fields.put("PostProcessing",new ListTag(9,post));
        fields.put("isLightOn",new ByteTag((byte)1));
        fields.putAll(ticks.pack(gameTime,column.ticks()).children());
        return ChunkNbtDocument.createFull(pos,bottom).withTag(new CompoundTag(fields));
    }
}
