package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayerDigging.Action;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.ChunkProperties;
import calcite.world.ChunkSectionNbt;
import calcite.world.FreshStockLighting;
import calcite.world.RuntimePalette;
import calcite.world.SavedChunkTicks;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldChunk;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

public final class LiveMinedStatisticsTest {
    private static final BlockPos GOOD=new BlockPos(3,64,3), WRONG=new BlockPos(4,64,3),
            VETO=new BlockPos(3,64,4), CREATIVE=new BlockPos(4,64,4), LAST_USE=new BlockPos(5,64,3), SNOW=new BlockPos(5,64,4);
    private static final BlockPos BANNER=new BlockPos(2,64,4), BAD_BANNER=new BlockPos(2,64,3);
    private static final ChunkPos CENTER=new ChunkPos(0,0), LATE=new ChunkPos(1,1);
    private static final VanillaWorldRegistries BLOCKS=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=state("minecraft:stone");
    private static final Predicate<ChunkPos> VISIBLE=CENTER::equals;
    private static final SavedChunkTicks.Names UNUSED=new SavedChunkTicks.Names(){
        public String name(int kind){throw new AssertionError("no scheduled ticks");}
        public int id(String name){throw new AssertionError("no scheduled ticks");}
    };

    public static void main(String[] args)throws Exception {
        if(args.length!=2){System.err.println("requires pinned registry export and server bundle");System.exit(77);}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var tools=StockMiningTools.load(registry);
        var loot=StockBlockLoot.load(Path.of(args[1]),registry);
        require(loot.supports(STONE),"stone block loot fixture is supported");
        var statistics=new PlayerStatistics(true);
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        inventory.bindStatistics(statistics);
        var pick=new ScalarItemStacks.Stack(StockItemData.id("minecraft:iron_pickaxe"),1,List.of());
        inventory.inventory().setMenuSlot(36,pick);
        var mode=new Mode[]{Mode.SURVIVAL};
        var storage=new Columns();
        try(var level=new TicketedStockLevel(2,1,storage,at->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(UNUSED,UNUSED),()->0L,new calcite.world.SavedChunkFeed.Dimension(0,16,false))){
            level.enter(1,motion(mode[0]));
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);
                if(!LATE.equals(at))load(level,at);
            }
            var world=new LivePlayWorld(level,false,ignored->{});
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new java.util.Random(1),1,2,false,false,false);
            var updates=new LiveBlockUpdates(world,name->BLOCKS.blockType(state(name)),fluids,32);
            var use=new LiveBlockUseIngress(world,updates,inventory,()->motion(mode[0]),()->false,0,256,
                    p->true,p->false,box->true,hand->{},null,false,shapes,new UUID(0,1));
            var ingress=new LiveDiggingIngress(world,inventory,use,()->motion(mode[0]),p->true,1,256,tools,loot,null,null);
            var seenDrops=new java.util.ArrayList<ScalarItemStacks.Stack>();
            var bannerDrops=new java.util.ArrayList<ScalarItemStacks.Stack>();
            var vetoBanner=new AtomicBoolean(true);
            ingress.withBreak((pos,s,drops)->{
                if(pos.equals(SNOW))seenDrops.addAll(drops);
                if(pos.equals(BANNER))bannerDrops.addAll(drops);
                return new PreparedCohortService.BreakDecision(pos.equals(VETO)||pos.equals(BANNER)&&vetoBanner.get(),true);
            });
            mine(ingress,new BlockPos(19,64,19));
            require(world.state(GOOD).orElseThrow()==STONE&&inventory.held().equals(pick)&&statistics.takeDirty().isEmpty(),
                    "an unloaded target commits neither wear nor statistics");
            load(level,LATE);
            mine(ingress,VETO);
            require(world.state(VETO).orElseThrow()==STONE&&inventory.held().equals(pick)&&statistics.takeDirty().isEmpty(),
                    "veto leaves block, tool and ledger alone");
            mine(ingress,GOOD);
            require(world.state(GOOD).orElseThrow()==0&&ScalarItemStacks.builtin().effective(
                    inventory.held(),ScalarItemStacks.Component.DAMAGE).equals(new ScalarItemStacks.NumberValue(1)),
                    "changed block and one use of the completion tool");
            require(statistics.takeDirty().equals(List.of(new PlayerStatistics.Count("minecraft:mined","minecraft:stone",1))),
                    "one mined statistic for the original block");
            require(statistics.takeScored().equals(List.of(new PlayerStatistics.ScoreChange(
                    StatisticRegistry.name("minecraft:mined","minecraft:stone"),Optional.of(1)))),"one score increment");
            mine(ingress,GOOD);
            inventory.inventory().setMenuSlot(36,null);
            mine(ingress,WRONG);
            require(world.state(WRONG).orElseThrow()==0,"wrong tool may still change the block");
            inventory.inventory().setMenuSlot(36,pick);
            mode[0]=Mode.CREATIVE;
            mine(ingress,CREATIVE);
            require(world.state(CREATIVE).orElseThrow()==0,"creative changed the block");
            require(statistics.takeDirty().isEmpty()&&statistics.takeScored().isEmpty()
                    &&statistics.value("minecraft:mined","minecraft:stone")==1,"repeat, wrong tool and creative count zero");
            require(storage.updates==3,"exactly three actual block writes so far");

            mode[0]=Mode.SURVIVAL;
            var damage=ScalarItemStacks.Component.DAMAGE;
            var limit=(ScalarItemStacks.NumberValue)ScalarItemStacks.builtin().effective(pick,ScalarItemStacks.Component.MAX_DAMAGE);
            var lastPick=new ScalarItemStacks.Stack(pick.item(),1,List.of(
                    new ScalarItemStacks.Change(damage,new ScalarItemStacks.NumberValue(limit.value()-1))));
            inventory.inventory().setMenuSlot(36,lastPick);
            mine(ingress,VETO);
            require(lastPick.equals(inventory.held())&&statistics.takeDirty().isEmpty()&&statistics.takeScored().isEmpty(),
                    "veto cannot consume or count a last-use tool");
            mine(ingress,LAST_USE);
            require(world.state(LAST_USE).orElseThrow()==0&&inventory.held()==null,"last-use tool actually removed");
            var broken=new PlayerStatistics.Count("minecraft:broken","minecraft:iron_pickaxe",1);
            var mined=new PlayerStatistics.Count("minecraft:mined","minecraft:stone",2);
            require(Set.copyOf(statistics.takeDirty()).equals(Set.of(broken,mined)),"one broken tool and one more mined block");
            require(statistics.takeScored().equals(List.of(new PlayerStatistics.ScoreChange(broken.name(),Optional.of(1)),
                    new PlayerStatistics.ScoreChange(mined.name(),Optional.of(1)))),"tool breaks before the mined objective impulse");
            mine(ingress,LAST_USE);
            require(statistics.takeDirty().isEmpty()&&statistics.takeScored().isEmpty()&&storage.updates==4,
                    "repeated air produces neither impulse nor world edit");
            inventory.inventory().setMenuSlot(36,new ScalarItemStacks.Stack(StockItemData.id("minecraft:diamond_shovel"),1,List.of()));
            mine(ingress,SNOW);
            require(world.state(SNOW).orElseThrow()==0,"player mined the snow");
            require(seenDrops.size()==1&&seenDrops.getFirst().item()==StockItemData.id("minecraft:snowball")&&seenDrops.getFirst().count()==1,
                    "actual player breaker reaches the entity-presence loot predicate");
            inventory.inventory().setMenuSlot(36,null);
            var saved=world.blockEntity(BANNER).orElseThrow();
            require(world.canMineBanner(BANNER)&&!world.canMineBanner(BAD_BANNER),"only correctly typed banner admitted");
            int before=storage.updates;
            mine(ingress,BAD_BANNER);
            require(storage.updates==before&&world.blockEntity(BAD_BANNER).isPresent(),"wrong entity is untouched");
            mine(ingress,BANNER);
            require(storage.updates==before&&world.blockEntity(BANNER).orElseThrow().equals(saved),"veto preserves banner and NBT");
            vetoBanner.set(false);
            mine(ingress,BANNER);
            require(world.state(BANNER).orElseThrow()==0&&world.blockEntity(BANNER).isEmpty()&&storage.updates==before+1,
                    "banner state and entity removed in the same save");
            var persisted=calcite.world.SavedChunkFeed.decodeStock(storage.docs.get(CENTER),
                    new calcite.world.SavedChunkFeed.Dimension(0,16,false));
            require(persisted.world().block(BANNER.x(),BANNER.y(),BANNER.z())==0
                    &&persisted.entityPositions().equals(Set.of(new calcite.world.BlockPos(BAD_BANNER.x(),BAD_BANNER.y(),BAD_BANNER.z()))),
                    "reload has no banner entity and retains unrelated entity");
            var wanted=new CompoundTag(java.util.Map.of("components",new CompoundTag(java.util.Map.of(
                    "minecraft:banner_patterns",bannerPatterns(),"minecraft:custom_name",bannerName())),
                    "count",new calcite.wire.NbtCodec.IntTag(1),"id",new StringTag("minecraft:white_banner")));
            require(!bannerDrops.isEmpty(),"actual breaker yields banner");
            for(var d:bannerDrops)require(StockItemData.toSavedPlay(d).equals(wanted),"exact native banner component fixture");
            mine(ingress,BANNER);
            require(storage.updates==before+1,"air retry does not remove another entity");

        }
        System.out.println("Live mining statistics: committed survival mined and broken ledgers, including exact last-use objective order.");
    }

    private static CompoundTag bannerName(){
        return new CompoundTag(java.util.Map.of("color",new StringTag("gold"),"text",new StringTag("red flag")));
    }
    private static calcite.wire.NbtCodec.ListTag bannerPatterns(){
        return new calcite.wire.NbtCodec.ListTag(10,List.of(new CompoundTag(java.util.Map.of(
                "color",new StringTag("red"),"pattern",new StringTag("minecraft:creeper")))));
    }

    private static int state(String name){return BLOCKS.blockStates().decode(new StringTag(name));}
    private static AuthoritativeMovement.Snapshot motion(Mode mode) {
        var position=new Vec3(3.5,64,2.5);
        var zero=new Vec3(0,0,0);
        var profile=new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
        var physics=new AuthoritativeMovement.Physics(position,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),profile,position,position,
                zero,0,0,0,false,0,true,false);
    }
    private static void mine(LiveDiggingIngress input,BlockPos pos)throws Exception {
        input.receive(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(Action.START_DESTROY_BLOCK.ordinal(),pos.pack(),1,0)),
                ignored->{},VISIBLE);
        for(int i=0;i<200;i++)input.tick(ignored->{},VISIBLE);
        input.receive(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(Action.STOP_DESTROY_BLOCK.ordinal(),pos.pack(),1,1)),
                ignored->{},VISIBLE);
    }
    private static void load(TicketedStockLevel level,ChunkPos pos)throws Exception {
        require(level.startWork(pos,true),"start "+pos);
        level.startWork(pos,false);
        require(level.available(pos),"load "+pos);
    }
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}

    private static final class Columns implements TicketedStockChunks.Storage {
        private final HashMap<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        int updates;
        public Optional<FreshStockLighting.Full> load(ChunkPos pos) {
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
            var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new java.util.LinkedHashMap<>(doc.tag().children());
            fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            if(CENTER.equals(pos)){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,BLOCKS.blockStates().size(),0);
                for(var p:List.of(GOOD,WRONG,VETO,CREATIVE,LAST_USE)){
                    column.setBlock(p.x(),p.y(),p.z(),STONE);
                    palette.set(p.x(),p.y()&15,p.z(),STONE);
                }
                int snow=state("minecraft:snow");
                column.setBlock(SNOW.x(),SNOW.y(),SNOW.z(),snow);
                palette.set(SNOW.x(),SNOW.y()&15,SNOW.z(),snow);
                int banner=state("minecraft:white_banner");
                for(var p:List.of(BANNER,BAD_BANNER)){
                    column.setBlock(p.x(),p.y(),p.z(),banner);
                    palette.set(p.x(),p.y()&15,p.z(),banner);
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),BLOCKS.blockStates(),palette));
                var bannerFields=new java.util.LinkedHashMap<String,calcite.wire.NbtCodec.Tag>(java.util.Map.of(
                        "CustomName",bannerName(),"id",new StringTag("minecraft:banner"),"patterns",bannerPatterns()));
                bannerFields.put("x",new calcite.wire.NbtCodec.IntTag(BANNER.x()));
                bannerFields.put("y",new calcite.wire.NbtCodec.IntTag(BANNER.y()));
                bannerFields.put("z",new calcite.wire.NbtCodec.IntTag(BANNER.z()));
                var invalid=new java.util.LinkedHashMap<>(bannerFields);
                invalid.put("z",new calcite.wire.NbtCodec.IntTag(BAD_BANNER.z()));
                invalid.put("id",new StringTag("minecraft:chest"));
                var root=new java.util.LinkedHashMap<>(doc.tag().children());
                root.put("block_entities",new calcite.wire.NbtCodec.ListTag(10,List.of(new CompoundTag(bannerFields),new CompoundTag(invalid))));
                doc=doc.withTag(new CompoundTag(root));
            }
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                    new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
            throw new AssertionError("no generation");
        }
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            require(permit.get()&&docs.replace(pos,before,after),"match stock storage lease");
            // Lighting can save neighboring columns without changing any block states.
            if (!blockStates(before).equals(blockStates(after))) updates++;
        }
        private static java.util.Map<Integer, Object> blockStates(ChunkNbtDocument doc) {
            var states = new HashMap<Integer, Object>();
            for (var section : doc.sections()) {
                var blocks = section.tag().children().get("block_states");
                if (blocks != null) states.put(section.y(), blocks);
            }
            return states;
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
