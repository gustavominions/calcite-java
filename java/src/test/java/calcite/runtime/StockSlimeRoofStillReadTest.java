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
import java.util.zip.GZIPInputStream;
import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** CAL-3242's original native fast/ordinary roof and stationary cube cases.
 * The current Java owner drives real shapes, tickets and physical body saves. */
public final class StockSlimeRoofStillReadTest {
    private static final UUID ID=new UUID(3242,83);
    private static final double GRAVITY_DRAG=-.08*(double).98F;
    private static CompoundTag row(double x,double z,boolean roof){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:slime"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(x,roof?-59.9:-60.0,z)));f.put("Motion",vec(new Vec3(0,roof?2.8:GRAVITY_DRAG,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));f.put("Size",new IntTag(0));f.put("Health",new FloatTag(1));
        f.put("Invulnerable",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)(roof?0:1)));f.put("wasOnGround",new ByteTag((byte)(roof?0:1)));
        if(!roof)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:movement_speed"),"base",new DoubleTag(0))))));
        return new CompoundTag(f);
    }
    private static void rejectAttributes(CompoundTag accepted){
        var map=new LinkedHashMap<>(accepted.children());
        var attr=new LinkedHashMap<String,Tag>(Map.of("id",new StringTag("minecraft:movement_speed"),"base",new DoubleTag(0)));
        for(String why:List.of("nonzero","other","modifier","negative-zero","second")){
            var fields=new LinkedHashMap<>(attr);
            switch(why){case "nonzero"->fields.put("base",new DoubleTag(.3));
                case "other"->fields.put("id",new StringTag("minecraft:scale"));
                case "modifier"->fields.put("modifiers",new ListTag(10,List.of()));
                case "negative-zero"->fields.put("base",new DoubleTag(-0.0));}
            var rows=new ArrayList<Tag>();rows.add(new CompoundTag(fields));if(why.equals("second"))rows.add(new CompoundTag(fields));
            map.put("attributes",new ListTag(10,rows));check(StockSavedSlime.read(map)==null,"attribute refusal "+why);
        }
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(float d){return Integer.toUnsignedString(Float.floatToRawIntBits(d));}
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
        level.clearResidentReadSlots();
        var r=new WorldgenRandom.Legacy(seed);var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
        for(int j=0,n=r.nextInt(9);j<n;j++){
            var at=new BlockPos((r.nextInt(5)-2)*16,-60,(r.nextInt(5)-2)*16);
            if(r.nextInt(2)==0)plan.load(at);else plan.peek(at);
        }
        check(level.acceptResidentReads(plan),"native before");
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,long seed,boolean rains,StockSpawnSettings climate,List<ChunkPos> cols,List<LiveItemPhysics.GroundLanding> events)throws Exception{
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
        // Same genuine production post binding: the actual empty physical
        // receiver shell still makes native getChunkNow reads on landing.
        physics.nativeGroundPosts(event->{check(event.source().equals(ID)&&event.event().equals("minecraft:hit_ground"),"only native ground source");events.add(event);});
        var o=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
        o.bindResidentIdleAmbient(sound->{});
        o.nativeSlimeRainFacts(()->rains,climate,-63);
        for(var at:cols)o.activate(at);
        return o;
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;List<String> expected;
        if(emit)expected=List.of();
        else try(var in=new GZIPInputStream(Objects.requireNonNull(StockSlimeRoofStillReadTest.class.getResourceAsStream("stock-slime-roof-still-source.tsv.gz")))){
            expected=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-slime-roof-still");int lines=0,hits=0,cold=0,landings=0;
        var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        try{
            for(boolean roof:new boolean[]{true,false}){
                var dir=root.resolve(roof?"roof":"still");var store=new StockInsideReadOrderTest.Store(dir.resolve("terrain"),StockInsideReadOrderTest.generator(roof));
                try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                    var cols=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
                        var at=new ChunkPos(x,z);cols.add(at);tickets.add(new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
                    }
                    level.restoreTickets(tickets);
                    for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));int loads=store.loads;
                    var random=new WorldgenRandom.Legacy(3053);
                    for(int round=0;round<(roof?20:40);round++){
                        double rx=random.nextDouble()*36.0-10.0,rz=random.nextDouble()*36.0-10.0;random.nextInt(1);
                        double x=roof?rx:17.26,z=roof?rz:8.5;
                        var bodyPath=dir.resolve("entities-"+round);var disk=new ItemEntityAnvil(bodyPath);
                        var start=ChunkPos.containing(x,z);var input=row(x,z,roof);
                        if(!roof&&round==0)rejectAttributes(input);
                        disk.initializeIfAbsent(start,List.of(input),0,()->{});
                        var events=new ArrayList<LiveItemPhysics.GroundLanding>();
                        var o=owner(level,disk,3053+round,round%3==2,climate,cols,events);
                        check(o.mobViews().size()==1,"actual saved admission "+roof+"/"+round);
                        CompoundTag prior=null;
                        for(int t=1;t<=(roof?8:60);t++){
                            level.settleBetweenTicks();before(level,round*100L+t-1);
                            long h=level.nativeFlatSlimeReceipts();
                            var entering=o.mobViews().getFirst();
                            var c=ChunkPos.containing(entering.position().x(),entering.position().z());int posts=events.size();
                            o.tick(List.of(c),t,2);o.flush(t,()->{});
                            check(o.mobViews().size()==1,"retired body "+roof+"/"+round+"/"+t);
                            var b=o.mobViews().getFirst();var at=ChunkPos.containing(b.position().x(),b.position().z());
                            boolean landed=!entering.ground()&&b.ground();
                            check(events.size()==posts+(landed?1:0),"exact real landing emission");
                            if(landed){check(events.getLast().feet().equals(b.position()),"landing pose");landings++;}
                            prior=new ItemEntityAnvil(bodyPath).read(at).entities().getFirst();
                            var f=prior.children();check(f.get("Pos").equals(vec(b.position()))&&f.get("Motion").equals(vec(b.velocity())),"physical body");
                            check(Objects.equals(f.get("attributes"),input.children().get("attributes")),"canonical attribute unchanged");
                            long fast=level.nativeFlatSlimeReceipts()-h;hits+=fast;
                            String actual=roof+"\t"+round+"\t"+t+"\t"+bits(b.position())+"\t"+bits(b.velocity())+"\t"+
                                    bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+b.ground()+"\t"+o.bodyRandomState(ID).orElseThrow().seed()+"\t"+
                                    o.residentIdleTicks(ID)+"\t"+bits(b.yaw())+"\t"+snapshot(level)+"\t"+fast;
                            if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),"native "+roof+"/"+round+"/"+t+"\n"+actual+"\n"+expected.get(lines));
                            lines++;
                        }
                        // Independent cold body activation: exact saved pose,
                        // zero attribute, generation and no new read ticket.
                        var coldOwner=owner(level,new ItemEntityAnvil(bodyPath),4053+round,false,climate,cols,new ArrayList<>());
                        check(coldOwner.mobViews().size()==1,"physical cold admission");
                        var body=coldOwner.mobViews().getFirst();check(prior.children().get("Pos").equals(vec(body.position()))
                                &&prior.children().get("Motion").equals(vec(body.velocity())),"physical cold pose");cold++;
                    }
                    for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"physical terrain unchanged");
                    check(store.loads==loads,"speculative source load");
                }
            }
            if(!emit)check(lines==expected.size()&&hits>0&&cold==60&&landings==58,"native full coverage");
        }finally{StockInsideReadOrderTest.cleanup(root);}
        if(!emit)System.out.println(lines+" exact native roof/zero-speed slime body/cache frames, "+hits+" fast receipts, "+landings+" actual landing posts, "+cold+" physical cold reopens");
    }
}
