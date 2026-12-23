package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayerBlockUse.Face;
import calcite.game.PlayerDigging.Action;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayBlockEntityDataPacket;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** The same stock PLAY owner places, attacks and mines a passive skull, retaining the held components. */
public final class LiveSkullMiningTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos NOTE=new BlockPos(3,64,3),HEAD=NOTE.offset(0,1,0),
            BAD=new BlockPos(4,64,3),ORPHAN=new BlockPos(2,64,3),WALL=new BlockPos(4,64,4);
    private static final Set<BlockPos.ChunkPos> TICK=Set.of(NOTE.chunk());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public int id(String name){return R.blockType(R.blockStates().decode(new StringTag(name)));}
        public String name(int id){return R.blockName(id);}
    };
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static AuthoritativeMovement.Snapshot motion(Mode mode){
        var pos=new Vec3(3.5,64,1.5);var zero=new Vec3(0,0,0);
        var phys=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(phys,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static CompoundTag entity(BlockPos p,String kind,Map<String,Tag> additions){
        var f=new LinkedHashMap<String,Tag>(additions);
        f.put("id",new StringTag("minecraft:"+kind));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        return new CompoundTag(f);
    }
    private static final CompoundTag PROFILE=new CompoundTag(Map.of("name",new StringTag("Calcite"),
            "id",new IntArrayTag(new int[]{1,2,3,4})));
    private static final CompoundTag NAME=new CompoundTag(Map.of("text",new StringTag("bell head"),"color",new StringTag("gold")));
    private static final StringTag SOUND=new StringTag("example:bell");
    private static final CompoundTag ITEM=new CompoundTag(Map.of("id",new StringTag("minecraft:player_head"),
            "count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:profile",PROFILE,
            "minecraft:custom_name",NAME,"minecraft:note_block_sound",SOUND))));

    public static void main(String[] args)throws Exception{
        if(args.length!=2){System.err.println("requires pinned registry export and server bundle");System.exit(77);}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var tools=StockMiningTools.load(registry);var loot=StockBlockLoot.load(Path.of(args[1]),registry);
        Path dir=Files.createTempDirectory("calcite-skull-mining");
        try{run(dir,tools,loot);}finally{
            try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}
        }
        System.out.println("Live skull mining: custom head and saved wall head through physical PLAY, owner veto/stale/malformed guards, Anvil loot and note attack");
    }
    private static void run(Path dir,StockMiningTools tools,StockBlockLoot loot)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);
        inventory.bindStatistics(stats);
        var storage=new Columns();var packets=new LiveBlockPublications();var sink=packets.sink(DIM);
        var selected=new Mode[]{Mode.SURVIVAL};
        var worldRef=new LivePlayWorld[1];var blocksRef=new LiveBlockUpdates[1];
        try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L,new SavedChunkFeed.Dimension(0,16,false));
            var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long tick){}
                    })){
            level.enter(1,motion(selected[0]));level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=new ChunkPos(x,z);check(level.startWork(p,true),"start "+p);level.startWork(p,false);
                check(level.available(p),"available "+p);
            }
            var world=new LivePlayWorld(level,false,e->{sink.accept(e);blocksRef[0].changed(e,worldRef[0].updateFlags());});
            worldRef[0]=world;world.bind(simulation);
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(8),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,NAMES::id,fluids,32);blocksRef[0]=blocks;
            blocks.notes.feedback(packets,DIM,()->17L);
            var disk=new ItemEntityAnvil(dir);
            var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,256,world,false,true),
                    disk,new AtomicInteger(200)::incrementAndGet,UUID::randomUUID);
            items.activate(CENTER);
            var use=new LiveBlockUseIngress(world,blocks,inventory,()->motion(selected[0]),()->false,0,256,
                    p->true,p->false,box->true,hand->{},items,false,shapes,new UUID(0,1));
            var input=new LiveDiggingIngress(world,inventory,use,()->motion(selected[0]),p->true,1,256,tools,loot,items,null);
            var refused=new AtomicInteger(1);
            input.withBreak((pos,state,drops)->{
                if(pos.equals(HEAD)&&refused.get()==1)return new PreparedCohortService.BreakDecision(true,false);
                if(pos.equals(HEAD)&&refused.get()==2)
                    world.blockEntityField(HEAD,"note_block_sound",new StringTag("example:edited"));
                return new PreparedCohortService.BreakDecision(false,false);
            });
            var decoded=StockItemData.fromSavedPlay(ITEM);
            check(decoded.stack()!=null&&decoded.status()==StockItemData.Read.DecodedStatus.OK,"stock custom head");
            inventory.inventory().setMenuSlot(36,decoded.stack());
            use.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,NOTE.pack(),Face.UP.ordinal(),.5F,1F,.5F,false,false,0)),
                    ignored->{},CENTER::equals);
            check(inventory.held()==null&&world.canMineSkull(HEAD),"placed custom head may be harvested");
            check(items.views().isEmpty(),"placement not a drop");
            check(!world.canMineSkull(BAD)&&!world.canMineSkull(ORPHAN),"wrong entity and absent entity rejected");
            packets.drain();stats.takeDirty();
            var denied=new ArrayList<byte[]>();
            mine(input,BAD,denied);mine(input,ORPHAN,denied);
            check(world.state(BAD).orElseThrow()!=0&&world.blockEntity(BAD).isPresent()
                    &&world.state(ORPHAN).orElseThrow()!=0&&items.views().isEmpty(),"malformed skulls untouched");

            // Native attack counts play_noteblock even if the note is muted, and doesn't retune.
            start(input,NOTE,denied);blocks.notes.runEvents(TICK);
            var sounds=packets.drain().stream().filter(p->p.radius()==48).toList();
            check(sounds.size()==1&&((PlaySoundPackets.At)PlaySoundPackets.decode(sounds.getFirst().body())).holder()
                    .equals(new PlaySoundPackets.Direct("example:bell",Optional.empty())),"attack uses current skull sound");
            check(blocks.prop(world.state(NOTE).orElseThrow(),"note").equals("0")
                    &&stats.value("minecraft:custom","minecraft:play_noteblock")==1,"attack counted without retune");
            abort(input,NOTE,denied);

            CompoundTag original=world.blockEntity(HEAD).orElseThrow();
            mine(input,HEAD,denied);
            check(world.blockEntity(HEAD).orElseThrow().equals(original)&&items.views().isEmpty(),"veto preserved entity");
            check(denied.stream().anyMatch(bytes->{
                try {return PlayBlockEntityDataPacket.decode(bytes).updateTag().children().get("note_block_sound").equals(SOUND);}
                catch(Exception other){return false;}
            }),"veto restores skull projection");
            refused.set(2);mine(input,HEAD,denied);
            check(world.blockEntity(HEAD).orElseThrow().children().get("note_block_sound").equals(new StringTag("example:edited"))
                    &&items.views().isEmpty(),"stale callback preserves new owner data and reserves no old drop");
            world.blockEntityField(HEAD,"note_block_sound",SOUND);
            refused.set(0);
            int before=storage.blockWrites;
            mine(input,HEAD,denied);
            check(world.state(HEAD).orElseThrow()==0&&world.blockEntity(HEAD).isEmpty()&&storage.blockWrites==before+2,
                    "removed skull + note's neighbor instrument in two state writes");
            check(blocks.prop(world.state(NOTE).orElseThrow(),"instrument").equals("harp"),"returns to base instrument");
            var saved=SavedChunkFeed.decodeStock(storage.docs.get(CENTER),new SavedChunkFeed.Dimension(0,16,false));
            check(!saved.entityPositions().contains(new calcite.world.BlockPos(HEAD.x(),HEAD.y(),HEAD.z()))
                    &&saved.entityPositions().contains(new calcite.world.BlockPos(BAD.x(),BAD.y(),BAD.z())),"persisted skull retired without touching bad neighbor");
            check(items.views().size()==1&&StockItemData.toSavedPlay(items.views().getFirst().stack()).equals(StockItemData.toSavedPlay(decoded.stack())),
                    "physical head drop copied all three saved fields");
            check(stats.value("minecraft:mined","minecraft:player_head")==1,"one survival head mined");
            mine(input,HEAD,denied);check(items.views().size()==1,"retry air creates no duplicate");
            mine(input,WALL,denied);
            check(world.state(WALL).orElseThrow()==0&&world.blockEntity(WALL).isEmpty()&&items.views().size()==2
                    &&StockItemData.name(items.views().getLast().stack().item()).equals("minecraft:zombie_head"),"saved wall skull mines to floor item");
            items.flush(0,()->{});
            var reopened=new ItemEntityAnvil(dir).read(CENTER);
            check(reopened.entities().size()==2&&reopened.entities().stream().anyMatch(e->e.children().get("Item")
                    .equals(StockItemDataUnchecked.save(decoded.stack()))),"item sidecar reopened with exact custom identity");

            // A solid cover muffles the base note but the attack still counts.
            check(world.replace(HEAD,state("stone")).isPresent(),"cover");packets.drain();
            start(input,NOTE,denied);blocks.notes.runEvents(TICK);
            check(packets.drain().stream().noneMatch(p->p.radius()==48)
                    &&stats.value("minecraft:custom","minecraft:play_noteblock")==2,"muted attack counted");
            abort(input,NOTE,denied);
        }
    }
    private static final class StockItemDataUnchecked{
        static CompoundTag save(Stack s){try{return StockItemData.toSavedPlay(s);}catch(Exception e){throw new AssertionError(e);}}
    }
    private static void action(LiveDiggingIngress d,Action a,BlockPos p,List<byte[]> out)throws Exception{
        d.receive(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(a.ordinal(),p.pack(),1,0)),out::add,CENTER::equals);
    }
    private static void start(LiveDiggingIngress d,BlockPos p,List<byte[]> out)throws Exception{action(d,Action.START_DESTROY_BLOCK,p,out);}
    private static void abort(LiveDiggingIngress d,BlockPos p,List<byte[]> out)throws Exception{action(d,Action.ABORT_DESTROY_BLOCK,p,out);}
    private static void mine(LiveDiggingIngress d,BlockPos p,List<byte[]> out)throws Exception{
        start(d,p,out);
        for(int i=0;i<90;i++)d.tick(out::add,CENTER::equals);
        action(d,Action.STOP_DESTROY_BLOCK,p,out);
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();int blockWrites;
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            if(CENTER.equals(pos)){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(var p:List.of(NOTE,BAD,ORPHAN,WALL)){
                    int s=state(p==NOTE?"note_block":p==WALL?"zombie_wall_head":"zombie_head");
                    column.setBlock(p.x(),p.y(),p.z(),s);palette.set(p.x(),p.y()&15,p.z(),s);
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
                fields=new LinkedHashMap<>(doc.tag().children());
                fields.put("block_entities",new ListTag(10,List.of(entity(BAD,"chest",Map.of()),entity(WALL,"skull",Map.of()))));
                doc=doc.withTag(new CompoundTag(fields));
            }
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(pos,before,after),"storage lease");
            if(pos.equals(CENTER)&&!Objects.equals(before.section(4).map(ChunkSectionNbt::tag).orElse(null),
                    after.section(4).map(ChunkSectionNbt::tag).orElse(null)))blockWrites++;
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
