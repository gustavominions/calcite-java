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

/** Native full composter extraction through the ordinary accepted block-use path. */
public final class StockComposterHarvestTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    private static final int COUNT=6,GUARD=COUNT;
    private static final int[] START={8,8,8,8,8,8,8,7,0};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final long BODY_BASE=0xa64852583947723L,LEVEL_SEED=42421L;
    private static final Stack MEAL=new Stack(StockItemData.id("minecraft:bone_meal"),1,List.of());
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),3,List.of());
    private static final Stack APPLE=new Stack(StockItemData.id("minecraft:apple"),2,List.of());
    private static final Stack[] HELD={null,PAPER,APPLE,null,APPLE,PAPER};
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<START.length;i++){
        INITIAL.put(pos(i),composter(START[i]));INITIAL.put(pos(i).offset(0,-1,0),STONE);
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<START.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static int composter(int fill){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:composter"),
            "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(fill)))))));}
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int fill){check(world.state(pos(i)).orElseThrow()==composter(fill),"sample composter level "+i);}
    private static boolean same(float a,float b){return Float.floatToRawIntBits(a)==Float.floatToRawIntBits(b);}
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
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long levelSoundSeed(int n){return mix(n*0x9e3779b97f4a7c15L);}
    private static byte[] sound(int i)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=274+1;out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);var p=pos(i);
        out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(levelSoundSeed(i+1));return bytes.toByteArray();
    }
    private static void packet(List<LiveBlockPublications.Packet> rows,int i)throws IOException{
        check(rows.size()==1&&Arrays.equals(rows.getFirst().body(),sound(i))&&rows.getFirst().radius()==16
                &&rows.getFirst().except()==-1&&rows.getFirst().dimension().equals(DIM),"native-format registered broadcast "+i);
        check(LiveBlockPublications.packetsFor(rows,1,(d,p,l)->true,(d,p,r)->true).size()==1,"actor hearing");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->true).size()==1,"peer hearing");
        check(LiveBlockPublications.packetsFor(rows,2,(d,p,l)->true,(d,p,r)->false).isEmpty(),"outside sound radius");
    }
    private record Edit(int slot,int flags,int state){}
    private record Body(UUID uuid,Vec3 motion,float yaw,Random random){}
    private static Body bodyOracle(int id){
        var r=new Random(mix(BODY_BASE^id));var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        r.nextFloat();float yaw=r.nextFloat()*360F;
        return new Body(uuid,new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1),yaw,r);
    }
    private static void item(LiveItemEntities owner,int i,Vec3 pos){
        var row=owner.views().getLast();var body=bodyOracle(i+1);
        check(row.entity()==i+1&&row.uuid().equals(body.uuid)&&row.position().equals(pos)&&row.velocity().equals(body.motion)
                &&same(row.yaw(),body.yaw)&&row.stack().equals(MEAL),"native seeded body and meal "+i);
        check(WorldgenRandom.Legacy.fromState(owner.bodyRandomState(row.uuid()).orElseThrow()).nextLong()==body.random.nextLong(),"terminal body RNG "+i);
    }
    public static void main(String[] args)throws Exception{
        check(ScalarItemStacks.builtin().stockSoundId("minecraft:block.composter.empty")==274,"pinned registered sound");
        check(StockCompostProvider.threshold(APPLE).isPresent(),"valid stock compostable input control");
        var dir=Files.createTempDirectory("stock-composter-harvest");var disk=new Columns(dir.resolve("terrain"));var age=new AtomicLong();
        var itemDisk=new ItemEntityAnvil(dir.resolve("entities"));itemDisk.initializeIfAbsent(CENTER,List.of(),0,()->{});
        var player=new UUID(82,1);var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var savedPositions=new ArrayList<Vec3>();int seq=1;
        var levelSource=new Random(LEVEL_SEED);var levelOracle=new Random(LEVEL_SEED);var draws=new AtomicInteger();
        var levelRandom=new RandomGenerator(){
            public float nextFloat(){draws.incrementAndGet();return levelSource.nextFloat();}
            public long nextLong(){throw new AssertionError("native extractProduce uses only level float draws");}
            public double nextDouble(){throw new AssertionError("no position double draw");}
            public int nextInt(int bound){throw new AssertionError("no compost feeding draw at level 8");}
        };
        List<CompoundTag> physicalItems=List.of();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var iref=new LiveItemEntities[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));var protection=new AtomicBoolean();var sneaking=new AtomicBoolean();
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
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());
                        int i=slot(at);edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable composter publication");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        check(iref[0].views().size()==i+1&&draws.get()==2*(i+1),"native produce before outward empty state "+i);
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("native direct produce only");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no fill or other level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(edits.getLast().equals(new Edit(i,3,composter(0)))&&id.equals("minecraft:block.composter.empty"),"native registered empty sound after outward state");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },levelRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var shapes=MovementShapeCatalog.builtin();var ids=new StockEntityIds();
                    var owner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),itemDisk,ids,()->{throw new AssertionError("native seeded UUID");});
                    owner.bindBodySeeds(new RegionCounters.Seeds(BODY_BASE,0),()->0L);owner.activate(CENTER);iref[0]=owner;
                    if(pass==1){
                        for(int i=0;i<COUNT;i++)expect(world,i,0);for(int i=COUNT;i<START.length;i++)expect(world,i,START[i]);
                        check(owner.views().size()==COUNT&&itemDisk.read(CENTER).entities().equals(physicalItems),"cold physical meal item rows");
                        for(int i=0;i<COUNT;i++){
                            var v=owner.views().get(i);var b=bodyOracle(i+1);
                            check(v.uuid().equals(b.uuid)&&v.position().equals(savedPositions.get(i))&&v.velocity().equals(b.motion)&&v.stack().equals(MEAL)&&same(v.yaw(),b.yaw),"cold body persisted "+i);
                        }
                        owner.flush(2,()->{});check(itemDisk.read(CENTER).entities().equals(physicalItems),"cold entity rows unchanged");continue;
                    }
                    check(owner.views().isEmpty(),"empty physical item owner");
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,p->true,p->protection.get(),box->true,hand->{},owner,false,shapes,player);
                    input.withPlayerEntity(1);
                    use(input,GUARD,seq++,0);check(edits.isEmpty(),"unbound stock extraction guard");blocks.bindStockCompost();
                    var missing=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,p->true,p->false,box->true,hand->{},null,false,shapes,player);
                    missing.withPlayerEntity(1);use(missing,GUARD,seq++,0);check(edits.isEmpty(),"missing seeded physical owner refuses");
                    protection.set(true);use(input,GUARD,seq++,0);protection.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    inventory.inventory().setMenuSlot(36,PAPER);sneaking.set(true);use(input,GUARD,seq++,0);sneaking.set(false);inventory.inventory().setMenuSlot(36,null);
                    motion.set(motion(7,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,APPLE);use(input,7,seq++,0);
                    check(inventory.held().equals(APPLE)&&world.state(pos(7)).orElseThrow()==composter(7),"level 7 compostable quiet, not harvested");
                    motion.set(motion(8,Mode.SURVIVAL));inventory.inventory().setMenuSlot(36,null);use(input,8,seq++,0);
                    check(edits.isEmpty()&&pubs.drain().isEmpty()&&draws.get()==0&&owner.views().isEmpty(),"nine refusal/quiet cases no effects");
                    for(int i=0;i<COUNT;i++){
                        motion.set(motion(i,i<3?Mode.SURVIVAL:Mode.CREATIVE));inventory.inventory().setMenuSlot(36,HELD[i]);
                        expected.add(new Edit(i,3,composter(0)));
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected composter harvest write refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected composter harvest refusal"),"specific failure");}
                            ack(input,seq++);
                            check(!disk.refuse&&edits.isEmpty()&&owner.views().isEmpty()&&draws.get()==0&&pubs.drain().isEmpty(),"no early produce/RNG/sound on failed empty state");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==composter(8),"old physical composter");world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,0);check(edits.equals(expected)&&Objects.equals(inventory.held(),HELD[i]),"native no held effect "+i);packet(pubs.drain(),i);
                        var p=pos(i);double dx=(levelOracle.nextFloat()-.5f)*.7f,dz=(levelOracle.nextFloat()-.5f)*.7f;
                        var at=new Vec3(p.x()+.5+dx,p.y()+1.01,p.z()+.5+dz);savedPositions.add(at);item(owner,i,at);
                        inventory.inventory().setMenuSlot(36,null);use(input,i,seq++,0);check(owner.views().size()==i+1&&pubs.drain().isEmpty(),"empty composter cannot extract again");
                    }
                    check(draws.get()==COUNT*2&&levelSource.nextLong()==levelOracle.nextLong(),"precisely 2 native f32 draws per accepted harvest");
                    check(stats.takeScored().isEmpty(),"no harvest item/stat awards");
                    owner.flush(1,()->{});physicalItems=itemDisk.read(CENTER).entities();check(physicalItems.size()==COUNT,"physical meal entity rows");
                    for(int i=0;i<COUNT;i++){
                        var row=physicalItems.get(i).children();check(StockItemData.fromSavedPlay((CompoundTag)row.get("Item")).stack().equals(MEAL),"exact persisted bone meal "+i);
                        check(row.get("PickupDelay").equals(new ShortTag((short)10)),"native default pickup delay "+i);
                    }
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented timers");
            }
            check(edits.equals(expected)&&edits.size()==COUNT,"exact harvest receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("native full composter: 6 actual flags3 extractions and 6 seeded bone meal entities before outward state, 12 exact f32 offsets, 6 registered empty sound bodies after state, 9 controls + 6 repeat-silent empty uses, failed-write retry and cold terrain/entity Anvil reopen");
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
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==composter(0)&&block(before,pos(0))==composter(8)){
                refuse=false;throw new IOException("expected composter harvest refusal");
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
