package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockAnimalStepOwnerTest.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Actual native living slime restitution, travel/stepOn and source-bearing receiver. */
public final class StockResidentSlimeFloorOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3051,71);
    private static final BlockPos SENSOR=new BlockPos(8,64,15);
    private record Start(double y,double vx,double vy,double vz,double fall,boolean ground){}
    private static final List<Start> START=List.of(new Start(64.125,0,-.45,0,.5,false),
            new Start(64.02,0,-.04,0,2,false),new Start(64,.16,-.08,.08,0,true),
            new Start(64.01,-.1,-.2,.08,.75,false),new Start(64,0,-.2,0,0,true),
            new Start(64.02,0,-.28,0,8,false),new Start(64.03,.22,-.08,.13,0,false),new Start(64.04,.3,-.25,0,.5,false),
            new Start(64,1.8,-.05,0,0,true),new Start(64,-1.8,-.081,0,0,true),new Start(64.125,0,.1,0,-0.0,false));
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
                    var sand=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    for(int x=0;x<16;x++)for(int z=0;z<16;z++)sand.set(x,15,z,state("slime_block"));
                    cells.set(SENSOR.x(),0,SENSOR.z(),sensor("inactive",0));
                    if(control.equals("mixed"))sand.set(10,15,8,state("stone"));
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
    private static long bits(double n){return Double.doubleToRawLongBits(n);}
    private static void verify(LiveItemEntities entities,ItemEntityAnvil disk,String[] row)throws Exception{
        var live=entities.mobViews().getFirst();eq(live.uuid(),ID);
        var saved=disk.read(C).entities().getFirst().children();var p=live.position();var v=live.velocity();
        double[] vals={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.get("fall_distance")).value()};
        for(int i=0;i<vals.length;i++)if(bits(vals[i])!=Long.parseUnsignedLong(row[4+i]))throw new AssertionError(
                String.join(" ",row)+" value["+i+"]="+Long.toUnsignedString(bits(vals[i])));
        eq(live.ground(),Boolean.parseBoolean(row[11]));eq(live.health(),4F);
        eq(saved.get("Pos"),vec(p));eq(saved.get("Motion"),vec(v));eq(saved.get("Health"),new FloatTag(4));
    }
    private static List<String> events(String[] row){
        return Arrays.asList(row).subList(13,13+Integer.parseInt(row[12]));
    }
    private static List<Long> slots(String[] row){
        int i=13+Integer.parseInt(row[12]);
        return Arrays.stream(row).skip(i+1+Integer.parseInt(row[i])*3).map(Long::parseLong).toList();
    }
    private static final int[] COUNTS=new int[3];
    private static void run(String species,int mode,boolean noGravity,String control,List<String[]> expected)throws Exception{
        var root=Files.createTempDirectory("stock-living-slime-floor");var age=new AtomicLong();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
        var body=START.get(mode);var input=new LinkedHashMap<String,Tag>();
        Vec3 at=new Vec3(8.5,body.y(),8.5);
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(at));input.put("Motion",vec(new Vec3(body.vx(),body.vy(),body.vz())));input.put("fall_distance",new DoubleTag(body.fall()));
        input.put("Health",new FloatTag(4F));input.put("Air",new ShortTag((short)300));
        input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        input.put("OnGround",new ByteTag((byte)(body.ground()?1:0)));input.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("Age",new IntTag(0));
        var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var store=new Columns(root.resolve("region"),mode,control);
        CompoundTag savedListener=null;
        try{
            for(int seg=0;seg<(control.isEmpty()?2:1);seg++){
                disk=new ItemEntityAnvil(root.resolve("entities"));
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posted=new ArrayList<String>();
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
                    physics.nativeBouncePosts(event->{
                        eq(control,"");eq(event.source(),ID);posted.add("minecraft:bounce");
                        var row=expected.get((int)age.get()-1);var before=level.residentReadSlots();eq(before,slots(row));
                        vibrations.postItemBounce(event);eq(level.residentReadSlots(),before);COUNTS[0]++;
                    });
                    physics.nativeGroundPosts(event->{
                        eq(control,"");eq(event.source(),ID);posted.add(event.event());
                        var row=expected.get((int)age.get()-1);var before=level.residentReadSlots();eq(before,slots(row));
                        eq(event.supportState(),state("slime_block"));
                        vibrations.postBodyGround(event);eq(level.residentReadSlots(),before);
                        COUNTS[event.event().equals("minecraft:step")?2:1]++;
                    });
                    var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    vibrations.productionArrowSources(entities,Set.of());
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(seg==1){
                        verify(entities,disk,expected.get(5));
                        eq(play.blockEntity(SENSOR).orElseThrow(),savedListener);
                    }
                    for(int tick=seg*6+1;tick<=(control.isEmpty()?seg*6+6:1);tick++){
                        age.set(tick);vibrations.tick(Set.of(SENSOR.chunk()));level.clearResidentReadSlots();
                        posted.clear();sounds.clear();entities.tick(List.of(C),tick,2);entities.flush(tick,()->{});
                        if(!control.isEmpty()){eq(posted,List.of());continue;}
                        var row=expected.get(tick-1);verify(entities,disk,row);if(!posted.equals(events(row)))throw new AssertionError(String.join(" ",row)+" posted="+posted);
                        int i=13+posted.size();eq(sounds.size(),Integer.parseInt(row[i++]));
                        for(var sound:sounds){eq(sound.kind().name(),"minecraft:"+row[i++]);eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[i++]));
                            eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[i++]));}
                        if(tick==1&&posted.contains("minecraft:bounce")){
                            var data=(CompoundTag)play.blockEntity(SENSOR).orElseThrow().children().get("listener");
                            var selector=(CompoundTag)data.children().get("selector");var event=(CompoundTag)selector.children().get("event");
                            eq(event.children().get("game_event"),new StringTag("minecraft:bounce"));
                            eq(event.children().get("source"),LiveItemEntities.uuidTag(ID));
                            eq(event.children().get("pos"),vec(entities.mobViews().getFirst().position()));
                        }
                    }
                    savedListener=play.blockEntity(SENSOR).orElseThrow();
                    if(seg==1&&!events(expected.getFirst()).isEmpty()){
                        int frequency=events(expected.getFirst()).getFirst().equals("minecraft:step")?1:2;
                        eq(savedListener.children().get("last_vibration_frequency"),new IntTag(frequency));
                        if(!REG.commandText(play.state(SENSOR).orElseThrow()).contains("sculk_sensor_phase=active"))
                            throw new AssertionError("source vibration did not activate the physical sensor");
                    }
                    var saved=store.read(C).orElseThrow().tag().children().get("block_entities");
                    eq(((ListTag)saved).elements().getFirst(),savedListener);
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockResidentSlimeFloorOwnerTest.class.getResourceAsStream("stock-resident-slime-floor-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        int routes=0;
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int mode=0;mode<START.size();mode++)for(boolean g:List.of(false,true)){
            if((mode==8||mode==9)&&g)continue;
            final int m=mode;var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+m)&&v[2].equals(""+g)).toList();eq(selected.size(),12);
            run(species,m,g,"",selected);routes++;
        }
        run("cow",0,false,"mixed",List.of());
        System.out.println(routes+" living slime-floor routes, "+(12*routes)+" exact native frames, "+Arrays.toString(COUNTS)+" source posts bounce/ground/step, "+
                routes+" physical cold reopens, mixed plane refusal");
    }
}
