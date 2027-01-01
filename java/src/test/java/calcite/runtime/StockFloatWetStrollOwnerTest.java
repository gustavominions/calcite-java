package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source Entities.tick_next on real saved bodies and source-water terrain.
 * Only the already admitted Float owner's both-failed Stroll search. */
public final class StockFloatWetStrollOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,80);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final List<String> SPECIES=List.of("cow","mooshroom","pig");
    private static final List<ChunkPos> ALL=new ArrayList<>();
    static {for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)ALL.add(new ChunkPos(x,z));}
    private record Cut(int kind,int first,long seed,int cold,int scenario,boolean noGravity,boolean dry){}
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
        f.put("Pos",vec(new Vec3(8.5,cut.scenario==0?64.55:64.4,8.5)));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(10));f.put("NoGravity",new ByteTag((byte)(cut.noGravity?1:0)));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("Age",new IntTag(0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(4));
        if(cut.kind==1)f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static StockAnimalStepOwnerTest.Store terrain(Path path,boolean dry)throws Exception{
        var store=new StockAnimalStepOwnerTest.Store(path,false,false);
        int stone=REG.blockStates().decode(new StringTag("minecraft:stone")),water=REG.blockStates().decode(new StringTag("minecraft:water"));
        for(var p:ALL){
            var doc=ChunkNbtDocument.createFull(p,-4);
            var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),stone);
            var fluids=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            if(!dry||p.x()<1)for(int x=0;x<16;x++)for(int z=0;z<16;z++)fluids.set(x,0,z,water);
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor))
                    .withSection(ChunkSectionNbt.create(4).withPalette(fluids.kind(),REG.blockStates(),fluids));
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            store.write(doc.withTag(new CompoundTag(fields)));
        }
        return store;
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,Cut cut,int id,List<ResidentIdleAmbient.Sound> sounds,List<ChunkPos> columns)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("item drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected fluid event");}
            public void sound(BlockPos p,String key){throw new AssertionError("unexpected fluid sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain change");}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(p->{throw new AssertionError("unexpected land");});
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(cut.seed,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        for(var p:columns)owner.activate(p);
        return owner;
    }
    private static void reads(TicketedStockLevel level,String[] p,String why){
        var slots=new ArrayList<String>();
        for(int i=38;i<42;i++)if(!p[i].endsWith(":-1:0"))slots.add(p[i]);
        eq(level.residentReadHeldSlots().stream().map(x->x.key()+":"+x.status()+":"+x.held()).toList(),slots,why+" native four FULL slots");
        var pending=List.of(Arrays.copyOfRange(p,43,p.length));eq(pending.size(),Integer.parseInt(p[42]),"reference count");
        eq(level.pendingResidentReadRows().stream().map(x->x.key()+":"+x.level()).toList(),pending,why+" native UNKNOWN order");
    }
    private static int[] route(Path path,StockAnimalStepOwnerTest.Store store,Cut cut,List<Expected> rows)throws Exception{
        var readBefore=new TreeMap<Long,byte[]>();
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(cut)),0,()->{});
        int turns=0,requests=0,reloads=0,jumps=0;var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        try(var level=new TicketedStockLevel(4,1,store,p->{throw new AssertionError("generation");},new StockAnimalStepOwnerTest.Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
            level.restoreTickets(ALL.stream().map(p->new TicketSavedData.Restored(p,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
            for(var p:ALL)StockLocalBlockCommandOwnerTest.load(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();for(var p:ALL)readBefore.put(p.pack(),store.read(p).orElseThrow().bytes());
            var owner=open(level,disk,cut,cut.first,sounds,ALL);var held=owner.loadedColumns();
            eq(held.size(),9,"already held physical bodies");eq(owner.mobViews().size(),1,"existing admitted resident");
            for(var expected:rows){
                var p=expected.p;int t=Integer.parseInt(p[8]);String why=cut+" turn "+t;
                if(t==cut.cold){
                    owner.unload(C);owner=open(level,new ItemEntityAnvil(path),cut,Integer.parseInt(p[9]),sounds,ALL);reloads++;
                    eq(owner.loadedColumns(),held,why+" same held physical owners");
                }
                eq(state(owner)!=null,true,why+" selected existing Float owner");
                level.clearResidentReadSlots();sounds.clear();owner.tick(List.of(C),t,2);
                if(cut.dry){
                    eq(Integer.parseInt(p[30])>0,true,why+" source real dry destination");
                    eq(b(p,32),true,why+" source actual Stroll running");
                    eq(Integer.parseInt(p[33])>0,true,why+" source actual path made");
                    eq(state(owner),null,why+" positive destination remains unsupported");
                    eq(owner.loadedColumns(),held,why+" no new admission");
                    eq(level.pendingResidentReadRows().stream().allMatch(r->r.key()==C.pack()),true,why+" no speculative destination loads");
                    owner.flush(t,()->{});eq(disk.read(C).entities().size(),1,why+" physical owner retained");break;
                }
                var v=owner.mobViews().getFirst();var s=state(owner);
                if(s==null)throw new AssertionError(why+" exact native owner was retired");
                eq(v.entity(),Integer.parseInt(p[9]),why+" actual id");eq(v.uuid(),ID,why+" uuid");
                long[] actual={bits(v.position().x()),bits(v.position().y()),bits(v.position().z()),bits(v.velocity().x()),bits(v.velocity().y()),bits(v.velocity().z()),bits(v.yaw()),bits(v.pitch()),bits(v.headYaw())};
                for(int i=0;i<actual.length;i++)eq(actual[i],n(p,10+i),why+" body field "+i);
                eq(v.ground(),b(p,19),why+" ground");eq(s.random().seed(),n(p,21),why+" native complete draw stream");
                eq(field(mob(owner),"noAction"),Integer.parseInt(p[22]),why+" noAction");
                eq(s.running(),b(p,23),why+" Float running");if(s.running())jumps++;
                eq(s.ambientTime(),Integer.parseInt(p[24]),why+" ambient time");
                eq(s.look()!=null,b(p,25),why+" LookAround running");
                if(s.look()!=null){eq(s.look().time(),Integer.parseInt(p[26]),why+" look time");eq(bits(s.look().relX()),n(p,27),why+" look x");eq(bits(s.look().relZ()),n(p,28),why+" look z");}
                if(Integer.parseInt(p[30])>=0){eq(Integer.parseInt(p[30]),0,why+" native all ten Land failed");eq(Integer.parseInt(p[31]),0,why+" native all ten Default failed");requests++;}
                eq(b(p,32),false,why+" no native Stroll start");eq(Integer.parseInt(p[33]),0,why+" no native path");
                eq(v.air(),Integer.parseInt(p[35]),why+" dry eyes");eq(bits(v.health()),n(p,36),why+" no damage");
                eq(bits((Float)field(field(mob(owner),"look"),"body")),n(p,37),why+" body rotation");
                reads(level,p,why);eq(owner.loadedColumns(),held,why+" no new holder or admission");
                var sr=expected.s;eq(sounds.size(),Integer.parseInt(sr[1]),why+" actual ordered sounds");
                for(int i=0;i<sounds.size();i++){var sound=sounds.get(i);int at=2+i*6;
                    eq(sound.kind().name(),"minecraft:"+sr[at],why+" sound id");eq(bits(sound.kind().volume()),n(sr,at+1),why+" volume");
                    eq(bits(sound.pitch()),n(sr,at+2),why+" pitch");eq(bits(sound.at().x()),n(sr,at+3),why+" sound x");
                    eq(bits(sound.at().y()),n(sr,at+4),why+" sound y");eq(bits(sound.at().z()),n(sr,at+5),why+" sound z");
                }
                owner.flush(t,()->{});var f=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(f.get("Pos"),vec(v.position()),why+" physical Anvil pose");eq(f.get("Motion"),vec(v.velocity()),why+" physical Anvil velocity");
                eq(f.get("fall_distance"),new DoubleTag(Double.longBitsToDouble(n(p,20))),why+" physical fall");
                eq(f.get("Air"),new ShortTag(Short.parseShort(p[35])),why+" physical air");
                eq(f.containsKey("floatGoal"),false,why+" transient selector not serialized");turns++;
            }
            owner.unload(C);
            for(var at:ALL)eq(Arrays.equals(store.read(at).orElseThrow().bytes(),readBefore.get(at.pack())),true,"unchanged physical terrain "+at);
        }
        return new int[]{turns,requests,reloads,jumps};
    }
    private static void unheld(Path path,StockAnimalStepOwnerTest.Store store)throws Exception{
        var cut=new Cut(0,1,13,0,0,true,false);var disk=new ItemEntityAnvil(path);
        disk.initializeIfAbsent(C,List.of(row(cut)),0,()->{});
        try(var level=new TicketedStockLevel(4,1,store,p->{throw new AssertionError("generation");},new StockAnimalStepOwnerTest.Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            StockLocalBlockCommandOwnerTest.load(level,C);level.promoteWaitingBodies();level.settleBetweenTicks();
            var absent=ALL.stream().filter(p->!level.available(p)).toList();
            if(absent.isEmpty())throw new AssertionError("missing unheld control");
            var owner=open(level,disk,cut,1,new ArrayList<>(),List.of(C));eq(state(owner)!=null,true,"selected existing Float source");
            level.clearResidentReadSlots();owner.tick(List.of(C),1,2);
            eq(state(owner),null,"unheld destination search still refuses");
            eq(owner.loadedColumns(),Set.of(C),"no entity admission from unknown terrain");
            eq(absent.stream().noneMatch(level::available),true,"no new FULL holder");
            eq(level.pendingResidentReadRows().stream().allMatch(r->r.key()==C.pack()),true,"no speculative missing-hood request");
            owner.flush(1,()->{});eq(disk.read(C).entities().size(),1,"physical resident retained");
        }
    }
    public static void main(String[] args)throws Exception{
        var rows=new LinkedHashMap<Cut,List<Expected>>();
        try(var in=Objects.requireNonNull(StockFloatWetStrollOwnerTest.class.getResourceAsStream("stock-float-wet-stroll-source.tsv"))){
            var lines=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
            for(int i=0;i<lines.size();i+=2){var p=lines.get(i).split(" ");var s=lines.get(i+1).split(" ");
                var k=new Cut(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Long.parseLong(p[3]),Integer.parseInt(p[4]),Integer.parseInt(p[5]),b(p,6),b(p,7));
                // Distinct native runs of the same cut each start again.
                if(!p[0].equals("P")||!s[0].equals("S"))throw new AssertionError("reference rows");
                if(!rows.containsKey(k)||Integer.parseInt(p[8])>1)rows.computeIfAbsent(k,x->new ArrayList<>()).add(new Expected(p,s));
                else throw new AssertionError("duplicate cut "+k);
            }
        }
        Path tmp=Files.createTempDirectory("stock-float-wet-stroll");int[] total=new int[4];int checks=0;
        try{
            var wet=terrain(tmp.resolve("wet"),false);var dry=terrain(tmp.resolve("dry"),true);
            for(var e:rows.entrySet()){
                var got=route(tmp.resolve("bodies-"+checks++),e.getKey().dry?dry:wet,e.getKey(),e.getValue());
                for(int i=0;i<got.length;i++)total[i]+=got[i];
            }
            unheld(tmp.resolve("unheld"),wet);
            if(total[1]<6||total[2]<3||total[3]==0)throw new AssertionError("missing source controls "+Arrays.toString(total));
            System.out.println(checks+" actual native/physical routes, "+total[0]+" exact turns, "+total[1]+" actual both-failed Stroll requests (20 choices each), "+total[2]+" cold reloads, "+total[3]+" Float-running turns, three positive destination refusals, one absent-holder refusal");
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
