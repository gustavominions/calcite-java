package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/** Deliver the guest's veto on a scheduled, powered piston using the actual stock level. */
final class ChicoryPistonWorldFixture {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final BlockPos BASE=new BlockPos(3,64,3),HEAD=BASE.offset(1,0,0),DEST=HEAD.offset(1,0,0);
    private static int state(String s){return R.blockStates().decode(new StringTag("minecraft:"+s));}
    private static final int PISTON=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
            "properties",new CompoundTag(Map.of("facing",new StringTag("east"),"extended",new StringTag("false"))))));
    private static void check(boolean ok){if(!ok)throw new AssertionError("stock piston callback");}
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public String name(int k){return R.blockName(k);}
        public int id(String name){return R.blockType(R.blockStates().decode(new StringTag(name)));}
    };
    static void run(Predicate<LivePlayWorld.PistonPlan> plugin,java.util.function.Consumer<LivePlayWorld.PistonReceipt> observer)throws Exception{
        var storage=new StockColumns();
        try(var level=new TicketedStockLevel(2,1,storage,at->{throw new AssertionError("generation");},new Immediate(),false,
                new SavedChunkTicks(NAMES,NAMES),()->0L,new SavedChunkFeed.Dimension(0,16,false));
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(calcite.game.ScheduledBlockTicks.Owned t){}public void fluid(calcite.game.ScheduledBlockTicks.Owned t){}
                            public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long tick){}
                        })){
            var p=new Vec3(3.5,64,2.5);var zero=new Vec3(0,0,0);
            var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                    AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
            level.enter(1,new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false),
                    new AuthoritativeMovement.Angles(0,0),profile,p,p,zero,0,0,0,false,0,true,false));
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var pos=new ChunkPos(x,z);check(level.startWork(pos,true));level.startWork(pos,false);check(level.available(pos));
            }
            var world=new LivePlayWorld(level,false,ignored->{});world.bind(simulation);
            var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos pos,int limit){}public void event(BlockPos pos,int id,int data){}
                public void sound(BlockPos pos,String id){}public void blockChanged(BlockPos pos){}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,name->R.blockType(R.blockStates().decode(new StringTag(name))),fluids,32);
            var calls=new AtomicInteger();
            Runnable detach=world.onPistonMove(plan->{
                check(plan.base().equals(BASE)&&plan.extending()&&plan.moved().equals(List.of(HEAD))&&
                        plan.destroyed().isEmpty()&&plan.affected().equals(List.of(BASE,HEAD,DEST)));
                calls.incrementAndGet();return plugin.test(plan);
            });
            var delivered=new AtomicInteger();
            Runnable observe=world.onPistonCommitted(receipt->{
                int call=delivered.incrementAndGet();
                check(receipt.base().equals(BASE));
                if(call==1){
                    check(receipt.extending()&&receipt.moved().equals(List.of(HEAD))&&receipt.destinations().equals(List.of(DEST))
                            &&receipt.states().equals(List.of(state("stone")))&&receipt.destroyed().isEmpty());
                    check(world.state(BASE).orElseThrow()!=PISTON&&world.blockEntity(DEST).isPresent());
                }else{
                    check(call==2&&!receipt.extending()&&receipt.moved().isEmpty()&&receipt.destinations().isEmpty()
                            &&receipt.states().isEmpty()&&receipt.destroyed().isEmpty());
                    check(world.blockEntity(BASE).isPresent());
                }
                observer.accept(receipt);
            });
            int before=storage.saves;
            blocks.tick(R.blockType(PISTON),BASE);
            check(calls.get()==1&&world.state(BASE).orElseThrow()==PISTON&&world.state(HEAD).orElseThrow()==state("stone")
                    &&world.state(DEST).orElseThrow()==state("air")&&before==storage.saves&&delivered.get()==0);
            detach.run();
            blocks.tick(R.blockType(PISTON),BASE);
            check(calls.get()==1&&world.state(BASE).orElseThrow()!=PISTON&&world.blockEntity(DEST).isPresent()&&storage.saves>before&&delivered.get()==1);
            // Finish the previous moving blocks and retract without pulling. No planned head/base
            // is reported as a relocated block by the committed event.
            for(int i=0;i<3;i++){
                blocks.tick(R.blockType(world.state(HEAD).orElseThrow()),HEAD);
                blocks.tick(R.blockType(world.state(DEST).orElseThrow()),DEST);
            }
            world.replace(BASE.offset(-1,0,0),state("air"),2);
            blocks.tick(R.blockType(world.state(BASE).orElseThrow()),BASE);
            check(delivered.get()==2);
            observe.run();check(!world.observesPistons());
        }
    }
    private static final class StockColumns implements TicketedStockChunks.Storage {
        final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();int saves;
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var c=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(pos,0);
            var root=new LinkedHashMap<>(doc.tag().children());root.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(root));
            if(pos.equals(new ChunkPos(0,0))){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(var entry:Map.of(BASE,PISTON,HEAD,state("stone"),BASE.offset(-1,0,0),state("redstone_block")).entrySet()){
                    var p=entry.getKey();c.setBlock(p.x(),p.y(),p.z(),entry.getValue());palette.set(p.x(),p.y()&15,p.z(),entry.getValue());
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
            }
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,c,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                    new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated generated,AtomicBoolean permit){throw new AssertionError("generation");}
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(pos,before,after));saves++;
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
