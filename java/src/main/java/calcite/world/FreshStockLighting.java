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

    public record Full(ChunkPacket packet,SavedChunkTicks.Queues ticks,ChunkNbtDocument document,Handoff handoff) {
        public Full {Objects.requireNonNull(packet);Objects.requireNonNull(ticks);}
        public Full(ChunkPacket packet,SavedChunkTicks.Queues ticks,ChunkNbtDocument document){this(packet,ticks,document,null);}
        public Full(ChunkPacket packet,SavedChunkTicks.Queues ticks){this(packet,ticks,null,null);}

        /** The live light owner can receive the generated engine's implicit
         * empty layers, whereas an ordinary cold load receives only NBT. */
        public SavedChunkFeed.LoadedChunk lightingBody(SavedChunkFeed.Dimension dimension)throws java.io.IOException {
            // The existing cold reader may transfer its privately decoded
            // body once, after physical acceptance and packet construction.
            if(handoff!=null&&handoff.document==document){
                var prepared=handoff.takePrepared(dimension);
                if(prepared!=null)return prepared;
                if(handoff.retainedLive)throw new java.io.IOException("retained generated live body already consumed or dimension differs");
            }
            var light=document.tag().children().get("isLightOn");
            boolean lit=light instanceof ByteTag b && b.value()!=0;
            var body=lit?SavedChunkFeed.decodeStock(document,dimension):SavedChunkFeed.decodeStockForLighting(document,dimension);
            return lit&&handoff!=null&&handoff.document==document&&!handoff.startup ? handoff.restore(body,dimension) : body;
        }
    }

    /** CAL-3084/CAL-2583: the exact generated engine's empty-layer receipt.
     * Only finish issues one; ordinary saves do not serialize these zero
     * arrays and ordinary publication remains the checked NBT projection.
     * The authenticated retained live owner additionally carries its
     * one-shot exact generated palette body.
     * The receipt can add present-but-implicit-zero layers only, never
     * substitute a nonzero layer or authorize a different terrain body. */
    public static final class Handoff {
        private final ChunkNbtDocument document;
        private final java.util.BitSet sky,block;
        private final boolean startup,retainedLive;
        private final SavedChunkFeed.Dimension preparedDimension;
        private SavedChunkFeed.LoadedChunk prepared;
        private Handoff(ChunkNbtDocument document,ChunkPacket.Light light) {
            this.document=document;startup=false;retainedLive=false;preparedDimension=null;
            sky=java.util.BitSet.valueOf(light.emptySkyMask());
            block=java.util.BitSet.valueOf(light.emptyBlockMask());
        }

        private Handoff(SavedChunkFeed.LoadedChunk body,SavedChunkFeed.Dimension dimension){
            this(body,dimension,false);
        }
        private Handoff(SavedChunkFeed.LoadedChunk body,SavedChunkFeed.Dimension dimension,boolean retainedLive){
            document=body.originalDocument();startup=true;this.retainedLive=retainedLive;preparedDimension=dimension;prepared=body;
            sky=new java.util.BitSet();block=new java.util.BitSet();
        }
        private synchronized SavedChunkFeed.LoadedChunk takePrepared(SavedChunkFeed.Dimension dimension){
            if(!startup||!preparedDimension.equals(dimension))return null;
            var result=prepared;prepared=null;return result;
        }

        private static List<NibbleLayer> restore(List<NibbleLayer> original,java.util.BitSet mask)throws java.io.IOException {
            if(mask.length()>original.size())throw new java.io.IOException("generated empty light lies outside dimension");
            var rows=new ArrayList<>(original);
            for(int i=mask.nextSetBit(0);i>=0;i=mask.nextSetBit(i+1)){
                if(rows.get(i)!=null)throw new java.io.IOException("generated implicit empty light conflicts with saved layer");
                rows.set(i,new NibbleLayer(0));
            }
            return rows;
        }

        private SavedChunkFeed.LoadedChunk restore(SavedChunkFeed.LoadedChunk body,SavedChunkFeed.Dimension dimension)throws java.io.IOException {
            if(!dimension.hasSky()&&!sky.isEmpty())throw new java.io.IOException("generated sky light in skyless dimension");
            return new SavedChunkFeed.LoadedChunk(body.position(),body.world(),restore(body.sky(),sky),
                    restore(body.block(),block),body.projected(),body.entityPositions(),body.originalDocument(),body.sourceDigest());
        }
    }

    /** Exact ordinary saved-current read receipt; no generated empty-layer
     * authority, packet or admission before the physical reader's fence. */
    static Full preparedFull(SavedChunkFeed.LoadedChunk body,SavedChunkTicks.Queues ticks,
            ChunkNbtDocument document,SavedChunkFeed.Dimension dimension){
        if(body.originalDocument()!=document||!body.position().equals(document.position()))
            throw new IllegalArgumentException("startup body source differs");
        return new Full(body.packet(),ticks,document,new Handoff(body,dimension));
    }

    /** Called by the exact stock publication owner, using its checked
     * packet and the same document that was physically committed. */
    static Full publishedFull(Generated generated,ChunkPacket packet,SavedChunkTicks.Queues ticks) {
        var source=generated.document();var handoff=generated.full().handoff();
        // Only the separately authenticated retained completion carries
        // the actual native live palette/implicit light body. The ordinary
        // physical decoder still validates the same exact saved document;
        // other publication routes retain their original cold projection.
        return new Full(handoff!=null&&handoff.document==source&&handoff.retainedLive?generated.full().packet():packet,
                ticks,source,handoff!=null&&handoff.document==source?handoff:null);
    }
    public record Generated(Full full,ChunkNbtDocument document,List<CompoundTag> entities,Map<Integer,PoiChunkData.Section> pois) {
        public Generated {Objects.requireNonNull(full);Objects.requireNonNull(document);entities=List.copyOf(entities);pois=Map.copyOf(pois);}
    }

    public static Generated finish(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,boolean sky,
                                   SavedChunkTicks tickCodec,long gameTime) {
        return finish(center,decorated,tickCodec,gameTime,settle(center,decorated,sky,GeneratedBlockRegistry.stock()));
    }

    /** Real retained generation FINISH for an ordinary ticket. Preserve
     * the actual generated section palette and light layers until its
     * one-shot owner installation, rather than using the different cold
     * palette order from a disk round trip for the first client send.
     * This method is bound to the opaque completed retained stream, not an
     * arbitrary supplied generated document or external packet. */
    public static Generated finishRetainedTicket(StockWorldGeneration.RetainedFinish result,boolean sky,
                                                  SavedChunkTicks tickCodec,long gameTime)throws java.io.IOException{
        var center=result.stream().center();
        var generated=finish(center,result.columns(),sky,tickCodec,gameTime);
        var source=generated.document();var actual=result.columns().get(center).terrain().column();
        var dim=new SavedChunkFeed.Dimension(actual.minY(),actual.sectionCount(),sky);
        var cold=SavedChunkFeed.decodeStock(source,dim);
        // The same generated light handoff supplies the explicit empty
        // layers omitted by its NBT. The cold reader independently validates
        // all retained fields before the actual generated body can be lent.
        var lit=generated.full().handoff().restore(cold,dim);
        var body=new SavedChunkFeed.LoadedChunk(center,actual,lit.sky(),lit.block(),
                generated.full().packet().blockEntities(),lit.entityPositions(),source,null);
        if(!java.util.Arrays.equals(body.packet().encode(),generated.full().packet().encode()))
            throw new java.io.IOException("retained generated palette/light body differs from its actual packet");
        var full=new Full(generated.full().packet(),generated.full().ticks(),source,new Handoff(body,dim,true));
        return new Generated(full,source,generated.entities(),generated.pois());
    }

    /** Borrow the native post-LIGHT center only on the original-mob path. The
     * worker drops the loan before publishing. Neither FULL nor its cache keeps
     * the 3x3 engine or terrain alive for a later ticket. */
    public record LitGeneration(Generated generated,CenterLight centerLight) {}
    public static LitGeneration finishWithCenterLight(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,
                                                      boolean sky,SavedChunkTicks tickCodec,long gameTime){
        var light=settle(center,decorated,sky,GeneratedBlockRegistry.stock());
        return new LitGeneration(finish(center,decorated,tickCodec,gameTime,light),new CenterLight(center,decorated,light));
    }
    public static final class CenterLight {
        private final ChunkPos center;
        private final Map<ChunkPos,FreshStockDecoration.Column> columns;
        private final SettledLight source;
        private final int minY,maxY;
        private CenterLight(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> columns,SettledLight source){
            this.center=center;this.columns=columns;this.source=source;
            var world=columns.get(center).terrain().column();minY=world.minY();maxY=world.maxYExclusive();
        }
        public boolean owns(ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> columns){
            return this.center.equals(at)&&this.columns==columns;
        }
        /** The actual visible center level. A flat template without an
         * exact horizontal-row proof supplies no new light evidence. */
        public int level(boolean sky,int x,int y,int z){
            if((x>>4)!=center.x()||(z>>4)!=center.z()||y<minY||y>=maxY)throw new IllegalArgumentException("outside settled fresh center");
            if(source instanceof EngineLight actual)return actual.engine.lightValue(sky,new BlockPos(x,y,z));
            var rows=((FlatLight)source).rows;
            return rows==null?-1:rows.value(sky,y-minY);
        }
    }

    private static Generated finish(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,
                                    SavedChunkTicks tickCodec,long gameTime,SettledLight light){
        var registry=GeneratedBlockRegistry.stock();
        var column=decorated.get(center);
        var projected=new ArrayList<ChunkPacket.BlockEntity>();
        for(var entity:column.nativeFreshPacketEntities()) {
            var f=entity.children();
            if(!(f.get("id") instanceof StringTag)||
                    !(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag)||
                    !(f.get("z") instanceof IntTag z)||(x.value()>>4)!=center.x()||(z.value()>>4)!=center.z())
                throw new IllegalArgumentException("fresh block entity has invalid coordinates");
            if(column.nativeUnstructuredFullOrder()&&new StringTag("minecraft:mob_spawner").equals(f.get("id"))){
                // Native block_entity_updates.own_of inserts the filtered
                // fields into a fresh JavaHashMap. Only this actual dungeon
                // projection is changed; public/cold update-tag codec intact.
                project(center,entity).ifPresent(body->{
                    if(!(body.data() instanceof CompoundTag tag))throw new IllegalStateException("missing dungeon spawner update");
                    var update=new java.util.HashMap<String,Tag>();tag.children().forEach(update::put);
                    projected.add(new ChunkPacket.BlockEntity(body.packedXz(),body.y(),body.kind(),new CompoundTag(update)));
                });
            }else project(center,entity).ifPresent(projected::add);
        }
        var packet=light.packetFor(center,column.terrain().column(),projected);
        var document=save(column,light,SavedChunkTicks.WORLDGEN,gameTime,registry,false);
        // The wire/storage identity is the registry name. The server uses its own kind numbers.
        var owned=Objects.requireNonNull(tickCodec).read(center,document.tag());
        return new Generated(new Full(packet,owned,document,new Handoff(document,packet.light())),document,column.entities(),column.pois());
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

    private interface SettledLight {
        ChunkPacket.Light packet();
        NibbleLayer savedLayer(boolean sky,int y);
        default ChunkPacket packetFor(ChunkPos at,WorldChunk world,List<ChunkPacket.BlockEntity> projected){
            return ChunkPacket.fromWorld(at,world,packet(),projected);
        }
    }

    private record EngineLight(WorldLighting engine,ChunkPos center) implements SettledLight {
        public ChunkPacket.Light packet(){return engine.lightData(center);}
        public NibbleLayer savedLayer(boolean sky,int y){
            return engine.dataForPacket(sky,new LightSectionTopology.Section(center.x(),y,center.z()))
                    .filter(layer->!layer.isEmpty()).orElse(null);
        }
    }

    /** Immutable private copy of the exact center masks, wire arrays and saved
     * layers. The cache never exposes its mutable NibbleLayer instances. */
    static final class FlatLight implements SettledLight {
        private final ChunkPacket.Light packet;
        private final int bottom;
        private final NibbleLayer[] sky,block;
        private final List<ChunkPacket.Heightmap> heightmaps;
        private final byte[] packetSections;
        final WorldLighting.HorizontalRows rows;
        private FlatLight(EngineLight settled,WorldChunk world){
            this.packet=settled.packet();this.bottom=(world.minY()>>4)-1;
            var body=ChunkPacket.fromWorld(settled.center(),world,packet,List.of());
            heightmaps=body.heightmaps();packetSections=body.sections();
            sky=new NibbleLayer[world.sectionCount()+2];block=new NibbleLayer[world.sectionCount()+2];
            for(int i=0;i<sky.length;i++){
                var s=settled.savedLayer(true,this.bottom+i);if(s!=null)sky[i]=s.copy();
                var b=settled.savedLayer(false,this.bottom+i);if(b!=null)block[i]=b.copy();
            }
            // Native even_layers checks the entire supplied flat light,
            // including its explicit upper/lower boundary arrays.
            var proven=settled.engine().horizontalRows(settled.center());
            var scratch=new byte[16];
            for(int i=0;proven!=null&&i<sky.length;i++)
                if(sky[i]!=null&&!sky[i].copyHorizontalRows(scratch,0)
                        ||block[i]!=null&&!block[i].copyHorizontalRows(scratch,0))proven=null;
            this.rows=proven;
        }
        public ChunkPacket.Light packet(){return packet;}
        @Override public ChunkPacket packetFor(ChunkPos at,WorldChunk world,List<ChunkPacket.BlockEntity> projected){
            if(!projected.isEmpty())throw new IllegalArgumentException("flat light cache cannot project block entities");
            // Native FlatWorld.chunk_packet writes only the coordinates afresh.
            return new ChunkPacket(at,heightmaps,packetSections,projected,packet);
        }
        public NibbleLayer savedLayer(boolean forSky,int y){
            var layer=(forSky?sky:block)[y-bottom];
            return layer==null?null:layer.copy();
        }
    }

    /** The same immutable stock flat template may be needed by a reopened
     * world before its first new region generation. Build it at most once,
     * via the very same private settled engine; no live ticket or file. */
    static WorldLighting.HorizontalRows flatReferenceRows(UniformFlatGround owner){
        var center=new ChunkPos(0,0);var cohort=owner.begin(center);
        while(cohort.advance()){}
        var reference=settle(center,cohort.take().orElseThrow(),true,GeneratedBlockRegistry.stock());
        return reference instanceof FlatLight flat?flat.rows:null;
    }

    private static SettledLight settle(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,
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
        var terrain=decorated.get(center).terrain();
        var ground=terrain.uniformOwner();
        if(sky&&registry==GeneratedBlockRegistry.stock()&&ground!=null&&decorated.values().stream().allMatch(ground::matches)){
            // Native FlatChunk.light is position independent only while every
            // neighbor exactly matches this ground. A modified/mixed cohort
            // follows the ordinary engine even if its center came from the ground.
            return ground.cachedLight(()->new FlatLight(runEngine(center,columns,sky,registry,terrain),terrain.column()));
        }
        return runEngine(center,columns,sky,registry,terrain);
    }

    private static EngineLight runEngine(ChunkPos center,Map<ChunkPos,WorldChunk> columns,boolean sky,
                                         GeneratedBlockRegistry registry,TerrainHandoff.Unlit terrain){
        var light=WorldLighting.initializeFreshNeighborhood(center,columns,sky,registry.lighting());
        light.propagateChunk(center);
        light.runLightUpdates();
        if(!light.settledFreshCenter(terrain))throw new IllegalStateException("fresh chunk lighting did not settle");
        return new EngineLight(light,center);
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

    /** Native decorated_saved → Whole.init_only → generated_for_save:
     * no transient NOISE_BIOMES or false isLightOn key, all six stock
     * heightmaps, actual proto ticks/marks, current save time. */
    static ChunkNbtDocument parkOrdinaryInitializeLight(FreshStockDecoration.Column column,long gameTime)throws java.io.IOException{
        if(!column.entities().isEmpty()||!column.blockEntities().isEmpty()||!column.pois().isEmpty()
                ||!LegacyProtoCompletion.emptyStructures(column.structures()))
            throw new java.io.IOException("fresh partial column requires additional storage owners");
        var terrain=column.terrain();var world=terrain.column();var pos=terrain.position();int bottom=world.minY()>>4;
        var sections=new ArrayList<Tag>();
        for(int y=bottom;y<bottom+world.sectionCount();y++)
            sections.add(terrain.storageSection(y,GeneratedBlockRegistry.stock(),false).tag());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.WORLD_SURFACE,
                WorldChunk.Heightmap.OCEAN_FLOOR_WG,WorldChunk.Heightmap.WORLD_SURFACE_WG))
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        var post=new ArrayList<Tag>();
        for(var offsets:terrain.postProcessing()){
            var marks=new ArrayList<Tag>();for(int offset:offsets)marks.add(new ShortTag((short)offset));
            post.add(new ListTag(marks.isEmpty()?0:2,marks));
        }
        var empty=new ListTag(0,List.of());
        var fields=new LinkedHashMap<String,Tag>(ChunkNbtDocument.createFull(pos,bottom).tag().children());
        fields.put("LastUpdate",new LongTag(gameTime));fields.put("status",new StringTag("minecraft:initialize_light"));
        var structures=new LinkedHashMap<String,Tag>();
        for(var name:List.of("References","starts")){var tag=column.structures().children().get(name);if(tag!=null)structures.put(name,tag);}
        fields.put("structures",new CompoundTag(structures));fields.put("Heightmaps",new CompoundTag(heights));
        fields.put("sections",new ListTag(10,sections));
        // Writer emits the proto entity list just after sections, before ticks.
        var ordered=new LinkedHashMap<String,Tag>();
        var packed=SavedChunkTicks.WORLDGEN.pack(gameTime,column.ticks()).children();
        fields.put("block_ticks",packed.get("block_ticks"));fields.put("fluid_ticks",packed.get("fluid_ticks"));
        fields.put("PostProcessing",new ListTag(9,post));
        for(var row:fields.entrySet()){
            ordered.put(row.getKey(),row.getValue());
            if(row.getKey().equals("sections"))ordered.put("entities",empty);
        }
        return ChunkNbtDocument.createFull(pos,bottom).withTag(new CompoundTag(ordered));
    }

    /** Fresh managed normal-noise stage shares the native level-34 body writer,
     * with only its actual raw proto block entities restored after independent
     * validation. The ordinary empty-border gate remains unchanged. */
    static ChunkNbtDocument parkManagedNoiseInitializeLight(FreshStockDecoration.Column column,long gameTime)throws java.io.IOException{
        if(!column.entities().isEmpty()||!column.pois().isEmpty()||!LegacyProtoCompletion.emptyStructures(column.structures()))
            throw new java.io.IOException("managed noise partial would need additional storage owners");
        ManagedPartialBlockEntities.validate(column.blockEntities(),column.terrain());
        var bare=parkOrdinaryInitializeLight(new FreshStockDecoration.Column(column.terrain(),column.ticks(),column.structures()),gameTime);
        var fields=new LinkedHashMap<>(bare.tag().children());
        fields.put("block_entities",new ListTag(column.blockEntities().isEmpty()?0:10,new ArrayList<Tag>(column.blockEntities())));
        return bare.withTag(new CompoundTag(fields));
    }
    /** Native Whole of a really finished unwatched generator chunk. Unlike a
     * cold INIT_LIGHT resume, its original real block entities already carry
     * the FULL projection (keepPacked=0); no lighting or live sidecar is invented. */
    static ChunkNbtDocument parkManagedGeneratedFull(FreshStockDecoration.Column column,long gameTime)throws java.io.IOException{
        if(!column.entities().isEmpty()||!column.pois().isEmpty()||!LegacyProtoCompletion.emptyStructures(column.structures()))
            throw new java.io.IOException("managed generated FULL would need additional storage owners");
        var doc=save(column,null,SavedChunkTicks.WORLDGEN,gameTime,GeneratedBlockRegistry.stock(),false);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("LastUpdate",new LongTag(gameTime));
        // Native RegionChunk.saved_block_entities copies its tag map and inserts
        // keepPacked before serialization, through the native Java-map order.
        // The retained proto map order and the ordinary lit writer stay separate.
        var rows=new ArrayList<Tag>();
        for(var tag:column.blockEntities()){
            Tag packed=tag.children().get("keepPacked");
            if(!(packed instanceof ByteTag byteTag)||(byteTag.value()!=0&&byteTag.value()!=1))
                throw new java.io.IOException("managed generated FULL lacks its real/pending block entity projection");
            var map=new java.util.HashMap<String,Tag>();
            tag.children().forEach((name,value)->{if(!name.equals("keepPacked"))map.put(name,value);});
            map.put("keepPacked",packed);rows.add(new CompoundTag(map));
        }
        fields.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));
        var structures=new LinkedHashMap<String,Tag>();
        for(var name:List.of("References","starts")){var tag=column.structures().children().get(name);if(tag!=null)structures.put(name,tag);}
        fields.put("structures",new CompoundTag(structures));
        var heights=new LinkedHashMap<String,Tag>();var world=column.terrain().column();
        for(var kind:List.of(WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.WORLD_SURFACE))
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        fields.put("Heightmaps",new CompoundTag(heights));
        return doc.withTag(new CompoundTag(fields));
    }

    /** Terminal cold managed source has only retained block biomes, not a
     * generated quart palette. The actual retained waiting BEs stay packed. */
    static Storage finishManagedNoiseStorage(ChunkPos center,Map<ChunkPos,FreshStockDecoration.Column> decorated,boolean sky,long gameTime){
        var registry=GeneratedBlockRegistry.stock();var light=settle(center,decorated,sky,registry);var column=decorated.get(center);
        var doc=save(column,light,SavedChunkTicks.WORLDGEN,gameTime,registry,false);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("LastUpdate",new LongTag(gameTime));
        return new Storage(doc.withTag(new CompoundTag(fields)),column.entities(),column.pois());
    }

    /** Serialize the actual generated decorated column before any lighting operation.
     * Empty entity/POI/structure state only: the narrow managed Anvil owner has no
     * live sidecar authority. All six unlit heightmaps and quart palettes are retained. */
    static ChunkNbtDocument parkManagedInitializeLight(FreshStockDecoration.Column column,long gameTime)throws java.io.IOException{
        if(!column.entities().isEmpty()||!column.blockEntities().isEmpty()||!column.pois().isEmpty()
                ||!LegacyProtoCompletion.emptyStructures(column.structures()))
            throw new java.io.IOException("managed partial column would need additional storage owners");
        var terrain=column.terrain();var world=terrain.column();var pos=terrain.position();int bottom=world.minY()>>4;
        var sections=new ArrayList<Tag>();
        for(int y=bottom;y<bottom+world.sectionCount();y++)
            sections.add(terrain.storageSection(y,GeneratedBlockRegistry.stock(),true).tag());
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        var post=new ArrayList<Tag>();
        for(var offsets:terrain.postProcessing()){
            var values=new ArrayList<Tag>();for(int offset:offsets)values.add(new ShortTag((short)offset));
            post.add(new ListTag(values.isEmpty()?0:2,values));
        }
        var fields=new LinkedHashMap<String,Tag>(ChunkNbtDocument.createFull(pos,bottom).tag().children());
        fields.put("status",new StringTag("minecraft:initialize_light"));fields.put("isLightOn",new ByteTag((byte)0));
        fields.put("structures",column.structures());fields.put("Heightmaps",new CompoundTag(heights));
        fields.put("sections",new ListTag(10,sections));fields.put("PostProcessing",new ListTag(9,post));
        fields.put("entities",new ListTag(0,List.of()));
        fields.putAll(SavedChunkTicks.WORLDGEN.pack(gameTime,column.ticks()).children());
        return ChunkNbtDocument.createFull(pos,bottom).withTag(new CompoundTag(fields));
    }

    private static ChunkNbtDocument save(FreshStockDecoration.Column column,SettledLight light,
                                         SavedChunkTicks ticks,long gameTime,GeneratedBlockRegistry registry,boolean keepNoiseBiomes) {
        var terrain=column.terrain();var world=terrain.column();var pos=terrain.position();
        // Native ChunkData metadata order for actual ordinary generated
        // canonical fresh FULL. Retained, managed, provider or other
        // caller-created columns keep their previous serialization owner.
        boolean nativeOrder=column.nativeOrdinaryFullOrder()&&light!=null
                &&registry==GeneratedBlockRegistry.stock()&&!keepNoiseBiomes;
        var sections=new ArrayList<Tag>();
        int bottom=world.minY()>>4;
        for(int y=bottom-1;y<=bottom+world.sectionCount();y++){
            var sky=light==null?null:light.savedLayer(true,y);
            var block=light==null?null:light.savedLayer(false,y);
            if(y>=bottom&&y<bottom+world.sectionCount()){
                var section=terrain.storageSection(y,registry,keepNoiseBiomes);
                sections.add(section.withLight(true,sky).withLight(false,block).tag());
            }else if(sky!=null||block!=null){
                sections.add(ChunkSectionNbt.create(y).withLight(true,sky).withLight(false,block).tag());
            }
        }
        var heights=new LinkedHashMap<String,Tag>();
        // Native write_metadata_before_sections, not enum declaration order.
        for(var kind:nativeOrder?List.of(WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.WORLD_SURFACE)
                :List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
        var post=new ArrayList<Tag>();
        for(var offsets:terrain.postProcessing()){
            var values=new ArrayList<Tag>();
            for(int offset:offsets)values.add(new ShortTag((short)offset));
            post.add(new ListTag(values.isEmpty()?0:2,values));
        }
        var fields=new LinkedHashMap<String,Tag>(ChunkNbtDocument.createFull(pos,bottom).tag().children());
        if(nativeOrder){
            // Native structures_tag constructs a JavaHashMap with exactly
            // these two keys. Preserve its References→starts serialized
            // order, without reconstructing either nested compound.
            var original=column.structures().children();
            if(original.size()!=2||!(original.get("References") instanceof CompoundTag)||!(original.get("starts") instanceof CompoundTag))
                throw new IllegalStateException("unexpected generated structured FULL metadata");
            var structures=new LinkedHashMap<String,Tag>();
            structures.put("References",original.get("References"));structures.put("starts",original.get("starts"));
            fields.put("structures",new CompoundTag(structures));
        }else fields.put("structures",column.structures());
        var entities=nativeOrder?column.nativeFreshSavedEntities():column.blockEntities();
        fields.put("block_entities",new ListTag(entities.isEmpty()?0:10,new ArrayList<Tag>(entities)));
        fields.put("Heightmaps",new CompoundTag(heights));
        fields.put("sections",new ListTag(10,sections));
        fields.put("PostProcessing",new ListTag(9,post));
        if(light!=null)fields.put("isLightOn",new ByteTag((byte)1));
        fields.putAll(ticks.pack(gameTime,column.ticks()).children());
        if(nativeOrder){
            // Native write_metadata_after_sections writes isLightOn
            // before block_ticks/PostProcessing/DataVersion/fluid_ticks/status.
            var ordered=new LinkedHashMap<String,Tag>();
            for(var entry:fields.entrySet()){
                if(entry.getKey().equals("isLightOn"))continue;
                ordered.put(entry.getKey(),entry.getValue());
                if(entry.getKey().equals("sections"))ordered.put("isLightOn",fields.get("isLightOn"));
            }
            fields=ordered;
        }
        return ChunkNbtDocument.createFull(pos,bottom).withTag(new CompoundTag(fields));
    }
}
