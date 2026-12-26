package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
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

/** CAL-310 real block-use admission + named loot and physical harvest. */
public final class StockBerryHarvestTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final int VARIANTS=29,COUNT=VARIANTS*2,GUARD=COUNT,YOUNG=COUNT+1,BONEMEAL=COUNT+2,BARE=COUNT+3,TOTAL=COUNT+4;
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone")),
        DIRT=R.blockStates().decode(new StringTag("minecraft:dirt"));
    private static final Stack PAPER=new Stack(StockItemData.id("minecraft:paper"),1,List.of()),
        BONE=new Stack(StockItemData.id("minecraft:bone_meal"),1,List.of());
    private static final long BODY_BASE=0xa64852583947723L,LEVEL_SEED=42421L,LOOT_SEED=109379827217178L;
    private static final Map<BlockPos,Integer> INITIAL=new LinkedHashMap<>();
    static{for(int i=0;i<TOTAL;i++){
        INITIAL.put(pos(i),initial(i));INITIAL.put(pos(i).offset(0,sweet(i)?-1:1,0),sweet(i)?DIRT:STONE);
    }}
    private static BlockPos pos(int i){int k=i%49;return new BlockPos(1+2*(k%7),6+16*(i/49),1+2*(k/7));}
    private static int slot(BlockPos pos){for(int i=0;i<TOTAL;i++)if(pos(i).equals(pos))return i;throw new AssertionError("unexpected edit "+pos);}
    private static boolean sweet(int i){return i==YOUNG||i==BONEMEAL||i==GUARD||i<COUNT&&i%VARIANTS<2;}
    private static int variant(int i){return i<COUNT?i%VARIANTS:i==GUARD?1:i==BONEMEAL?0:i==YOUNG?-1:2;}
    private static int state(int i,boolean picked){
        int v=variant(i);
        String name=sweet(i)?"sweet_berry_bush":v==28?"cave_vines_plant":"cave_vines";
        var props=new LinkedHashMap<String,Tag>();
        if(sweet(i))props.put("age",new StringTag(Integer.toString(picked?1:v+2)));
        else{
            if(v!=28)props.put("age",new StringTag(Integer.toString(v-2)));
            props.put("berries",new StringTag(Boolean.toString(!picked&&i!=BARE)));
        }
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static int initial(int i){return state(i,false);}
    private static int next(int i){return state(i,true);}
    private static String sequence(int i){return "minecraft:harvest/"+(sweet(i)?"sweet_berry_bush":"cave_vine");}
    private static String sound(int i){return sweet(i)?"minecraft:block.sweet_berry_bush.pick_berries":"minecraft:block.cave_vines.pick_berries";}
    private static List<Stack> rolled(int i,SavedRandomSequences oracle){
        String name=sweet(i)?"minecraft:sweet_berries":"minecraft:glow_berries";
        int item=StockItemData.id(name);
        if(!sweet(i)){
            oracle.ensure(sequence(i));return List.of(new Stack(item,1,List.of()));
        }
        int count=1+oracle.draw(sequence(i),2);
        return variant(i)==1?List.of(new Stack(item,1,List.of()),new Stack(item,count,List.of())):List.of(new Stack(item,count,List.of()));
    }
    private static int block(ChunkNbtDocument doc,BlockPos p)throws IOException{
        return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void expect(LivePlayWorld world,int i,int state){check(world.state(pos(i)).orElseThrow()==state,"sample berry state "+i);}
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
    private record Edit(int slot,int flags,int state){}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private record Body(UUID uuid,Vec3 motion,float yaw,Random random){}
    private static Body bodyOracle(int id){
        var r=new Random(mix(BODY_BASE^id));var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
        r.nextFloat();float yaw=r.nextFloat()*360F;
        return new Body(uuid,new Vec3(r.nextDouble()*.2-.1,.2,r.nextDouble()*.2-.1),yaw,r);
    }

    private record Drop(Stack stack,Vec3 pos){}
    private static void item(LiveItemEntities owner,int i,Drop want){
        var row=owner.views().get(i);var body=bodyOracle(i+1);
        check(row.entity()==i+1&&row.uuid().equals(body.uuid)&&row.position().equals(want.pos)&&row.velocity().equals(body.motion)
                &&same(row.yaw(),body.yaw)&&row.stack().equals(want.stack),"native seeded body and berry stack "+i);
        check(WorldgenRandom.Legacy.fromState(owner.bodyRandomState(row.uuid()).orElseThrow()).nextLong()==body.random.nextLong(),"terminal body RNG "+i);
    }
    private static byte[] packet(int i,float pitch)throws IOException{
        var out=new ByteArrayOutputStream();var w=new DataOutputStream(out);
        int v=(sweet(i)?1109:235)+1;w.writeByte(120);
        while((v&~127)!=0){w.writeByte(v|128);v>>>=7;}
        w.writeByte(v);w.writeByte(4);var p=pos(i);
        w.writeInt(p.x()*8+4);w.writeInt(p.y()*8+4);w.writeInt(p.z()*8+4);
        w.writeFloat(1f);w.writeFloat(pitch);w.writeLong(mix((i+1)*0x9e3779b97f4a7c15L));
        return out.toByteArray();
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=2)throw new IllegalArgumentException("pinned registry export and official bundle");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));var baseLoot=StockBlockLoot.load(Path.of(args[1]),registry);
        check(ScalarItemStacks.builtin().stockSoundId(sound(0))==1109&&ScalarItemStacks.builtin().stockSoundId(sound(2))==235,"pinned sound registry");
        for(int i=0;i<COUNT;i++)check(!baseLoot.supportsBerryHarvest(initial(i)),"detached loot rejected");
        try{baseLoot.namedDrops(sequence(0),null,new Random(0));throw new AssertionError("no detached command BLOCK_INTERACT");}catch(StockBlockLoot.UnsupportedLoot expected){}
        var sequences=SavedRandomSequences.load(LOOT_SEED,Optional.empty());var oracleSequences=SavedRandomSequences.load(LOOT_SEED,Optional.empty());
        var loot=baseLoot.withSequences(()->sequences);
        var dir=Files.createTempDirectory("stock-berry-harvest");var disk=new Columns(dir.resolve("terrain"));var age=new AtomicLong();
        var itemDisk=new ItemEntityAnvil(dir.resolve("entities"));itemDisk.initializeIfAbsent(CENTER,List.of(),0,()->{});
        var player=new UUID(86,1);var edits=new ArrayList<Edit>();var expected=new ArrayList<Edit>();var drops=new ArrayList<Drop>();int seq=1;
        var random=new Random(LEVEL_SEED);var oracle=new Random(LEVEL_SEED);var floats=new AtomicInteger();var doubles=new AtomicInteger();int offsets=0;
        var levelRandom=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level RNG");}
            public float nextFloat(){floats.incrementAndGet();return random.nextFloat();}
            public double nextDouble(){doubles.incrementAndGet();return random.nextDouble();}
        };
        List<CompoundTag> physicalItems=List.of();
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var itemRef=new LiveItemEntities[1];
                var inventory=new StockPlayInventoryOwner(null,0,()->true);var motion=new AtomicReference<>(motion(GUARD,Mode.SURVIVAL));
                var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                var rule=new AtomicBoolean(true);var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var pendingCount=new AtomicInteger();var sounds=new AtomicInteger();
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
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());var at=new BlockPos(q.x(),q.y(),q.z());int i=slot(at);
                        check(sounds.get()==i+1&&itemRef[0].views().size()==pendingCount.get(),"native drops and sound before outward edit");
                        edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                        try{check(block(disk.read(CENTER).orElseThrow(),at)==e.block().stateId(),"durable flags2 block receipt");}
                        catch(IOException failure){throw new UncheckedIOException(failure);}
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("berry owner rolls exact interaction loot");}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("no level event");}
                        public void sound(BlockPos p,String id){throw new AssertionError("registered holder only");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid effect");}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            int i=slot(p);check(sounds.getAndIncrement()==i&&edits.size()==i&&itemRef[0].views().size()==pendingCount.get(),"native pop_resource then sound");
                            check(id.equals(StockBerryHarvestTest.sound(i)),"source sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },levelRandom,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var shapes=MovementShapeCatalog.builtin();var ids=new StockEntityIds();
                    var owner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),itemDisk,ids,()->{throw new AssertionError("native seeded UUID");});
                    owner.bindBodySeeds(new RegionCounters.Seeds(BODY_BASE,0),()->0L);owner.activate(CENTER);itemRef[0]=owner;
                    if(pass==1){
                        for(int i=0;i<COUNT;i++)expect(world,i,next(i));for(int i=COUNT;i<TOTAL;i++)expect(world,i,initial(i));
                        check(itemDisk.read(CENTER).entities().equals(physicalItems)&&owner.views().size()==drops.size(),"cold physical berry item rows");
                        for(int i=0;i<drops.size();i++){
                            var row=owner.views().get(i);var b=bodyOracle(i+1);var want=drops.get(i);
                            check(row.uuid().equals(b.uuid)&&row.position().equals(want.pos)&&row.velocity().equals(b.motion)
                                    &&same(row.yaw(),b.yaw)&&row.stack().equals(want.stack),"cold physical berry body "+i);
                        }
                        owner.flush(2,()->{});check(itemDisk.read(CENTER).entities().equals(physicalItems),"unchanged cold entity rows");
                        continue;
                    }
                    var protectedAt=new AtomicBoolean();
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->protectedAt.get(),box->true,hand->{},owner,false,shapes,player);
                    input.withPlayerEntity(1);input.withCakeLoot(loot,rule::get);
                    use(input,GUARD,seq++,0);blocks.bindStockCakeCandles();
                    var missing=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,p->true,p->false,box->true,hand->{},null,false,shapes,player);
                    missing.withPlayerEntity(1);missing.withCakeLoot(loot,rule::get);use(missing,GUARD,seq++,0);
                    protectedAt.set(true);use(input,GUARD,seq++,0);protectedAt.set(false);
                    motion.set(motion(GUARD,Mode.SPECTATOR));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.ADVENTURE));use(input,GUARD,seq++,0);
                    motion.set(motion(GUARD,Mode.SURVIVAL));use(input,GUARD,seq++,1);
                    motion.set(motion(YOUNG,Mode.SURVIVAL));use(input,YOUNG,seq++,0);
                    motion.set(motion(BARE,Mode.SURVIVAL));use(input,BARE,seq++,0);
                    inventory.inventory().setMenuSlot(36,BONE);motion.set(motion(BONEMEAL,Mode.SURVIVAL));use(input,BONEMEAL,seq++,0);
                    check(inventory.held().equals(BONE),"native lower-age bone meal passes harvest");
                    check(edits.isEmpty()&&owner.views().isEmpty()&&pubs.drain().isEmpty()&&floats.get()==0&&doubles.get()==0&&sequences.packed().equals(oracleSequences.packed()),"9 controls no changes or RNG");
                    for(int i=0;i<COUNT;i++){
                        check(loot.supportsBerryHarvest(initial(i))&&StockBerryHarvest.next(initial(i))==next(i),"stock source state and loot table");
                        motion.set(motion(i,(i&1)==0?Mode.SURVIVAL:Mode.CREATIVE));rule.set(i<VARIANTS);
                        Stack held=sweet(i)?variant(i)==1?BONE:PAPER:null;inventory.inventory().setMenuSlot(36,held);
                        var want=rolled(i,oracleSequences);
                        for(var stack:want){
                            var p=pos(i);var at=new Vec3(p.x()+.5+(oracle.nextDouble()*.5-.25),p.y()+.5+(oracle.nextDouble()*.5-.25)-.125,p.z()+.5+(oracle.nextDouble()*.5-.25));
                            if(rule.get())drops.add(new Drop(stack,at));offsets+=3;
                        }
                        float pitch=sweet(i)?.8f+oracle.nextFloat()*.4f:oracle.nextFloat()*(1.2f-.8f)+.8f;
                        pendingCount.set(drops.size());expected.add(new Edit(i,2,next(i)));
                        if(i==0){
                            disk.refuse=true;
                            try{receive(input,i,seq,0);throw new AssertionError("expected storage refusal");}
                            catch(UncheckedIOException failure){check(failure.getCause().getMessage().contains("expected berry refusal"),"specific failure");}
                            ack(input,seq++);check(!disk.refuse&&edits.isEmpty()&&owner.views().isEmpty()&&floats.get()==0&&doubles.get()==0&&pubs.drain().isEmpty(),"no early drop/sound");
                            check(sequences.packed().equals(SavedRandomSequences.load(LOOT_SEED,Optional.empty()).packed()),"no early named sequence");
                            check(block(disk.read(CENTER).orElseThrow(),pos(i))==initial(i),"old physical berry state");world.flush();world.flush();
                        }else use(input,i,seq++,0);
                        expect(world,i,next(i));check(edits.equals(expected)&&sounds.get()==i+1&&owner.views().size()==drops.size(),"actual harvest state and item count");
                        check(Objects.equals(held,inventory.held())&&stats.takeScored().isEmpty(),"native harvest does not spend item or award ITEM_USED");
                        var body=pubs.drain();check(body.size()==1&&Arrays.equals(body.getFirst().body(),packet(i,pitch))&&body.getFirst().except()==-1&&body.getFirst().radius()==16,"exact source packet");
                        check(sequences.packed().equals(oracleSequences.packed())&&floats.get()==i+1&&doubles.get()==offsets,"exact named and level RNG sequence");
                        for(int j=0;j<drops.size();j++)item(owner,j,drops.get(j));
                        use(input,i,seq++,0);check(edits.equals(expected)&&pubs.drain().isEmpty()&&floats.get()==i+1&&doubles.get()==offsets,"no repeated harvest");
                    }
                    check(random.nextLong()==oracle.nextLong(),"terminal level RNG");
                    owner.flush(1,()->{});physicalItems=itemDisk.read(CENTER).entities();
                    check(physicalItems.size()==drops.size(),"all native physical berry bodies");
                    for(int i=0;i<drops.size();i++){
                        var row=physicalItems.get(i).children();check(StockItemData.fromSavedPlay((CompoundTag)row.get("Item")).stack().equals(drops.get(i).stack),"exact saved berry stack");
                    }
                }
                var queues=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());check(queues.blocks().isEmpty()&&queues.fluids().isEmpty(),"no invented queues");
            }
            check(edits.equals(expected)&&edits.size()==COUNT,"58 actual flags2 receipts");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println(COUNT+" actual stock berry harvests, "+offsets+" exact level offset draws, "+COUNT+" f32 pitches and registered sound packets, "+drops.size()+" physical seeded drops, 2 exact named sequences, 9 controls/repeat silence, failed-write retry and cold Anvil reopen");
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
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            if(refuse&&p.equals(CENTER)&&block(after,pos(0))==next(0)&&block(before,pos(0))==initial(0)){
                refuse=false;throw new IOException("expected berry refusal");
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
