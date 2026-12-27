package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Ownerless ordinary one-turn target hit, using existing physical target power and pulse owner. */
public final class StockArrowTargetHitTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos TARGET=new BlockPos(8,6,8);
    private static final UUID P=new UUID(1,2),ARROW=new UUID(7,1);
    private static final int AIR=0,STONE=R.blockStates().decode(new StringTag("minecraft:stone")),OFF=target(0);
    private static final long SOUND_SEED=6123;
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private record Shot(Vec3 start,Vec3 motion,Direction face,Vec3 hit,int power){
        Vec3 landed(){double back=(double).05F;return new Vec3(hit.x()-Math.signum(motion.x())*back,hit.y()-Math.signum(motion.y())*back,hit.z()-Math.signum(motion.z())*back);}
        float yaw(){return ResidentRotation.direction(motion.x(),motion.z());}
        float pitch(){return ResidentRotation.direction(motion.y(),Math.sqrt(motion.x()*motion.x()+motion.z()*motion.z()));}
    }
    private static final List<Shot> SHOTS=List.of(
        new Shot(new Vec3(6.5,6.25,8.5),new Vec3(2,0,0),Direction.WEST,new Vec3(8,6.25,8.5),8),
        new Shot(new Vec3(10.5,6.625,8.5),new Vec3(-2,0,0),Direction.EAST,new Vec3(9,6.625,8.5),12),
        new Shot(new Vec3(8.875,6.5,6.5),new Vec3(0,0,2),Direction.NORTH,new Vec3(8.875,6.5,8),4),
        new Shot(new Vec3(8.02,6.5,10.5),new Vec3(0,0,-2),Direction.SOUTH,new Vec3(8.02,6.5,9),1),
        new Shot(new Vec3(8.25,4.5,8.5),new Vec3(0,2,0),Direction.DOWN,new Vec3(8.25,6,8.5),8),
        new Shot(new Vec3(8.5,8.5,8.375),new Vec3(0,-2,0),Direction.UP,new Vec3(8.5,7,8.375),12),
        new Shot(new Vec3(6.5,6,8.8125),new Vec3(2,.5,-.25),Direction.WEST,new Vec3(8,6.375,8.625),12),
        new Shot(new Vec3(8.1875,4.5,9),new Vec3(.25,2,-.5),Direction.DOWN,new Vec3(8.375,6,8.625),12));
    private static int target(int power){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:target"),
                "properties",new CompoundTag(Map.of("power",new StringTag(""+power))))));
    }
    private static ListTag vector(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag flying(Shot shot,boolean owned){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,P,shot.start,0,0).children());
        if(!owned)f.remove("Owner");
        f.remove("inBlockState");f.put("inGround",new ByteTag((byte)0));f.put("Motion",vector(shot.motion));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(shot.yaw()),new FloatTag(shot.pitch()))));return new CompoundTag(f);
    }
    private static CompoundTag embedded(Shot shot,int before,int life,int shake){
        var f=new LinkedHashMap<>(flying(shot,false).children());
        f.put("inBlockState",R.blockStates().encode(before));f.put("inGround",new ByteTag((byte)1));
        f.put("Pos",vector(shot.landed()));f.put("Motion",vector(ZERO));f.put("life",new ShortTag((short)life));f.put("shake",new ByteTag((byte)shake));return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static byte[] sound(Shot shot,float pitch){
        var p=shot.landed();return ByteBuffer.allocate(31).put((byte)120).put((byte)66).put((byte)6)
                .putInt((int)(p.x()*8)).putInt((int)(p.y()*8)).putInt((int)(p.z()*8)).putFloat(1F).putFloat(pitch).putLong(SOUND_SEED).array();
    }
    private static void run(Shot shot,String mode)throws Exception{
        boolean prior=mode.equals("prior"),same=mode.equals("same"),refusal=mode.equals("refusal"),
            accept=mode.equals("good")||prior||same||refusal,stale=mode.equals("stale"),
            owned=mode.equals("owner");
        int before=prior?target(3):same?target(shot.power):OFF;
        int on=prior?before:target(shot.power),due=prior?5:21;
        var dir=Files.createTempDirectory("arrow-target-hit");var age=new AtomicLong();
        var terrain=new Columns(dir.resolve("region"),before,prior,mode.equals("listener"),mode.equals("secondTarget"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));var initial=flying(shot,owned);
        store.initializeIfAbsent(COL,List.of(initial),0,()->{});
        var trace=new ArrayList<String>();var pitches=new ArrayList<Float>();
        try{
            for(int pass=0;pass<(accept?2:1);pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        eq(calcite.world.BlockPos.unpack(e.block().packedPosition()),new calcite.world.BlockPos(8,6,8));
                        eq(wref[0].updateFlags(),3);trace.add("flags:"+e.block().stateId());bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,world,false,true);
                    physics.blockImpacts(blocks);
                    var pubs=new LiveBlockPublications();physics.ordinaryArrowSound((at,pitch)->{
                        eq(at,shot.landed());pitches.add(pitch);trace.add("sound");pubs.ordinaryArrowSound("minecraft:overworld",at,pitch,SOUND_SEED);
                    });
                    var ids=new AtomicInteger();
                    var arrows=new LiveItemEntities(physics,store,ids::incrementAndGet,()->new UUID(8,0));
                    var source=new RegionCounters.Seeds(517L,19);var ref=new RegionCounters.Seeds(517L,19);
                    arrows.bindBodySeeds(source,age::get);for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)arrows.activate(new ChunkPos(x,z));
                    arrows.arrowFlightPlayers(Set.of());
                    var gates=new AtomicInteger();arrows.projectileImpact(hit->{
                        eq(hit.projectileUuid(),ARROW);eq(hit.block(),TARGET);eq(hit.entity(),null);gates.incrementAndGet();
                        return !mode.equals("veto");
                    });
                    if(pass==1){
                        eq(world.state(TARGET).orElseThrow(),on);eq(arrows.embeddedArrowViews().size(),1);
                        eq(arrows.embeddedArrowPresentations(shot.start,64,p->true,p->true).size(),1);
                        age.set(due-1);sim.tickAt(true,due-1,0);
                        eq(world.state(TARGET).orElseThrow(),on);
                        age.set(due);sim.tickAt(true,due,0);eq(world.state(TARGET).orElseThrow(),OFF);
                        for(Direction face:Direction.values())eq(blocks.weak(OFF,TARGET,face,true),0);
                        check(!world.hasBlockTick(OFF,TARGET),"no refreshed pulse after cold expiry");
                        arrows.tick(List.of(COL),due,2);
                        eq(arrows.embeddedArrowViews().getFirst().life(),1);
                        eq(arrows.embeddedArrowPresentations(shot.start,64,p->true,p->true).size(),1);
                        arrows.flush(due,()->{});eq(store.read(COL).entities(),List.of(embedded(shot,before,1,6)));
                        eq(pubs.drain(),List.of());eq(pitches.size(),1);continue;
                    }
                    eq(world.state(TARGET).orElseThrow(),before);
                    if(accept||stale){
                        var hit=physics.firstArrowBlockHit(shot.start,shot.motion,true);
                        check(hit!=null,"physical target ray");eq(hit.face(),shot.face);eq(hit.point(),shot.hit);
                        eq(physics.firstArrowStoneHit(shot.start,shot.motion),null);
                        var body=new WorldgenRandom.Legacy(ref.take(arrows.embeddedArrowViews().getFirst().entity(),0));body.nextLong();body.nextLong();
                        eq(arrows.bodyRandomState(ARROW).orElseThrow(),body.snapshot());float pitch=1.2F/(body.nextFloat()*.2F+.9F);
                        age.set(1);sim.tickAt(true,1,0);arrows.tick(List.of(COL),1,2);
                        eq(gates.get(),1);eq(arrows.bodyRandomState(ARROW).orElseThrow(),body.snapshot());
                        eq(arrows.embeddedArrowViews().getFirst().position(),shot.landed());eq(arrows.embeddedArrowViews().getFirst().shake(),7);
                        eq(trace,List.of());eq(store.read(COL).entities(),List.of(initial));check(arrows.pendingArrowLand(),"physical source receipt pending");
                        if(refusal){
                            terrain.refuse=true;
                            try{arrows.flush(1,()->{});throw new AssertionError("expected physical terrain refusal");}
                            catch(IOException e){check(e.getMessage().contains("target pulse refusal"),"actual refusal");}
                            check(arrows.pendingArrowLand(),"uncompleted target continuation retained");
                            try{arrows.unload(COL);throw new AssertionError("lost pending target receipt");}catch(IllegalStateException expected){}
                            eq(trace,List.of());eq(store.read(COL).entities(),List.of(embedded(shot,before,0,7)));
                            eq(SavedChunkFeed.decodeStock(terrain.read(COL).orElseThrow(),BOUNDS).world().block(8,6,8),before);
                            terrain.refuse=false;
                        }
                        if(stale){
                            check(world.replace(TARGET,STONE,3).isPresent(),"intervening target edit");
                            arrows.flush(1,()->{});
                            eq(trace,List.of("flags:"+STONE,"sound"));eq(world.state(TARGET).orElseThrow(),STONE);
                            check(!world.hasBlockTick(OFF,TARGET),"stale receipt did not invent target pulse");
                            continue;
                        }
                        arrows.flush(1,()->{});check(!arrows.pendingArrowLand(),"target continuation committed");
                        eq(store.read(COL).entities(),List.of(embedded(shot,before,0,7)));
                        eq(world.state(TARGET).orElseThrow(),on);check(world.hasBlockTick(OFF,TARGET),"actual target pulse");
                        for(Direction face:Direction.values()){
                            eq(blocks.weak(on,TARGET,face,true),prior?3:shot.power);eq(blocks.strong(on,TARGET,face,true),0);
                        }
                        eq(trace,prior||same?List.of("sound"):List.of("flags:"+on,"sound"));
                        eq(pitches,List.of(pitch));var packets=pubs.drain();eq(packets.size(),1);
                        check(Arrays.equals(packets.getFirst().body(),sound(shot,pitch)),"exact native registered sound bytes");
                        arrows.flush(1,()->{});eq(pitches.size(),1);eq(pubs.drain(),List.of());
                    }else{
                        age.set(1);sim.tickAt(true,1,0);arrows.tick(List.of(COL),1,2);arrows.flush(1,()->{});
                        eq(store.read(COL).entities(),List.of(initial));eq(world.state(TARGET).orElseThrow(),before);
                        eq(gates.get(),mode.equals("veto")?1:0);eq(trace,List.of());eq(pubs.drain(),List.of());
                        check(!arrows.pendingArrowLand()&&!world.hasBlockTick(OFF,TARGET),"refusal no target authority");
                    }
                }
                if(accept){
                    var queues=TICKS.read(COL,terrain.read(COL).orElseThrow().tag());
                    eq(queues.blocks(),pass==0?List.of(new ScheduledBlockTicks.Saved(OFF,TARGET,due-1,0)):List.of());
                    eq(queues.fluids(),List.of());
                }
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        for(var shot:SHOTS)run(shot,"good");
        for(String mode:List.of("prior","same","refusal","stale","owner","listener","secondTarget","veto"))run(SHOTS.getFirst(),mode);
        System.out.println("ownerless target arrow: 6 physical cardinal faces + 2 interior oblique hits, 11 exact hit sounds and cold pulse releases, native pre-power saved state, prior/no-refresh and same-power timers, durable refusal and stale receipt, 4 scoped refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final int before;final boolean prior,listener,second;boolean refuse;
        Columns(Path dir,int before,boolean prior,boolean listener,boolean second)throws IOException{this.dir=Files.createDirectories(dir);this.before=before;this.prior=prior;this.listener=listener;this.second=second;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException e){return Optional.empty();}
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
                    if(p.equals(COL)&&y==0){palette.set(8,6,8,before);if(second)palette.set(8,6,9,OFF);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(prior&&p.equals(COL))f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new ScheduledBlockTicks.Saved(OFF,TARGET,5,0)),List.of())).children());
                if(listener&&p.equals(COL))f.put("block_entities",new ListTag(10,List.of(new CompoundTag(Map.of(
                        "id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(13),"y",new IntTag(6),"z",new IntTag(8))))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");
            if(refuse&&p.equals(COL)&&SavedChunkFeed.decodeStock(after,BOUNDS).world().block(8,6,8)!=this.before)
                throw new IOException("target pulse refusal");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("generation");}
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
