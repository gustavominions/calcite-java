package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.PlayerBlockUse.Face;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayBlockEventPacket;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Physical PLAY block use from native test.note_block_heads (#1646). */
public final class LiveNoteBlockHeadsTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int NOTE=state("note_block");
    private static final BlockPos BASE=new BlockPos(3,64,3),TOP=BASE.offset(0,1,0);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final Set<BlockPos.ChunkPos> TICK=Set.of(BASE.chunk());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names(){
        public int id(String name){return R.blockType(R.blockStates().decode(new StringTag(name)));}
        public String name(int id){return R.blockName(id);}
    };
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Stack stack(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static AuthoritativeMovement.Snapshot motion(){
        var pos=new Vec3(3.5,64,1.5);var zero=new Vec3(0,0,0);
        var phys=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(phys,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                pos,pos,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,Face face,int n)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,BASE.pack(),face.ordinal(),
                face==Face.EAST?1F:.5F,face==Face.UP?1F:.5F,.5F,false,false,n)),ignored->{},CENTER::equals);
    }
    private static void reset(LivePlayWorld world,LiveBlockUpdates blocks)throws Exception{
        if(world.state(TOP).orElse(-1)!=0)check(world.replace(TOP,0).isPresent(),"retire skull");
        int state=world.state(BASE).orElseThrow();
        if(state!=NOTE)check(world.replace(BASE,NOTE).isPresent(),"reset note");
        check(!world.blockEntity(TOP).isPresent(),"no orphan skull");
        check(blocks.prop(world.state(BASE).orElseThrow(),"instrument").equals("harp"),"harp recovered");
    }
    public static void main(String[] args)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);
        var ledger=new PlayerStatistics(true);inventory.bindStatistics(ledger);
        var storage=new Columns();var publications=new LiveBlockPublications();
        var ref=new LiveBlockUpdates[1];
        try(var level=new TicketedStockLevel(2,1,storage,p->{throw new AssertionError("no generation");},
                    new Immediate(),false,new SavedChunkTicks(NAMES,NAMES),()->0L,new SavedChunkFeed.Dimension(0,16,false));
            var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned tick){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long tick){}
                    })){
            level.enter(1,motion());level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=new ChunkPos(x,z);check(level.startWork(p,true),"start "+p);level.startWork(p,false);
                check(level.available(p),"loaded "+p);
            }
            var sink=publications.sink(DIM);
            var holder=new LivePlayWorld[1];
            LivePlayWorld world=new LivePlayWorld(level,false,e->{sink.accept(e);ref[0].changed(e,holder[0].updateFlags());});
            holder[0]=world;world.bind(simulation);
            var shapes=MovementShapeCatalog.builtin();
            var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){}
                public void event(BlockPos p,int id,int data){}
                public void sound(BlockPos p,String id){}
                public void blockChanged(BlockPos p){}
            },new Random(1),1,2,false,false,false);
            var blocks=new LiveBlockUpdates(world,NAMES::id,fluids,32);ref[0]=blocks;
            blocks.notes.feedback(publications,DIM,()->42L);
            var input=new LiveBlockUseIngress(world,blocks,inventory,LiveNoteBlockHeadsTest::motion,()->false,0,256,
                    p->true,p->false,box->true,hand->{},null,false,shapes,new UUID(0,1));
            String[] heads={"zombie_head","skeleton_skull","creeper_head","dragon_head","wither_skeleton_skull","piglin_head","player_head"};
            String[] instruments={"zombie","skeleton","creeper","dragon","wither_skeleton","piglin","custom_head"};
            for(int i=0;i<heads.length;i++){
                reset(world,blocks);
                inventory.inventory().setMenuSlot(36,stack(heads[i]));
                use(input,Face.UP,i+1);
                int note=world.state(BASE).orElseThrow();
                int head=world.state(TOP).orElseThrow();
                check(blocks.name(head).equals("minecraft:"+heads[i]),"place "+heads[i]);
                check(blocks.prop(note,"note").equals("0")&&blocks.prop(note,"instrument").equals(instruments[i]),"instrument "+heads[i]+" note="+R.commandText(note)+" head="+R.commandText(head)+" computed="+R.commandText(StockNoteInstruments.update(note,head,0)));
                var skull=world.blockEntity(TOP).orElseThrow();
                check(new StringTag("minecraft:skull").equals(skull.children().get("id")),"skull lifecycle");
                check(inventory.held()==null,"survival spends head");
                check(ledger.value("minecraft:used","minecraft:"+heads[i])==1,"original item stat");
                check(storage.contains(skull),"saved in actual owner edit document");
                publications.drain();
                // Empty-hand use plays the head at native pitch 1. A blank player head is silent.
                use(input,Face.UP,10+i);blocks.notes.runEvents(Set.of());
                check(publications.drain().stream().noneMatch(p->p.effect()!=null),"non-ticking note not sent");
                blocks.notes.runEvents(TICK);
                var events=publications.drain();
                check(events.size()==(i==6?0:2),"2 native packets except blank player head: "+heads[i]);
                if(i<6){
                    var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(events.get(0).body());
                    String path="minecraft:block.note_block.imitate."+(i==3?"ender_dragon":instruments[i]);
                    check(sound.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(path)))
                            &&sound.source()==PlaySoundPackets.Source.RECORDS&&sound.volume()==3F&&sound.pitch()==1F&&sound.seed()==42L,
                            "head sound "+heads[i]);
                    var event=PlayBlockEventPacket.decode(events.get(1).body());
                    check(event.first()==0&&event.second()==0&&event.blockId()==R.blockType(NOTE),"stock note block event");
                }
            }
            String[] items={"zombie_head","stick","air"};
            for(int i=0;i<items.length;i++){
                reset(world,blocks);publications.drain();
                Stack held=i==2?null:stack(items[i]);
                inventory.inventory().setMenuSlot(36,held);
                use(input,i==0?Face.EAST:Face.UP,20+i);
                check(blocks.prop(world.state(BASE).orElseThrow(),"note").equals("1"),"ordinary tune "+items[i]);
                check(world.state(TOP).orElseThrow()==0&&world.state(BASE.offset(1,0,0)).orElseThrow()==0,"no head placement "+items[i]);
                check(Objects.equals(held,inventory.held()),"held unchanged");
                blocks.notes.runEvents(TICK);var out=publications.drain();
                var sounds=out.stream().filter(p->p.radius()==48).toList();
                check(sounds.size()==1,"one base sound");
                var harp=(PlaySoundPackets.At)PlaySoundPackets.decode(sounds.get(0).body());
                check(harp.pitch()==(float)Math.pow(2.0,-11/12.0)&&harp.source()==PlaySoundPackets.Source.RECORDS,"stock note pitch");
            }
            check(ledger.value("minecraft:custom","minecraft:tune_noteblock")==10,"seven head tunes + three ordinary tunes");
            reset(world,blocks);
            var custom=new Stack(StockItemData.id("minecraft:player_head"),1,List.of(
                    new Change(Component.NOTE_BLOCK_SOUND,PresentationId.parse("example:bell"))));
            inventory.inventory().setMenuSlot(36,custom);
            use(input,Face.UP,30);
            var placed=world.blockEntity(TOP).orElseThrow();
            check(new StringTag("example:bell").equals(placed.children().get("note_block_sound"))
                    &&storage.contains(placed),"custom sound persisted with skull atomically");
            var be=publications.drain().stream().map(p->p.body()).filter(bytes->{
                try{calcite.wire.PlayBlockEntityDataPacket.decode(bytes);return true;}catch(Exception other){return false;}
            }).toList();
            check(be.size()==1,"custom note head projected to existing viewers");
            use(input,Face.UP,31);blocks.notes.runEvents(TICK);
            var direct=publications.drain().stream().filter(p->p.radius()==48).findFirst().orElseThrow();
            check(((PlaySoundPackets.At)PlaySoundPackets.decode(direct.body())).holder()
                    .equals(new PlaySoundPackets.Direct("example:bell",Optional.empty())),"custom direct sound");
            reset(world,blocks);
            // A lower instrument and actual neighbor signal use the same tuned state. Native
            // block events coalesce the same position/type/bytes until they are processed.
            var below=BASE.offset(0,-1,0);
            check(world.replace(below,state("stone")).isPresent(),"instrument support");
            check(blocks.prop(world.state(BASE).orElseThrow(),"instrument").equals("basedrum"),"instrument selected below");
            var power=BASE.offset(1,0,0);
            publications.drain();
            for(int rise=0;rise<2;rise++){
                check(world.replace(power,state("redstone_block")).isPresent(),"rising edge");
                check(blocks.prop(world.state(BASE).orElseThrow(),"powered").equals("true"),"powered note");
                check(world.replace(power,0).isPresent(),"falling edge");
                check(blocks.prop(world.state(BASE).orElseThrow(),"powered").equals("false"),"unpowered note");
            }
            blocks.notes.runEvents(TICK);
            var powered=publications.drain().stream().filter(p->p.radius()==48).toList();
            check(powered.size()==1,"same tick repeated identical block event stays unique");
            var bass=(PlaySoundPackets.At)PlaySoundPackets.decode(powered.getFirst().body());
            check(bass.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin()
                    .stockSoundId("minecraft:block.note_block.basedrum")))&&bass.pitch()==.5F,"powered base sound");
            check(world.replace(below,0).isPresent(),"remove lower instrument");
            check(blocks.prop(world.state(BASE).orElseThrow(),"instrument").equals("harp"),"reset lower instrument");
        }
        System.out.println("7 native head placements, 3 ordinary tunes, 7 skull saves, stock event/pitch, custom head sound and powered-edge deduplication");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Map<ChunkPos,ChunkNbtDocument> docs=new HashMap<>();
        public Optional<FreshStockLighting.Full> load(ChunkPos pos){
            var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());var doc=ChunkNbtDocument.createFull(pos,0);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            doc=doc.withTag(new CompoundTag(fields));
            if(CENTER.equals(pos)){
                var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                column.setBlock(BASE.x(),BASE.y(),BASE.z(),NOTE);palette.set(BASE.x(),BASE.y()&15,BASE.z(),NOTE);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
            }
            docs.put(pos,doc);
            return Optional.of(new FreshStockLighting.Full(ChunkPacket.fromWorld(pos,column,
                    ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        boolean contains(CompoundTag e){
            var list=docs.get(CENTER).tag().children().get("block_entities");
            return list instanceof ListTag l&&l.elements().contains(e);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError();}
        public void save(ChunkPos pos,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit){
            check(permit.get()&&docs.replace(pos,before,after),"storage lease "+pos);
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit unit){return false;}
    }
}
