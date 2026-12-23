package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayParticlePackets;
import calcite.wire.PlaySoundPackets;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.random.RandomGenerator;

public final class LiveEyeblossomsTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final int OPEN=state("open_eyeblossom"),CLOSED=state("closed_eyeblossom"),
            POTTED_OPEN=state("potted_open_eyeblossom"),POTTED_CLOSED=state("potted_closed_eyeblossom");
    private static final BlockPos SOURCE=new BlockPos(15,15,15),
            A=new BlockPos(13,14,14),B=new BlockPos(14,16,14),E=new BlockPos(15,14,16),
            C=new BlockPos(16,14,15),D=new BlockPos(17,16,14),F=new BlockPos(16,16,16);
    private static final List<BlockPos> ORDER=List.of(A,B,E,C,D,F);
    private record Draw(int bound,int value){}
    private static final class Draws implements RandomGenerator {
        final ArrayDeque<Draw> ints=new ArrayDeque<>();
        final ArrayDeque<Double> doubles=new ArrayDeque<>();
        Draws(List<Draw> draws,Double... values){ints.addAll(draws);doubles.addAll(List.of(values));}
        public long nextLong(){throw new AssertionError("unexpected random draw");}
        public int nextInt(int bound){var d=ints.removeFirst();check(bound==d.bound,"native bound "+bound+" vs "+d.bound);return d.value;}
        public double nextDouble(){return doubles.removeFirst();}
        void done(){check(ints.isEmpty()&&doubles.isEmpty(),"unconsumed native draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld w,BlockPos p,int state)throws IOException{
        if(w.state(p).orElseThrow()!=state)check(w.replace(p,state,3).isPresent(),"place "+p);
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){check(w.state(p).orElseThrow()==s,"state "+p);}
    private static void packet(LiveBlockPublications pubs,BlockPos p,boolean open,boolean longer)throws IOException{
        var effects=pubs.drain().stream().filter(e->e.effect()!=null).toList();
        check(effects.size()==2,"exact trail and sound, got "+effects.size());
        var trace=PlayParticlePackets.decode(effects.get(0).body());
        check(trace.particle().type()==PlayParticlePackets.Type.TRAIL&&trace.particle().options().equals(
                new PlayParticlePackets.Trail(p.x()+.5+.1875,p.y()+.5+.75,p.z()+.5-.1875,
                        open?16545810:6250335,15)),"native trail parameters "+trace);
        check(!trace.overrideLimiter()&&!trace.alwaysShow()&&trace.count()==1
                &&trace.xDist()==0&&trace.yDist()==0&&trace.zDist()==0&&trace.xMaxSpeed()==0&&trace.yMaxSpeed()==0&&trace.zMaxSpeed()==0
                &&trace.randomization()==PlayParticlePackets.Randomization.DEFAULT,"native trail envelope");
        var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(effects.get(1).body());
        check(sound.holder().equals(new PlaySoundPackets.Direct("minecraft:block.eyeblossom."+(open?"open":"close")+(longer?"_long":""),Optional.empty()))
                &&sound.volume()==1&&sound.pitch()==1,"native sound "+sound);
    }
    public static void main(String[] args)throws Exception{
        for(long t:new long[]{-600,12600,23400,36600})
            check(LiveEyeblossoms.stockIntent(DIM,t,true)==1,"clock opens "+t);
        for(long t:new long[]{-599,0,12599,23401,24000})
            check(LiveEyeblossoms.stockIntent(DIM,t,true)==-1,"clock closes "+t);
        check(LiveEyeblossoms.stockIntent("minecraft:overworld_caves",12600,true)==1
                &&LiveEyeblossoms.stockIntent("minecraft:the_nether",12600,true)==0
                &&LiveEyeblossoms.stockIntent("minecraft:the_end",12600,true)==0
                &&LiveEyeblossoms.stockIntent(DIM,12600,false)==0,"stock-only realm clock");

        var dir=Files.createTempDirectory("eyeblossom-live");var disk=new Columns(dir);
        var clock=new AtomicLong(12599);var age=new AtomicLong(100);var pubs=new LiveBlockPublications();
        var blocksRef=new LiveBlockUpdates[1];var worldRef=new LivePlayWorld[1];
        var scheduledDraws=new Draws(List.of(),.25,.75,0.0,.25);
        var expectedDelays=new HashMap<BlockPos,Integer>();
        try {
          try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("unexpected generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
            new TicketedStockSimulation.Hooks(){
                public void block(calcite.game.ScheduledBlockTicks.Owned t){blocksRef[0].tick(t.tick().kind(),t.tick().position());}
                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("no fluid");}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time)throws IOException{worldRef[0].saveTicks(at,q,time,TICKS);}
            },age::get)){
            var tickets=List.of(new TicketSavedData.Restored(new ChunkPos(0,0),new Ticket(Type.FORCED,31)),
                    new TicketSavedData.Restored(new ChunkPos(1,0),new Ticket(Type.FORCED,31)),
                    new TicketSavedData.Restored(new ChunkPos(0,1),new Ticket(Type.FORCED,31)),
                    new TicketSavedData.Restored(new ChunkPos(1,1),new Ticket(Type.FORCED,31)));
            level.restoreTickets(tickets);
            for(var pos:level.fullDemand())TicketedStockReadinessTest.install(level,pos);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var world=new LivePlayWorld(level,false,e->{
                check(worldRef[0].updateFlags()==3,"native blossom flags");
                pubs.sink(DIM).accept(e);blocksRef[0].changed(e,worldRef[0].updateFlags());
            });worldRef[0]=world;world.bind(sim);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){throw new AssertionError("not a level event");}
                public void sound(BlockPos p,String id){throw new AssertionError("unexpected sound overload");}
                public void sound(BlockPos p,String id,float vol,float pitch){pubs.sound(DIM,p,id,vol,pitch,123L);}
                public void blockChanged(BlockPos p){throw new AssertionError("not a game event placeholder");}
            },scheduledDraws,1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);blocksRef[0]=blocks;
            var eyeblossoms=new LiveEyeblossoms(level,world,fluids,blocks::blockKind);
            eyeblossoms.clock(()->LiveEyeblossoms.stockIntent(DIM,clock.get(),true));
            eyeblossoms.feedback(p->pubs.particles(DIM,p));
            blocks.eyeblossoms(eyeblossoms);
            var random=new LiveRandomBlockTicks(level,world,fluids,false);random.eyeblossoms(eyeblossoms);
            sim.bindRandomTicks(()->0,new Random(42));
            sim.tickAt(false,age.get(),0);
            check(level.blocksTicking(new ChunkPos(0,0))&&level.blocksTicking(new ChunkPos(1,0)),"real scheduled owners");
            put(world,SOURCE,CLOSED);for(var p:ORDER)put(world,p,CLOSED);
            put(world,SOURCE.offset(1,0,1),OPEN);put(world,SOURCE.offset(-1,0,1),POTTED_CLOSED);
            pubs.drain();
            var idle=new Draws(List.of());random.tick(SOURCE,idle);idle.done();expected(world,SOURCE,CLOSED);
            check(pubs.drain().isEmpty(),"clock no-change draws/effects");
            clock.set(12600);
            world.scheduleBlock(CLOSED,A,40,0);
            check(world.hasBlockTick(CLOSED,A),"already-scheduled flower");
            var draws=new ArrayList<Draw>();
            int n=0;
            for(var p:ORDER){
                int dx=p.x()-SOURCE.x(),dy=p.y()-SOURCE.y(),dz=p.z()-SOURCE.z();
                double dist=Math.sqrt(dx*dx+dy*dy+dz*dz);
                int low=(int)Math.floor(dist*5),high=(int)Math.floor(dist*10);
                draws.add(new Draw(high-low+1,n));expectedDelays.put(p,p.equals(A)?40:low+n);n++;
            }
            var turn=new Draws(draws,.25,.75,0.0,.25);random.tick(SOURCE,turn);turn.done();expected(world,SOURCE,OPEN);
            packet(pubs,SOURCE,true,true);
            for(var p:ORDER){
                expected(world,p,CLOSED);check(world.hasBlockTick(CLOSED,p),"queued old flower "+p);
            }
            check(!world.hasBlockTick(POTTED_CLOSED,SOURCE.offset(-1,0,1)),"potted not queued");
            var potted=new BlockPos(5,15,5);var untouched=potted.offset(1,0,0);
            put(world,potted,POTTED_CLOSED);put(world,untouched,CLOSED);pubs.drain();
            var pot=new Draws(List.of(),.25,.75,0.0,.25);random.tick(potted,pot);pot.done();
            expected(world,potted,POTTED_OPEN);expected(world,untouched,CLOSED);
            check(!world.hasBlockTick(CLOSED,untouched),"potted has no propagation");packet(pubs,potted,true,true);
            clock.set(23401);
            var shut=new Draws(List.of(),.25,.75,0.0,.25);random.tick(potted,shut);shut.done();
            expected(world,potted,POTTED_CLOSED);packet(pubs,potted,false,true);
            clock.set(23400);
            var shortAt=new BlockPos(-8,15,-8);put(world,shortAt,CLOSED);pubs.drain();
            world.scheduleBlock(CLOSED,shortAt,1,0);
            check(world.hasBlockTick(CLOSED,shortAt),"scheduled isolated flower");
            age.incrementAndGet();sim.tickAt(true,age.get(),0);
            scheduledDraws.done();expected(world,shortAt,OPEN);packet(pubs,shortAt,true,false);
            for(var p:ORDER){expected(world,p,CLOSED);check(world.hasBlockTick(CLOSED,p),"older neighbor not due");}
          }
            var found=new HashMap<BlockPos,Integer>();
            for(int cx=0;cx<=1;cx++)for(int cz=0;cz<=1;cz++){
                var doc=disk.read(new ChunkPos(cx,cz)).orElseThrow();
                for(var row:TICKS.read(doc.position(),doc.tag()).blocks())if(row.kind()==CLOSED){
                    check(row.priority()==0,"native priority");found.put(row.position(),row.delay());
                }
            }
            var expected=new HashMap<BlockPos,Integer>();expectedDelays.forEach((p,delay)->expected.put(p,delay-1));
            check(found.equals(expected),"physical saved native delay receipts "+found+" expected "+expected);
            for(var p:ORDER)check(disk.state(p)==CLOSED,"queued blossom persisted old state");
            check(disk.state(SOURCE)==OPEN&&disk.state(new BlockPos(5,15,5))==POTTED_CLOSED
                    &&disk.state(new BlockPos(-8,15,-8))==OPEN,"physical transformed blossoms");
        }finally{
            try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
        System.out.println("live stock eyeblossom: clock boundaries, exact trail/sounds/draw order across X/Z/Y sections and dedup, potted no propagation, real scheduled short sound and physical tick queues");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        int state(BlockPos p)throws IOException{
            var doc=read(new ChunkPos(p.x()>>4,p.z()>>4)).orElseThrow();
            return doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates())
                    .orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++)doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),
                        new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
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
