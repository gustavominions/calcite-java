package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

public final class StockAmethystAndTargetPlacementTest {
    // Source-format packet goldens: java/tools/stock_sculk_amethyst_wire_reference.py
    private static final String[] GOLDEN={
        "781e04000000240000002c0000001c3f8000003f000000e220a8397b1dcdaf",
        "781e040000005c0000002c0000001c3f8000003f4ccccd6e789e6aa1b965f4",
        "781e04000000240000002c0000003c3f8000003f8ccccd06c45d188009454f",
        "781e040000005c0000002c0000003c3f8000003fb33334f88bb8a8724c81ec",
        "781e04000000240000002c0000005c3f8000003fd999991b39896a51a8749b",
        "781e040000005c0000002c0000005c3f8000003f26666653cb9f0c747ea2ea",
        "781e04000000240000002c0000001c3f8000003f7333342c829abe1f4532e1"
    };
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] AMETHYST={"amethyst_block","budding_amethyst","small_amethyst_bud",
            "medium_amethyst_bud","large_amethyst_bud","amethyst_cluster"};
    private static final int[] NATIVE_CLASSES={1078,1080,1084,1083,1082,1081};
    private static final List<BlockPos> CRYSTALS=List.of(new BlockPos(4,5,3),new BlockPos(11,5,3),
            new BlockPos(4,5,7),new BlockPos(11,5,7),new BlockPos(4,5,11),new BlockPos(11,5,11));
    private static final BlockPos VETO=new BlockPos(4,12,4),GLASS=new BlockPos(11,12,11),MISS=new BlockPos(8,8,8),
            AIR_TARGET=new BlockPos(3,10,2),STONE_TARGET=new BlockPos(5,10,2),QUEUED_TARGET=new BlockPos(7,10,2),
            SAVED_TARGET=new BlockPos(9,10,2),LEVER_TARGET=new BlockPos(12,10,2);
    private static final int KIND=target(0);
    private static final Stack SNOW=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private static final float[] FLOATS={0,.25f,.5f,.75f,Math.nextDown(1f),.125f,.375f};
    private static final Map<BlockPos,Integer> INITIAL=geometry();
    private record Edit(BlockPos pos,int state,int flags){}
    private record Shot(BlockPos block,Vec3 position,Vec3 motion){}
    private static List<Shot> shots(){
        var out=new ArrayList<Shot>();
        for(var pos:CRYSTALS)out.add(shot(pos));
        out.add(shot(CRYSTALS.getFirst()));out.add(shot(VETO));out.add(shot(GLASS));
        out.add(new Shot(MISS,new Vec3(7.5,8.5,8.5),new Vec3(.1,0,0)));
        return out;
    }
    private static Shot shot(BlockPos p){
        var left=p.x()<8;
        return new Shot(p,new Vec3(left?p.x()-1.5:p.x()+2.5,p.y()+.125,p.z()+.5),new Vec3(left?3:-3,0,0));
    }
    private static Map<BlockPos,Integer> geometry(){
        var result=new LinkedHashMap<BlockPos,Integer>();int stone=state("stone");
        for(int i=0;i<CRYSTALS.size();i++){
            var p=CRYSTALS.get(i);result.put(p,state(AMETHYST[i]));result.put(p.offset(0,-1,0),stone);
        }
        result.put(VETO,state("amethyst_block"));result.put(GLASS,state("tinted_glass"));
        result.put(STONE_TARGET,stone);result.put(SAVED_TARGET,target(5));
        result.put(LEVER_TARGET,R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lever"),
                "properties",new CompoundTag(Map.of("face",new StringTag("wall"),"facing",new StringTag("north"),"powered",new StringTag("true")))))));
        result.put(LEVER_TARGET.offset(0,0,1),stone);return Map.copyOf(result);
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int target(int power){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:target"),
                "properties",new CompoundTag(Map.of("power",new StringTag(Integer.toString(power)))))));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag saved(int id,Shot s)throws IOException{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"UUID",LiveItemEntities.uuidTag(new UUID(2,id)),
                "NoGravity",new ByteTag((byte)1),"Item",StockItemData.toSavedPlay(SNOW),"Pos",vec(s.position),"Motion",vec(s.motion)));
    }
    private static int power(LivePlayWorld w,BlockPos at){
        int s=w.state(at).orElseThrow();for(int p=0;p<=15;p++)if(s==target(p))return p;
        throw new AssertionError("not target: "+at);
    }
    public static void main(String[] args)throws Exception{
        for(int i=0;i<AMETHYST.length;i++)check(R.blockTypeId("minecraft:"+AMETHYST[i])==NATIVE_CLASSES[i],"pinned class names");
        var dir=Files.createTempDirectory("amethyst-target-live");var disk=new Columns(dir.resolve("terrain"));
        var store=new ItemEntityAnvil(dir.resolve("entities"));var rows=new ArrayList<CompoundTag>();var shots=shots();
        for(int i=0;i<shots.size();i++)rows.add(saved(i+1,shots.get(i)));
        store.initializeIfAbsent(CENTER,rows,0,()->{});
        var age=new AtomicLong();var edits=new ArrayList<Edit>();var hits=new ArrayList<BlockPos>();
        var draws=new AtomicInteger();var pubs=new LiveBlockPublications();var soundSeeds=pubs.soundSeeds(DIM);
        RandomGenerator random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("extra level draw");}
            public float nextFloat(){return FLOATS[draws.getAndIncrement()];}
        };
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
                        int flags=wref[0].updateFlags();
                        edits.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),e.block().stateId(),flags));
                        if((flags&2)!=0)pubs.sink(DIM).accept(e);
                        bref[0].changed(e,flags);
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float vol,float pitch){pubs.stockBlockSound(DIM,p,id,vol,pitch,soundSeeds.getAsLong());}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(level.blocksTicking(CENTER),"held ticking column");
                    if(pass==0){
                        var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),BOUNDS.minY(),BOUNDS.maxY(),world,false,true);
                        physics.blockImpacts(blocks);
                        var items=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
                        items.activate(CENTER);items.projectileImpact(h->{check(h.entity()==null,"block collision");hits.add(h.block());return !VETO.equals(h.block());});
                        age.set(1);sim.tickAt(true,age.get(),0);items.tick(List.of(CENTER),age.get(),2);
                        check(hits.equals(shots.subList(0,9).stream().map(Shot::block).toList()),"real block rays "+hits);
                        check(edits.isEmpty()&&draws.get()==7,"only seven sound draws, no block edits");
                        var sounds=pubs.drain();check(sounds.size()==7,"seven sounds");
                        for(int i=0;i<7;i++){
                            check(HexFormat.of().formatHex(sounds.get(i).body()).equals(GOLDEN[i]),"registered native-format sound "+i);
                            var s=(PlaySoundPackets.At)PlaySoundPackets.decode(sounds.get(i).body());var pos=i==6?CRYSTALS.getFirst():CRYSTALS.get(i);
                            check(s.holder().equals(new PlaySoundPackets.Registered(29))&&s.source()==PlaySoundPackets.Source.BLOCKS&&
                                    s.volume()==1f&&Float.floatToRawIntBits(s.pitch())==Float.floatToRawIntBits(.5f+FLOATS[i]*1.2f)&&
                                    s.position().equals(PlaySoundPackets.Position.fromBlocks(pos.x()+.5,pos.y()+.5,pos.z()+.5)),
                                    "exact position/pitch/source sound "+s);
                        }
                        check(items.snowballViews().size()==2,"veto and miss only");items.flush(1,()->{});
                        check(store.read(CENTER).entities().size()==2,"persisted veto and miss");
                        check(world.replace(AIR_TARGET,target(12),3).isPresent()&&power(world,AIR_TARGET)==0,"air placement normalization");
                        check(world.replace(AIR_TARGET,target(7),3).isPresent()&&power(world,AIR_TARGET)==7,"same block keeps power");
                        check(world.replace(STONE_TARGET,target(9),3).isPresent()&&power(world,STONE_TARGET)==0,"stone replacement normalization");
                        check(power(world,SAVED_TARGET)==5,"loaded state unchanged");
                        check(world.replace(SAVED_TARGET,target(9),3).isPresent()&&power(world,SAVED_TARGET)==9,"loaded same-kind edit");
                        world.scheduleBlock(KIND,QUEUED_TARGET,8,0);
                        check(world.replace(QUEUED_TARGET,target(6),3).isPresent()&&power(world,QUEUED_TARGET)==6,"queued release preserves new power");
                        check(world.replace(LEVER_TARGET,target(11),3).isPresent()&&power(world,LEVER_TARGET)==0,"old non-plain cleanup preserves flags");
                        check(edits.equals(List.of(new Edit(AIR_TARGET,KIND,18),new Edit(AIR_TARGET,target(7),3),new Edit(STONE_TARGET,KIND,18),
                                new Edit(SAVED_TARGET,target(9),3),new Edit(QUEUED_TARGET,target(6),3),new Edit(LEVER_TARGET,KIND,3))),"single final publication, exact flags "+edits);
                        try{world.replace(AIR_TARGET,target(4),18);throw new AssertionError("public flags relaxed");}
                        catch(IllegalArgumentException expected){}
                    }else{
                        check(power(world,AIR_TARGET)==7&&power(world,STONE_TARGET)==0&&power(world,SAVED_TARGET)==9&&power(world,QUEUED_TARGET)==6&&power(world,LEVER_TARGET)==0,"cold saved target states");
                        age.set(8);sim.tickAt(true,age.get(),0);check(edits.size()==6,"not due before 8-tick delay");
                        age.set(9);sim.tickAt(true,age.get(),0);check(power(world,QUEUED_TARGET)==0&&edits.getLast().equals(new Edit(QUEUED_TARGET,KIND,3))&&edits.size()==7,"ordinary scheduled release");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().equals(pass==0?List.of(new Saved(KIND,QUEUED_TARGET,8,0)):List.of())&&saved.fluids().isEmpty(),"physical saved queue "+saved);
            }
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock accepted amethyst: 7 exact positional sound packets / level float draws, 9 real block rays, veto/non-chime/miss; 7 target placement/release publications and exact Anvil reopen");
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
