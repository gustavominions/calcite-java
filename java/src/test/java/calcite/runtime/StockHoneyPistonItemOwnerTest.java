package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Actual native honey piston carry-only source; normal canonical airborne
 * load and actual own landing before the existing block-entity tick. */
public final class StockHoneyPistonItemOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final BlockPos SOURCE=new BlockPos(8,64,8);
    private static final UUID ID=new UUID(3046,1);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int HONEY=StockHoneyPistonCarry.HONEY,STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final String[] DIR={"down","up","north","south","west","east"};
    private static void eq(Object got,Object want,String note){if(!Objects.equals(got,want))throw new AssertionError(note+": "+got+" != "+want);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static long bits(double v){return Double.doubleToRawLongBits(v);}
    private static long raw(String v){return Long.parseUnsignedLong(v);}
    private static Vec3 vector(String[] row,int off){return new Vec3(Double.longBitsToDouble(raw(row[off])),Double.longBitsToDouble(raw(row[off+1])),Double.longBitsToDouble(raw(row[off+2])));}
    private record Scene(int facing,boolean extending,float progress,int mode,String[] row){
        ResidentPistonShape moving(){return new ResidentPistonShape(HONEY,facing,progress,extending,false);}
        int movingState(){return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:moving_piston"),
                "properties",new CompoundTag(Map.of("facing",new StringTag(DIR[facing]),"type",new StringTag("normal"))))));}
        Vec3 start(){
            float offset=extending?progress-1F:1F-progress;
            double x=8.5+(facing==5?1:facing==4?-1:0)*offset;
            double z=8.5+(facing==3?1:facing==2?-1:0)*offset;
            if(mode==2){if(facing<4)x=7.95;else z=7.95;}
            return new Vec3(x,mode==2?65.02:mode==1?65.25:64.96,z);
        }
    }
    private static CompoundTag item(UUID id,Vec3 feet)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(id));
        f.put("Pos",vec(feet));f.put("Motion",vec(SavedBodyMotion.REST));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static CompoundTag movingRow(Scene scene,boolean opaque){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:piston"));fields.put("x",new IntTag(8));fields.put("y",new IntTag(64));fields.put("z",new IntTag(8));
        fields.put("blockState",new CompoundTag(Map.of("Name",new StringTag("minecraft:honey_block"))));
        fields.put("facing",new IntTag(scene.facing()));fields.put("progress",new FloatTag(scene.progress()));
        fields.put("extending",new ByteTag((byte)(scene.extending()?1:0)));fields.put("source",new ByteTag((byte)0));
        if(opaque)fields.put("fixture:opaque",new StringTag("not admitted"));
        return new CompoundTag(fields);
    }
    private static final class Store implements TicketedStockChunks.Storage{
        final Path dir;final Scene scene;final boolean opaque;
        Store(Path dir,Scene scene,boolean opaque)throws IOException{this.dir=Files.createDirectories(dir);this.scene=scene;this.opaque=opaque;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var region=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(region,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                var fields=new LinkedHashMap<String,Tag>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                if(p.equals(COL)){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    palette.set(8,0,8,scene.movingState());
                    if(scene.mode()==2){
                        if(scene.facing()<4)for(int z=5;z<=11;z++)palette.set(7,0,z,STONE);
                        else for(int x=5;x<=11;x++)palette.set(x,0,7,STONE);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),R.blockStates(),palette));
                    fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                    fields.put("block_entities",new ListTag(10,List.of(movingRow(scene,opaque))));
                }
                doc=doc.withTag(new CompoundTag(fields));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale physical terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unrequested generation");}
    }
    private static final class Immediate extends java.util.concurrent.AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,java.util.concurrent.TimeUnit u){return false;}
    }
    private static Vec3 pistonDeltas(LiveItemEntities owner)throws Exception{
        var items=LiveItemEntities.class.getDeclaredField("items");items.setAccessible(true);
        var body=((Map<?,?>)items.get(owner)).get(ID);var field=body.getClass().getDeclaredField("pistonDeltas");field.setAccessible(true);
        return (Vec3)field.get(body);
    }
    private static void checkBody(LiveItemEntities owner,CompoundTag saved,String[] nativeRow,int at,String note)throws Exception{
        var f=saved.children();
        var view=owner.views().stream().filter(v->v.uuid().equals(ID)).findFirst().orElseThrow();
        eq(view.position(),vector(nativeRow,at),note+" actual position");eq(view.velocity(),vector(nativeRow,at+3),note+" actual motion");
        eq(LiveItemEntities.savedPosition(f.get("Pos")),view.position(),note+" cold position");
        eq(LiveItemEntities.savedMotion(f.get("Motion")),view.velocity(),note+" cold motion");
        eq(bits(((DoubleTag)f.get("fall_distance")).value()),raw(nativeRow[at+6]),note+" fall");
        eq(view.onGround(),Boolean.parseBoolean(nativeRow[at+7]),note+" actual grounded");
        eq(((ByteTag)f.get("OnGround")).value()!=0,view.onGround(),note+" cold grounded");
        eq(((ShortTag)f.get("Age")).value(),Short.parseShort(nativeRow[at+8]),note+" age");
        eq(((ShortTag)f.get("PickupDelay")).value(),Short.parseShort(nativeRow[at+9]),note+" delay");
        eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(nativeRow[at+10]),note+" RNG");
        eq(pistonDeltas(owner),vector(nativeRow,at+11),note+" actual piston delta");
    }
    private static CompoundTag saved(ItemEntityAnvil disk)throws Exception{
        return disk.read(COL).entities().stream().filter(f->LiveItemEntities.uuidTag(ID).equals(f.children().get("UUID"))).findFirst().orElseThrow();
    }
    private static LiveItemEntities admit(LiveItemPhysics physics,ItemEntityAnvil disk,AtomicLong clock)throws Exception{
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.bindBodySeeds(new RegionCounters.Seeds(3051L,0),clock::get);
        // Empty held neighbor roots are real physical sections too.
        owner.activate(COL);for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0)owner.activate(new ChunkPos(dx,dz));
        return owner;
    }
    private static void physical(Scene scene,boolean opaque,boolean extra)throws Exception{
        var root=Files.createTempDirectory("stock-honey-piston-item");
        try{
            var disk=new ItemEntityAnvil(root.resolve("entities"));var init=new ArrayList<CompoundTag>();init.add(item(ID,scene.start()));
            if(extra)init.add(item(new UUID(3046,2),new Vec3(12.5,68,12.5)));
            disk.initializeIfAbsent(COL,init,0,()->{});
            var store=new Store(root.resolve("region"),scene,opaque);
            var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var clock=new AtomicLong();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),true,TICKS,clock::get,BOUNDS);
                var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid timer");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },clock::get)){
                level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                level.promoteWaitingBodies();level.settleBetweenTicks();
                var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});wref[0]=play;play.bind(sim);
                var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                    public void event(BlockPos p,int id,int n){throw new AssertionError("block event");}
                    public void sound(BlockPos p,String sound){throw new AssertionError("block sound");}
                    public void blockChanged(BlockPos p){throw new AssertionError("fluid edit");}
                },new Random(0),1,2,false,true,true);
                var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
                physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(posts::add);
                var draws=new AtomicInteger();var honey=new AtomicInteger();physics.farmlandDraw(draws::incrementAndGet);physics.honeySound(p->honey.incrementAndGet());
                var owner=admit(physics,disk,clock);var blocks=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                bref[0]=blocks;blocks.pistonBodyPush(owner::pushNativePiston);
                eq(owner.views().size(),extra?2:1,"only existing canonical loaded body");
                eq(owner.views().getFirst().onGround(),false,"existing cold admission must not be widened");
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                var before=saved(disk);checkBody(owner,before,scene.row(),4,"actual normal landing");
                posts.clear();draws.set(0);honey.set(0);clock.set(100);
                var demands=Set.copyOf(level.fullDemand());
                int kind=blocks.blockKind(level.block(SOURCE).orElseThrow());
                var row=play.blockEntity(SOURCE).orElseThrow();
                eq(StockHoneyPistonCarry.row(SOURCE,scene.movingState(),row,scene.moving()),!opaque,"exact physical row proof");
                blocks.tick(kind,SOURCE);
                owner.flush(100,()->{});var after=saved(disk);
                int expect=opaque||extra?4:18;checkBody(owner,after,scene.row(),expect,"actual honey block tick");
                eq(ResidentPistonShape.read(play.blockEntity(SOURCE).orElseThrow()).progress(),scene.progress()+.5F,"real piston progress");
                eq(posts.isEmpty()&&draws.get()==0&&honey.get()==0,true,"no immediate extra event, draw or sound");
                eq(Set.copyOf(level.fullDemand()),demands,"no holder acquisition");
                // Real second moving-block tick/finish, same game clock;
                // no source effect can recur without another ground turn.
                blocks.tick(kind,SOURCE);owner.flush(101,()->{});
                eq(saved(disk),after,"no repeated push or duplicate fall");
                eq(posts.isEmpty()&&draws.get()==0&&honey.get()==0,true,"no repeat effects in next block tick");
                if(!opaque&&!extra&&scene.mode()==0){
                    owner.unload(COL);
                    var reopened=admit(physics,new ItemEntityAnvil(root.resolve("entities")),clock);
                    eq(reopened.views().getFirst().position(),vector(scene.row(),18),"cold position");
                    eq(reopened.views().getFirst().onGround(),false,"cold body remains in existing ordinary gate");
                    eq(saved(disk),after,"exact physical body after cold reopen");
                }
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        var scenes=new ArrayList<Scene>();int limits=0;
        try(var in=Objects.requireNonNull(StockHoneyPistonItemOwnerTest.class.getResourceAsStream("stock-honey-piston-item-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var row=line.split("\t");
                if(row[0].equals("L")){
                    var motion=new ResidentPistonShape(HONEY,Integer.parseInt(row[1]),Float.parseFloat(row[3]),Boolean.parseBoolean(row[2]),false);
                    var surface=StockHoneyPistonCarry.surface(SOURCE,motion,MovementShapeCatalog.builtin().byState(HONEY).boxes());
                    var a=StockHoneyPistonCarry.limit(surface,SavedBodyMotion.REST,-1,100);
                    var b=StockHoneyPistonCarry.limit(surface,a.accumulated(),100,100);
                    var c=StockHoneyPistonCarry.limit(surface,b.accumulated(),100,100);
                    var d=StockHoneyPistonCarry.limit(surface,c.accumulated(),100,101);
                    eq(a.applied(),vector(row,4),"native first limit");eq(b.applied(),vector(row,7),"native capped limit");
                    eq(c.applied(),SavedBodyMotion.REST,"native third limit none");eq(Boolean.parseBoolean(row[10]),true,"native third absent");
                    eq(d.applied(),vector(row,11),"native next-time reset");limits++;
                }else{
                    eq(row.length,32,"native scene fields");
                    scenes.add(new Scene(Integer.parseInt(row[0]),Boolean.parseBoolean(row[1]),Float.parseFloat(row[2]),Integer.parseInt(row[3]),row));
                }
            }
        }
        eq(limits,16,"native horizontal limit cases");eq(scenes.size(),48,"all native scenes");
        int count=0;
        for(var scene:scenes){
            if(args.length>0&&!args[0].equals(Integer.toString(scene.facing())))continue;
            physical(scene,false,false);count++;
        }
        if(args.length==0){physical(scenes.getFirst(),true,false);physical(scenes.getFirst(),false,true);}
        System.out.println("native honey carry: "+count+" actual scenes, 16 limit sequences, isolated ordinary body and guarded refusals");
    }
}
