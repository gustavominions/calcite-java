package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks.Stack;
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

/** Stock comparator mode sound and immediate refresh; repeater build gate and delay. */
public final class StockComparatorSwitchTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";


    private static final int ACTOR=73,PEER=86,SOUND_ID=273;
    private static final BlockPos A=new BlockPos(4,6,4),B=new BlockPos(10,6,4),REPEATER=new BlockPos(4,6,10),
            LAMP_A=A.offset(-1,0,0),LAMP_B=B.offset(-1,0,0),NO_ROW=new BlockPos(12,6,10);
    private static int state(String id,String... kv){
        var props=new HashMap<String,Tag>();for(int i=0;i<kv.length;i+=2)props.put(kv[i],new StringTag(kv[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(props))));
    }
    private static int comparator(boolean subtract,boolean powered){
        return state("comparator","facing","east","mode",subtract?"subtract":"compare","powered",""+powered);
    }
    private static int repeater(int delay){return state("repeater","facing","north","delay",""+delay,"locked","false","powered","false");}
    private static int lamp(boolean on){return state("redstone_lamp","lit",""+on);}
    private static final int LAMP_KIND=state("redstone_lamp"),COMP_KIND=state("comparator"),
            ROCK=state("stone"),POWER=state("redstone_block");
    private static final Map<BlockPos,Integer> INITIAL=Map.ofEntries(
            Map.entry(A,comparator(false,true)),Map.entry(B,comparator(false,true)),Map.entry(NO_ROW,comparator(false,false)),
            Map.entry(A.offset(1,0,0),POWER),Map.entry(A.offset(0,0,-1),POWER),Map.entry(B.offset(1,0,0),POWER),
            Map.entry(A.offset(0,-1,0),ROCK),Map.entry(B.offset(0,-1,0),ROCK),Map.entry(NO_ROW.offset(0,-1,0),ROCK),
            Map.entry(LAMP_A,lamp(true)),Map.entry(LAMP_B,lamp(false)),Map.entry(REPEATER,repeater(1)),Map.entry(REPEATER.offset(0,-1,0),ROCK));
    private static CompoundTag row(BlockPos p,int signal){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),
                "x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"OutputSignal",new IntTag(signal)));
    }
    private static final ListTag ROWS=new ListTag(10,List.of(row(A,15),row(B,15)));
    private record Edit(BlockPos pos,int flags,int state){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+": "+R.commandText(w.state(p).orElseThrow())+" expected "+R.commandText(s));
    }
    private static int output(LivePlayWorld w,BlockPos p){
        return ((IntTag)w.blockEntity(p).orElseThrow().children().get("OutputSignal")).value();
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,BlockPos p,int seq)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,BlockPos p,int seq)throws IOException{receive(input,p,seq);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] reference(BlockPos p,boolean subtract,int n)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        int v=SOUND_ID+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(.3f);out.writeFloat(subtract?.55f:.5f);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private record Sound(BlockPos pos,boolean subtract){}
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Sound> expected)throws IOException{
        check(rows.size()==expected.size(),"sound count");
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);var s=expected.get(j);
            check(row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.radius()==16&&row.except()==ACTOR,"source audience");
            check(Arrays.equals(row.body(),reference(s.pos,s.subtract,j+1)),"exact registered comparator packet "+j);
        }
        check(LiveBlockPublications.packetsFor(rows,ACTOR,(d,p,l)->true,(d,p,r)->true).isEmpty(),"actor excluded");
        check(LiveBlockPublications.packetsFor(rows,PEER,(d,p,l)->true,(d,p,r)->true).size()==rows.size(),"peer receives");
        check(LiveBlockPublications.packetsFor(rows,PEER,(d,p,l)->true,(d,p,r)->false).isEmpty(),"range excludes");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-comparator-switch");var disk=new Columns(dir);var age=new AtomicLong();
        var edits=new ArrayList<Edit>();var events=new ArrayList<String>();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var sounds=new ArrayList<Sound>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var p=new BlockPos(q.x(),q.y(),q.z());
                        edits.add(new Edit(p,wref[0].updateFlags(),e.block().stateId()));events.add("edit "+p);
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            check(id.equals("minecraft:block.comparator.click"),"actual comparator sound");
                            var s=sounds.getLast();check(s.pos.equals(p),"correct click position");
                            try{
                                var doc=disk.read(CENTER).orElseThrow();
                                check(block(doc,p)==comparator(s.subtract,p.equals(B)||s.subtract),"mode image saved before feedback");
                            }catch(IOException failure){throw new UncheckedIOException(failure);}
                            events.add("sound "+p);
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no comparator level RNG");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var protection=new AtomicBoolean(true);var sneaking=new AtomicBoolean();
                    var motion=new AtomicReference<>(motion(A,Mode.SURVIVAL));var inventory=new StockPlayInventoryOwner(null,0,()->true);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                            p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,ACTOR));
                    input.withPlayerEntity(ACTOR);int seq=1;
                    if(pass==0){
                        use(input,A,seq++);protection.set(false);
                        motion.set(motion(A,Mode.SPECTATOR));use(input,A,seq++);
                        motion.set(motion(A,Mode.ADVENTURE));use(input,A,seq++);
                        motion.set(motion(REPEATER,Mode.ADVENTURE));use(input,REPEATER,seq++);
                        motion.set(motion(A,Mode.SURVIVAL));var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
                        inventory.inventory().setMenuSlot(36,paper);sneaking.set(true);use(input,A,seq++);sneaking.set(false);
                        check(paper.equals(inventory.held()),"sneaking stock");inventory.inventory().setMenuSlot(36,null);
                        motion.set(motion(NO_ROW,Mode.SURVIVAL));use(input,NO_ROW,seq++);
                        check(edits.isEmpty()&&events.isEmpty()&&pubs.drain().isEmpty(),"actual six refusals");
                        motion.set(motion(A,Mode.SURVIVAL));sounds.add(new Sound(A,true));
                        disk.refuse=true;
                        try{receive(input,A,seq);throw new AssertionError("expected mode write refusal");}
                        catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected comparator storage refusal"),"exact refusal");}
                        ack(input,seq++);
                        check(!disk.refuse&&edits.isEmpty()&&events.isEmpty()&&pubs.drain().isEmpty(),"no feedback before durable mode receipt");
                        check(block(disk.read(CENTER).orElseThrow(),A)==comparator(false,true),"old physical mode");
                        world.flush();world.flush();
                        expect(world,A,comparator(true,false));check(output(world,A)==0&&!world.hasBlockTick(COMP_KIND,A),"immediate refresh no delayed substitute");
                        check(events.equals(List.of("sound "+A,"edit "+A,"edit "+A)),"sound then mode then powered publication "+events);
                        expect(world,LAMP_A,lamp(true));check(world.hasBlockTick(LAMP_KIND,LAMP_A),"lamp delayed release");
                        // B has no side input; subtract leaves 15 output and does not
                        // notify the stale unlit lamp. Compare refresh always notifies front.
                        motion.set(motion(B,Mode.CREATIVE));sounds.add(new Sound(B,true));use(input,B,seq++);
                        check(output(world,B)==15,"equal subtract output");expect(world,LAMP_B,lamp(false));
                        sounds.add(new Sound(B,false));use(input,B,seq++);
                        check(output(world,B)==15,"equal compare output");expect(world,LAMP_B,lamp(true));
                        motion.set(motion(REPEATER,Mode.SURVIVAL));
                        for(int d:List.of(2,3,4,1)){use(input,REPEATER,seq++);expect(world,REPEATER,repeater(d));}
                        age.set(3);sim.tickAt(true,age.get(),0);expect(world,LAMP_A,lamp(true));
                        age.set(4);sim.tickAt(true,age.get(),0);expect(world,LAMP_A,lamp(false));
                    }else{
                        protection.set(false);
                        expect(world,A,comparator(true,false));check(output(world,A)==0,"physical A output");
                        expect(world,B,comparator(false,true));check(output(world,B)==15,"physical B output");
                        expect(world,LAMP_A,lamp(false));expect(world,LAMP_B,lamp(true));expect(world,REPEATER,repeater(1));
                        sounds.add(new Sound(A,false));use(input,A,seq++);
                        check(output(world,A)==15&&!world.hasBlockTick(COMP_KIND,A),"immediate compare output");
                        expect(world,A,comparator(false,true));expect(world,LAMP_A,lamp(true));
                        motion.set(motion(B,Mode.SURVIVAL));sounds.add(new Sound(B,true));use(input,B,seq++);
                        check(output(world,B)==15&&!world.hasBlockTick(COMP_KIND,B),"equal subtract no check");
                    }
                    packets(pubs.drain(),sounds);
                    expect(world,NO_ROW,comparator(false,false));
                }
                var doc=disk.read(CENTER).orElseThrow();
                check(doc.tag().children().get("block_entities").equals(new ListTag(10,List.of(row(A,pass==0?0:15),row(B,15)))),"physical output rows");
                check(TICKS.read(CENTER,doc.tag()).blocks().isEmpty(),"no invented comparator or repeater ticks");
            }
            check(edits.equals(List.of(new Edit(A,2,comparator(true,true)),new Edit(A,2,comparator(true,false)),
                    new Edit(B,2,comparator(true,true)),new Edit(B,2,comparator(false,true)),new Edit(LAMP_B,3,lamp(true)),
                    new Edit(REPEATER,3,repeater(2)),new Edit(REPEATER,3,repeater(3)),new Edit(REPEATER,3,repeater(4)),new Edit(REPEATER,3,repeater(1)),
                    new Edit(LAMP_A,3,lamp(false)),new Edit(A,2,comparator(false,false)),new Edit(A,2,comparator(false,true)),
                    new Edit(LAMP_A,3,lamp(true)),new Edit(B,2,comparator(true,true)))),"exact ordered publications "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("5 comparator switches, 5 exact actor-excluded registered bodies, immediate output+front refresh, 4 repeater delays, 14 ordered publications, 6 refusals, durable refusal/retry and Anvil reopen");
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
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER))f.put("block_entities",ROWS);
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,A)==comparator(true,true)&&block(before,A)==comparator(false,true)){
                refuse=false;throw new IOException("expected comparator storage refusal");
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
