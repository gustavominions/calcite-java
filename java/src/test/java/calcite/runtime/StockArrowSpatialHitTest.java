package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** A single isolated full-cube hit, vertical or oblique, not ordinary free-flight. */
public final class StockArrowSpatialHitTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos STONE_AT=new BlockPos(8,6,8),SENSOR=new BlockPos(11,6,8);
    private static final UUID PLAYER=new UUID(1,2),ARROW=new UUID(7,1);
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int SENSOR_OFF=sensor("inactive",0);
    private static final long SEED=6123;
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private record Shot(Vec3 start,Vec3 motion,Direction face,Vec3 hit){
        Vec3 landed(){double back=(double).05F;return new Vec3(hit.x()-Math.signum(motion.x())*back,hit.y()-Math.signum(motion.y())*back,hit.z()-Math.signum(motion.z())*back);}
        float yaw(){return ResidentRotation.direction(motion.x(),motion.z());}
        float pitch(){return ResidentRotation.direction(motion.y(),Math.sqrt(motion.x()*motion.x()+motion.z()*motion.z()));}
    }
    private static final List<Shot> SHOTS=List.of(
        new Shot(new Vec3(8.5,4.5,8.5),new Vec3(0,2,0),Direction.DOWN,new Vec3(8.5,6,8.5)),
        new Shot(new Vec3(8.5,8.5,8.5),new Vec3(0,-2,0),Direction.UP,new Vec3(8.5,7,8.5)),
        new Shot(new Vec3(6.5,6,8.8125),new Vec3(2,.5,-.25),Direction.WEST,new Vec3(8,6.375,8.625)),
        new Shot(new Vec3(10.5,7,8.1875),new Vec3(-2,-.5,.25),Direction.EAST,new Vec3(9,6.625,8.375)),
        new Shot(new Vec3(8.8125,6,6.5),new Vec3(-.25,.5,2),Direction.NORTH,new Vec3(8.625,6.375,8)),
        new Shot(new Vec3(8.1875,7,10.5),new Vec3(.25,-.5,-2),Direction.SOUTH,new Vec3(8.375,6.625,9)),
        new Shot(new Vec3(8.1875,4.5,9),new Vec3(.25,2,-.5),Direction.DOWN,new Vec3(8.375,6,8.625)),
        new Shot(new Vec3(8.8125,8.5,8),new Vec3(-.25,-2,.5),Direction.UP,new Vec3(8.625,7,8.375)));
    private static final Shot EDGE=new Shot(new Vec3(6.5,6,8.5),new Vec3(2,.0625,0),Direction.WEST,new Vec3(8,6.046875,8.5));
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag flying(Shot s,boolean aligned){
        var f=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(1,PLAYER,s.start,0,0).children());
        f.remove("inBlockState");f.put("inGround",new ByteTag((byte)0));f.put("Motion",vec(s.motion));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(s.yaw()),new FloatTag(aligned?s.pitch():0F))));return new CompoundTag(f);
    }
    private static CompoundTag embedded(Shot s,int life,int shake){
        var f=new LinkedHashMap<>(flying(s,true).children());f.put("inBlockState",new StringTag("minecraft:stone"));
        f.put("inGround",new ByteTag((byte)1));f.put("Pos",vec(s.landed()));f.put("Motion",vec(ZERO));
        // Arrow.step_acts calls Body.land at the precise hit before the .05F backoff.
        f.put("fall_distance",new DoubleTag(Math.max(0.,s.start.y()-s.hit.y())));
        f.put("life",new ShortTag((short)life));f.put("shake",new ByteTag((byte)shake));return new CompoundTag(f);
    }
    private static final CompoundTag EMPTY=new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)));
    private static final CompoundTag EVENT=new CompoundTag(Map.of("game_event",new StringTag("minecraft:projectile_land"),
        "source",LiveItemEntities.uuidTag(ARROW),"projectile_owner",LiveItemEntities.uuidTag(PLAYER),
        "pos",vec(new Vec3(8.5,6.5,8.5)),"distance",new FloatTag(3)));
    private static CompoundTag candidate(long tick){return new CompoundTag(Map.of("selector",new CompoundTag(Map.of("event",EVENT,"tick",new LongTag(tick))),"event_delay",new IntTag(0)));}
    private static CompoundTag sensorRow(CompoundTag listener,int f){return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
        "x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"listener",listener,"last_vibration_frequency",new IntTag(f)));}
    private static int sensor(String phase,int power){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),
        "properties",new CompoundTag(Map.of("sculk_sensor_phase",new StringTag(phase),"power",new StringTag(""+power),"waterlogged",new StringTag("false"))))));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static byte pack(float a){return (byte)Math.floor(a*256F/360F);}
    private static byte[] sound(Shot s,float pitch){
        var at=s.landed();return ByteBuffer.allocate(31).put((byte)120).put((byte)66).put((byte)6)
                .putInt((int)(8*at.x())).putInt((int)(8*at.y())).putInt((int)(8*at.z())).putFloat(1F).putFloat(pitch).putLong(SEED).array();
    }
    private static void run(Shot s,String mode)throws Exception{
        boolean sensor=mode.equals("sensor"),accept=mode.equals("good")||sensor;
        var dir=Files.createTempDirectory("stock-arrow-spatial");var age=new AtomicLong();var disk=new Columns(dir.resolve("region"),sensor,mode.equals("second"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));var original=flying(s,!mode.equals("rotation"));store.initializeIfAbsent(COL,List.of(original),0,()->{});
        var pitches=new ArrayList<Float>();
        try{
            for(int pass=0;pass<(accept?2:1);pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];var vref=new LiveSavedVibrations[1];var particles=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                        public void blockEntities(Set<BlockPos.ChunkPos> cols)throws IOException{vref[0].tick(cols);}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{wref[0].saveTicks(p,q,time,TICKS);}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("sound");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){eq(p,SENSOR);}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);vref[0]=v;v.feedback((from,to,count)->{eq(to,SENSOR);particles.add(count);return true;});
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,32,world,false,true);physics.blockImpacts(blocks);
                    if(sensor)physics.ordinaryArrowLand(v::prepareArrowLand,v::commitArrowLand);
                    var pubs=new LiveBlockPublications();physics.ordinaryArrowSound((at,pitch)->{eq(at,s.landed());pitches.add(pitch);pubs.ordinaryArrowSound("minecraft:overworld",at,pitch,SEED);});
                    var owner=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    var seeds=new RegionCounters.Seeds(517L,19);var ref=new RegionCounters.Seeds(517L,19);
                    owner.bindBodySeeds(seeds,age::get);for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(!(mode.equals("unlisted")&&x==1&&z==1))owner.activate(new ChunkPos(x,z));
                    owner.arrowFlightPlayers(mode.equals("online")?Set.of(PLAYER):Set.of());
                    var gates=new AtomicInteger();owner.projectileImpact(hit->{eq(hit.projectileUuid(),ARROW);eq(hit.block(),STONE_AT);eq(hit.entity(),null);gates.incrementAndGet();return !mode.equals("veto");});
                    if(pass==1){
                        eq(owner.embeddedArrowViews().getFirst().position(),s.landed());
                        var views=owner.embeddedArrowPresentations(s.start,64,p->true,p->true);eq(views.size(),1);
                        eq(views.getFirst().pitch(),pack(s.pitch()));eq(views.getFirst().yaw(),pack(s.yaw()));
                        age.set(2);sim.tickAt(true,2,0);owner.tick(List.of(COL),2,2);
                        eq(owner.embeddedArrowViews().getFirst().life(),1);owner.flush(2,()->{});
                        eq(store.read(COL).entities(),List.of(embedded(s,1,6)));
                        if(sensor){
                            age.set(3);sim.tickAt(true,3,0);age.set(4);sim.tickAt(true,4,0);
                            eq(world.state(SENSOR).orElseThrow(),sensor("active",10));eq(world.blockEntity(SENSOR),Optional.of(sensorRow(EMPTY,2)));
                            eq(particles,List.of(3,3));
                            age.set(34);sim.tickAt(true,34,0);eq(world.state(SENSOR).orElseThrow(),sensor("cooldown",0));
                            age.set(44);sim.tickAt(true,44,0);eq(world.state(SENSOR).orElseThrow(),SENSOR_OFF);
                        }
                        eq(pubs.drain(),List.of());eq(pitches.size(),1);continue;
                    }
                    if(accept){
                        var hit=physics.firstArrowBlockHit(s.start,s.motion,false);check(hit!=null,"real spatial hit "+s);eq(hit.face(),s.face);eq(hit.point(),s.hit);
                        var before=owner.embeddedArrowViews().getFirst();var r=new WorldgenRandom.Legacy(ref.take(before.entity(),0));r.nextLong();r.nextLong();
                        eq(owner.bodyRandomState(ARROW).orElseThrow(),r.snapshot());float pitch=1.2F/(r.nextFloat()*.2F+.9F);
                        age.set(1);sim.tickAt(true,1,0);owner.tick(List.of(COL),1,2);
                        eq(gates.get(),1);eq(owner.bodyRandomState(ARROW).orElseThrow(),r.snapshot());
                        eq(owner.embeddedArrowViews().getFirst().position(),s.landed());eq(owner.embeddedArrowViews().getFirst().shake(),7);
                        eq(owner.embeddedArrowViews().getFirst().life(),0);
                        if(sensor){check(owner.pendingArrowLand(),"actual spatial source receipt pending");eq(pitches,List.of());
                            eq(world.blockEntity(SENSOR),Optional.of(sensorRow(EMPTY,5)));}
                        owner.flush(1,()->{});eq(pitches,List.of(pitch));eq(store.read(COL).entities(),List.of(embedded(s,0,7)));
                        var packets=pubs.drain();eq(packets.size(),1);check(Arrays.equals(packets.getFirst().body(),sound(s,pitch)),"exact hit sound");
                        if(sensor)eq(world.blockEntity(SENSOR),Optional.of(sensorRow(candidate(1),5)));
                    }else{
                        age.set(1);sim.tickAt(true,1,0);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                        eq(store.read(COL).entities(),List.of(original));eq(pitches,List.of());eq(pubs.drain(),List.of());
                        eq(gates.get(),mode.equals("veto")?1:0);
                    }
                }
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String[] args)throws Exception{
        // Independently evaluated native math/mth.calx octant/atan2 and
        // Arrow.tick_start's RAD_TO_DEG rounding for these exact vectors.
        int[][] rotations={{0,0x42b3ffff},{0,0xc2b3ffff},{0x42c2400b,0x415ee9fe},{0xc2a5bff3,0xc15ee9fe},
                {0xc0e400c0,0x415ee9fe},{0x432cdff9,0xc15ee9fe},{0x43196f5a,0x4294c489},{0xc1d4852e,0xc294c489}};
        for(int i=0;i<SHOTS.size();i++){eq(Float.floatToRawIntBits(SHOTS.get(i).yaw()),rotations[i][0]);eq(Float.floatToRawIntBits(SHOTS.get(i).pitch()),rotations[i][1]);}
        for(var shot:SHOTS)run(shot,"good");run(SHOTS.get(2),"sensor");
        run(EDGE,"edge");for(String mode:List.of("rotation","online","unlisted","second","veto"))run(SHOTS.get(2),mode);
        System.out.println("ordinary spatial arrow: 2 vertical and 6 three-axis interior stone contacts, 9 byte-exact hit sounds/RNG snapshots and cold lifetimes/tracker rotations, real oblique PROJECTILE_LAND source→frequency2/power10 sensor travel3/30/10, 6 scoped refusals");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Path dir;final boolean sensor,second;
        Columns(Path dir,boolean sensor,boolean second)throws IOException{this.dir=Files.createDirectories(dir);this.sensor=sensor;this.second=second;}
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
                    if(p.equals(COL)&&y==0){palette.set(8,6,8,STONE);if(second)palette.set(8,6,9,STONE);if(sensor)palette.set(11,6,8,SENSOR_OFF);}
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(sensor&&p.equals(COL))f.put("block_entities",new ListTag(10,List.of(sensorRow(EMPTY,5))));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var d=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(d.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            check(permit.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical compare");write(after);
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
