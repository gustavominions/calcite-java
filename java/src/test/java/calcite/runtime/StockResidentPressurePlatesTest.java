package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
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

/** Actual admitted stock resident bodies in the shared pressure plate owner. */
public final class StockResidentPressurePlatesTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";
    // Separate Calx builtin registry ordinals: block (registry 5), click_off (registry 1); click_on follows it.

    private static final int[] TYPES={307,1038,309,528,529,307,309,307,309,309};
    private static final int[] OFF={1102,1102,1307,689,689,1102,1307,1102,1307,1307};
    private static final int[] POWER={15,15,15,5,2,0,0,15,0,0};
    private static final int[] COUNT={1,1,1,5,11,0,0,1,0,0};
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    static {for(int i=0;i<TYPES.length;i++){
        var p=pos(i);INITIAL.put(p,plate(i,i==1?15:0));INITIAL.put(p.offset(0,-1,0),R.blockStates().decode(new StringTag("minecraft:stone")));
    }}
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos pos){for(int i=0;i<TYPES.length;i++)if(pos(i).equals(pos))return i;throw new AssertionError(pos);}
    private static boolean weighted(int i){return TYPES[i]==528||TYPES[i]==529;}
    private static int kind(int i){return R.blockStates().decode(new StringTag(R.blockName(TYPES[i])));}
    private static int plate(int i,int power){
        var props=new CompoundTag(Map.of(weighted(i)?"power":"powered",new StringTag(weighted(i)?Integer.toString(power):Boolean.toString(power>0))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(R.blockName(TYPES[i])),"properties",props)));
    }
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag mob(int n,int slot,String type,double offset,double height,boolean baby,boolean dying){
        var p=pos(slot);var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(new UUID(67,n)));
        f.put("Pos",vector(p.x()+offset,p.y()+height,p.z()+.5));f.put("Motion",vector(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));f.put("NoAI",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(baby)f.put("Age",new IntTag(-1000));
        if(dying){f.put("Health",new FloatTag(0));f.put("DeathTime",new ShortTag((short)10));}
        return new CompoundTag(f);
    }
    private static CompoundTag item(int n,int slot){
        var p=pos(slot);
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(new UUID(67,n)),
                "Pos",vector(p.x()+.5,p.y()+.0625,p.z()+.5),"Motion",vector(0,0,0),
                "Age",new ShortTag((short)0),"Health",new ShortTag((short)5),
                "Item",new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(3)))));
    }
    private static List<CompoundTag> bodies(){
        var rows=new ArrayList<CompoundTag>();
        rows.add(mob(1,0,"cow",.5,.0625,false,false));
        rows.add(mob(2,1,"zombie",.5,.0625,false,true)); // Retained dying body, existing powered tick.
        rows.add(mob(3,2,"pig",1.1,.0625,true,false)); // Baby actual width intersects the edge.
        String[] light={"pig","mooshroom","chicken","sheep","zombie"};
        for(int i=0;i<light.length;i++)rows.add(mob(10+i,3,light[i],.5,.0625,false,i==4));
        String[] heavy={"cow","pig","sheep","mooshroom","chicken","zombie","blaze","cow","pig","sheep","chicken"};
        for(int i=0;i<heavy.length;i++)rows.add(mob(20+i,4,heavy[i],.5,.0625,false,false));
        rows.add(item(40,5)); // stone counts only living entities.
        rows.add(mob(41,6,"pig",1.20,.0625,true,false)); // Baby actual width misses.
        rows.add(mob(42,7,"pig",1.20,.0625,false,false)); // Adult actual width meets.
        rows.add(mob(43,8,"blaze",.5,.25,false,false)); // Exact touching-face vertical exclusion.
        return List.copyOf(rows);
    }
    private static Aabb touch(int i){
        var p=pos(i);return new Aabb(p.x()+.0625,p.y(),p.z()+.0625,p.x()+.9375,p.y()+.25,p.z()+.9375);
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static long nativeSeed(int n){
        long z=n*0x9e3779b97f4a7c15L;
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return z^(z>>>31);
    }
    private static byte[] reference(int i,boolean on,int n)throws IOException{
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        int v=OFF[i]+(on?2:1);out.writeByte(120);
        while((v&~127)!=0){out.writeByte(v|128);v>>>=7;}
        out.writeByte(v);out.writeByte(4);
        var p=pos(i);out.writeInt(8*p.x()+4);out.writeInt(8*p.y()+4);out.writeInt(8*p.z()+4);
        out.writeFloat(1f);out.writeFloat(1f);out.writeLong(nativeSeed(n));return bytes.toByteArray();
    }
    private static void packets(List<LiveBlockPublications.Packet> rows,List<Integer> order,boolean on)throws IOException{
        check(rows.size()==order.size(),"exact sound count "+rows.size()+" expected "+order.size());
        for(int n=0;n<rows.size();n++){
            var row=rows.get(n);int i=order.get(n);
            check(row.radius()==16&&row.dimension().equals(DIM)&&row.column().equals(CENTER)&&row.except()==-1,"audience");
            check(Arrays.equals(row.body(),reference(i,on,n+1)),"raw native-format body "+i+" seed "+(n+1));
        }
    }
    private static PreparedCohortService.Player spectator(){
        var p=pos(9);var at=new Vec3(p.x()+.5,p.y()+.0625,p.z()+.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(Mode.SPECTATOR,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(67,99),"observer",99,DIM,motion);
    }
    private static void powers(LivePlayWorld world,boolean held){
        for(int i=0;i<TYPES.length;i++)check(world.state(pos(i)).orElseThrow()==plate(i,held?POWER[i]:0),
                "physical plate "+i+" actual "+R.commandText(world.state(pos(i)).orElseThrow()));
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-resident-plates");var disk=new Columns(dir);
        var store=new ItemEntityAnvil(dir.resolve("entities"));store.initializeIfAbsent(CENTER,bodies(),0,()->{});
        var before=store.read(CENTER);var age=new AtomicLong();
        var forced=new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,32));
        var pearl=new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,31));
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var pubs=new LiveBlockPublications();var seeds=pubs.soundSeeds(DIM);var edited=new ArrayList<Integer>();
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(forced,pearl));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    check(level.entitiesTicking(CENTER)&&level.entitiesListed(CENTER)&&level.blocksTicking(CENTER),"real held active tier");
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        edited.add(slot(new BlockPos(q.x(),q.y(),q.z())));
                        check(wref[0].updateFlags()==2,"plate flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var shapes=MovementShapeCatalog.builtin();
                    var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("direct holder");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch){
                            check(edited.getLast()==slot(p),"state before sound");
                            pubs.stockBlockSound(DIM,p,id,volume,pitch,seeds.getAsLong());
                        }
                    },new RandomGenerator(){public long nextLong(){throw new AssertionError("no level draw");}},1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var owner=new LiveItemEntities(new LiveItemPhysics(level,shapes,0,32,world,false,true),
                            store,new AtomicInteger(100)::incrementAndGet,()->{throw new AssertionError("saved UUID");});
                    owner.activate(CENTER);check(owner.mobViews().size()==22&&owner.views().size()==1,"known canonical entity rows");
                    check(owner.mobViews().stream().filter(m->m.health()==0).count()==2,"retained dying bodies");
                    for(int i=0;i<TYPES.length;i++)check(owner.plateResidentCount(touch(i),level::entitiesListed)==COUNT[i],"actual native-shaped resident count "+i);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var peers=List.of(spectator());
                    if(pass==0){
                        // This is the production cohort/replay owner, not an injected occupancy callback.
                        LivePressurePlates.updateDimension(level,blocks,owner,peers,DIM);powers(world,true);
                        check(edited.size()==5&&new HashSet<>(edited).equals(Set.of(0,2,3,4,7)),"ordinary actual mob entries "+edited);
                        packets(pubs.drain(),edited,true);
                        age.set(1);sim.tickAt(true,age.get(),0);
                        check(world.state(pos(1)).orElseThrow()==plate(1,15),"dying living body still counted on saved check");
                        check(edited.size()==5&&pubs.drain().isEmpty(),"corpse hold quiet");
                        age.set(10);sim.tickAt(true,age.get(),0);powers(world,true);
                        check(edited.size()==5&&pubs.drain().isEmpty(),"weighted resident rechecks hold, no click");
                    }else{
                        powers(world,true);
                        for(int n=0;n<=Type.ENDER_PEARL.timeout+1;n++)level.ageTickets(true);
                        check(!level.entitiesListed(CENTER)&&!level.entitiesTicking(CENTER)&&level.blocksTicking(CENTER)
                                &&level.fullResident(CENTER),"actual entity-tier withdrawal while block ticks retained");
                        check(owner.loadedColumns().contains(CENTER)&&owner.mobViews().size()==22,"stale admitted rows retained until owner unload");
                        for(int i=0;i<TYPES.length;i++)check(owner.plateResidentCount(touch(i),level::entitiesListed)==0,"withdrawn body omitted "+i);
                        LivePressurePlates.updateDimension(level,blocks,owner,peers,DIM);
                        check(edited.isEmpty(),"unlisted residents cannot initiate entry");
                        age.set(19);sim.tickAt(true,age.get(),0);check(edited.isEmpty(),"not early");
                        age.set(20);sim.tickAt(true,age.get(),0);
                        check(edited.size()==5&&new HashSet<>(edited).equals(Set.of(0,2,3,4,7)),"ordinary scheduled releases "+edited);
                        age.set(21);sim.tickAt(true,age.get(),0);
                        check(edited.size()==6&&edited.getLast()==1,"dying body's separate recheck releases");
                        powers(world,false);packets(pubs.drain(),edited,false);
                    }
                    owner.flush((int)age.get(),()->{throw new AssertionError("no entity mutation in occupancy query");});
                    owner.unload(CENTER);
                }
                var saved=TICKS.read(CENTER,disk.read(CENTER).orElseThrow().tag());
                check(saved.fluids().isEmpty()&&saved.blocks().size()==(pass==0?6:0),"physical scheduled queue count "+saved);
                if(pass==0)for(var tick:saved.blocks()){
                    int i=slot(tick.position());check(tick.delay()==(i==1?11:10)&&tick.priority()==0&&tick.kind()==kind(i),"native saved recheck "+tick);
                }
            }
            check(store.read(CENTER).equals(before),"actual entity Anvil rows untouched");
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("22 admitted stock resident bodies incl 2 dying, adult/baby/strict edge counts, real 5 plate entries + 6 scheduled releases, 11 native-format clicks, weighted count/stone class, entity-tier withdrawal and physical Anvil reopen");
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
                if(p.equals(CENTER))f.putAll(TICKS.pack(0,new SavedChunkTicks.Queues(List.of(
                        new calcite.game.ScheduledBlockTicks.Saved(kind(1),pos(1),1,0)),List.of())).children());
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
