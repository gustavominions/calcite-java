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

    public record Full(ChunkPacket packet,SavedChunkTicks.Queues ticks,ChunkNbtDocument document) {
        public Full {Objects.requireNonNull(packet);Objects.requireNonNull(ticks);}
        public Full(ChunkPacket packet,SavedChunkTicks.Queues ticks){this(packet,ticks,null);}
    }
    public record Generated(Full full,ChunkNbtDocument document,List<CompoundTag> entities,Map<Integer,PoiChunkData.Section> pois) {
        public Generated {Objects.requireNonNull(full);Objects.requireNonNull(document);entities=List.copyOf(entities);pois=Map.copyOf(pois);}
    }

    public static Generated finish(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,boolean sky,
                                   SavedChunkTicks tickCodec,long gameTime) {
        var registry=GeneratedBlockRegistry.stock();
        var light=settle(center,decorated,sky,registry);
        var column=decorated.get(center);
        var projected=new ArrayList<ChunkPacket.BlockEntity>();
        for(var entity:column.blockEntities()) {
            var f=entity.children();
            if(!(f.get("id") instanceof StringTag)||
                    !(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag)||
                    !(f.get("z") instanceof IntTag z)||(x.value()>>4)!=center.x()||(z.value()>>4)!=center.z())
                throw new IllegalArgumentException("fresh block entity has invalid coordinates");
            project(center,entity).ifPresent(projected::add);
        }
        var packet=ChunkPacket.fromWorld(center,column.terrain().column(),light.lightData(center),projected);
        var document=save(column,light,SavedChunkTicks.WORLDGEN,gameTime,registry,false);
        // The wire/storage identity is the registry name. The server uses its own kind numbers.
        var owned=Objects.requireNonNull(tickCodec).read(center,document.tag());
        return new Generated(new Full(packet,owned),document,column.entities(),column.pois());
    }

    /** A lit terrain document and its sidecars. No packet or negotiated client registry is implied. */
    public record Storage(ChunkNbtDocument document,List<CompoundTag> entities,Map<Integer,PoiChunkData.Section> pois) {
        public Storage { Objects.requireNonNull(document);entities=List.copyOf(entities);pois=Map.copyOf(pois); }
    }

    public static Storage finishStorage(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,boolean sky,
                                        SavedChunkTicks tickCodec,long gameTime,GeneratedBlockRegistry registry) {
        var light=settle(center,decorated,sky,registry);
        var column=decorated.get(center);
        var document=save(column,light,registry==GeneratedBlockRegistry.stock()?SavedChunkTicks.WORLDGEN:Objects.requireNonNull(tickCodec),
                gameTime,registry,true);
        return new Storage(document,column.entities(),column.pois());
    }

    private static WorldLighting settle(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,
                                        boolean sky,GeneratedBlockRegistry registry) {
        Objects.requireNonNull(center);Objects.requireNonNull(decorated);
        if(decorated.size()!=9)throw new IllegalArgumentException("expected nine decorated columns");
        var columns=new LinkedHashMap<ChunkPos,WorldChunk>();
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var at=new ChunkPos(Math.addExact(center.x(),dx),Math.addExact(center.z(),dz));
            var column=Objects.requireNonNull(decorated.get(at),"missing decorated neighbor");
            if(!at.equals(column.terrain().position()))throw new IllegalArgumentException("decorated column position mismatch");
            column.terrain().requireRegistry(registry);
            columns.put(at,column.terrain().column());
        }
        var light=WorldLighting.initializeFreshNeighborhood(center,columns,sky,registry.lighting());
        light.propagateChunk(center);
        light.runLightUpdates();
        var column=decorated.get(center);
        if(!light.settledFreshCenter(column.terrain()))throw new IllegalStateException("fresh chunk lighting did not settle");
        return light;
    }

    /** Project saved block entity data into the chunk packet's public update tag. */
    public static java.util.Optional<ChunkPacket.BlockEntity> project(ChunkPos pos,CompoundTag entity) {
        return project(pos,entity,false);
    }

    /** The caller supplies the active block state for a trial spawner. */
    public static java.util.Optional<ChunkPacket.BlockEntity> project(ChunkPos pos,CompoundTag entity,boolean active) {
        var f=entity.children();
        if(!(f.get("id") instanceof StringTag id)||!(f.get("x") instanceof IntTag x)||
                !(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)||
                (x.value()>>4)!=pos.x()||(z.value()>>4)!=pos.z())
            throw new IllegalArgumentException("invalid stock block entity coordinates");
        String kind=id.value();
        int type=VanillaWorldRegistries.v26_4_1().blockEntityType(kind);
        if(type<0)return java.util.Optional.empty();
        var update=new LinkedHashMap<String,Tag>();
        switch(kind){
            case "minecraft:brushable_block" -> {if(f.containsKey("item"))update.put("item",f.get("item"));}
            case "minecraft:campfire","minecraft:shelf" -> {
                update.put("Items",f.getOrDefault("Items",new ListTag(0,List.of())));
                if(kind.equals("minecraft:shelf"))update.put("align_items_to_bottom",f.getOrDefault("align_items_to_bottom",new ByteTag((byte)0)));
            }
            case "minecraft:vault" -> update.put("shared_data",f.getOrDefault("shared_data",new CompoundTag(Map.of())));
            case "minecraft:trial_spawner" -> {
                if(active)update.put("next_mob_spawns_at",f.getOrDefault("next_mob_spawns_at",new LongTag(0)));
                if(f.containsKey("spawn_data"))update.put("spawn_data",f.get("spawn_data"));
            }
            case "minecraft:beacon","minecraft:conduit","minecraft:creaking_heart","minecraft:decorated_pot",
                    "minecraft:jigsaw","minecraft:piston","minecraft:sign","minecraft:hanging_sign","minecraft:skull",
                    "minecraft:structure_block","minecraft:test_block","minecraft:test_instance_block","minecraft:end_gateway",
                    "minecraft:banner","minecraft:mob_spawner" -> {
                for(var entry:f.entrySet())if(!List.of("id","x","y","z","keepPacked").contains(entry.getKey())&&
                        (!entry.getKey().equals("components")||kind.equals("minecraft:banner"))&&
                        (!entry.getKey().equals("SpawnPotentials")||!kind.equals("minecraft:mob_spawner")))
                    update.put(entry.getKey(),entry.getValue());
            }
            // Other registered types send their type and position with an empty update tag.
            default -> {}
        }
        return java.util.Optional.of(ChunkPacket.BlockEntity.at(x.value()&15,y.value(),z.value()&15,type,
                update.isEmpty()?null:new CompoundTag(update)));
    }

    private static ChunkNbtDocument save(FreshStockDecoration.Column column,WorldLighting light,
                                         SavedChunkTicks ticks,long gameTime,GeneratedBlockRegistry registry,boolean keepNoiseBiomes) {
        var terrain=column.terrain();var world=terrain.column();var pos=terrain.position();
        var sections=new ArrayList<Tag>();
        int bottom=world.minY()>>4;
        for(int y=bottom-1;y<=bottom+world.sectionCount();y++){
            var at=new LightSectionTopology.Section(pos.x(),y,pos.z());
            var sky=light.dataForPacket(true,at).filter(layer->!layer.isEmpty()).orElse(null);
            var block=light.dataForPacket(false,at).filter(layer->!layer.isEmpty()).orElse(null);
            if(y>=bottom&&y<bottom+world.sectionCount()){
                var section=terrain.storageSection(y,registry,keepNoiseBiomes);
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
        var fields=new LinkedHashMap<String,Tag>(ChunkNbtDocument.createFull(pos,bottom).tag().children());
        fields.put("structures",column.structures());
        fields.put("block_entities",new ListTag(column.blockEntities().isEmpty()?0:10,
                new ArrayList<Tag>(column.blockEntities())));
        fields.put("Heightmaps",new CompoundTag(heights));
        fields.put("sections",new ListTag(10,sections));
        fields.put("PostProcessing",new ListTag(9,post));
        fields.put("isLightOn",new ByteTag((byte)1));
        fields.putAll(ticks.pack(gameTime,column.ticks()).children());
        return ChunkNbtDocument.createFull(pos,bottom).withTag(new CompoundTag(fields));
    }
}
