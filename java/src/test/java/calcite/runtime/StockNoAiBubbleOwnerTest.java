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

/** Native stationary NoAI body: submerged bubble impulses and breathable bubble eyes. */
public final class StockNoAiBubbleOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1785,61);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WATER=R.blockStates().decode(new StringTag("minecraft:water")),STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Vec3 POSITION=new Vec3(8.5,64.3,8.5);
    private static int bubble(boolean drag){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:bubble_column"),
            "properties",new CompoundTag(Map.of("drag",new StringTag(""+drag))))));}
    private static final List<String> SPECIES=List.of("cow","pig","sheep","mooshroom");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static long bits(double v){return Double.doubleToRawLongBits(v);}
    private static CompoundTag body(String species,double initial,String control){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(POSITION));f.put("Motion",vec(new Vec3(.012,initial,.006)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)0));f.put("Health",new FloatTag(species.equals("sheep")?8F:10F));f.put("Air",new ShortTag((short)17));
        f.put("Age",new IntTag(0));f.put("fall_distance",new DoubleTag(4.25));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("NoAI",new ByteTag((byte)1));
        if("attributes".equals(control))f.put("attributes",new ListTag(10,List.of()));
        return new CompoundTag(f);
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int mode;final String control;
        Columns(Path path,int mode,String control)throws IOException{dir=Files.createDirectories(path);this.mode=mode;this.control=control;}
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
                    for(int y=0;y<=5;y++)fluid.set(x,y,z,WATER);
                }
                if(p.equals(COL)){
                    for(int y=0;y<=5;y++){
                        if(mode==0)fluid.set(8,y,8,bubble(false));
                        else if(mode==1)fluid.set(8,y,8,bubble(true));
                        else if(mode==2)fluid.set(8,y,8,bubble((y&1)==1));
                        else if(mode==3&&y==0)fluid.set(8,y,8,bubble(false));
                        else if(mode==4&&y==1)fluid.set(8,y,8,bubble(true));
                    }
                    if("surface".equals(control))fluid.set(8,2,8,0);
                    if("mixed".equals(control))fluid.set(9,1,9,R.blockStates().decode(new StringTag("minecraft:lava")));
                }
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
            long expected=Long.parseUnsignedLong(row[4+i]);
            if(bits(observed[i])!=expected)throw new AssertionError(String.join(" ",row)+" field "+i+" actual "+Long.toUnsignedString(bits(observed[i]))+" != "+row[4+i]);
        }
        eq(live.ground(),false);eq(live.air(),Integer.parseInt(row[11]));
        eq(entities.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(row[12]));
        eq(saved.children().get("Air"),new ShortTag((short)Integer.parseInt(row[11])));eq(saved.children().get("Pos"),vec(p));eq(saved.children().get("Motion"),vec(v));
        eq(live.drownSequence(),0L);eq(live.drownDamageSequence(),0L);
    }
    private static void run(String species,int mode,double initialVy,List<String[]> expected,String control)throws Exception{
        var root=Files.createTempDirectory("native-noai-ground-water");var age=new AtomicLong();
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));
            var initial=body(species,initialVy,control);
            disk.initializeIfAbsent(COL,List.of(initial),0,()->{});
            var terrain=new Columns(root.resolve("region"),mode,control);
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
                    var play=new LivePlayWorld(level,false,e->{throw new AssertionError("NoAI body changed terrain");});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int s){throw new AssertionError();}
                        public void event(BlockPos p,int id,int n){throw new AssertionError();}
                        public void sound(BlockPos p,String sound){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new Random(0),1,2,false,true,true);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    physics.nativeGroundPosts(e->{throw new AssertionError("no ordinary first-tick wet event");});
                    physics.nativeProjectileSplashSound(e->{throw new AssertionError("no first-tick continuous splash");});
                    var entities=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(3051L,0),0));
                    entities.bindResidentIdleAmbient(e->{throw new AssertionError("no selected ambient sound");});
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    int first=1+4*segment,last=control==null?4+4*segment:1;
                    for(int tick=first;tick<=last;tick++){
                        age.set(tick);level.clearResidentReadSlots();entities.tick(List.of(COL),tick,2);entities.flush(tick,()->{});
                        var saved=disk.read(COL).entities().getFirst();var live=entities.mobViews().getFirst();
                        if(control==null){
                            checkNative(expected.get(tick-1),live,saved,entities,tick);
                            eq(level.residentReadSlots(),List.of(COL.pack()));
                        }else{
                            eq(entities.bodyRandomState(ID).isEmpty(),true);eq(live.air(),17);
                            eq(saved.children().get("Pos"),initial.children().get("Pos"));
                        }
                    }
                }
                disk=new ItemEntityAnvil(root.resolve("entities"));
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockNoAiBubbleOwnerTest.class.getResourceAsStream("stock-noai-bubble-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(r->r.split(" ")).toList();
        }
        eq(rows.size(),320);
        for(String species:SPECIES)for(int mode=0;mode<5;mode++)for(double initial:new double[]{-.28,.66}){
            final int m=mode;var wanted=rows.stream().filter(r->r[0].equals(species)&&r[1].equals(""+m)&&r[2].equals(Long.toUnsignedString(bits(initial)))).toList();
            eq(wanted.size(),8);run(species,m,initial,wanted,null);
        }
        for(String control:List.of("surface","mixed","attributes"))run("cow",0,-.28,List.of(),control);
        System.out.println("40 real submerged NoAI bubble routes, 320 native exact poses/velocities/air/fall/body RNG, 40 physical cold reopens; mixed vertical caps and source-water eyes; surface and unrelated cells refused");
    }
}
