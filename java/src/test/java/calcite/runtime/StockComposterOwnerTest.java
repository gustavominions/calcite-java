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

/** Real stock composter feeding, integer providers and scheduled readiness. */
public final class StockComposterOwnerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";

    private static final int[] START={0,1,1,1,6,6,8,7,0,6};
    private static final int[] END={2,2,2,2,7,7,8,7,1,7};
    private static final int[] DRAWS={29,30,49,50,64,65,84,85,84};
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    private static final int KIND=R.blockStates().decode(new StringTag("minecraft:composter"));
    static {for(int i=0;i<START.length;i++){
        var p=pos(i);INITIAL.put(p,composter(START[i]));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<START.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static int composter(int fill){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:composter"),
                "properties",new CompoundTag(Map.of("level",new StringTag(""+fill))))));
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int fill){check(world.state(pos(i)).orElseThrow()==composter(fill),"sample level "+i+" "+fill);}
    private static Map<Integer,Stack> providers()throws IOException{
        // All actual stock default components, not item-name heuristics.
        var first=new HashMap<Integer,Stack>();var counts=new TreeMap<Integer,Integer>();var codec=ScalarItemStacks.builtin();
        for(int id=0;id<codec.itemCount();id++){
            var stack=new Stack(id,2,List.of());var p=StockCompostProvider.threshold(stack);
            if(p.isPresent()){
                var max=codec.effective(stack,Component.MAX_STACK_SIZE);
                int count=max instanceof ScalarItemStacks.NumberValue n?Math.min(2,n.value()):1;
                var candidate=new Stack(id,count,List.of());
                var prior=first.get(p.getAsInt());
                if(prior==null||prior.count()<count)first.put(p.getAsInt(),candidate);
                counts.merge(p.getAsInt(),1,Integer::sum);
            }
        }
        check(counts.equals(Map.of(30,50,50,11,65,47,85,12,100,2)),"122 real stock default components "+counts);
        try(var in=StockComposterOwnerTest.class.getResourceAsStream("stock-compost-providers.tsv")){
            if(in==null)throw new AssertionError("source provider fixture");
            var rows=new HashMap<String,Integer>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");check(f[2].length()==64,"pinned JSON digest");rows.put(f[0],Integer.parseInt(f[1]));
            }
            check(rows.equals(Map.of("minecraft:compostable/always_add_one",100,"minecraft:compostable/low",30,
                    "minecraft:compostable/low_medium",50,"minecraft:compostable/medium",65,"minecraft:compostable/medium_high",85)),"authentic provider data");
        }
        return first;
    }
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void receive(LiveBlockUseIngress input,int i,int seq)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,pos(i).pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,seq)),ignored->{},CENTER::equals);
    }
    private static void ack(LiveBlockUseIngress input,int seq)throws IOException{
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged "+seq);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq)throws IOException{receive(input,i,seq);ack(input,seq);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] event(int i,boolean rose)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);var p=pos(i);
        out.writeByte(48);out.writeInt(1500);out.writeLong(((long)p.x()<<38)|((long)p.z()<<12)|p.y());
        out.writeInt(rose?1:0);out.writeBoolean(false);return bytes.toByteArray();
    }
    private static byte[] ready(int i,int seed)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=277+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(seed));return bytes.toByteArray();
    }
    private static void packet(List<LiveBlockPublications.Packet> rows,byte[] body,int radius)throws IOException{
        check(rows.size()==1&&Arrays.equals(rows.getFirst().body(),body)&&rows.getFirst().radius()==radius
                &&rows.getFirst().except()==-1&&rows.getFirst().dimension().equals(DIM),"exact registered broadcast "+rows);
    }
    private record Edit(int slot,int flags,int state){}
    private static final class Attempts {
        final LiveBlockUseIngress input;final LivePlayWorld world;final StockPlayInventoryOwner inventory;
        final PlayerStatistics stats;final AtomicReference<AuthoritativeMovement.Snapshot> motion;final LiveBlockPublications pubs;
        final PlayerSaveFiles files;final UUID player;final CompoundTag prior;final Map<Integer,Integer> used=new HashMap<>();
        int seq=20,total;
        Attempts(LiveBlockUseIngress input,LivePlayWorld world,StockPlayInventoryOwner inventory,PlayerStatistics stats,
                AtomicReference<AuthoritativeMovement.Snapshot> motion,LiveBlockPublications pubs,PlayerSaveFiles files,UUID player,CompoundTag prior){
            this.input=input;this.world=world;this.inventory=inventory;this.stats=stats;this.motion=motion;this.pubs=pubs;
            this.files=files;this.player=player;this.prior=prior;
        }
        void feed(int i,Stack stack,Mode mode,boolean rose,int fill)throws IOException{
            motion.set(motion(i,mode));inventory.inventory().setMenuSlot(36,stack);use(input,i,seq++);
            expect(world,i,fill);packet(pubs.drain(),event(i,rose),64);
            accounted(stack,mode);
        }
        void accounted(Stack stack,Mode mode)throws IOException{
            int expected=mode==Mode.CREATIVE?stack.count():stack.count()-1;
            check(Objects.equals(inventory.held(),expected==0?null:new Stack(stack.item(),expected,List.of())),"one spent or creative retained");
            check(stats.value("minecraft:used",StockItemData.name(stack.item()))==used.merge(stack.item(),1,Integer::sum),"native used stat");
            total++;
            files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));
            check(Objects.equals(files.stockInventory().restore(files.load(player).orElseThrow().data()).menuSlot(36),inventory.held()),"physical item remainder");
        }
    }
    public static void main(String[] args)throws Exception{
        var available=providers();var dir=Files.createTempDirectory("stock-composter");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var player=new UUID(72,1);
        var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));var edits=new ArrayList<Edit>();
        var drawAt=new AtomicInteger();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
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
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edits.add(new Edit(slot(new BlockPos(q.x(),q.y(),q.z())),wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var random=new RandomGenerator(){
                        public long nextLong(){throw new AssertionError("no compost long draw");}
                        public float nextFloat(){throw new AssertionError("weighted provider is not a float draw");}
                        public int nextInt(int bound){
                            check(bound==100,"native weight sum");int i=drawAt.getAndIncrement();check(i<DRAWS.length,"extra provider draw");return DRAWS[i];
                        }
                    };
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){
                            check(id==1500&&(data==0||data==1)&&inventory.held()!=null,"native fill event before item consumption");
                            if(data==1)check(edits.getLast().slot==slot(p),"success event follows change");
                            pubs.levelEvent(DIM,p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(id.equals("minecraft:block.composter.ready")&&edits.getLast().equals(new Edit(slot(p),3,composter(8))),"ready after state");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        var motion=new AtomicReference<>(motion(0,Mode.SURVIVAL));var protectedAt=new AtomicBoolean();
                        var sneaking=new AtomicBoolean();
                        var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                                p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);
                        input.withPlayerEntity(1);
                        var low=available.get(30);inventory.inventory().setMenuSlot(36,low);
                        use(input,0,1); // Unbound provider.
                        blocks.bindStockCompost();protectedAt.set(true);use(input,0,2);protectedAt.set(false);
                        motion.set(motion(0,Mode.SPECTATOR));use(input,0,3);
                        motion.set(motion(0,Mode.ADVENTURE));use(input,0,4);
                        motion.set(motion(0,Mode.SURVIVAL));sneaking.set(true);use(input,0,5);sneaking.set(false);
                        var patched=new Stack(low.item(),2,List.of(new Change(Component.COMPOSTABLE,null)));
                        inventory.inventory().setMenuSlot(36,patched);use(input,0,6);check(inventory.held().equals(patched),"removed component refusal");
                        var paper=new Stack(StockItemData.id("minecraft:paper"),2,List.of());
                        inventory.inventory().setMenuSlot(36,paper);use(input,0,7);check(inventory.held().equals(paper),"noncompostable refusal");
                        inventory.inventory().setMenuSlot(36,low);motion.set(motion(6,Mode.SURVIVAL));use(input,6,8);
                        motion.set(motion(7,Mode.SURVIVAL));use(input,7,9);check(inventory.held().equals(low),"level7 taken quietly, level8 not fed");
                        check(edits.isEmpty()&&drawAt.get()==0&&pubs.drain().isEmpty()&&stats.value("minecraft:used",StockItemData.name(low.item()))==0,"nine exact refusals/quiet");
                        var a=new Attempts(input,world,inventory,stats,motion,pubs,files,player,prior);
                        a.feed(0,low,Mode.SURVIVAL,true,1);check(drawAt.get()==0,"first layer no random");
                        a.feed(0,low,Mode.SURVIVAL,true,2);a.feed(0,low,Mode.SURVIVAL,false,2);
                        a.feed(1,available.get(50),Mode.SURVIVAL,true,2);a.feed(1,available.get(50),Mode.SURVIVAL,false,2);
                        a.feed(2,available.get(65),Mode.SURVIVAL,true,2);a.feed(2,available.get(65),Mode.SURVIVAL,false,2);
                        a.feed(3,available.get(85),Mode.SURVIVAL,true,2);a.feed(3,available.get(85),Mode.SURVIVAL,false,2);
                        a.feed(4,available.get(100),Mode.CREATIVE,true,7);check(drawAt.get()==8,"constant provider no draw");
                        a.feed(5,available.get(85),Mode.SURVIVAL,true,7);
                        var held=inventory.held();use(input,5,a.seq++);check(inventory.held().equals(held)&&pubs.drain().isEmpty(),"fresh level7 quiet");
                        var always=available.get(100);motion.set(motion(8,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,always);
                        disk.refuse=true;
                        int before=edits.size();
                        try{receive(input,8,a.seq);throw new AssertionError("expected composter refusal");}
                        catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected composter storage refusal"),"exact refusal");}
                        ack(input,a.seq++);
                        check(!disk.refuse&&edits.size()==before&&pubs.drain().isEmpty()&&inventory.held().equals(always),"no early state/event/consumption on failure");
                        check(block(disk.read(CENTER).orElseThrow(),pos(8))==composter(0),"old physical composter");
                        world.flush();world.flush();expect(world,8,1);packet(pubs.drain(),event(8,true),64);a.accounted(always,Mode.SURVIVAL);
                        check(a.total==12&&drawAt.get()==DRAWS.length,"12 item uses, 9 weighted draws");
                        check(world.replace(pos(9),composter(7),3).isPresent(),"ordinary level7 onPlace");
                        for(int i:List.of(4,5,9))check(world.hasBlockTick(KIND,pos(i)),"20 tick ready at "+i);
                        check(!world.hasBlockTick(KIND,pos(7)),"no invented orphan ready");
                        age.set(5);sim.tickAt(true,age.get(),0);check(pubs.drain().isEmpty(),"not ready early");
                        for(int i=0;i<START.length;i++)expect(world,i,END[i]);
                    }else{
                        for(int i=0;i<START.length;i++)expect(world,i,END[i]);
                        var saved=files.load(player).orElseThrow().data();
                        var always=available.get(100);
                        check(Objects.equals(files.stockInventory().restore(saved).menuSlot(36),always.count()==1?null:new Stack(always.item(),always.count()-1,List.of())),"cold physical player remainder");
                        age.set(19);sim.tickAt(true,age.get(),0);check(pubs.drain().isEmpty(),"not early on reopen");
                        age.set(20);sim.tickAt(true,age.get(),0);
                        var rows=pubs.drain();var due=List.of(4,5,9);check(rows.size()==due.size(),"three actual ready sounds");
                        for(int i=0;i<due.size();i++){
                            expect(world,due.get(i),8);
                            check(Arrays.equals(rows.get(i).body(),ready(due.get(i),i+1))&&rows.get(i).radius()==16&&rows.get(i).except()==-1,"native ready body "+i);
                        }
                        expect(world,7,7);check(drawAt.get()==DRAWS.length,"ready no gameplay draw");
                    }
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                var want=pass==0?List.of(4,5,9).stream().map(i->new calcite.game.ScheduledBlockTicks.Saved(KIND,pos(i),15,0)).toList():List.of();
                check(saved.blocks().equals(want)&&saved.fluids().isEmpty(),"physical ready queue "+saved);
            }
            check(edits.equals(List.of(new Edit(0,3,composter(1)),new Edit(0,3,composter(2)),new Edit(1,3,composter(2)),
                    new Edit(2,3,composter(2)),new Edit(3,3,composter(2)),new Edit(4,3,composter(7)),new Edit(5,3,composter(7)),
                    new Edit(8,3,composter(1)),new Edit(9,3,composter(7)),new Edit(4,3,composter(8)),new Edit(5,3,composter(8)),
                    new Edit(9,3,composter(8)))),"ordered actual composter flags/state "+edits);
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("122 stock compost components, five authenticated providers, 12 actual item uses / fill packets, 9 exact weighted draws, 12 flags3 state receipts, 3 ready sounds, 9 refusals/quiet, durable player+Anvil reopen and failed-write retry");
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
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(8))==composter(1)&&block(before,pos(8))==composter(0)){
                refuse=false;throw new IOException("expected composter storage refusal");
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
