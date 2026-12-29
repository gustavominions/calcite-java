package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockAnimalStepOwnerTest.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Native stationary powder snow FREEZE/ai_end, thaw, body RNG and sensor. */
public final class StockResidentFreezeOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,72);
    private static final BlockPos SENSOR=new BlockPos(10,64,15);
    private static final Vec3 MOTION=new Vec3(0,-.022,0);
    private record Mode(double x,int hx,int frozen,int turns,int cold,int thaw){}
    private static final List<Mode> MODES=List.of(new Mode(8.5,8,136,116,45,43),new Mode(8.58,9,136,116,45,43),
            new Mode(8.5,8,140,74,38,1),new Mode(8.5,8,0,172,81,165));
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int side;final String control;
        Columns(Path dir,int side,String control)throws IOException{this.dir=Files.createDirectories(dir);this.side=side;this.control=control;}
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
                if(p.equals(C)){
                    var mode=MODES.get(side);var sand=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    if(mode.thaw()>1)for(int y=0;y<3;y++)cells.set(mode.hx(),y,8,state("powder_snow"));
                    cells.set(SENSOR.x(),0,SENSOR.z(),sensor("inactive",0));
                    if(control.equals("mixed"))cells.set(10,1,8,state("water"));
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(sand.kind(),REG.blockStates(),sand))
                            .withSection(ChunkSectionNbt.create(4).withPalette(cells.kind(),REG.blockStates(),cells));
                    var f=new LinkedHashMap<>(doc.tag().children());
                    f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
                        "x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"listener",EMPTY,"last_vibration_frequency",new IntTag(0))))));
                    doc=doc.withTag(new CompoundTag(f));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unrequested generation");}
    }

    private static Object body(LiveItemEntities entities)throws Exception{
        var f=LiveItemEntities.class.getDeclaredField("mobs");f.setAccessible(true);
        var m=f.get(entities);var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        return ((Map<?,?>)rows.get(m)).get(ID);
    }
    private static Object field(Object m,String key)throws Exception{var f=m.getClass().getDeclaredField(key);f.setAccessible(true);return f.get(m);}
    private static void verify(LiveItemEntities entities,ItemEntityAnvil disk,String[] row,Vec3 at)throws Exception{
        var live=entities.mobViews().getFirst();eq(live.uuid(),ID);eq(live.position(),at);eq(live.ground(),false);
        var saved=disk.read(C).entities().getFirst().children();var v=live.velocity();
        double[] vals={v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<vals.length;i++)eq(Double.doubleToRawLongBits(vals[i]),Long.parseUnsignedLong(row[4+i]));
        eq(Float.floatToRawIntBits(live.health()),Integer.parseUnsignedInt(row[8]));eq(saved.get("HurtTime"),new ShortTag(Short.parseShort(row[9])));
        var mob=body(entities);eq(field(mob,"damageCooldown"),Integer.parseInt(row[10]));
        eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[11]));
        int frozen=Integer.parseInt(row[12]);eq(live.frozenTicks(),frozen);
        eq(saved.get("TicksFrozen"),frozen==0?null:new IntTag(frozen));eq(field(mob,"stuck")!=LiveItemEntities.ResidentStuck.NONE,Boolean.parseBoolean(row[13]));
        eq(saved.get("Pos"),vec(at));eq(saved.get("Motion"),vec(v));eq(live.air(),300);
    }
    private static void checkFrozen(List<byte[]> packets,int expected)throws IOException{
        int meta=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data");
        for(var bytes:packets)if(new PacketReader(bytes).varInt()==meta)for(var f:PlayEntityMetadata.read(bytes).fields())
            if(f.slot()==7){eq(f.value(),new PlayEntityMetadata.IntegerField(1,expected));return;}
        throw new AssertionError("missing frozen metadata "+expected);
    }
    private static int postsTotal;
    private static void run(String species,int index,boolean silent,String control,List<String[]> expected,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var root=Files.createTempDirectory("stock-living-freeze");var age=new AtomicLong();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        var mode=MODES.get(index);var at=new Vec3(mode.x(),64.3,8.5);var input=new LinkedHashMap<String,Tag>();
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(at));input.put("Motion",vec(control.equals("horizontal")?new Vec3(.01,-.022,0):MOTION));
        input.put("fall_distance",new DoubleTag(control.equals("longfall")?3.0:1.5));
        input.put("Health",new FloatTag(species.equals("sheep")?8F:10F));input.put("Air",new ShortTag((short)300));
        input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        input.put("OnGround",new ByteTag((byte)0));input.put("NoAI",new ByteTag((byte)1));input.put("NoGravity",new ByteTag((byte)1));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("Age",new IntTag(0));
        if(mode.frozen()>0)input.put("TicksFrozen",new IntTag(mode.frozen()));
        if(silent)input.put("Silent",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var store=new Columns(root.resolve("region"),index,control);CompoundTag previousSensor=null;
        try{
            for(int seg=0;seg<(control.isEmpty()?2:1);seg++){
                disk=new ItemEntityAnvil(root.resolve("entities"));
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new AtomicInteger();
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                                public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws IOException{wref[0].saveTicks(p,q,tick,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){}public void sound(BlockPos p,String key){}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                    var vibrations=new LiveSavedVibrations(level,play,blocks);vibrations.feedback((from,sensor,delay)->{eq(sensor,SENSOR);return true;});
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeSlimeReceiver(vibrations::stockSlimeReceiver);
                    physics.nativeResidentDamagePosts(event->{
                        eq(control,"");eq(event.source(),ID);eq(event.feet(),at);
                        var row=expected.get((int)age.get()-1);eq(row[14],"true");
                        var nativeSlots=Arrays.stream(row).skip(16+3*Integer.parseInt(row[15])).map(Long::parseLong).toList();
                        var before=level.residentReadSlots();eq(before,nativeSlots);vibrations.postResidentDamage(event);eq(level.residentReadSlots(),before);
                        posts.incrementAndGet();postsTotal++;
                    });
                    var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    vibrations.productionArrowSources(entities,Set.of());
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var tracker=new LiveResidentMobTracker(registry);var viewer=new Vec3(at.x(),at.y(),9);
                    int lastFrozen=entities.mobViews().getFirst().frozenTicks();
                    var initial=tracker.refresh(entities,viewer,5,c->true);if(lastFrozen>0)checkFrozen(initial,lastFrozen);
                    if(seg==1){
                        eq(play.blockEntity(SENSOR).orElseThrow(),previousSensor);
                        eq(lastFrozen,Integer.parseInt(expected.get(mode.cold()-2)[12]));
                    }
                    int hits=0;
                    for(int tick=seg==0?1:mode.cold();tick<=(control.isEmpty()?(seg==0?mode.cold()-1:mode.turns()):1);tick++){
                        age.set(tick);
                        if(tick==mode.thaw()&&mode.thaw()>1){
                            for(int y=64;y<=66;y++)if(play.replace(new BlockPos(mode.hx(),y,8),0,3).isEmpty())throw new AssertionError("missing powder thaw edit");
                            play.flush();level.settleBetweenTicks();
                        }
                        vibrations.tick(Set.of(SENSOR.chunk()));level.clearResidentReadSlots();
                        sounds.clear();entities.tick(List.of(C),tick,2);entities.flush(tick,()->{});
                        if(!control.isEmpty()){
                            eq(posts.get(),0);eq(entities.mobViews().getFirst().frozenTicks(),mode.frozen());
                            continue;
                        }
                        var row=expected.get(tick-1);verify(entities,disk,row,at);
                        int now=entities.mobViews().getFirst().frozenTicks();var packets=tracker.refresh(entities,viewer,5,c->true);
                        if(now!=lastFrozen)checkFrozen(packets,now);lastFrozen=now;
                        if(Boolean.parseBoolean(row[14]))hits++;
                        eq(posts.get(),hits);eq(sounds.size(),Integer.parseInt(row[15]));
                        int i=16;for(var sound:sounds){
                            eq(sound.kind().name(),"minecraft:"+row[i++]);
                            eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[i++]));eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[i++]));eq(sound.at(),at);
                        }
                    }
                    previousSensor=play.blockEntity(SENSOR).orElseThrow();
                    var saved=store.read(C).orElseThrow().tag().children().get("block_entities");
                    eq(((ListTag)saved).elements().getFirst(),previousSensor);
                    if(seg==1&&index!=2)eq(previousSensor.children().get("last_vibration_frequency"),new IntTag(7));
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockResidentFreezeOwnerTest.class.getResourceAsStream("stock-resident-freeze-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        int routes=0;
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int side=0;side<MODES.size();side++)for(boolean silent:List.of(false,true)){
            if(side==3&&!species.equals("cow"))continue;
            final int s=side;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+s)&&v[2].equals(""+silent)).toList();eq(selected.size(),MODES.get(s).turns());
            run(species,s,silent,"",selected,registry);routes++;
        }
        for(String control:List.of("mixed","horizontal","longfall"))run("cow",0,false,control,List.of(),registry);
        System.out.println(routes+" physical powder snow/thaw routes, "+rows.size()+" native exact body/freeze/health/RNG frames, "+postsTotal+" native freeze damage posts, "+routes+" physical cold terrain/entity reopens and frozen metadata slot7; mixed/horizontal/long fall refused");
    }
}
