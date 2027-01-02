package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source Entities.tick_next on existing saved ordinary farm bodies.
 * Actual current, fluid/air boundary, splash, breath and transient goals. */
public final class StockFarmFluidBoundaryOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,80);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final List<String> SPECIES=List.of("cow","mooshroom","pig");
    private static final List<ChunkPos> ALL=new ArrayList<>();
    static {for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)ALL.add(new ChunkPos(x,z));}
    private record Cut(int kind,int first,long seed,int cold,int scenario,boolean noGravity){}
    private record Expected(String[] p,String[] s){}
    private static void eq(Object have,Object want,String why){if(!Objects.equals(have,want))throw new AssertionError(why+": "+have+" != "+want);}
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static long bits(float f){return Integer.toUnsignedLong(Float.floatToRawIntBits(f));}
    private static long n(String[] r,int i){return Long.parseUnsignedLong(r[i]);}
    private static boolean b(String[] r,int i){return Boolean.parseBoolean(r[i]);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Object field(Object o,String name)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    private static Object mob(LiveItemEntities o)throws Exception{return ((Map<?,?>)field(field(o,"mobs"),"mobs")).get(ID);}
    private static StockFloatGoal.State state(LiveItemEntities o)throws Exception{return (StockFloatGoal.State)field(mob(o),"floatGoal");}
    private static CompoundTag row(Cut cut){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+SPECIES.get(cut.kind)));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(8.5,cut.scenario==0?64.65:64.55,8.5)));f.put("Motion",vec(new Vec3(0,cut.scenario==0?.24:0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(10));f.put("NoGravity",new ByteTag((byte)(cut.noGravity?1:0)));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("Age",new IntTag(0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(4));
        if(cut.kind==1)f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static StockAnimalStepOwnerTest.Store terrain(Path path,int scenario)throws Exception{
        var store=new StockAnimalStepOwnerTest.Store(path,false,false);
        int stone=REG.blockStates().decode(new StringTag("minecraft:stone")),water=REG.blockStates().decode(new StringTag("minecraft:water"));
        for(var p:ALL){
            var doc=ChunkNbtDocument.createFull(p,-4);
            var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),stone);
            var fluids=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                int gx=(p.x()<<4)+x;
                int cell=scenario==2&&gx>=9?water+Math.min(gx-8,7):water;
                for(int y=0;y<=(scenario==1?2:0);y++)fluids.set(x,y,z,cell);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor))
                    .withSection(ChunkSectionNbt.create(4).withPalette(fluids.kind(),REG.blockStates(),fluids));
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            store.write(doc.withTag(new CompoundTag(fields)));
        }
        return store;
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,Cut cut,int id,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> events,List<ChunkPos> columns)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("item drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected fluid event");}
            public void sound(BlockPos p,String key){throw new AssertionError("unexpected fluid sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain change");}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(events::add);
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(cut.seed,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        for(var p:columns)owner.activate(p);
        return owner;
    }
    private static void reads(TicketedStockLevel level,String[] p,String why){
        var slots=new ArrayList<String>();
        for(int i=34;i<38;i++)if(!p[i].endsWith(":-1:0"))slots.add(p[i]);
        eq(level.residentReadHeldSlots().stream().map(x->x.key()+":"+x.status()+":"+x.held()).toList(),slots,why+" native four FULL slots");
        var pending=List.of(Arrays.copyOfRange(p,39,p.length));eq(pending.size(),Integer.parseInt(p[38]),"reference count");
        eq(level.pendingResidentReadRows().stream().map(x->x.key()+":"+x.level()).toList(),pending,why+" native UNKNOWN order");
    }
    private static int[] route(Path path,StockAnimalStepOwnerTest.Store store,Cut cut,List<Expected> rows)throws Exception{
        var readBefore=new TreeMap<Long,byte[]>();
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(cut)),0,()->{});
        int turns=0,wet=0,dry=0,splash=0,swim=0,breaths=0,current=0,refill=0,cold=0,refused=0;
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var events=new ArrayList<LiveItemPhysics.GroundLanding>();
        try(var level=new TicketedStockLevel(4,1,store,p->{throw new AssertionError("generation");},new StockAnimalStepOwnerTest.Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
            level.restoreTickets(ALL.stream().map(p->new TicketSavedData.Restored(p,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
            for(var p:ALL)StockLocalBlockCommandOwnerTest.load(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();for(var p:ALL)readBefore.put(p.pack(),store.read(p).orElseThrow().bytes());
            var owner=open(level,disk,cut,cut.first,sounds,events,ALL);var held=owner.loadedColumns();
            eq(held.size(),9,"already held physical bodies");eq(owner.mobViews().size(),1,"existing admitted resident");
            int oldAir=300;
            for(var expected:rows){
                var p=expected.p;int t=Integer.parseInt(p[7]);String why=cut+" turn "+t;
                if(state(owner)==null)throw new AssertionError(why+" no Float initial state");
                level.clearResidentReadSlots();sounds.clear();events.clear();owner.tick(List.of(C),t,2);
                var v=owner.mobViews().getFirst();var s=state(owner);
                if(s==null){
                    eq(b(p,18),true,why+" only source ground-contact boundary may retire");
                    eq(b(p,28),false,why+" no fabricated successful Stroll");
                    eq((Boolean)field(mob(owner),"floatBoundary"),false,why+" cannot reenter retired owner");
                    eq(cold,1,why+" previous exact physical endpoint cold");
                    owner.flush(t,()->{});eq(disk.read(C).entities().size(),1,why+" retained ordinary entity");
                    refused++;break;
                }
                eq(v.entity(),Integer.parseInt(p[8]),why+" actual id");eq(v.uuid(),ID,why+" uuid");
                long[] actual={bits(v.position().x()),bits(v.position().y()),bits(v.position().z()),bits(v.velocity().x()),bits(v.velocity().y()),bits(v.velocity().z()),bits(v.yaw()),bits(v.pitch()),bits(v.headYaw())};
                for(int i=0;i<actual.length;i++)eq(actual[i],n(p,9+i),why+" body field "+i);
                eq(v.ground(),b(p,18),why+" ground");eq(s.random().seed(),n(p,20),why+" native complete draw stream");
                eq(field(mob(owner),"noAction"),Integer.parseInt(p[21]),why+" noAction");
                eq(s.running(),b(p,22),why+" Float running");
                eq(s.ambientTime(),Integer.parseInt(p[23]),why+" ambient time");
                eq(s.look()!=null,b(p,24),why+" LookAround running");
                if(s.look()!=null){eq(s.look().time(),Integer.parseInt(p[25]),why+" look time");eq(bits(s.look().relX()),n(p,26),why+" look x");eq(bits(s.look().relZ()),n(p,27),why+" look z");}
                eq(b(p,28),false,why+" no native Stroll start");eq(Integer.parseInt(p[29]),0,why+" no native path");
                boolean sourceWet=Double.longBitsToDouble(n(p,30))>0;
                eq(field(mob(owner),"floatWet"),sourceWet,why+" actual base wet latch");
                if(sourceWet)wet++;else dry++;
                eq(v.air(),Integer.parseInt(p[31]),why+" living air");if(v.air()<oldAir)breaths++;if(v.air()>oldAir)refill++;oldAir=v.air();
                eq(bits(v.health()),n(p,32),why+" no damage");if(v.velocity().x()!=0||v.velocity().z()!=0)current++;
                eq(bits((Float)field(field(mob(owner),"look"),"body")),n(p,33),why+" body rotation");
                reads(level,p,why);eq(owner.loadedColumns(),held,why+" no new holder or admission");
                var sr=expected.s;eq(sounds.size(),Integer.parseInt(sr[1]),why+" actual ordered sounds");
                var expectedPosts=new ArrayList<String>();
                for(int i=0;i<sounds.size();i++){var sound=sounds.get(i);int at=2+i*6;
                    eq(sound.kind().name(),"minecraft:"+sr[at],why+" sound id");eq(bits(sound.kind().volume()),n(sr,at+1),why+" volume");
                    eq(bits(sound.pitch()),n(sr,at+2),why+" pitch");eq(bits(sound.at().x()),n(sr,at+3),why+" sound x");
                    eq(bits(sound.at().y()),n(sr,at+4),why+" sound y");eq(bits(sound.at().z()),n(sr,at+5),why+" sound z");
                    if(sound.kind().name().endsWith(".splash")){splash++;expectedPosts.add("minecraft:splash");}
                    if(sound.kind().name().endsWith(".swim")){swim++;expectedPosts.add("minecraft:swim");}
                }
                eq(events.stream().map(LiveItemPhysics.GroundLanding::event).toList(),expectedPosts,why+" source movement posts");
                owner.flush(t,()->{});var f=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(f.get("Pos"),vec(v.position()),why+" physical Anvil pose");eq(f.get("Motion"),vec(v.velocity()),why+" physical Anvil velocity");
                eq(f.get("fall_distance"),new DoubleTag(Double.longBitsToDouble(n(p,19))),why+" physical fall");
                eq(f.get("Air"),new ShortTag(Short.parseShort(p[31])),why+" physical air");
                eq(f.containsKey("floatGoal"),false,why+" transient selector not serialized");turns++;
                // Copy the actual byte-backed region owner, before the
                // first excluded native ground turn or at the exact end.
                // A fresh body constructor must retain the saved fields,
                // never restore a guessed in-memory Float RNG/goal.
                if(turns==rows.size()||b(rows.get(turns).p,18)){
                    var copy=Files.createDirectories(path.resolveSibling("cold"));
                    Path original=path.resolve("r.0.0.mca"),target=copy.resolve("r.0.0.mca");
                    Files.copy(original,target);eq(Files.mismatch(original,target),-1L,why+" exact cold Anvil bytes");
                    var coldDisk=new ItemEntityAnvil(copy);
                    eq(coldDisk.read(C).entities().getFirst().children(),f,why+" cold physical root");
                    var reloaded=open(level,coldDisk,cut,cut.first+1,new ArrayList<>(),new ArrayList<>(),ALL);
                    var body=reloaded.mobViews().getFirst();
                    eq(body.uuid(),ID,why+" cold physical uuid");eq(body.position(),v.position(),why+" cold pose");
                    eq(body.velocity(),v.velocity(),why+" cold motion");eq(body.air(),v.air(),why+" cold air");
                    eq(body.ground(),v.ground(),why+" cold ground");
                    eq(bits((Double)field(mob(reloaded),"fallDistance")),n(p,19),why+" cold fall");
                    reloaded.unload(C);cold++;
                }
            }
            owner.unload(C);
            for(var at:ALL)eq(Arrays.equals(store.read(at).orElseThrow().bytes(),readBefore.get(at.pack())),true,"unchanged physical terrain "+at);
        }
        return new int[]{turns,wet,dry,splash,swim,breaths,current,refill,cold,refused};
    }
    public static void main(String[] args)throws Exception{
        var rows=new LinkedHashMap<Cut,List<Expected>>();
        try(var in=Objects.requireNonNull(StockFarmFluidBoundaryOwnerTest.class.getResourceAsStream("stock-farm-fluid-boundary-source.tsv"))){
            var lines=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
            for(int i=0;i<lines.size();i+=2){var p=lines.get(i).split(" ");var s=lines.get(i+1).split(" ");
                var k=new Cut(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Long.parseLong(p[3]),Integer.parseInt(p[4]),Integer.parseInt(p[5]),b(p,6));
                rows.computeIfAbsent(k,x->new ArrayList<>()).add(new Expected(p,s));
            }
        }
        int[] totals=new int[10];var temp=Files.createTempDirectory("stock-farm-fluid");
        try{
            for(var e:rows.entrySet()){
                var root=Files.createTempDirectory(temp,"cut");
                try{
                    var counts=route(root.resolve("entities"),terrain(root.resolve("region"),e.getKey().scenario),e.getKey(),e.getValue());
                    for(int i=0;i<counts.length;i++)totals[i]+=counts[i];
                    System.out.println(e.getKey()+" "+Arrays.toString(counts));
                }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
            }
        }finally{Files.deleteIfExists(temp);}
        eq(rows.size(),36,"native complete routes");
        eq(Arrays.toString(totals),Arrays.toString(new int[]{1566,1467,99,21,12,173,582,50,36,18}),"exact full accepted inventory");
        System.out.println("farm fluid boundary exact turns/wet/dry/splash/swim/breaths/current/refill/cold/ground refusals: "+Arrays.toString(totals));
    }
}
