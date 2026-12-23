package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Native world_parity.chests CAL-2787 on real block-use/close packets and persisted block entities. */
public final class LiveContainerOpenersTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos CHEST=new BlockPos(4,64,3),TRAPPED=new BlockPos(7,64,3),LAMP=TRAPPED.offset(1,0,0),
            BARREL=new BlockPos(10,64,3),LEFT=new BlockPos(4,64,7),RIGHT=LEFT.offset(1,0,0);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<BlockPos.ChunkPos> TICK=Set.of(CHEST.chunk());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public int id(String name){return R.blockType(R.blockStates().decode(new StringTag(name)));}
        public String name(int id){return R.blockName(id);}
    };
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int state(String name,Map<String,String> properties){
        var fields=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->fields.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static AuthoritativeMovement.Snapshot motion(Mode mode,Vec3 position){
        var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(position,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                position,position,zero,0,0,0,false,0,true,false);
    }
    private static final class Client {
        private final StockPlayInventoryOwner inventory=new StockPlayInventoryOwner(null,0,()->true);
        private LiveBlockUseIngress use;
        private Mode mode=Mode.SURVIVAL;
        private Vec3 pos;
        private int menu,sequence;
        Client(Vec3 at)throws Exception{pos=at;inventory.withMode(()->mode);}
        AuthoritativeMovement.Snapshot motion(){return LiveContainerOpenersTest.motion(mode,pos);}
        void bind(LivePlayWorld world,LiveBlockUpdates blocks,MovementShapeCatalog shapes,UUID id){
            use=new LiveBlockUseIngress(world,blocks,inventory,this::motion,()->false,0,256,p->true,p->false,
                    b->true,hand->{},null,false,shapes,id);
        }
        void open(BlockPos p)throws Exception{
            var output=new ArrayList<byte[]>();
            use.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),1,.5F,1F,.5F,false,false,++sequence)),
                    output::add,CENTER::equals);
            for(var packet:output)try{menu=PlayContainerPackets.readOpenScreen(packet).container();break;}
                catch(Exception other){}
            check(inventory.tableOpen()&&menu>0,"actual PLAY menu opened in "+mode+" at "+p);
        }
        void close()throws Exception{
            inventory.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(menu),ignored->{});
            check(!inventory.tableOpen(),"physical close");
        }
        void broadcast()throws Exception{inventory.broadcastTable(ignored->{});}
        void click()throws Exception{
            var body=PlayContainerPackets.writeClick(new PlayContainerPackets.Header(menu,0,(short)1,(byte)0,0),
                    new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),new PlayContainerPackets.Bounds(ScalarItemStacks.builtin().itemCount(),ScalarItemStacks.builtin().componentCount()));
            inventory.receiveTable(PlayContainerPackets.CLICK_ID,body,ignored->{});
        }
    }
    public static void main(String[] args)throws Exception{
        var storage=new Columns();var publications=new LiveBlockPublications();
        var owner=new LivePlayWorld[1];var redstone=new LiveBlockUpdates[1];var time=new AtomicLong();
        var alice=new Client(new Vec3(3.5,64,.5));var steve=new Client(new Vec3(5.5,64,.5));
        var sink=publications.sink("minecraft:overworld");
        try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("no generation");},
                new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),time::get,new SavedChunkFeed.Dimension(0,16,false));
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks(){
                    public void block(calcite.game.ScheduledBlockTicks.Owned tick){redstone[0].tick(tick.tick().kind(),tick.tick().position());}
                    public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){}
                    public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws java.io.IOException{owner[0].saveTicks(p,q,tick,new SavedChunkTicks(NAMES,NAMES));}
                },time::get)){
            level.enter(1,alice.motion());
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=new ChunkPos(x,z);check(level.startWork(p,true),"start "+p);level.startWork(p,false);
                check(level.available(p),"loaded "+p);
            }
            level.settleBetweenTicks();
            check(level.blocksTicking(CENTER),"block-ticking chest column");
            var world=new LivePlayWorld(level,false,e->{sink.accept(e);redstone[0].changed(e,owner[0].updateFlags());});owner[0]=world;
            world.bind(sim);
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,NAMES::id,fluids,64);redstone[0]=blocks;
            world.containers.feedback(publications,"minecraft:overworld",new Random(42),LiveBlockPublications.soundSeeds(),blocks);
            alice.bind(world,blocks,shapes,new UUID(0,1));steve.bind(world,blocks,shapes,new UUID(0,2));
            step(sim,world,time);
            check(world.blockEntityFields(CHEST,Map.of(),Set.of("Items")),"test absent empty list");
            steve.mode=Mode.SPECTATOR;steve.open(CHEST);steve.click();
            check(!world.blockEntity(CHEST).orElseThrow().children().containsKey("Items"),"spectator never rewrites storage");
            steve.close();step(sim,world,time);publications.drain();
            steve.mode=Mode.SURVIVAL;
            for(var opening:List.of(Mode.SURVIVAL,Mode.SPECTATOR))for(var closing:List.of(Mode.SURVIVAL,Mode.SPECTATOR)){
                alice.open(CHEST);step(sim,world,time);
                check(counts(publications,CHEST).equals(List.of(1)),"first opener");
                steve.mode=opening;steve.open(CHEST);step(sim,world,time);
                check(counts(publications,CHEST).equals(opening==Mode.SURVIVAL?List.of(2):List.of()),"initial mode");
                steve.mode=closing;
                // A game mode change alone must not detach a spectator's existing container menu.
                steve.broadcast();check(steve.inventory.tableOpen(),"mode change doesn't close menu");
                steve.close();step(sim,world,time);
                var wanted=closing==Mode.SPECTATOR?List.of():List.of(opening==Mode.SPECTATOR?0:1);
                check(counts(publications,CHEST).equals(wanted),"native close matrix "+opening+" -> "+closing);
                alice.close();
                for(int i=0;i<10;i++)step(sim,world,time);
                publications.drain();
                check(world.containers.count(CHEST)==0,"five-tick recheck retired stale viewers");
            }
            alice.open(CHEST);step(sim,world,time);publications.drain();
            check(world.replace(CHEST,0).isPresent()&&world.blockEntity(CHEST).isEmpty(),"empty chest replacement removes saved identity");
            check(world.replace(CHEST,state("chest")).isPresent()&&world.blockEntity(CHEST).isPresent(),"fresh empty chest saved");
            steve.mode=Mode.SURVIVAL;steve.open(CHEST);
            // Old menu closing, explicitly or by validity broadcast, must leave new counter untouched.
            alice.click();check(!alice.inventory.tableOpen(),"stale menu click closes without mutating replacement");step(sim,world,time);
            check(counts(publications,CHEST).equals(List.of(1))&&world.containers.count(CHEST)==1,"new chest count");
            steve.close();step(sim,world,time);publications.drain();
            steve.open(CHEST);
            for(int i=0;i<6;i++)step(sim,world,time);
            check(counts(publications,CHEST).contains(1)&&world.containers.count(CHEST)==1,"unchanged five-tick recheck emits count");
            steve.pos=new Vec3(100,64,100);
            for(int i=0;i<6;i++)step(sim,world,time);
            check(counts(publications,CHEST).contains(0)&&world.containers.count(CHEST)==0,"recheck ignores remote viewer");
            steve.close();step(sim,world,time);check(counts(publications,CHEST).isEmpty(),"already counted out close silent");
            var items=new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),
                    "Slot",new ByteTag((byte)1),"count",new IntTag(1)))));
            check(world.blockEntityField(CHEST,"Items",items),"store item");
            check(world.replace(CHEST,0).isEmpty()&&world.blockEntity(CHEST).orElseThrow().children().get("Items").equals(items),
                    "ordinary replacement refuses nonempty stock chest");

            alice.pos=new Vec3(6.5,64,.5);alice.open(TRAPPED);step(sim,world,time);
            check(blocks.weak(world.state(TRAPPED).orElseThrow(),TRAPPED,Direction.EAST,true)==1
                    &&blocks.strong(world.state(TRAPPED).orElseThrow(),TRAPPED,Direction.UP,true)==1,
                    "trapped chest emits count, strong under it");
            check(blocks.prop(world.state(LAMP).orElseThrow(),"lit").equals("true"),"neighbor lamp sees trap");
            alice.close();step(sim,world,time);
            check(world.containers.count(TRAPPED)==0,"trap closes");
            for(int i=0;i<5;i++)step(sim,world,time);
            check(blocks.prop(world.state(LAMP).orElseThrow(),"lit").equals("false"),"trap depowers lamp");
            publications.drain();

            alice.pos=new Vec3(9.5,64,.5);alice.open(BARREL);step(sim,world,time);
            check(blocks.prop(world.state(BARREL).orElseThrow(),"open").equals("true"),"barrel open state");
            var sound=publications.drain().stream().filter(p->p.radius()==16).findFirst().orElseThrow();
            var heard=(PlaySoundPackets.At)PlaySoundPackets.decode(sound.body());
            check(heard.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId("minecraft:block.barrel.open")))
                    &&sound.effect().equals(new Vec3(10.5,65,3.5)),"barrel sound at face");
            alice.broadcast();check(alice.inventory.tableOpen(),"barrel open property doesn't detach menu");
            alice.close();step(sim,world,time);
            check(blocks.prop(world.state(BARREL).orElseThrow(),"open").equals("false"),"barrel close state");
            publications.drain();

            alice.pos=new Vec3(3.5,64,5.5);alice.open(LEFT);step(sim,world,time);
            var both=publications.drain();var order=new ArrayList<calcite.world.BlockPos>();
            for(var p:both)if(p.radius()==64)order.add(PlayBlockEventPacket.decode(p.body()).position());
            check(order.equals(List.of(new calcite.world.BlockPos(RIGHT.x(),RIGHT.y(),RIGHT.z()),
                    new calcite.world.BlockPos(LEFT.x(),LEFT.y(),LEFT.z()))),"native right-first double chest events");
            var doubleSound=both.stream().filter(p->p.radius()==16).toList();
            check(doubleSound.size()==1&&doubleSound.getFirst().effect().equals(new Vec3(5,64.5,7.5)),"single sound between halves");
            alice.close();step(sim,world,time);
        }
        System.out.println("CAL-2787: four actual chest close modes, empty replacement identity, scheduled rechecks, trapped signal, barrel state/sound and right-first double chest events.");
    }
    private static void step(TicketedStockSimulation sim,LivePlayWorld world,AtomicLong time)throws Exception{
        sim.tickAt(true,time.incrementAndGet(),0);
        world.containers.runEvents(TICK);
    }
    private static List<Integer> counts(LiveBlockPublications packets,BlockPos p)throws Exception{
        var out=new ArrayList<Integer>();
        for(var packet:packets.drain())if(packet.radius()==64){
            var event=PlayBlockEventPacket.decode(packet.body());
            check(event.position().pack()==p.pack()&&event.first()==1,"count event at stock chest");
            out.add(event.second());
        }
        return out;
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        public Optional<FreshStockLighting.Full> load(ChunkPos p){
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(p,0);
            if(CENTER.equals(p)){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                var entities=new ArrayList<Tag>();
                for(var at:List.of(CHEST,TRAPPED,LAMP,BARREL,LEFT,RIGHT)){
                    int s=at.equals(CHEST)?state("chest"):at.equals(TRAPPED)?state("trapped_chest"):at.equals(LAMP)?state("redstone_lamp"):
                            at.equals(BARREL)?state("barrel",Map.of("facing","up","open","false")):
                                    state("chest",Map.of("facing","north","type",at.equals(LEFT)?"left":"right"));
                    column.setBlock(at.x(),at.y(),at.z(),s);palette.set(at.x(),at.y()&15,at.z(),s);
                    if(at.equals(LAMP))continue;
                    entities.add(new CompoundTag(Map.of("id",new StringTag(LiveChunkEditor.countedId(s)),
                            "x",new IntTag(at.x()),"y",new IntTag(at.y()),"z",new IntTag(at.z()),"Items",new ListTag(0,List.of()))));
                }
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("block_entities",new ListTag(10,entities));
                doc=doc.withTag(new CompoundTag(f));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));docs.put(p,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(p,column,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                    new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(p,before,after),"storage lease");
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
}
