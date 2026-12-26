package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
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

/** Copper trapdoor manual toggle and bounded dry stock item transforms through UseItemOn. */
public final class StockCopperTrapdoorTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    // Separate Calx builtin registry ordinals: block (registry 5), click_off (registry 1); click_on follows it.
    private static final int[] TYPES={1198,1199,1200,1201,1202,1203,1204,1205,1200};
    private static final int[] OFF={312,312,312,312,312,312,312,312,312};
    private static final int PLAYER=73,NEAR=86;
    private static final Stack AXE=stack("iron_axe",1),HONEY=stack("honeycomb",5);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final float[] DRAWS={0f,.25f,.5f,.75f,Math.nextDown(1f),.125f,.875f,.375f,.625f};
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static {for(int i=0;i<TYPES.length;i++){
        var p=pos(i);INITIAL.put(p,trapdoor(i,initial(i)));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<TYPES.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static boolean initial(int i){return (i&1)!=0;}
    private static boolean wet(int i){return i==8;}
    private static int trapdoor(int i,boolean on){return trapdoor(i,TYPES[i],on);}
    private static int trapdoor(int i,int type,boolean on){
        var props=new CompoundTag(Map.of("half",new StringTag((i&2)==0?"bottom":"top"),
                "facing",new StringTag(List.of("north","south","west","east").get(i%4)),
                "powered",new StringTag(Boolean.toString(i%3!=0)),
                "waterlogged",new StringTag(Boolean.toString(wet(i))),
                "open",new StringTag(Boolean.toString(on))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(type)),"properties",props)));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static Stack stack(String name,int n){return new Stack(StockItemData.id("minecraft:"+name),n,List.of());}
    private static int damage(Stack s){return ((NumberValue)ITEMS.effective(s,Component.DAMAGE)).value();}
    private static Stack damaged(int n){return new Stack(AXE.item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(n))));}
    private static byte[] sound(int slot,int sound,int n,float pitch)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);int v=sound+1;
        out.writeByte(120);while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}out.writeByte(v);out.writeByte(4);
        var p=pos(slot);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(pitch);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private static byte[] event(int slot,int kind)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);var p=pos(slot);
        out.writeByte(48);out.writeInt(kind);out.writeLong(((long)p.x()<<38)|((long)p.z()<<12)|p.y());out.writeInt(0);out.writeBoolean(false);return bytes.toByteArray();
    }
    private static void packets(List<LiveBlockPublications.Packet> rows,int slot,List<byte[]> expected)throws IOException{
        check(rows.size()==expected.size(),"packet count "+rows.size());
        for(int j=0;j<rows.size();j++){
            var row=rows.get(j);check(row.except()==PLAYER&&row.column().equals(CENTER)&&row.dimension().equals(DIM),"actor/dim");
            var p=pos(slot);boolean sound=expected.get(j)[0]==120;
            check(row.radius()==(sound?16:64)&&row.effect().equals(new Vec3(p.x()+(sound?.5:0),p.y()+(sound?.5:0),p.z()+(sound?.5:0))),"native range origin");
            check(Arrays.equals(row.body(),expected.get(j)),"raw body");
        }
        check(LiveBlockPublications.packetsFor(rows,PLAYER,(d,p,l)->true,(d,p,r)->true).isEmpty(),"actor excluded");
        check(LiveBlockPublications.packetsFor(rows,NEAR,(d,p,l)->true,(d,p,r)->true).size()==rows.size(),"near accepted");
        check(LiveBlockPublications.packetsFor(rows,NEAR,(d,p,l)->true,(d,p,r)->false).isEmpty(),"far excluded");
    }
    private static void projectionTable(){
        int n=0,yes=0;
        for(int i=0;i<8;i++)for(int f=0;f<4;f++)for(boolean h:List.of(false,true))for(boolean o:List.of(false,true))for(boolean p:List.of(false,true)){
            var props=new CompoundTag(Map.of("half",new StringTag(h?"top":"bottom"),"facing",new StringTag(List.of("north","south","west","east").get(f)),
                    "powered",new StringTag(""+p),"open",new StringTag(""+o),"waterlogged",new StringTag("false")));
            int original=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(1198+i)),"properties",props)));
            for(var held:List.of(HONEY,AXE)){
                var plan=LiveCopperTrapdoorTransforms.plan(original,held);int target=held==HONEY?(i<4?i+4:-1):(i==0?-1:i>=4?i-4:i-1);
                if(target<0)check(plan==null,"source absent");else {
                    int want=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(1198+target)),"properties",props)));
                    check(plan!=null&&plan.state()==want,"source copy_properties "+i+" "+held+" "+plan+" dmg="+ITEMS.effective(held,Component.DAMAGE)+" transform="+ITEMS.effective(held,Component.BLOCK_TRANSFORMER));yes++;
                }n++;
            }
        }
        check(n==512&&yes==352,"projection rows");
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,BlockPos p,int sequence)throws IOException{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.125f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(sequence)),"accepted/corrected sequence acknowledged");
    }
    public static void main(String[] args)throws Exception{
        projectionTable();
        var dir=Files.createTempDirectory("stock-copper-trapdoor");var disk=new Columns(dir);
        var age=new AtomicLong();var draws=new AtomicInteger();int[] finalTypes=TYPES.clone();
        var random=new RandomGenerator(){
            public long nextLong(){throw new AssertionError("unexpected level long draw");}
            public float nextFloat(){int n=draws.getAndIncrement();check(n<TYPES.length,"extra level float");return DRAWS[n];}
        };
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);
                var editFlags=new ArrayList<Integer>();var drained=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){
                                    check(t.tick().kind()==1&&t.tick().trigger()==5&&t.tick().priority()==0,"water queue");drained.add(slot(t.tick().position()));
                                }
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        editFlags.add(wref[0].updateFlags());
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError("generic event");}
                        public void eventFrom(BlockPos p,int id,int data,int except){pubs.levelEventFrom(DIM,p,id,data,except);}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong(),except);
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    if(pass==0){
                        var motion=new AtomicReference<>(motion(pos(0),Mode.SURVIVAL));var protectedAt=new AtomicBoolean();var sneaking=new AtomicBoolean();
                        var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                        var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,sneaking::get,0,32,
                                p->true,p->protectedAt.get(),box->true,hand->{},null,false,MovementShapeCatalog.builtin(),new UUID(0,PLAYER));
                        input.withPlayerEntity(PLAYER);int seq=1,n=0;
                        // Not crouching: empty-hand block behavior wins before item transform.
                        inventory.inventory().setMenuSlot(36,HONEY);
                        for(int i=0;i<TYPES.length;i++){
                            motion.set(motion(pos(i),Mode.SURVIVAL));use(input,pos(i),seq++);
                            check(world.state(pos(i)).orElseThrow()==trapdoor(i,!initial(i))&&HONEY.equals(inventory.held()),"manual toggle only");
                            packets(pubs.drain(),i,List.of(sound(i,initial(i)?312:313,++n,DRAWS[i]*.1f+.9f)));
                        }
                        check(draws.get()==TYPES.length&&stats.value("minecraft:used","minecraft:honeycomb")==0,"toggle did not use held item");
                        sneaking.set(true);
                        for(int i=0;i<4;i++){
                            motion.set(motion(pos(i),i==3?Mode.CREATIVE:Mode.SURVIVAL));use(input,pos(i),seq++);
                            finalTypes[i]+=4;check(world.state(pos(i)).orElseThrow()==trapdoor(i,finalTypes[i],!initial(i)),"wax properties");
                            packets(pubs.drain(),i,List.of(event(i,3003),sound(i,587,++n,1f)));
                        }
                        check(inventory.held().count()==2&&stats.value("minecraft:used","minecraft:honeycomb")==4,"three consumed, creative retained, four used");
                        check(StockItemData.fromSavedPlay(StockItemData.toSavedPlay(inventory.held())).stack().equals(inventory.held()),"saved wax remainder");
                        // Existing wax, pending wet semantics and gated permission must be silent and not consume.
                        for(int i:List.of(0,8)){motion.set(motion(pos(i),Mode.SURVIVAL));use(input,pos(i),seq++);}
                        protectedAt.set(true);motion.set(motion(pos(4),Mode.SURVIVAL));use(input,pos(4),seq++);protectedAt.set(false);
                        check(pubs.drain().isEmpty()&&inventory.held().count()==2,"wax refusal");
                        inventory.inventory().setMenuSlot(36,AXE);
                        for(int i=4;i<8;i++){
                            motion.set(motion(pos(i),i==7?Mode.CREATIVE:Mode.SURVIVAL));use(input,pos(i),seq++);
                            finalTypes[i]-=4;check(world.state(pos(i)).orElseThrow()==trapdoor(i,finalTypes[i],!initial(i)),"dewax properties");
                            packets(pubs.drain(),i,List.of(sound(i,70,++n,1f),event(i,3004)));
                        }
                        check(damage(inventory.held())==3,"three wear; creative unchanged");
                        for(int i=5;i<8;i++){
                            motion.set(motion(pos(i),Mode.SURVIVAL));use(input,pos(i),seq++);
                            finalTypes[i]--;check(world.state(pos(i)).orElseThrow()==trapdoor(i,finalTypes[i],!initial(i)),"scrape properties");
                            packets(pubs.drain(),i,List.of(sound(i,69,++n,1f),event(i,3005)));
                        }
                        check(damage(inventory.held())==6&&stats.value("minecraft:used","minecraft:iron_axe")==7,"six wear, seven uses");
                        var savedAxe=StockItemData.fromSavedPlay(StockItemData.toSavedPlay(inventory.held())).stack();
                        check(savedAxe.equals(inventory.held())&&damage(savedAxe)==6,"saved tool wear");
                        motion.set(motion(pos(6),Mode.ADVENTURE));use(input,pos(6),seq++);
                        check(pubs.drain().isEmpty()&&damage(inventory.held())==6,"unqualified adventure build refused");
                        motion.set(motion(pos(4),Mode.SURVIVAL));use(input,pos(4),seq++);
                        motion.set(motion(pos(8),Mode.SURVIVAL));use(input,pos(8),seq++);
                        check(pubs.drain().isEmpty()&&damage(inventory.held())==6,"unaffected/wet scrape refusal");
                        motion.set(motion(pos(6),Mode.SURVIVAL));
                        int maximum=((NumberValue)ITEMS.effective(AXE,Component.MAX_DAMAGE)).value();
                        var last=damaged(maximum-1);inventory.inventory().setMenuSlot(36,last);use(input,pos(6),seq++);
                        check(pubs.drain().isEmpty()&&last.equals(inventory.held()),"terminal wear deferred");
                        var patched=new Stack(AXE.item(),1,List.of(new Change(Component.BLOCK_TRANSFORMER,null)));
                        inventory.inventory().setMenuSlot(36,patched);use(input,pos(6),seq++);
                        check(pubs.drain().isEmpty()&&patched.equals(inventory.held()),"removed transformer refused");
                        check(draws.get()==9,"sole level draws from manual toggle");
                        check(editFlags.equals(java.util.stream.Stream.concat(java.util.stream.IntStream.range(0,9).map(i->2).boxed(),
                                java.util.stream.IntStream.range(0,11).map(i->11).boxed()).toList()),"exact flags, edits");
                        age.set(2);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"wet not early");
                    }else{
                        for(int i=0;i<TYPES.length;i++)check(world.state(pos(i)).orElseThrow()==trapdoor(i,finalTypes[i],!initial(i)),"physical persisted variant and properties "+i);
                        age.set(4);sim.tickAt(true,age.get(),0);check(drained.isEmpty(),"not early after reload");
                        age.set(5);sim.tickAt(true,age.get(),0);check(drained.equals(List.of(8))&&editFlags.isEmpty(),"one wet toggle water check");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().equals(pass==0?List.of(new calcite.game.ScheduledBlockTicks.Saved(1,pos(8),3,0)):List.of()),"physical water queue");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("512 dry source projections (352 admitted); 9 copper toggles, 11 wax/dewax/scrape commits, 31 registered sound/event bodies + two saved stock roundtrips; six wear, three consumed, eight refusals; actual Anvil reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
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
