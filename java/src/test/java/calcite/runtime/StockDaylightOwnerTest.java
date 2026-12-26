package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

public final class StockDaylightOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,true);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos DAY=new BlockPos(4,6,4),INVERTED=new BlockPos(10,6,10),SHADE=new BlockPos(5,6,12),
            LAMP=new BlockPos(5,6,4),NO_ENTITY=new BlockPos(13,6,3),STONE=new BlockPos(2,6,12);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int detector(int signal,boolean inverted){return state("daylight_detector","power",""+signal,"inverted",""+inverted);}
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static final int LAMP_KIND=state("redstone_lamp"),ROCK=state("stone");
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private static Map<BlockPos,Integer> geometry(){
        var result=new LinkedHashMap<BlockPos,Integer>(Map.of(DAY,detector(0,false),INVERTED,detector(15,true),SHADE,detector(6,false),
                NO_ENTITY,detector(5,false),STONE,ROCK,LAMP,lamp(false)));
        // A truly enclosed detector exercises real local sky light, not a
        // synthetic isolated nibble that the light engine rightly repairs.
        for(var d:Direction.values())result.put(d.move(SHADE),ROCK);
        return Map.copyOf(result);
    }
    private static CompoundTag row(BlockPos p){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:daylight_detector"),
                "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z())));
    }
    private static final ListTag ROWS=new ListTag(10,List.of(row(DAY),row(INVERTED),row(SHADE),row(STONE)));
    private record Edit(BlockPos pos,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void matrix()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        for(int deg=0;deg<=360;deg++)for(int sky=0;sky<16;sky++)for(int dark=0;dark<16;dark++)
            for(boolean inverted:new boolean[]{false,true}){
                digest.update((byte)LiveDaylightDetectors.power(sky,dark,deg,inverted));n++;
            }
        check(n==184832&&HexFormat.of().formatHex(digest.digest()).equals("5ebb7ab84e6358c3d0e4048b7bc198954fc7305accf0f870942e2491e1728f8a"),"independent native f32/cos source table");
    }
    private static void environment(Path jar)throws Exception{
        var e=EnvironmentOracle.open(jar);int n=0;
        for(String type:List.of("minecraft:overworld","minecraft:overworld_caves","minecraft:the_nether","minecraft:the_end")){
            var input=ByteBuffer.allocate(16*28);
            for(long time:new long[]{-1,0,6000,12000,18000,23999,48000})
                for(float rain:new float[]{0f,1f})for(float thunder:new float[]{0f,1f})input.putLong(time).putFloat(rain).putFloat(thunder);
            var expected=ByteBuffer.wrap(e.run(Map.of("type",type,"weather",true,"read",
                    List.of("minecraft:visual/sun_angle","minecraft:gameplay/sky_light_level")),List.of(input.array())));
            input.flip();while(input.hasRemaining()){
                long time=input.getLong();float rain=input.getFloat(),thunder=input.getFloat();
                check(Float.floatToRawIntBits(e.sunAngle(type,time,rain,thunder))==expected.getInt(),"pinned clock/weather sun angle");
                check(e.skyDarken(type,time,rain,thunder)==(int)(15f-expected.getFloat()),"pinned clock/weather sky darkness");n++;
            }
        }
        check(n==112,"verified bundle samples");System.out.println("112 authenticated dimension/time/weather sun-angle and sky-darkness pairs exact");
    }
    private static void strengths(LiveBlockUpdates blocks){
        for(boolean inverted:List.of(false,true))for(int power=0;power<16;power++){
            int s=detector(power,inverted);check(blocks.source(s),"source");
            for(var d:Direction.values()){
                check(blocks.weak(s,DAY,d,true)==power,"native weak daylight");
                check(blocks.strong(s,DAY,d,true)==0,"native no direct output");
            }
        }
    }
    private static void expect(LivePlayWorld w,BlockPos p,int s){check(w.state(p).orElseThrow()==s,"state "+p+": "+w.state(p).orElseThrow()+" expected "+s);}
    public static void main(String[] args)throws Exception{
        matrix();if(args.length>=1)environment(Path.of(args[0]));
        // Optional authentic local recipe data verifies the actual production
        // traversal using its complete ordinary station binding.
        StockStationRecipes recipes=args.length>=2?StockStationRecipes.load(Path.of(args[0]),
                calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(args[1]))):null;
        var root=Files.createTempDirectory("daylight-stock-owner");var disk=new Columns(root);
        var age=new AtomicLong(19);var darkness=new AtomicInteger();var darkReads=new AtomicInteger();var angleReads=new AtomicInteger();
        var angle=new AtomicReference<Float>(0f);var edits=new ArrayList<Edit>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var dref=new LiveDaylightDetectors[1];var stations=new LiveStockStations[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),true,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void blockEntities(Set<BlockPos.ChunkPos> columns)throws IOException{stations[0].tick(columns,dref[0].begin(age.get()));}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,true,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        check(wref[0].updateFlags()==(R.blockType(e.block().stateId())==R.blockType(LAMP_KIND)?2:3),"native detector/lamp flags");edits.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("daylight needs no RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    dref[0]=new LiveDaylightDetectors(level,world,blocks,()->{darkReads.incrementAndGet();return darkness.get();},
                            ()->{angleReads.incrementAndGet();return angle.get();});
                    stations[0]=new LiveStockStations(world,level,blocks,recipes);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking owner");strengths(blocks);
                    check(level.light(DAY,true)==15&&level.light(INVERTED,true)==15&&level.light(SHADE,true)==0,"actual saved sky nibble "+level.light(DAY,true)+" "+level.light(INVERTED,true)+" "+level.light(SHADE,true));
                    if(pass==0){
                        sim.tickAt(true,age.get(),0);check(edits.isEmpty()&&darkReads.get()==0&&angleReads.get()==0,"not once-second");
                        age.set(20);sim.tickAt(true,age.get(),0);
                        expect(world,DAY,detector(15,false));expect(world,INVERTED,detector(0,true));expect(world,SHADE,detector(0,false));expect(world,LAMP,lamp(true));
                        expect(world,NO_ENTITY,detector(5,false));expect(world,STONE,ROCK);
                        check(darkReads.get()==1&&angleReads.get()==1,"one authoritative observation for real clock tick");
                    }else{
                        expect(world,DAY,detector(15,false));expect(world,INVERTED,detector(0,true));expect(world,SHADE,detector(0,false));
                        age.set(21);sim.tickAt(true,age.get(),0);check(darkReads.get()==1&&angleReads.get()==1,"no early update after cold reopen");
                        darkness.set(4);angle.set(90f);age.set(40);sim.tickAt(true,age.get(),0);
                        expect(world,DAY,detector(3,false));expect(world,INVERTED,detector(4,true));expect(world,SHADE,detector(0,false));expect(world,LAMP,lamp(true));
                        darkness.set(11);angle.set(180f);age.set(60);sim.tickAt(true,age.get(),0);
                        expect(world,DAY,detector(0,false));expect(world,INVERTED,detector(11,true));expect(world,SHADE,detector(0,false));
                        check(world.hasBlockTick(LAMP_KIND,LAMP),"real weak redstone notifies lamp");expect(world,LAMP,lamp(true));
                        age.set(64);sim.tickAt(true,age.get(),0);expect(world,LAMP,lamp(false));
                        check(darkReads.get()==3&&angleReads.get()==3,"only 3 known tick samples");
                        dref[0].tick(Set.of(),80);check(darkReads.get()==3,"unavailable columns not sampled");
                        var skyless=new LivePlayWorld(level,false,e->{throw new AssertionError("skyless edit");});
                        new LiveDaylightDetectors(level,skyless,blocks,()->{throw new AssertionError();},()->{throw new AssertionError();})
                                .tick(Set.of(new BlockPos.ChunkPos(0,0)),80);
                        expect(world,NO_ENTITY,detector(5,false));expect(world,STONE,ROCK);
                    }
                }
                var saved=disk.read(CENTER).orElseThrow();
                check(saved.tag().children().get("block_entities").equals(ROWS),"physical block entity rows intact");
                check(TICKS.read(CENTER,saved.tag()).blocks().isEmpty(),"no leftover pulse");
            }
            check(edits.equals(List.of(new Edit(DAY,detector(15,false)),new Edit(LAMP,lamp(true)),new Edit(INVERTED,detector(0,true)),new Edit(SHADE,detector(0,false)),
                    new Edit(DAY,detector(3,false)),new Edit(INVERTED,detector(4,true)),
                    new Edit(DAY,detector(0,false)),new Edit(INVERTED,detector(11,true)),new Edit(LAMP,lamp(false)))),"ordered owner publications "+edits);
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock daylight: 184832 source f32 results, real local sky 15/0, 3 clock/weather ticks, 9 ordered state publications and raw lamp queue, cold Anvil");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    var light=new NibbleLayer(15);
                    if(p.equals(CENTER)&&y==0){
                        light.set(SHADE.x(),SHADE.y(),SHADE.z(),0);
                        for(var d:Direction.values()){
                            var neighbor=d.move(SHADE);light.set(neighbor.x(),neighbor.y(),neighbor.z(),0);
                        }
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette).withLight(true,light));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",ROWS);
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
