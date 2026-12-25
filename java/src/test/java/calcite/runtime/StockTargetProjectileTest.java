package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class StockTargetProjectileTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos W=new BlockPos(4,4,4),E=new BlockPos(11,4,4),
            N=new BlockPos(4,4,11),S=new BlockPos(11,4,11),D=new BlockPos(4,12,4),U=new BlockPos(11,12,11),
            PRIOR=new BlockPos(11,12,4),SAME=new BlockPos(4,12,11),VETO=new BlockPos(11,12,7),STONE=new BlockPos(2,4,8);
    private static int target(int power){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:target"),
                "properties",new CompoundTag(Map.of("power",new StringTag(Integer.toString(power)))))));
    }
    private static final int KIND=target(0),ROCK=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final List<BlockPos> FIRST=List.of(W,E,N,S,D,U);
    private static final Map<BlockPos,Integer> POWER=Map.of(W,15,E,12,N,4,S,1,D,8,U,12,PRIOR,3,SAME,15,VETO,0);
    private static final Map<BlockPos,Integer> INITIAL=Map.of(W,KIND,E,KIND,N,KIND,S,KIND,D,KIND,U,KIND,PRIOR,target(3),SAME,target(15),VETO,KIND,STONE,ROCK);
    private static final Stack SNOW=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private record Shot(BlockPos block,Vec3 p,Vec3 v){}
    private static final List<Shot> SHOTS=List.of(
            new Shot(W,new Vec3(2.5,4.5,4.5),new Vec3(3,0,0)),
            new Shot(W,new Vec3(2.5,4.5,4.9),new Vec3(3,0,0)),
            new Shot(E,new Vec3(13.5,4.625,4.5),new Vec3(-3,0,0)),
            new Shot(N,new Vec3(4.875,4.5,9.5),new Vec3(0,0,3)),
            new Shot(S,new Vec3(11.02,4.5,13.5),new Vec3(0,0,-3)),
            new Shot(D,new Vec3(4.25,10.5,4.5),new Vec3(0,3,0)),
            new Shot(U,new Vec3(11.5,14.5,11.375),new Vec3(0,-3,0)),
            new Shot(PRIOR,new Vec3(13.5,12.5,4.5),new Vec3(-3,0,0)),
            new Shot(SAME,new Vec3(2.5,12.5,11.5),new Vec3(3,0,0)),
            new Shot(VETO,new Vec3(13.5,12.5,7.5),new Vec3(-3,0,0)),
            new Shot(STONE,new Vec3(.5,4.5,8.5),new Vec3(3,0,0)));
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag saved(int id,Shot s)throws IOException {
        return new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"UUID",LiveItemEntities.uuidTag(new UUID(1,id)),
                "NoGravity",new ByteTag((byte)1),"Item",StockItemData.toSavedPlay(SNOW),"Pos",vec(s.p),"Motion",vec(s.v)));
    }
    private static void sourceTable(){
        int n=0;
        for(var face:Direction.values())for(int a=0;a<=16;a++)for(int b=0;b<=16;b++)for(int sign:new int[]{1,-1}){
            double x=-3+.5+sign*a/32.,y=5+.5-sign*b/32.;
            Vec3 hit=switch(face){case UP,DOWN->new Vec3(x,17,y);case EAST,WEST->new Vec3(17,x,y);case NORTH,SOUTH->new Vec3(x,y,17);};
            int expected=Math.max(1,(15*(16-Math.max(a,b))+15)/16);
            check(LiveBlockUpdates.targetStrength(face,hit)==expected,"native integer-exact face strength");n++;
        }
        check(n==3468,"all faces");
    }
    public static void main(String[] args)throws Exception {
        sourceTable();var dir=Files.createTempDirectory("target-projectile-live");var disk=new Columns(dir.resolve("terrain"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<SHOTS.size();i++)rows.add(saved(i+1,SHOTS.get(i)));
        store.initializeIfAbsent(CENTER,rows,0,()->{});
        var age=new AtomicLong();var edits=new ArrayList<BlockPos>();var hits=new ArrayList<BlockPos>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var p=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new BlockPos(p.x(),p.y(),p.z()));check(wref[0].updateFlags()==3,"native flags");
                        bref[0].changed(e,3);
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new Random(0),1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking column");
                    if(pass==0){
                        var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),BOUNDS.minY(),BOUNDS.maxY(),world,false,true);
                        physics.blockImpacts(blocks);
                        var items=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                        items.activate(CENTER);
                        items.projectileImpact(hit->{check(hit.entity()==null,"block hit");hits.add(hit.block());return !VETO.equals(hit.block());});
                        age.set(1);sim.tickAt(true,age.get(),0);items.tick(List.of(CENTER),age.get(),2);
                        check(hits.equals(SHOTS.stream().map(Shot::block).toList()),"real ray ordering "+hits);
                        for(var e:POWER.entrySet())check(world.state(e.getKey()).orElseThrow()==target(e.getValue()),"native hit power "+e);
                        check(world.state(STONE).orElseThrow()==ROCK,"non-target unchanged");check(edits.equals(FIRST),"only six fresh strength edits "+edits);
                        check(items.snowballViews().size()==1,"only veto survives");
                        items.flush(1,()->{});check(store.read(CENTER).entities().size()==1,"veto persisted");
                    }else{
                        age.set(5);sim.tickAt(true,age.get(),0);
                        check(world.state(PRIOR).orElseThrow()==KIND&&edits.size()==7,"prior pulse timing");
                        age.set(8);sim.tickAt(true,age.get(),0);check(edits.size()==7,"fresh pulses still live");
                        age.set(9);sim.tickAt(true,age.get(),0);
                        for(var p:POWER.keySet())check(world.state(p).orElseThrow()==KIND,"native release "+p);
                        var order=new ArrayList<>(FIRST);order.add(PRIOR);order.addAll(FIRST);order.add(SAME);
                        check(edits.equals(order),"cold releases in original order "+edits);
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                var expected=new ArrayList<Saved>();
                if(pass==0){expected.add(new Saved(KIND,PRIOR,4,0));for(var p:FIRST)expected.add(new Saved(KIND,p,8,0));expected.add(new Saved(KIND,SAME,8,0));}
                check(saved.blocks().equals(expected)&&saved.fluids().isEmpty(),"physical saved queue "+saved);
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock target: 3468 exact face strengths, 11 actual block ray hits, repeated/veto/queued/same-power guards, 8-tick persisted pulses and ordered release");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir)throws IOException{this.dir=dir;Files.createDirectories(dir);}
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
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(new Saved(KIND,PRIOR,5,0)),List.of())).children());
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
