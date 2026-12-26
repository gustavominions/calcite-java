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

/** Already-lightable virtual stock block fire-charge use, never new fire placement. */
public final class StockChargeLightTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final String[] COLORS={"","white_","orange_","magenta_","light_blue_","yellow_","lime_","pink_","gray_","light_gray_","cyan_","purple_","blue_","brown_","green_","red_","black_"};
    private static final String[] FACING={"north","east","south","west"};
    private static final int CANDLES=68,CAKES=85,COUNT=101,GUARD=COUNT,WET_CANDLE=COUNT+1,WET_CAMP=COUNT+2,ACTIVE_CAMP=COUNT+3,LIT=COUNT+4,TOTAL=COUNT+5;
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final Stack CHARGE=new Stack(StockItemData.id("minecraft:fire_charge"),2,List.of());
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
    private static final long RAND=42421L;
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{
        for(int i=0;i<COLORS.length;i++){
            check(R.blockName(1044+i).equals("minecraft:"+COLORS[i]+"candle"),"pinned candle block tag");
            check(R.blockName(1061+i).equals("minecraft:"+COLORS[i]+"candle_cake"),"pinned candle cake block tag");
        }
        check(R.blockName(959).equals("minecraft:campfire")&&R.blockName(960).equals("minecraft:soul_campfire"),"pinned campfire tag");
        for(int i=0;i<TOTAL;i++){
            INITIAL.put(pos(i),initial(i));INITIAL.put(pos(i).offset(0,-1,0),STONE);
        }
    }
    private static BlockPos pos(int i){return i<COUNT?new BlockPos(1+(i%13),6,2+(i/13)):new BlockPos(2+3*(i-COUNT),22,4);}
    private static int slot(BlockPos pos){for(int i=0;i<TOTAL;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int state(int i,boolean lit,boolean wet){
        if(i==GUARD||i==WET_CANDLE||i==LIT)i=0;
        if(i==WET_CAMP||i==ACTIVE_CAMP)i=CAKES;
        String name;var p=new LinkedHashMap<String,Tag>();p.put("lit",new StringTag(Boolean.toString(lit)));
        if(i<CANDLES){name=COLORS[i/4]+"candle";p.put("candles",new StringTag(Integer.toString(i%4+1)));p.put("waterlogged",new StringTag(Boolean.toString(wet)));}
        else if(i<CAKES){name=COLORS[i-CANDLES]+"candle_cake";}
        else {int c=i-CAKES;name=c<8?"campfire":"soul_campfire";
            p.put("facing",new StringTag(FACING[(c/2)%4]));p.put("signal_fire",new StringTag(Boolean.toString((c&1)==1)));p.put("waterlogged",new StringTag(Boolean.toString(wet)));}
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int initial(int i){return state(i,i==LIT,i==WET_CANDLE||i==WET_CAMP);}
    private static boolean campfire(int i){return i>=CAKES&&i<COUNT||i==WET_CAMP||i==ACTIVE_CAMP;}
    private static CompoundTag row(int i){var p=pos(i);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:campfire"));f.put("x",new IntTag(p.x()));f.put("y",new IntTag(p.y()));f.put("z",new IntTag(p.z()));
        var contents=i==ACTIVE_CAMP?new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)0),"id",new StringTag("minecraft:porkchop"),"count",new IntTag(1))))):new ListTag(0,List.of());
        f.put("Items",contents);f.put("CookingTimes",new IntArrayTag(new int[]{0,0,0,0}));f.put("CookingTotalTimes",new IntArrayTag(new int[]{0,0,0,0}));
        return new CompoundTag(f);
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int s){check(world.state(pos(i)).orElseThrow()==s,"sample state "+i);}
    private static int used(PlayerStatistics s){return s.value("minecraft:used","minecraft:fire_charge");}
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
    private static byte[] sound(int i,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=458+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);
        out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(i+1));return bytes.toByteArray();
    }
    private static void packet(List<LiveBlockPublications.Packet> rows,int i,float pitch)throws IOException{
        check(rows.size()==1&&Arrays.equals(rows.getFirst().body(),sound(i,pitch))&&rows.getFirst().radius()==16
                &&rows.getFirst().except()==-1&&rows.getFirst().dimension().equals(DIM),"exact registered broadcast "+i);
        check(LiveBlockPublications.packetsFor(rows,1,(d,p,l)->true,(d,p,r)->true).size()==1,"actor hearing");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->true).size()==1,"peer hearing");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->false).isEmpty(),"outside sound radius");
    }
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        check(ScalarItemStacks.builtin().stockSoundId("minecraft:item.firecharge.use")==458,"pinned registered sound");
        try(var resource=StockChargeLightTest.class.getResourceAsStream("stock-lightable-tags.tsv")){
            if(resource==null)throw new AssertionError("source block tag fixture");
            var rows=new String(resource.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();check(rows.size()==3,"three tag files");
            for(int j=0;j<3;j++){
                var parts=rows.get(j).split("\t");var expected=new ArrayList<String>();
                if(j==0||j==1)for(var c:COLORS)expected.add("minecraft:"+c+"candle"+(j==1?"_cake":""));
                else expected.addAll(List.of("minecraft:campfire","minecraft:soul_campfire"));
                String digest=switch(j){case 0->"dc2341cd97a3d8dc1df1d442bacb0a911d1f81c25df08710eea0d7253415f345";
                    case 1->"6074402049e9768ee880ce88e7a00a8382ac0190b95a0534fea33b370b8c9289";default->"32cb4dd3346afa7bf10901cb37304e6208e6c10dd63c88b1767d693d27b22c1d";};
                check(parts[1].equals(digest)
                        &&Arrays.asList(parts[2].split(",")).equals(expected),"authenticated tag members "+j);
            }
        }
        var dir=Files.createTempDirectory("stock-charge-light");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(dir);var player=new UUID(84,1);
        var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
        var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var order=new ArrayList<String>();var want=new ArrayList<String>();int seq=1;
        var random=new Random(RAND);var oracle=new Random(RAND);var draws=new AtomicInteger();
        var levelRandom=new RandomGenerator(){
            public float nextFloat(){draws.incrementAndGet();return random.nextFloat();}
            public long nextLong(){throw new AssertionError("only two native f32 pitch draws");}
            public double nextDouble(){throw new AssertionError("no double draw for charge pitch");}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=statFiles.load(player,true).orElseGet(()->new PlayerStatistics(true));inventory.bindStatistics(stats);
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block ticks");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid ticks");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());var i=slot(at);
                        edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));order.add("edit "+i);
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable lit publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        check(inventory.held().equals(CHARGE)&&used(stats)==i,"native spend/stat after state");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("no drop");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(edits.size()==i&&used(stats)==i&&draws.get()==2*(i+1),"native charge sound before outward state");order.add("sound "+i);
                            try{check(block(disk.read(CENTER).orElseThrow(),p)==state(i,true,false),"durable lit state even before outward sound");}
                            catch(IOException failure){throw new UncheckedIOException(failure);}
                            check(id.equals("minecraft:item.firecharge.use")&&inventory.held().equals(CHARGE),"charged sound before handover");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },levelRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==1){
                        for(int i=0;i<COUNT;i++)expect(world,i,state(i,true,false));for(int i=COUNT;i<TOTAL;i++)expect(world,i,initial(i));
                        for(int i=CAKES;i<TOTAL;i++)if(campfire(i))check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"cold exact campfire row "+i);
                        check(used(stats)==COUNT&&files.stockInventory().restore(files.load(player).orElseThrow().data()).menuSlot(36).equals(CHARGE),"cold actual item and stat");continue;
                    }
                    var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,p->true,p->protection.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),player);
                    input.withPlayerEntity(1);inventory.inventory().setMenuSlot(36,CHARGE);
                    use(input,GUARD,seq++,0);blocks.bindStockCakeCandles(); // unbound
                    protection.set(true);use(input,GUARD,seq++,0);protection.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    inventory.inventory().setMenuSlot(36,PAPER);use(input,GUARD,seq++,0);
                    var patched=new Stack(CHARGE.item(),2,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(64))));
                    inventory.inventory().setMenuSlot(36,patched);use(input,GUARD,seq++,0);check(inventory.held().equals(patched),"unsupported patch retained");
                    inventory.inventory().setMenuSlot(36,CHARGE);
                    for(int i=WET_CANDLE;i<TOTAL;i++){motion.set(motion(i,Mode.SURVIVAL));use(input,i,seq++,0);expect(world,i,initial(i));}
                    check(used(stats)==0&&draws.get()==0&&edits.isEmpty()&&pubs.drain().isEmpty(),"11 controls no state/RNG/stat");
                    for(int i=0;i<COUNT;i++){
                        var mode=i%4==0?Mode.CREATIVE:Mode.SURVIVAL;if(i==0)mode=Mode.SURVIVAL;
                        motion.set(motion(i,mode));inventory.inventory().setMenuSlot(36,CHARGE);if(i==1)sneaking.set(true);
                        expected.add(new Edit(i,3,state(i,true,false)));want.add("sound "+i);want.add("edit "+i);
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected charge lighting storage refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected charge light refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.isEmpty()&&draws.get()==0&&used(stats)==0&&pubs.drain().isEmpty()&&inventory.held().equals(CHARGE),"no early pitch/sound/state/spend");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==state(i,false,false),"old physical unlit state");world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        sneaking.set(false);expect(world,i,state(i,true,false));check(edits.equals(expected)&&order.equals(want),"native sound/state order "+i);
                        float pitch=(oracle.nextFloat()-oracle.nextFloat())*.2f+1f;packet(pubs.drain(),i,pitch);
                        check(inventory.held().equals(new Stack(CHARGE.item(),mode==Mode.CREATIVE?2:1,List.of()))&&used(stats)==i+1,"native spend/stat or creative retain "+i);
                        if(campfire(i))check(world.blockEntity(pos(i)).orElseThrow().equals(row(i)),"exact campfire row "+i);
                    }
                    check(draws.get()==2*COUNT&&random.nextLong()==oracle.nextLong()&&stats.takeScored().size()==COUNT,"202 exact pitch draws and 101 actual item use awards");
                    files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));statFiles.save(player,stats);
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==COUNT&&order.equals(want),"exact in-place charge receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("authenticated 3 stock lightable block tags: 101 actual flags3 in-place game fire-charge uses (68 candles, 17 cakes, 16 empty campfires), 202 exact f32 pitch draws and 101 registered sound bodies before state, 101 ITEM_USED, 11 controls, failed-write retry and cold player/stat/Anvil reopen");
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
                    int section=y;if(p.equals(CENTER))INITIAL.forEach((at,s)->{if((at.y()>>4)==section)palette.set(at.x(),at.y()&15,at.z(),s);});
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(CENTER)){var rows=new ArrayList<Tag>();for(int i=CAKES;i<TOTAL;i++)if(campfire(i))rows.add(row(i));f.put("block_entities",new ListTag(10,rows));}
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==state(0,true,false)&&block(before,pos(0))==state(0,false,false)){
                refuse=false;throw new IOException("expected charge light refusal");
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
