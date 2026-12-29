package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Native retained corpse water kernel: no live AI, breathing or ambient draws. */
public final class ResidentCorpseWaterOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1785,61);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=R.blockStates().decode(new StringTag("minecraft:water")),STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Vec3 POSITION=new Vec3(8.5,64.3,8.5),MOTION=new Vec3(.012,-.022,.006);
    private static final List<String> SPECIES=List.of("cow","pig","sheep","mooshroom","zombie");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static long bits(double v){return Double.doubleToRawLongBits(v);}
    private static CompoundTag body(String species,boolean noGravity,boolean noAi,String control){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        var pos="seam".equals(control)?new Vec3(15.6,64.3,8.5):POSITION;
        var vel="collision".equals(control)?new Vec3(.2,-.022,.006):MOTION;
        f.put("Pos",vec(pos));f.put("Motion",vec(vel));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("Health",new FloatTag(0));f.put("Air",new ShortTag((short)17));
        f.put("DeathTime",new ShortTag((short)("retire".equals(control)?19:0)));f.put("fall_distance",new DoubleTag(4.25));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));if(noAi)f.put("NoAI",new ByteTag((byte)1));
        if("attributes".equals(control))f.put("attributes",new ListTag(10,List.of()));
        return new CompoundTag(f);
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final boolean current;final String control;
        Columns(Path path,boolean current,String control)throws IOException{dir=Files.createDirectories(path);this.current=current;this.control=control;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument d)throws IOException{
            var p=d.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var fluid=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    for(int y=12;y<16;y++)floor.set(x,y,z,STONE);
                    for(int y=0;y<=2;y++)fluid.set(x,y,z,WATER);
                }
                if(current&&p.equals(COL)){floor.set(9,15,8,WATER);fluid.set(9,0,8,0);}
                if(p.equals(COL)&&"flowing".equals(control))
                    fluid.set(8,0,8,R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                            "properties",new CompoundTag(Map.of("level",new StringTag("1")))))));
                if(p.equals(COL)&&"collision".equals(control))fluid.set(9,0,8,STONE);
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),R.blockStates(),floor))
                        .withSection(ChunkSectionNbt.create(4).withPalette(fluid.kind(),R.blockStates(),fluid));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean allowed)throws IOException{
            if(!allowed.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale actual terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean allowed){
            throw new AssertionError("unexpected generation");
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static void checkNative(String[] row,LiveResidentMobs.View live,CompoundTag saved,LiveItemEntities entities,int tick)throws Exception{
        var v=live.velocity();var p=live.position();
        double[] observed={p.x(),p.y(),p.z(),v.x(),v.y(),v.z(),((DoubleTag)saved.children().get("fall_distance")).value()};
        for(int i=0;i<observed.length;i++){
            long expected=Long.parseUnsignedLong(row[5+i]);
            if(bits(observed[i])!=expected)throw new AssertionError(String.join(" ",row)+" field "+i+" actual "+Long.toUnsignedString(bits(observed[i]))+" != "+row[5+i]);
        }
        eq(live.ground(),Boolean.parseBoolean(row[12]));eq(live.health(),0F);eq(live.air(),Integer.parseInt(row[15]));
        eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[13]));eq(Integer.parseInt(row[14]),0);
        eq(saved.children().get("Air"),new ShortTag((short)17));eq(saved.children().get("DeathTime"),new ShortTag((short)tick));
        eq(saved.children().get("Pos"),vec(p));eq(saved.children().get("Motion"),vec(v));
        eq(live.drownSequence(),0L);eq(live.drownDamageSequence(),0L);
    }
    private static void run(String species,boolean current,boolean noGravity,boolean noAi,List<String[]> expected,String control)throws Exception{
        var root=Files.createTempDirectory("native-corpse-water");var age=new AtomicLong();
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var initial=body(species,noGravity,noAi,control);
            disk.initializeIfAbsent(COL,List.of(initial),0,()->{});
            var terrain=new Columns(root.resolve("region"),current,control);
            for(int segment=0;segment<(control==null?2:1);segment++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("unexpected fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{throw new AssertionError("dead body changed terrain");});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError();}
                        public void event(BlockPos p,int id,int n){throw new AssertionError();}
                        public void sound(BlockPos p,String sound){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new Random(0),1,2,false,true,true);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    physics.nativeGroundPosts(e->{throw new AssertionError("no residual wet body post");});
                    physics.nativeProjectileSplashSound(e->{throw new AssertionError("no first-tick continuous splash");});
                    var entities=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    entities.bindBodySeeds(new RegionCounters.Seeds(3051L,0),()->1234L);
                    entities.bindResidentIdleAmbient(e->{throw new AssertionError("no corpse ambient");});
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    int first=1+2*segment,last=control==null?2+2*segment:"reentry".equals(control)?3:1;
                    Vec3 dryPose=null,dryVelocity=null;
                    for(int tick=first;tick<=last;tick++){
                        if("reentry".equals(control)&&tick>=2){
                            var edit=level.editable(COL).orElseThrow().world();
                            for(int x=5;x<=11;x++)for(int z=5;z<=11;z++)for(int y=64;y<=66;y++)edit.setBlock(x,y,z,tick==2?0:WATER);
                        }
                        age.set(tick);level.clearResidentReadSlots();entities.tick(List.of(COL),tick,2);entities.flush(tick,()->{});
                        var rows=disk.read(COL).entities();
                        if("retire".equals(control)){eq(rows,List.of());eq(entities.mobViews(),List.of());continue;}
                        var saved=rows.getFirst();var live=entities.mobViews().getFirst();
                        if(control==null){
                            checkNative(expected.get(tick-1),live,saved,entities,tick);
                            eq(level.residentReadSlots(),List.of(COL.pack()));
                        }else if("reentry".equals(control)){
                            if(tick==1){eq(((DoubleTag)saved.children().get("fall_distance")).value(),0.0);eq(level.residentReadSlots(),List.of(COL.pack()));}
                            if(tick==2){dryPose=live.position();dryVelocity=live.velocity();}
                            if(tick==3){eq(live.position(),dryPose);eq(live.velocity(),dryVelocity);eq(level.residentReadSlots(),List.of());}
                        }else{
                            eq(saved.children().get("Pos"),initial.children().get("Pos"));eq(saved.children().get("Motion"),initial.children().get("Motion"));
                            eq(saved.children().get("fall_distance"),new DoubleTag(4.25));eq(level.residentReadSlots(),List.of());
                        }
                    }
                }
                disk=new ItemEntityAnvil(root.resolve("entities"));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentCorpseWaterOwnerTest.class.getResourceAsStream("stock-corpse-water-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(r->r.split(" ")).toList();
        }
        eq(rows.size(),160);
        for(String species:SPECIES)for(boolean current:List.of(false,true))for(boolean gravity:List.of(false,true))for(boolean noAi:List.of(false,true)){
            var wanted=rows.stream().filter(r->r[0].equals(species)&&r[1].equals(""+current)&&r[2].equals(""+gravity)&&r[3].equals(""+noAi)).toList();
            eq(wanted.size(),4);run(species,current,gravity,noAi,wanted,null);
        }
        for(String control:List.of("flowing","seam","collision","attributes","reentry","retire"))
            run("cow",false,false,false,List.of(),control);
        System.out.println("40 actual deep-water retained corpse routes, 160 bit-exact native poses/velocities/fall/RNG/Air, 40 cold Anvil reopens; residual vs NoAI, currents before snap, no living effects or unsupported wet re-entry, six controls");
    }
}
