package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayerBlockUse.*;
import calcite.game.PlayerInventory;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlaySoundPackets;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LiveBucketStatisticsTest {
    private static final VanillaWorldRegistries REGISTRY=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=state("stone"), WATER=state("water"), LAVA=state("lava");
    private static final BlockPos SOURCE=new BlockPos(3,64,3), BASE=new BlockPos(4,64,3),
            CREATIVE=new BlockPos(3,64,4), HOT=new BlockPos(4,64,4);
    private static final ChunkPos CENTER=new ChunkPos(0,0), LATE=new ChunkPos(1,1);
    private static final String USED="minecraft:used";
    private static final SavedChunkTicks.Names UNUSED=new SavedChunkTicks.Names(){
        public String name(int kind){throw new AssertionError("no saved ticks");}
        public int id(String name){throw new AssertionError("no saved ticks");}
    };

    public static void main(String[] args)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var ledger=new PlayerStatistics(true);
        inventory.bindStatistics(ledger);
        var storage=new Columns();
        var sounds=new ArrayList<byte[]>();
        try(var level=new TicketedStockLevel(2,1,storage,at->{throw new AssertionError("no generation");},
                    new Immediate(),false,new SavedChunkTicks(UNUSED,UNUSED),()->0L,new SavedChunkFeed.Dimension(0,16,false));
                var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long tick){}
                    })){
            level.enter(1,motion());
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);
                if(!LATE.equals(at))load(level,at);
            }
            var world=new LivePlayWorld(level,false,ignored->{});
            world.bind(simulation);
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new java.util.Random(1),1,2,true,false,false);
            var blocks=new LiveBlockUpdates(world,name->REGISTRY.blockType(REGISTRY.blockStates().decode(new StringTag(name))),fluids,32);
            var ordinary=new LiveBucketUse(world,blocks,inventory,false);
            var ultrawarm=new LiveBucketUse(world,blocks,inventory,true);

            var empty=stack("bucket",1);
            var water=stack("water_bucket",1);
            var lava=stack("lava_bucket",1);
            inventory.inventory().setMenuSlot(36,empty);
            var pickup=click(SOURCE,WATER,empty,false);
            var unloaded=click(new BlockPos(19,64,19),WATER,empty,false);
            require(!ordinary.use(unloaded,false,0,256,p->true,true,sounds::add),"unloaded target");
            load(level,LATE);
            require(!ordinary.use(pickup,false,0,256,p->false,true,sounds::add),"target denied");
            for(int i=0;i<PlayerInventory.SLOTS;i++)inventory.inventory().setSlot(i,0,stack("stone",64));
            var stacked=stack("bucket",2);
            inventory.inventory().setMenuSlot(36,stacked);
            require(!ordinary.use(click(SOURCE,WATER,stacked,false),false,0,256,p->true,true,sounds::add),
                    "filled bucket cannot be handed over");
            require(!ordinary.use(pickup,false,0,256,p->true,true,sounds::add),"stale held snapshot");
            require(stacked.equals(inventory.held())&&world.state(SOURCE).orElseThrow()==WATER
                    &&ledger.takeDirty().isEmpty()&&ledger.takeScored().isEmpty()&&sounds.isEmpty(),"all refused actions untouched");

            inventory.inventory().setMenuSlot(36,empty);
            require(ordinary.use(pickup,false,0,256,p->true,true,sounds::add),"water source pickup");
            require(world.state(SOURCE).orElseThrow()==0&&water.equals(inventory.held()),"water removed and original bucket filled");
            award(ledger,"bucket",1);
            require(!ordinary.use(pickup,false,0,256,p->true,true,sounds::add),"repeated old click");
            inventory.inventory().setMenuSlot(36,empty);
            require(!ordinary.use(click(SOURCE,0,empty,false),false,0,256,p->true,true,sounds::add),"dry target");
            require(ledger.takeDirty().isEmpty()&&ledger.takeScored().isEmpty(),"old or dry click counts zero");

            inventory.inventory().setMenuSlot(36,lava);
            require(ordinary.use(click(BASE,STONE,lava,false),false,0,256,p->true,true,sounds::add),"ordinary lava pour");
            require(world.state(Face.UP.neighbor(BASE)).orElseThrow()==LAVA&&empty.equals(inventory.held()),"lava placed and bucket emptied");
            award(ledger,"lava_bucket",1);

            inventory.inventory().setMenuSlot(36,water);
            require(ordinary.use(click(CREATIVE,STONE,water,true),true,0,256,p->true,true,sounds::add),"creative water pour");
            require(world.state(Face.UP.neighbor(CREATIVE)).orElseThrow()==WATER&&water.equals(inventory.held()),
                    "creative retains the stack while placing its fluid");
            award(ledger,"water_bucket",1);

            require(ultrawarm.use(click(HOT,STONE,water,false),false,0,256,p->true,true,sounds::add),"ultrawarm water use");
            require(world.state(Face.UP.neighbor(HOT)).orElseThrow()==0&&empty.equals(inventory.held()),
                    "evaporation spends the bucket without placing a fluid");
            award(ledger,"water_bucket",2);
            var names=List.of("minecraft:item.bucket.fill","minecraft:item.bucket.empty_lava",
                    "minecraft:item.bucket.empty","minecraft:block.fire.extinguish");
            require(sounds.size()==names.size(),"one sound per success and no refused sounds");
            for(int i=0;i<sounds.size();i++){
                require(PlaySoundPackets.decode(sounds.get(i)) instanceof PlaySoundPackets.At sound
                        &&sound.holder().equals(new PlaySoundPackets.Direct(names.get(i),Optional.empty())),"bucket sound "+i);
            }
            placement(world,blocks,shapes,inventory,ledger);
        }
        System.out.println("Live block use statistics: bucket commits and block placement award only the original item.");
    }

    private static void placement(LivePlayWorld world,LiveBlockUpdates blocks,MovementShapeCatalog shapes,
            StockPlayInventoryOwner inventory,PlayerStatistics ledger)throws Exception{
        var bricks=stack("bricks",2);
        var mode=new Mode[]{Mode.SURVIVAL};
        var input=new LiveBlockUseIngress(world,blocks,inventory,()->motion(mode[0]),()->false,0,256,
                p->true,p->false,box->true,hand->{},null,false,shapes,new UUID(0,1));
        var veto=Face.NORTH.neighbor(BASE);
        var stale=Face.SOUTH.neighbor(HOT);
        var substituted=Face.EAST.neighbor(BASE);
        int cobble=state("cobblestone");
        input.withPlacement((pos,against,id)->{
            if(pos.equals(stale))inventory.inventory().setMenuSlot(36,stack("paper",1));
            return new PreparedCohortService.PlacementDecision(pos.equals(substituted)?cobble:id,pos.equals(veto));
        });
        inventory.inventory().setMenuSlot(36,bricks);
        place(input,BASE,Face.NORTH,1);
        require(world.state(veto).orElseThrow()==0&&bricks.equals(inventory.held())
                &&ledger.takeDirty().isEmpty(),"placement veto counts zero");

        place(input,HOT,Face.SOUTH,2);
        require(world.state(stale).orElseThrow()==0&&inventory.held().equals(stack("paper",1))
                &&ledger.takeDirty().isEmpty()&&ledger.takeScored().isEmpty(),"stale held stock counts zero");

        inventory.inventory().setMenuSlot(36,bricks);
        place(input,BASE,Face.EAST,3);
        require(world.state(substituted).orElseThrow()==cobble&&inventory.held().equals(stack("bricks",1)),
                "actual approved substitution and one original item used");
        award(ledger,"bricks",1);
        require(ledger.value(USED,"minecraft:cobblestone")==0,"do not count the substituted block");
        place(input,BASE,Face.EAST,4);
        require(world.state(substituted).orElseThrow()==cobble&&inventory.held().equals(stack("bricks",1))
                &&ledger.takeDirty().isEmpty()&&ledger.takeScored().isEmpty(),"occupied target does not count again");

        mode[0]=Mode.CREATIVE;
        place(input,HOT,Face.EAST,5);
        require(world.state(Face.EAST.neighbor(HOT)).orElseThrow()==state("bricks")&&inventory.held().equals(stack("bricks",1)),
                "creative place commits without consuming the stack");
        award(ledger,"bricks",2);
    }

    private static void place(LiveBlockUseIngress input,BlockPos pos,Face face,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,pos.pack(),face.ordinal(),
                face==Face.EAST?1f:.5f,.5f,face==Face.NORTH?0f:face==Face.SOUTH?1f:.5f,
                false,false,sequence)),ignored->{},CENTER::equals);
    }

    private static void award(PlayerStatistics ledger,String item,int total){
        String id="minecraft:"+item;
        require(ledger.takeDirty().equals(List.of(new PlayerStatistics.Count(USED,id,total))),"one original "+item+" statistic");
        require(ledger.takeScored().equals(List.of(new PlayerStatistics.ScoreChange(
                StatisticRegistry.name(USED,id),Optional.of(1)))),"one score increment for "+item);
    }
    private static int state(String name){return REGISTRY.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack stack(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Interaction<Stack> click(BlockPos pos,int state,Stack held,boolean creative){
        var player=new View(0,true,motion().position(),PlayerPose.STANDING,1,4.5,
                creative?Mode.CREATIVE:Mode.SURVIVAL,false,false,false);
        var hit=new Hit(0,pos,Hand.MAIN,Face.UP,new Vec3(pos.x()+.5,pos.y()+1,pos.z()+.5),false);
        return new Interaction<>(hit,player,state,held,null,false);
    }
    private static AuthoritativeMovement.Snapshot motion(){return motion(Mode.SURVIVAL);}
    private static AuthoritativeMovement.Snapshot motion(Mode mode){
        var pos=new Vec3(3.5,64,2.5);
        var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static void load(TicketedStockLevel level,ChunkPos pos)throws Exception {
        require(level.startWork(pos,true),"start "+pos);
        level.startWork(pos,false);
        require(level.available(pos),"load "+pos);
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}

    private static final class Columns implements TicketedStockChunks.Storage {
        private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
            var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            if(CENTER.equals(pos)){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REGISTRY.blockStates().size(),0);
                for(var at:List.of(SOURCE,BASE,CREATIVE,HOT)){
                    int s=at.equals(SOURCE)?WATER:STONE;
                    column.setBlock(at.x(),at.y(),at.z(),s);
                    palette.set(at.x(),at.y()&15,at.z(),s);
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),REGISTRY.blockStates(),palette));
            }
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
            throw new AssertionError("never generates");
        }
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            require(permit.get()&&docs.replace(pos,before,after),"bucket edit retains storage lease");
        }
    }
    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
