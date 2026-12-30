package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Native CAL-3051/CAL-3053 complete ordinary dry stock orb tick owner:
 * actual FULL/BIOMES and landing event retention without new entity reads. */
public final class StockOrbDryReadOrderTest {
    private static final UUID ID=new UUID(1785,84);
    private static final double[][] CASES={
        {15.8,-50,8.5,.07,-.02,0,0,0,0,0,0},{.2,-50,.2,-.07,-.02,-.07,0,0,.5,0,1},
        {15.8,-50,15.8,.07,0,.07,1,0,1.5,0,1},{-15.8,-50,-15.8,-.07,.02,-.07,1,0,1.5,0,0},
        {17.26,-60,8.5,0,-.0784,0,0,1,0,0,1},{15.8,-59.8,15.8,.05,-.2,.05,0,0,2,0,1},
        {.2,-59.7,.2,-.05,-.32,-.05,1,0,4.25,0,0},{-15.8,-60,-15.8,-.01,-.03,-.01,0,1,0,0,0},
        {15.8,-59.8,.2,.03,-.05,-.03,0,0,1.1,1,1},{8.5,-50,8.5,0,0,0,1,0,2.25,0,1},
        {15.75,-50,.25,0,0,0,1,0,0,0,0},{8.5,-60,8.5,0,0,0,1,1,1.25,0,1}
    };
    private static CompoundTag source(double[] a){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:experience_orb"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(a[0],a[1],a[2])));f.put("Motion",vec(new Vec3(a[3],a[4],a[5])));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)20));f.put("Value",new ShortTag((short)7));f.put("Count",new IntTag(2));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(a[8]));
        f.put("OnGround",new ByteTag((byte)a[7]));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        if(a[6]!=0)f.put("NoGravity",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static String snapshot(TicketedStockLevel level){
        var slots=level.residentReadHeldSlots();var raw=new ArrayList<String>();
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Long.toString(slots.get(i).key()):"8053347149716602");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Byte.toString(slots.get(i).status()):"-1");
        for(int i=0;i<4;i++)raw.add(i<slots.size()?Integer.toString(slots.get(i).held()):"0");
        var description=new ArrayList<String>();
        for(int i=0;i<4;i++){if(i>=slots.size()){description.add("none");continue;}var r=slots.get(i);var at=ChunkPos.unpack(r.key());description.add(at.x()+":"+at.z()+":"+r.status());}
        var pending=level.pendingResidentReadRows().stream().map(r->{var at=ChunkPos.unpack(r.key());return at.x()+":"+at.z()+"@"+r.level();}).toList();
        return "["+String.join(", ",raw)+"]\tslots=["+String.join(",",description)+"] pending=["+String.join(",",pending)+"]";
    }
    private static void before(TicketedStockLevel level,long seed){
        level.clearResidentReadSlots();var r=new WorldgenRandom.Legacy(seed);
        var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        for(int j=0,n=r.nextInt(7);j<n;j++){
            var at=new BlockPos((r.nextInt(5)-2)*16,-60,(r.nextInt(5)-2)*16);
            if(r.nextInt(2)==0)plan.load(at);else plan.peek(at);
        }
        check(level.acceptResidentReads(plan),"native prefix");
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seed,boolean rains,
            StockSpawnSettings climate,List<ChunkPos> cols,List<LiveItemPhysics.GroundLanding> events)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain edit");});
        var shapes=MovementShapeCatalog.builtin();
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.nativeGroundPosts(event->{check(event.source().equals(ID)&&event.event().equals("minecraft:hit_ground"),"only orb source");events.add(event);});
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seed,0));
        o.bindResidentIdleAmbient(sound->{throw new AssertionError("unexpected sound");});
        o.nativeSlimeRainFacts(()->rains,climate,-63);
        for(var at:cols)o.activate(at);
        return o;
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;List<String> expected;
        if(emit)expected=List.of();else try(var in=Objects.requireNonNull(StockOrbDryReadOrderTest.class.getResourceAsStream("stock-orb-dry-read-order-source.tsv"))){
            expected=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-orb-reads");
        var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        int lines=0,reopens=0,landings=0,transfers=0,issued=0;
        try{
            for(int i=0;i<CASES.length;i++){
                var a=CASES[i];var dir=root.resolve("world-"+i);
                var store=new StockInsideReadOrderTest.Store(dir.resolve("terrain"),StockInsideReadOrderTest.generator(a[9]!=0));
                try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                    var cols=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
                        var at=new ChunkPos(x,z);cols.add(at);tickets.add(new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
                    }
                    level.restoreTickets(tickets);
                    for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));int loads=store.loads;
                    for(boolean cold:new boolean[]{false,true}){
                        var bodyPath=dir.resolve("entities-"+cold);var disk=new ItemEntityAnvil(bodyPath);
                        var at=ChunkPos.containing(a[0],a[2]);disk.initializeIfAbsent(at,List.of(source(a)),0,()->{});
                        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L+i,0);
                        var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
                        var o=owner(level,disk,ids,seeds,a[10]!=0,climate,cols,posts);CompoundTag row=null;
                        for(int t=1;t<=6;t++){
                            if(cold&&t==4){
                                o=owner(level,new ItemEntityAnvil(bodyPath),ids,seeds,a[10]!=0,climate,cols,posts);
                                var b=o.orbViews().getFirst();check(row.children().get("Pos").equals(vec(b.position()))&&row.children().get("Motion").equals(vec(b.velocity())),"physical cold");
                                reopens++;
                            }
                            level.settleBetweenTicks();before(level,i*100L+t);int count=posts.size();
                            o.tick(List.of(at),t,2);o.flush(t,()->{});
                            var b=o.orbViews().getFirst();var next=ChunkPos.containing(b.position().x(),b.position().z());
                            if(!next.equals(at))transfers++;at=next;
                            row=new ItemEntityAnvil(bodyPath).read(at).entities().getFirst();var f=row.children();
                            check(f.get("Pos").equals(vec(b.position()))&&f.get("Motion").equals(vec(b.velocity())),"physical body");
                            int landed=posts.size()-count;landings+=landed;
                            String actual=i+"\t"+cold+"\t"+t+"\t"+b.entity()+"\t"+bits(b.position())+"\t"+bits(b.velocity())+"\t"+
                                    bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+b.ground()+"\t"+((ShortTag)f.get("Health")).value()+"\t"+
                                    ((ShortTag)f.get("Age")).value()+"\t"+o.bodyRandomState(ID).orElseThrow().seed()+"\t"+landed+"\t"+snapshot(level);
                            if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),"native "+i+"/"+cold+"/"+t+"\n"+actual+"\n"+expected.get(lines));
                            lines++;
                            var pending=level.pendingResidentReadRows();
                            level.settleBetweenTicks();
                            for(var read:pending){
                                check(level.hasReadTicket(ChunkPos.unpack(read.key()),33),"actual ordinary UNKNOWN");
                                issued++;
                            }
                        }
                        level.ageTickets(true);level.ageTickets(true);
                        for(var k:cols)check(!level.hasReadTicket(k,33),"actual UNKNOWN expiry");
                    }
                    for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"physical terrain unchanged");
                    check(store.loads==loads,"speculative terrain load");
                    if(i==0)for(String control:List.of("viewer","opaque","noncanonical")){
                        var disk=new ItemEntityAnvil(dir.resolve(control));var row=source(a);
                        var rows=new ArrayList<CompoundTag>();
                        if(control.equals("noncanonical")){var f=new LinkedHashMap<>(row.children());f.put("Labels",new ListTag(8,List.of(new StringTag("x"))));row=new CompoundTag(f);}
                        if(control.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(1785,85)),
                                "Pos",vec(new Vec3(15.5,-50,8.5)),"Motion",vec(new Vec3(0,0,0)))));
                        rows.add(row);var at=ChunkPos.containing(a[0],a[2]);disk.initializeIfAbsent(at,rows,0,()->{});
                        var o=owner(level,disk,new AtomicInteger(),new RegionCounters.Seeds(1785L,0),false,climate,cols,new ArrayList<>());
                        if(control.equals("viewer"))o.orbViewer(new ExperienceOrb.Player(99,88,new Vec3(15.8,-50,8.5),1.62F,false,false));
                        level.settleBetweenTicks();level.clearResidentReadSlots();o.tick(List.of(at),1,2);
                        check(level.pendingResidentReadRows().isEmpty()&&level.residentReadSlots().isEmpty(),"new source on refused "+control);
                    }
                }
            }
            if(!emit)check(lines==expected.size()&&reopens==12&&landings>0&&transfers>0&&issued>0,"coverage");
        }finally{StockInsideReadOrderTest.cleanup(root);}
        if(!emit)System.out.println(lines+" exact native dry orb cache/body turns, "+landings+" real land posts, "+issued+" real UNKNOWN receipts, "+transfers+" physical transfers, "+reopens+" cold continuations and three refusals");
    }
}
