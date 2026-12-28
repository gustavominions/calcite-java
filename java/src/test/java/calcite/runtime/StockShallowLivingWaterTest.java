package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockShallowLivingWaterTest {
    private static final ChunkPos COL=new ChunkPos(0,0);

    private static final UUID ID=new UUID(1785,71);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();

    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final int current;Store(Path dir,int current)throws IOException{this.dir=Files.createDirectories(dir);this.current=current;}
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
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)liquid.set(x,0,z,water);
                if(current==1&&p.equals(COL))liquid.set(9,0,8,0);
                if(current==2&&p.equals(COL))liquid.set(8,0,8,REG.blockStates().decode(new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:water"),"properties",new CompoundTag(Map.of("level",new StringTag("1")))))));
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(liquid.kind(),REG.blockStates(),liquid));
                f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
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
    private static void run(String species,int current,boolean noGravity,List<String[]> expected)throws Exception{
        run(species,current,noGravity,expected,null);
    }
    private static void run(String species,int current,boolean noGravity,List<String[]> expected,String control)throws Exception{
        var root=Files.createTempDirectory("stock-shallow-living-water");
        var age=new AtomicLong();
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var input=new LinkedHashMap<String,Tag>();
            input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
            input.put("Pos",vec(new Vec3("seam".equals(control)?15.6:8.5,"deep".equals(control)?64.30:64.70,8.5)));input.put("Motion",vec(new Vec3(.012,-.022,.006)));
            input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
            input.put("OnGround",new ByteTag((byte)0));input.put("Age",new IntTag(0));
            input.put("Health",new FloatTag(species.equals("sheep")?8F:10F));input.put("Air",new ShortTag((short)300));
            input.put("fall_distance",new DoubleTag(4));
            if(noGravity)input.put("NoGravity",new ByteTag((byte)1));
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(input)),0,()->{});
            var store=new Store(root.resolve("region"),current);
            for(int segment=0;segment<(control==null?2:1);segment++){
                var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                disk=new ItemEntityAnvil(root.resolve("entities"));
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
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)ref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int n){}
                        public void sound(BlockPos p,String key){}
                        public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var posts=new AtomicInteger();physics.nativeGroundPosts(event->posts.incrementAndGet());
                    var entities=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    eq(entities.mobViews().size(),1);sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    int last=control==null?2+segment*2:"reentry".equals(control)?3:1;
                    for(int tick=1+segment*2;tick<=last;tick++){
                        if("reentry".equals(control)&&tick>=2){
                            var edit=level.editable(COL).orElseThrow().world();
                            int state=tick==2?0:REG.blockStates().decode(new StringTag("minecraft:water"));
                            for(int x=7;x<=9;x++)for(int z=7;z<=9;z++)edit.setBlock(x,64,z,state);
                        }
                        age.set(tick);level.clearResidentReadSlots();entities.tick(List.of(COL),tick,2);
                        if(control!=null){
                            if(!"reentry".equals(control)||tick==3)eq(slots(level),List.of());
                            else if(tick==1)eq(slots(level),List.of(COL.pack()));
                            entities.flush(tick,()->{});
                            continue;
                        }
                        var nativeRow=expected.get(tick-1);var live=entities.mobViews().getFirst();
                        double[] values={live.position().x(),live.position().y(),live.position().z(),live.velocity().x(),live.velocity().y(),live.velocity().z()};
                        for(int i=0;i<values.length;i++)eq(bits(values[i]),Long.parseUnsignedLong(nativeRow[4+i]));
                        eq(live.ground(),false);eq(slots(level),List.of(COL.pack()));eq(posts.get(),0);
                        entities.flush(tick,()->{});
                        var saved=disk.read(COL).entities().getFirst().children();
                        eq(saved.get("Pos"),vec(live.position()));eq(saved.get("Motion"),vec(live.velocity()));
                        eq(saved.get("fall_distance"),new DoubleTag(0));eq(saved.get("Air"),new ShortTag((short)300));
                    }
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> nativeRows;
        try(var in=Objects.requireNonNull(StockShallowLivingWaterTest.class.getResourceAsStream("stock-shallow-living-water-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().filter(r->r.startsWith("t ")).map(r->r.split(" ")).toList();
        }
        for(String species:List.of("cow","pig","sheep","mooshroom"))for(int current:List.of(0,1))for(boolean gravity:List.of(false,true)){
            var expected=nativeRows.stream().filter(r->r[1].equals(""+current)&&r[2].equals(""+gravity)).toList();
            eq(expected.size(),4);run(species,current,gravity,expected);
        }
        run("cow",0,false,List.of(),"deep");run("cow",2,false,List.of(),"flowing");
        run("cow",0,false,List.of(),"seam");run("cow",0,false,List.of(),"reentry");
        System.out.println("four physical depth/flowing/seam/re-entry controls; sixteen actual shallow adult water routes, 64 bit-exact poses/velocities and 16 cold reopens, real source current before snap, native .8F/1/16 gravity, physical fall0 and no phantom jump");
    }
}
