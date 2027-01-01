package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockNoAiBreathingOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);

    private static final UUID ID=new UUID(1785,71);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();

    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final int current;final boolean pair;Store(Path dir,int current,boolean pair)throws IOException{this.dir=Files.createDirectories(dir);this.current=current;this.pair=pair;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var region=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(region,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                int stone=REG.blockStates().decode(new StringTag("minecraft:stone")),water=REG.blockStates().decode(new StringTag("minecraft:water"));
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,stone);
                if(current==1&&p.equals(COL))floor.set(9,15,8,water);
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor));
                var liquid=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<=(current>=3?-1:current==2?0:2);y++)liquid.set(x,y,z,water);
                if(current==1&&p.equals(COL))liquid.set(9,0,8,0);
                if(p.equals(COL)){liquid.set(11,1,8,sensor("inactive",0));if(pair)liquid.set(13,1,8,shrieker());}
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(liquid.kind(),REG.blockStates(),liquid));
                f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){
                    var rows=new ArrayList<Tag>();rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                        "x",new IntTag(11),"y",new IntTag(65),"z",new IntTag(8),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))));
                    if(pair)rows.add(shriekerRow());f.put("block_entities",new ListTag(10,rows));
                }
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale physical terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){
            throw new AssertionError("unrequested generation");
        }
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,java.util.concurrent.TimeUnit u){return false;}
    }
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static List<Long> slots(TicketedStockLevel level){return level.residentReadSlots();}
    private static List<Long> nativeSlots(String row){return Arrays.stream(row.split(" ")).skip(1).map(x->Long.parseLong(x.split(":")[0])).toList();}
    private static final BlockPos SENSOR=new BlockPos(11,65,8),SHRIEKER=new BlockPos(13,65,8);
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static int sensor(String phase,int power){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"properties",
                new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));
    }
    private static int shrieker(){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"properties",
                new CompoundTag(Map.of("shrieking",new StringTag("false"),"can_summon",new StringTag("false"),"waterlogged",new StringTag("false"))))));
    }
    private static CompoundTag shriekerRow(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_shrieker"),"x",new IntTag(13),"y",new IntTag(65),
                "z",new IntTag(8),"listener",EMPTY,"warning_level",new IntTag(3)));
    }
    private static CompoundTag listener(LivePlayWorld play){return (CompoundTag)play.blockEntity(SENSOR).orElseThrow().children().get("listener");}
    private static CompoundTag selector(LivePlayWorld play){return (CompoundTag)listener(play).children().get("selector");}
    private static int packetId(byte[] bytes)throws IOException{return new PacketReader(bytes).varInt();}
    private static final int META=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data");
    private static final int EVENT=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"entity_event");
    private static final int DAMAGE=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"damage_event");
    private static void checkAir(List<byte[]> packets,int expected)throws IOException{
        boolean found=false;
        for(var bytes:packets)if(packetId(bytes)==META)for(var field:PlayEntityMetadata.read(bytes).fields())
            if(field.slot()==1){eq(field.value(),new PlayEntityMetadata.IntegerField(1,expected));found=true;}
        if(!found)throw new AssertionError("missing air metadata "+expected);
    }
    private static void run(String species,int current,boolean silent,List<String[]> expected,String[] hurt,String[] splash,String[] cold,List<Long> slotsExpected,
                            PinnedVanillaRegistrySnapshot registry,boolean dryEyes,boolean damageRoute,boolean invulnerable)throws Exception{
        boolean dryEntry=current>=3, brokenSource=current==4;
        var root=Files.createTempDirectory("stock-noai-breathing");
        var age=new AtomicLong();
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var input=new LinkedHashMap<String,Tag>();
            input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
            input.put("Pos",vec(new Vec3(8.5,dryEntry?70.1:dryEyes?64.70:64.1,8.5)));input.put("Motion",vec(new Vec3(0,0,0)));
            input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
            input.put("OnGround",new ByteTag((byte)0));input.put("Age",new IntTag(0));
            float health=species.equals("sheep")?8F:10F;
            input.put("Health",new FloatTag(health));input.put("Air",new ShortTag((short)(dryEntry?300:dryEyes?298:-18)));input.put("fall_distance",new DoubleTag(dryEntry?0:4));
            input.put("NoGravity",new ByteTag((byte)1));input.put("NoAI",new ByteTag((byte)1));input.put("PersistenceRequired",new ByteTag((byte)1));
            if(silent)input.put("Silent",new ByteTag((byte)1));if(invulnerable)input.put("Invulnerable",new ByteTag((byte)1));
            if(species.equals("cow"))input.put("sound_variant",new StringTag("minecraft:moody"));
            if(species.equals("pig"))input.put("sound_variant",new StringTag("minecraft:big"));
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(input)),0,()->{});
            var store=new Store(root.resolve("region"),dryEyes?2:current,damageRoute);
            var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){ref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                    },age::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int n){if(p.equals(SHRIEKER))throw new AssertionError("no native player responsibility");}
                    public void sound(BlockPos p,String key){}
                    public void blockChanged(BlockPos p){}
                },new Random(0),1,2,false,true,true);
                var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                var vibrations=new LiveSavedVibrations(level,play,blocks);var particles=new AtomicInteger();
                vibrations.feedback((from,sensor,ticks)->{particles.incrementAndGet();eq(sensor,SENSOR);return true;});
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();physics.nativeProjectileSplashSound(sounds::add);
                var damagePosts=new AtomicInteger();
                if(damageRoute)physics.nativeResidentDamagePosts(event->{
                    eq(event.source(),ID);eq(age.get(),2L);eq(event.feet(),new Vec3(8.5,64.1,8.5));
                    // Living.actuallyHurt asks its radius16 FULL chunks
                    // after the eye read. The native x/z sweep's last four
                    // are (1,1),(1,0),(1,-1),(0,1), newest first.
                    eq(slots(level),List.of(4294967297L,1L,-4294967295L,4294967296L));var before=slots(level);
                    vibrations.postResidentDamage(event);eq(slots(level),before);damagePosts.incrementAndGet();
                });
                var posts=new AtomicInteger();physics.nativeGroundPosts(event->{
                    eq(event.event(),"minecraft:splash");eq(event.source(),ID);if(dryEntry){if(age.get()!=32L&&age.get()!=54L)throw new AssertionError("late/duplicate splash");}else eq(age.get(),5L);
                    eq(slots(level),slotsExpected);var before=slots(level);vibrations.postBodyGround(event);eq(slots(level),before);
                    posts.incrementAndGet();
                });
                var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(1785L,0),0));
                entities.bindResidentIdleAmbient(sounds::add);
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                if(damageRoute)vibrations.productionArrowSources(entities,Set.of());
                eq(entities.mobViews().size(),1);sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                var tracker=new LiveResidentMobTracker(registry);
                var viewer=new Vec3(8.5,64.1,9);
                if(dryEntry){
                    var at=new Vec3(8.5,70.1,8.5);var still=new Vec3(0,0,0);
                    var held=entities.loadedColumns();int count=0,ambient=0;
                    for(var row:expected){
                        int tick=Integer.parseInt(row[1]);age.set(tick);
                        if(tick==32||tick==46||tick==54){
                            int state=tick==46?0:REG.blockStates().decode(new StringTag("minecraft:water"));
                            var edit=level.editable(COL).orElseThrow().world();
                            for(int y=69;y<75;y++)for(int z=6;z<=10;z++)for(int x=6;x<=10;x++)edit.setBlock(x,y,z,state);
                        }
                        // A single unproved wet shell retires the dry
                        // source; removing the obstruction cannot reseed it.
                        if(brokenSource&&(tick==32||tick==33)){
                            var edit=level.editable(COL).orElseThrow().world();
                            edit.setBlock(9,70,8,REG.blockStates().decode(new StringTag(tick==32?"minecraft:glass":"minecraft:water")));
                        }
                        level.clearResidentReadSlots();int n=sounds.size();
                        entities.tick(List.of(COL),tick,2);var v=entities.mobViews().getFirst();
                        eq(v.uuid(),ID);eq(v.position(),at);eq(v.velocity(),still);eq(v.health(),health);
                        if(brokenSource&&tick>=32){
                            eq(posts.get(),0);eq(sounds.size(),0);eq(entities.bodyRandomState(ID).isEmpty(),true);
                            eq(entities.loadedColumns(),held);if(tick==34)return;continue;
                        }
                        eq(v.air(),Integer.parseInt(row[2]));eq(entities.loadedColumns(),held);
                        if(tick>=32)eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[3]));
                        int sp=Integer.parseUnsignedInt(row[4]),vc=Integer.parseUnsignedInt(row[5]);
                        if(sp!=0)count++;if(vc!=0)ambient++;
                        eq(posts.get(),count);eq(sounds.size()-n,silent?0:(sp==0?0:1)+(vc==0?0:1));
                        if(!silent&&sp!=0){var sound=sounds.get(n++);eq(sound.at(),at);eq(sound.kind().name(),"minecraft:entity.generic.splash");
                            eq(sound.kind().volume(),0F);eq(Float.floatToRawIntBits(sound.pitch()),sp);}
                        if(!silent&&vc!=0){var sound=sounds.get(n);eq(sound.at(),at);eq(sound.kind().name().endsWith(".ambient"),true);
                            eq(Float.floatToRawIntBits(sound.pitch()),vc);}
                        if(tick==32){var chosen=selector(play);var event=(CompoundTag)chosen.children().get("event");
                            eq(event.children().get("game_event"),new StringTag("minecraft:splash"));
                            eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));eq(event.children().get("pos"),vec(at));}
                        vibrations.tick(Set.of(SENSOR.chunk()));
                        if(tick==42)eq(play.blockEntity(SENSOR).orElseThrow().children().get("last_vibration_frequency"),new IntTag(2));
                    }
                    eq(count,2);eq(ambient,1);eq(expected.size(),140);
                    int air=entities.mobViews().getFirst().air();entities.flush(140,()->{});
                    var saved=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities().getFirst();
                    eq(saved.children().get("Air"),new ShortTag((short)air));eq(saved.children().get("Pos"),vec(at));
                    entities.unload(COL);entities.activate(COL);age.set(141);
                    entities.tick(List.of(COL),141,2);var reopened=entities.mobViews().getFirst();
                    eq(reopened.entity(),2);eq(reopened.position(),at);eq(reopened.air(),air-1);
                    eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(cold[1]));
                    eq(posts.get(),2);return;
                }
                checkAir(tracker.refresh(entities,viewer,5,c->true),dryEyes?298:-18);
                if(invulnerable){
                    for(int t=1;t<=2;t++){age.set(t);entities.tick(List.of(COL),t,2);vibrations.tick(Set.of(SENSOR.chunk()));}
                    var live=entities.mobViews().getFirst();eq(live.air(),0);eq(live.health(),health);
                    eq(live.drownSequence(),1L);eq(live.drownDamageSequence(),0L);eq(damagePosts.get(),0);eq(listener(play),EMPTY);
                    eq(play.blockEntity(SHRIEKER).orElseThrow(),shriekerRow());entities.flush(2,()->{});
                    eq(disk.read(COL).entities().getFirst().children().get("Health"),new FloatTag(health));return;
                }
                if(dryEyes){
                    for(int t=1;t<=2;t++){
                        age.set(t);level.clearResidentReadSlots();entities.tick(List.of(COL),t,2);
                        var live=entities.mobViews().getFirst();var row=expected.get(t-1);
                        eq(live.air(),Integer.parseInt(row[2]));eq(live.health(),health);eq(live.position(),new Vec3(8.5,64.70,8.5));
                        eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[3]));
                        var frames=tracker.refresh(entities,viewer,5,c->true);if(t==1)checkAir(frames,300);
                        eq(posts.get(),0);eq(damagePosts.get(),0);eq(sounds.size(),0);entities.flush(t,()->{});
                        eq(disk.read(COL).entities().getFirst().children().get("Air"),new ShortTag((short)300));
                    }
                    return;
                }
                for(int tick=1;tick<=5;tick++){
                    if(tick==3||tick==5){
                        var edit=level.editable(COL).orElseThrow().world();
                        int water=REG.blockStates().decode(new StringTag("minecraft:water"));
                        for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)for(int y=64;y<=66;y++)
                            edit.setBlock(x,y,z,tick==3||current==1&&x==9&&z==8&&y==64?0:water);
                    }
                    age.set(tick);level.clearResidentReadSlots();entities.tick(List.of(COL),tick,2);
                    var nativeRow=expected.get(tick-1);var live=entities.mobViews().getFirst();
                    eq(live.position(),new Vec3(8.5,64.1,8.5));eq(live.air(),Integer.parseInt(nativeRow[3]));
                    eq(live.health(),health-Float.parseFloat(nativeRow[4]));
                    eq(bits(live.velocity().x()),Long.parseUnsignedLong(nativeRow[5]));eq(live.velocity().y(),0.0);eq(live.velocity().z(),0.0);
                    eq(entities.bodyRandomState(ID).orElseThrow(()->new AssertionError("missing selected NoAI breath stream")).seed(),Long.parseLong(nativeRow[6]));
                    eq(posts.get(),tick==5?1:0);entities.flush(tick,()->{});
                    var saved=disk.read(COL).entities().getFirst().children();eq(saved.get("Air"),new ShortTag((short)live.air()));
                    eq(saved.get("Motion"),vec(live.velocity()));eq(saved.get("fall_distance"),new DoubleTag(0));
                    if(tick==2)eq(saved.get("HurtTime"),new ShortTag((short)9));
                    var frames=tracker.refresh(entities,viewer,5,c->true);checkAir(frames,live.air());
                    var order=new ArrayList<String>();
                    for(var bytes:frames){
                        int id=packetId(bytes);
                        if(id==EVENT){var ev=PlayJoinBootstrap.readEntityEvent(bytes);
                            if(ev.event()==67)order.add("bubble");
                            else if(ev.event()==2)throw new AssertionError("generic hurt event instead of native drowning damage");
                        }else if(id==DAMAGE){
                            var damage=(PlayCombatPackets.Damage)PlayCombatPackets.decode(bytes);
                            eq(damage,new PlayCombatPackets.Damage(live.entity(),registry.networkId("minecraft:damage_type","minecraft:drown").orElseThrow(),
                                    OptionalInt.empty(),OptionalInt.empty(),Optional.empty()));order.add("damage");
                        }else if(id==META&&PlayEntityMetadata.read(bytes).fields().stream().anyMatch(f->f.slot()==1))order.add("air");
                    }
                    eq(order,tick==2?List.of("bubble","damage","air"):List.of("air"));
                    if(tick==2){
                        var late=new LiveResidentMobTracker(registry);var initial=late.refresh(entities,viewer,5,c->true);checkAir(initial,0);
                        for(var bytes:initial)if(packetId(bytes)==EVENT||packetId(bytes)==DAMAGE)throw new AssertionError("old drown replay");
                    }
                    if(tick==2&&damageRoute){
                        var chosen=selector(play);var e=(CompoundTag)chosen.children().get("event");
                        eq(e.children().get("source"),LiveItemEntities.uuidTag(ID));eq(e.children().get("game_event"),new StringTag("minecraft:entity_damage"));
                        eq(e.children().get("pos"),vec(live.position()));eq(e.children().containsKey("projectile_owner"),false);
                        eq(Float.floatToRawIntBits(((FloatTag)e.children().get("distance")).value()),Integer.parseUnsignedInt(splash[4]));
                        eq(chosen.children().get("tick"),new LongTag(2));
                    }
                    if(tick==5&&!damageRoute){
                        var listener=(CompoundTag)play.blockEntity(SENSOR).orElseThrow().children().get("listener");
                        var selector=(CompoundTag)listener.children().get("selector");var event=(CompoundTag)selector.children().get("event");
                        eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                        eq(event.children().get("game_event"),new StringTag("minecraft:splash"));
                        eq(event.children().get("pos"),vec(live.position()));
                        eq(Float.floatToRawIntBits(((FloatTag)event.children().get("distance")).value()),Integer.parseUnsignedInt(splash[4]));
                    }
                    if(damageRoute){eq(damagePosts.get(),tick>=2?1:0);vibrations.tick(Set.of(SENSOR.chunk()));}
                }
                eq(sounds.size(),silent?0:2);
                if(!silent){
                    String name=switch(species){case "cow"->"entity.cow_moody.hurt";case "mooshroom"->"entity.cow.hurt";case "pig"->"entity.pig_big.hurt";default->"entity.sheep.hurt";};
                    eq(sounds.getFirst().kind().name(),"minecraft:"+name);
                    eq(Float.floatToRawIntBits(sounds.getFirst().pitch()),Integer.parseUnsignedInt(hurt[2]));
                    eq(sounds.getLast().kind().name(),"minecraft:entity.generic.splash");
                    eq(Float.floatToRawIntBits(sounds.getLast().kind().volume()),Integer.parseUnsignedInt(splash[2]));
                    eq(Float.floatToRawIntBits(sounds.getLast().pitch()),Integer.parseUnsignedInt(splash[3]));
                }
                // Actual native constructor re-admission from the persisted entity file;
                // old ambient and first-tick flags are not serialized.
                entities.unload(COL);entities.activate(COL);
                age.set(6);vibrations.tick(Set.of(SENSOR.chunk()));entities.tick(List.of(COL),6,2);
                var reopened=entities.mobViews().getFirst();eq(reopened.entity(),2);eq(reopened.air(),Integer.parseInt(cold[2]));
                eq(bits(reopened.velocity().x()),Long.parseUnsignedLong(cold[3]));
                eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(cold[4]));
                eq(posts.get(),1);eq(reopened.health(),health-2);entities.flush(6,()->{});
                var late=new LiveResidentMobTracker(registry);checkAir(late.refresh(entities,viewer,5,c->true),6);
                for(int t=7;t<=9;t++){age.set(t);vibrations.tick(Set.of(SENSOR.chunk()));}
                eq(play.state(SENSOR).orElseThrow(),sensor("active",Integer.parseInt(splash[5])));
                eq(play.blockEntity(SENSOR).orElseThrow().children().get("last_vibration_frequency"),new IntTag(damageRoute?7:2));
                if(damageRoute){eq(play.state(SHRIEKER).orElseThrow(),shrieker());eq(play.blockEntity(SHRIEKER).orElseThrow(),shriekerRow());
                    eq(((ListTag)store.read(COL).orElseThrow().tag().children().get("block_entities")).elements().get(1),shriekerRow());}
                eq(particles.get()>0,true);
            }
            // Cold Anvil body read, distinct from the live body's air field.
            eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities().getFirst().children().get("Air"),new ShortTag((short)6));
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        List<String[]> nativeRows;
        try(var in=Objects.requireNonNull(StockNoAiBreathingOwnerTest.class.getResourceAsStream("stock-noai-breathing-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(r->r.split(" ")).toList();
        }
        var slotsExpected=Arrays.stream(nativeRows.stream().filter(r->r[0].equals("5")).findFirst().orElseThrow()).skip(1)
                .map(r->Long.parseLong(r.split(":")[0])).toList();
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int current:List.of(0,1)){
            var expected=nativeRows.stream().filter(r->r[0].equals("t")&&r[1].equals(""+current)).toList();
            var hurt=nativeRows.stream().filter(r->r[0].equals("h")&&r[1].equals(""+current)).findFirst().orElseThrow();
            var splash=nativeRows.stream().filter(r->r[0].equals("s")&&r[1].equals(""+current)).findFirst().orElseThrow();
            var cold=nativeRows.stream().filter(r->r[0].equals("c")&&r[1].equals(""+current)).findFirst().orElseThrow();
            for(boolean route:List.of(false,true))run(species,current,species.equals("sheep"),expected,hurt,splash,cold,slotsExpected,registry,false,route,false);
            if(species.equals("cow")&&current==0)
                run(species,current,false,expected,hurt,splash,cold,slotsExpected,registry,false,true,true);
        }
        for(boolean route:List.of(false,true))run("cow",0,false,nativeRows.stream().filter(r->r[0].equals("e")).toList(),null,null,null,slotsExpected,registry,true,route,false);
        var dry=nativeRows.stream().filter(r->r[0].equals("w")).toList();
        var wc=nativeRows.stream().filter(r->r[0].equals("wc")).findFirst().orElseThrow();
        for(String species:List.of("cow","pig","sheep","mooshroom"))
            run(species,3,species.equals("sheep"),dry,null,null,wc,slotsExpected,registry,false,false,false);
        run("cow",4,false,dry,null,null,wc,slotsExpected,registry,false,false,false);
        System.out.println("unproved mixed shell refused before splash; removing it did not reconstruct the lost body stream");
        System.out.println("4 dry-origin adults, 560 physical turns + 4 cold admissions, 8 splash events; exact oxygen and post-entry body RNG including native ambient at tick 44; unchanged holders and sensor frequency 2");
        System.out.println("wet feet/dry eyes refill cap; sixteen actual NoAI adults incl eight native ENTITY_DAMAGE→freq7 sensor-only headless pairs, no invulnerable or dry-eyes post: 96 native oxygen/current/ambient/hurt/splash RNG turns incl 16 cold Anvil re-admissions, physical Air -19→0→4→8→7→6 and damage2, real paired bubble67 then damage event and air metadata, no late replay");
    }
}
