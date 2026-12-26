package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ConfigurationPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** CAL-427/1441 actual ordinary stock pose cycling, not revival or waxing. */
public final class StockStatuePoseTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,3,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] NAMES={"","exposed_","weathered_","oxidized_","waxed_","waxed_exposed_","waxed_weathered_","waxed_oxidized_"};
    private static final String[] FACING={"north","east","south","west"},POSES={"standing","sitting","running","star"};
    private static final String[] AXES={"diamond_axe","stone_axe","golden_axe","netherite_axe","wooden_axe","iron_axe","copper_axe"};
    private static final int COUNT=256,GUARD=COUNT,WAXED=COUNT+1,MISSING=COUNT+2,WRONG=COUNT+3,TOTAL=COUNT+4;
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),1,List.of()),
        HONEY=new Stack(StockItemData.id("minecraft:honeycomb"),1,List.of());
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{
        for(int i=0;i<NAMES.length;i++)check(R.blockName(1230+i).equals("minecraft:"+NAMES[i]+"copper_golem_statue"),"native class owner block ID");
        for(int i=0;i<TOTAL;i++){INITIAL.put(pos(i),initial(i));INITIAL.put(pos(i).offset(0,-1,0),STONE);}
    }
    private static BlockPos pos(int i){int k=i%64;return new BlockPos(2*(k%8),4+8*(i/64),2*(k/8));}
    private static int slot(BlockPos p){for(int i=0;i<TOTAL;i++)if(pos(i).equals(p))return i;throw new AssertionError("unexpected edit "+p);}
    private static int kind(int i){return i==WAXED?4:i>=COUNT?0:i/32;}
    private static int pose(int i){return i>=COUNT?0:i/2%4;}
    private static int facing(int i){return i>=COUNT?0:i/8%4;}
    private static int state(int i,boolean changed){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+NAMES[kind(i)]+"copper_golem_statue"),
            "properties",new CompoundTag(Map.of("facing",new StringTag(FACING[facing(i)]),"copper_golem_pose",new StringTag(POSES[(pose(i)+(changed?1:0))%4]),
                        "waterlogged",new StringTag(Boolean.toString(i<COUNT&&(i&1)==1)))))));
    }
    private static int initial(int i){return state(i,false);}
    private static int after(int i){return state(i,true);}
    private static Mode mode(int i){return (i&2)==0?Mode.SURVIVAL:Mode.CREATIVE;}
    private static Stack held(int i){return kind(i)>=4&&(i&2)==0?HONEY:(i&1)==0?null:PAPER;}
    private static CompoundTag row(int i){
        var p=pos(i);var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(i==WRONG?"minecraft:lectern":"minecraft:copper_golem_statue"));
        f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        if(i%2==0)f.put("components",new CompoundTag(Map.of("minecraft:custom_name",new StringTag("statue "+i))));
        return new CompoundTag(f);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().map(t->(CompoundTag)t)
        .filter(t->new IntTag(p.x()).equals(t.children().get("x"))&&new IntTag(p.y()).equals(t.children().get("y"))&&new IntTag(p.z()).equals(t.children().get("z"))).findFirst().orElseThrow();}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int s){check(world.state(pos(i)).orElseThrow()==s,"statue state "+i);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.5f,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,int hand)throws IOException{receive(input,i,seq,hand);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);
    }

    private static byte[] packet(int i)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=309+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(i+1));return bytes.toByteArray();
    }
    private record Edit(int i,int state,int flags){}
    public static void main(String[] args)throws Exception{
        if(args.length!=1)throw new IllegalArgumentException("pinned registry snapshot");
        var r=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));var tag=ConfigurationPackets.readTags(r.tagPacket()).stream().filter(t->t.registry().equals("minecraft:item"))
            .flatMap(t->t.tags().stream()).filter(t->t.name().equals("minecraft:axes")).findFirst().orElseThrow();
        check(Set.copyOf(tag.ids()).equals(Arrays.stream(AXES).map(n->StockItemData.id("minecraft:"+n)).collect(java.util.stream.Collectors.toSet())),"native seven axe tag");
        check(ScalarItemStacks.builtin().stockSoundId("minecraft:entity.copper_golem_become_statue")==309,"pinned registered pose sound");
        var dir=Files.createTempDirectory("stock-statue-pose");var disk=new Columns(dir);var age=new AtomicLong();
        var player=new UUID(89,1);var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();int seq=1;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var sounds=new AtomicInteger();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());int i=slot(p);
                        check(sounds.get()==i+1&&e.block().stateId()==after(i)&&wref[0].updateFlags()==3,"native sound before flags3");
                        edits.add(new Edit(i,e.block().stateId(),wref[0].updateFlags()));
                        try{var doc=disk.read(CENTER).orElseThrow();check(block(doc,p)==after(i)&&saved(doc,p).equals(row(i)),"physical unchanged named BE + exact pose/facing/water");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        check(Objects.equals(inventory.held(),held(i))&&stats.takeScored().isEmpty(),"native no item spend/wear/stat");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drops");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("registered sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(sounds.getAndIncrement()==i&&edits.size()==i&&id.equals("minecraft:entity.copper_golem_become_statue"),"native registered sound before state");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++){expect(world,i,after(i));check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"cold name and pose");}
                        for(int i=COUNT;i<TOTAL;i++){expect(world,i,initial(i));if(i!=MISSING)check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"cold unchanged control");}
                        continue;
                    }
                    var protect=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,48,p->true,p->protect.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);input.withPlayerEntity(1);
                    inventory.inventory().setMenuSlot(36,PAPER);use(input,GUARD,seq++,0);blocks.bindStockCakeCandles();
                    protect.set(true);use(input,GUARD,seq++,0);protect.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    sneaking.set(true);use(input,GUARD,seq++,0);sneaking.set(false);
                    for(int i:new int[]{GUARD,WAXED})for(String axe:AXES){
                        var held=new Stack(StockItemData.id("minecraft:"+axe),1,List.of());inventory.inventory().setMenuSlot(36,held);
                        motion.set(motion(i,Mode.SURVIVAL));use(input,i,seq++,0);check(inventory.held().equals(held),"axe pass not pose/wear");
                    }
                    motion.set(motion(GUARD,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,HONEY);use(input,GUARD,seq++,0);
                    inventory.inventory().setMenuSlot(36,PAPER);
                    for(int i:new int[]{MISSING,WRONG}){motion.set(motion(i,Mode.SURVIVAL));use(input,i,seq++,0);}
                    check(edits.isEmpty()&&pubs.drain().isEmpty()&&stats.takeScored().isEmpty(),"23 pass/refusal controls");
                    var seen=new HashSet<Integer>();
                    for(int i=0;i<COUNT;i++){
                        check(seen.add(initial(i))&&StockStatuePose.valid(initial(i),after(i)),"256 exact native states and next pose");
                        motion.set(motion(i,mode(i)));inventory.inventory().setMenuSlot(36,held(i));expected.add(new Edit(i,after(i),3));
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected physical refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected statue pose refusal"),"specific refusal");}
                            ack(input,seq++);check(edits.isEmpty()&&pubs.drain().isEmpty()&&Objects.equals(inventory.held(),held(i)),"no early pose/sound");
                            var doc=disk.read(CENTER).orElseThrow();check(saved(doc,pos(i)).equals(row(i))&&block(doc,pos(i))==initial(i),"old physical pose and name");
                            world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,after(i));check(edits.equals(expected),"native actual pose receipt");
                        var body=pubs.drain();check(body.size()==1&&Arrays.equals(body.getFirst().body(),packet(i))&&body.getFirst().except()==-1&&body.getFirst().radius()==16,"exact source registered broadcast");
                    }
                }
            }
            check(edits.equals(expected)&&edits.size()==COUNT,"256 actual flags3 receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("256 native copper statue states (8 kinds ×4 facings ×4 poses ×2 wet), 256 actual flags3 receipts and registered sound bodies, unchanged named physical rows and held items, 23 controls (7 axes ×2, honeycomb/wax distinction), failed-write retry, cold Anvil");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        boolean refuse;
        Columns(Path dir){this.dir=dir;}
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
                for(int y=0;y<3;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    int section=y;if(p.equals(CENTER))INITIAL.forEach((at,s)->{if((at.y()>>4)==section)palette.set(at.x(),at.y()&15,at.z(),s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){var rows=new ArrayList<Tag>();for(int i=0;i<TOTAL;i++)if(i!=MISSING)rows.add(row(i));f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==after(0)&&block(before,pos(0))==initial(0)){
                refuse=false;throw new IOException("expected statue pose refusal");
            }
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
