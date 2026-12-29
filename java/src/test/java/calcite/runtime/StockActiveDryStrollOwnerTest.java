package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockAnimalStepOwnerTest.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Ordinary native active dry selector and actual airborne ground-path refusal. */
public final class StockActiveDryStrollOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1785,73);
    private static final Vec3 AT=new Vec3(8.5,68.5,8.5);
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final int side;final String control;
        Columns(Path dir,int side,String control)throws IOException{this.dir=Files.createDirectories(dir);this.side=side;this.control=control;}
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
                var grass=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)grass.set(x,15,z,state("grass_block"));
                if(control.equals("stone"))for(int x=0;x<16;x++)for(int z=0;z<16;z++)grass.set(x,15,z,state("stone"));
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(grass.kind(),REG.blockStates(),grass));
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale terrain");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unrequested generation");}
    }


    private static Object body(LiveItemEntities entities)throws Exception{
        var f=LiveItemEntities.class.getDeclaredField("mobs");f.setAccessible(true);
        var m=f.get(entities);var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        return ((Map<?,?>)rows.get(m)).get(ID);
    }
    private static Object field(Object m,String key)throws Exception{var f=m.getClass().getDeclaredField(key);f.setAccessible(true);return f.get(m);}
    private static long bits(double x){return Double.doubleToRawLongBits(x);}
    private static long unsigned(String x){return Long.parseUnsignedLong(x);}
    private static void verify(LiveItemEntities entities,ItemEntityAnvil disk,String[] row,TicketedStockLevel level)throws Exception{
        var live=entities.mobViews().getFirst();eq(live.uuid(),ID);eq(live.position().x(),8.5);eq(live.position().z(),8.5);
        eq(bits(live.position().y()),unsigned(row[15]));eq(bits(live.velocity().y()),unsigned(row[16]));
        eq(live.velocity().x(),0.0);eq(live.velocity().z(),0.0);eq(live.ground(),false);eq(live.health(),10F);
        var mob=body(entities);var state=(StockDryStroll.State)field(mob,"dryStroll");
        if(state==null)throw new AssertionError("native dry stroll candidate retired: "+String.join(" ",row));
        eq(state.random().seed(),Long.parseLong(row[18]));eq(field(mob,"noAction"),Integer.parseInt(row[17]));
        eq(state.strolling(),Boolean.parseBoolean(row[4]));
        Vec3 target=state.target()==null?new Vec3(0,0,0):new Vec3(state.target().x()+.5,state.target().y(),state.target().z()+.5);
        eq(bits(target.x()),unsigned(row[5]));eq(bits(target.y()),unsigned(row[6]));eq(bits(target.z()),unsigned(row[7]));
        var look=state.look();eq(look!=null,Boolean.parseBoolean(row[8]));
        if(look!=null){eq(bits(look.relX()),unsigned(row[9]));eq(bits(look.relZ()),unsigned(row[10]));eq(look.time(),Integer.parseInt(row[11]));}
        eq(Float.floatToRawIntBits(live.headYaw()),Integer.parseUnsignedInt(row[12]));
        eq(Float.floatToRawIntBits((float)field(field(mob,"look"),"body")),Integer.parseUnsignedInt(row[13]));
        eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(row[14]));
        var cache=Arrays.stream(row).skip(21+Integer.parseInt(row[19])*3).map(Long::parseLong).toList();
        eq(level.residentReadSlots(),cache);
        var saved=disk.read(C).entities().getFirst().children();eq(saved.get("Pos"),vec(live.position()));eq(saved.get("Motion"),vec(live.velocity()));
        eq(saved.get("Rotation"),new ResidentRotation(live.yaw(),live.pitch()).save());
        eq(saved.containsKey("dryStroll"),false);eq(saved.get("Air"),new ShortTag((short)300));
    }
    private static void run(String species,long base,String control,List<String[]> expected)throws Exception{
        var root=Files.createTempDirectory("stock-active-dry-stroll");var age=new AtomicLong();
        var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];var input=new LinkedHashMap<String,Tag>();
        input.put("id",new StringTag("minecraft:"+species));input.put("UUID",LiveItemEntities.uuidTag(ID));
        input.put("Pos",vec(AT));input.put("Motion",vec(new Vec3(0,0,0)));input.put("fall_distance",new DoubleTag(0));
        input.put("Health",new FloatTag(10F));input.put("Air",new ShortTag((short)300));
        input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        input.put("OnGround",new ByteTag((byte)0));input.put("NoGravity",new ByteTag((byte)1));
        input.put("PersistenceRequired",new ByteTag((byte)1));input.put("Age",new IntTag(0));
        var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var store=new Columns(root.resolve("region"),0,control);
        try{
            for(int seg=0;seg<(control.isEmpty()?2:1);seg++){
                disk=new ItemEntityAnvil(root.resolve("entities"));
                var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                                public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,true,e->{throw new AssertionError("no writes for an airborne stroll");});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String key){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var entities=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
                    entities.bindResidentIdleAmbient(sounds::add);
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    var before=entities.loadedColumns();
                    for(int local=1;local<=(control.isEmpty()?(seg==0?100:8):control.equals("seam")?9:1);local++){
                        int tick=(int)age.incrementAndGet();level.clearResidentReadSlots();sounds.clear();entities.tick(List.of(C),tick,2);entities.flush(tick,()->{});
                        if(control.equals("stone")||control.equals("seam")&&local==9){
                            eq(field(body(entities),"dryStroll"),null);eq(entities.mobViews().size(),1);eq(entities.loadedColumns(),before);
                            // Native seed5 actually starts at x16.5,z17.5:
                            // the unsupported cross-column malus neighborhood.
                            if(control.equals("seam")){var row=expected.get(8);eq(row[4],"true");
                                eq(Double.longBitsToDouble(unsigned(row[5])),16.5);eq(Double.longBitsToDouble(unsigned(row[7])),17.5);}
                            continue;
                        }
                        var row=expected.get((seg==0?0:100)+local-1);verify(entities,disk,row,level);
                        eq(entities.loadedColumns(),before);eq(sounds.size(),Integer.parseInt(row[19]));
                        int i=20;for(var sound:sounds){eq(sound.kind().name(),"minecraft:"+row[i++]);
                            eq(Float.floatToRawIntBits(sound.kind().volume()),Integer.parseUnsignedInt(row[i++]));
                            eq(Float.floatToRawIntBits(sound.pitch()),Integer.parseUnsignedInt(row[i++]));}
                    }
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(StockActiveDryStrollOwnerTest.class.getResourceAsStream("stock-active-dry-stroll-source.tsv"))){
            rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
        int routes=0;
        for(String species:List.of("cow","pig","mooshroom"))for(long base:new long[]{13,155,312,372,19,29,31,37,41,43,47}){
            if(args.length>0&&Long.parseLong(args[0])!=base)continue;
            var selected=rows.stream().filter(v->v[0].equals(species)&&v[1].equals(""+base)).toList();eq(selected.size(),108);
            run(species,base,"",selected);routes++;
        }
        if(args.length==0){
            run("cow",13,"stone",List.of());
            run("cow",5,"seam",rows.stream().filter(v->v[0].equals("cow")&&v[1].equals("5")).toList());
        }
        System.out.println(routes+" native active airborne dry stroll routes, "+routes*108+" exact physical frames and "+routes+" cold reopens");
    }
}
