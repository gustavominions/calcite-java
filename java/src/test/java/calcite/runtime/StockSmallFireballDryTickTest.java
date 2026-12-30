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

/** Native already-shot ownerless small fireball full dry free-flight tick:
 * physical signed held chunk transfers, Body.land, rain, and base reads. */
public final class StockSmallFireballDryTickTest {
    private static final UUID ID=new UUID(1785,86);
    private static final double[][] CASES={
        {15.8,-50,8.5,.3,-.1,0,0,0,0},{.12,-50,.12,-.17,-.08,-.17,0,1,1.25},
        {-15.8,-50,-15.8,-.2,-.14,-.2,0,1,0},{15.9,-50,15.9,0,-.075,0,1,1,0},
        {15.92,-50,8.5,0,0,0,0,1,1.1},{-15.8,-50,.2,.12,.06,-.15,1,1,0}
    };
    private static CompoundTag source(double[] a){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:small_fireball"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(a[0],a[1],a[2])));f.put("Motion",vec(new Vec3(a[3],a[4],a[5])));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(135),new FloatTag(25))));
        f.put("HasBeenShot",new ByteTag((byte)1));f.put("LeftOwner",new ByteTag((byte)1));
        f.put("fall_distance",new DoubleTag(a[8]));f.put("Fire",new ShortTag((short)20));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        f.put("acceleration_power",new DoubleTag(.1));return new CompoundTag(f);
    }
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(float d){return Integer.toUnsignedString(Float.floatToRawIntBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static Tag layer(int height,String block){return new CompoundTag(Map.of("height",new IntTag(height),"block",new StringTag("minecraft:"+block)));}
    private static StockWorldGeneration generator(boolean roof)throws Exception{
        var layers=new ArrayList<Tag>();layers.add(layer(4,"stone"));
        if(roof){layers.add(layer(18,"air"));layers.add(layer(1,"stone"));}
        var dim="minecraft:overworld";
        var settings=new CompoundTag(Map.of("seed",new LongTag(1785),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(dim,new CompoundTag(Map.of("type",new StringTag(dim),"generator",
                new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",
                    new CompoundTag(Map.of("layers",new ListTag(10,layers),"biome",new StringTag("minecraft:plains")))))))))));
        return StockWorldGeneration.open(settings,dim,SurfaceAssets.open(Path.of(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))),
                null,Path.of(System.getenv("CALCITE_TEST_FEATURE_FACTS")),null);
    }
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
            var at=new BlockPos((r.nextInt(3)-1)*16,-60,(r.nextInt(3)-1)*16);
            if(r.nextInt(2)==0)plan.load(at);else plan.peek(at);
        }
        check(level.acceptResidentReads(plan),"native prefix");
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seed,boolean rains,
            StockSpawnSettings climate,List<ChunkPos> cols)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain edit");});
        var shapes=MovementShapeCatalog.builtin();
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        physics.nativeGroundPosts(event->{throw new AssertionError("no ground or splash");});
        physics.nativeProjectileSplashSound(event->{throw new AssertionError("dry source sound");});
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seed,0));
        o.nativeSlimeRainFacts(()->rains,climate,-63);
        o.projectileImpact(event->{throw new AssertionError("no impact");});
        for(var at:cols)o.activate(at);
        return o;
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;List<String> expected;
        if(emit)expected=List.of();else try(var in=Objects.requireNonNull(StockSmallFireballDryTickTest.class.getResourceAsStream("stock-small-fireball-dry-tick-source.tsv"))){
            expected=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-fireball-dry-tick");
        var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        int lines=0,reopens=0,transfers=0,issued=0;
        try{
            for(int i=0;i<CASES.length;i++){
                var a=CASES[i];var dir=root.resolve("world-"+i);
                var store=new StockInsideReadOrderTest.Store(dir.resolve("terrain"),generator(a[6]!=0));
                try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                    var cols=new ArrayList<ChunkPos>();var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
                        var at=new ChunkPos(x,z);cols.add(at);tickets.add(new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31)));
                    }
                    level.restoreTickets(tickets);for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var sky=new BlockPos((int)Math.floor(a[0]),-50,(int)Math.floor(a[2]));
                    check(level.skyExposed(sky)==(a[6]==0),"actual clear/roof");
                    var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));int loads=store.loads;
                    for(boolean cold:new boolean[]{false,true}){
                        var bodyPath=dir.resolve("entities-"+cold);var disk=new ItemEntityAnvil(bodyPath);
                        var at=ChunkPos.containing(a[0],a[2]);disk.initializeIfAbsent(at,List.of(source(a)),0,()->{});
                        var ids=new AtomicInteger();var seeds=new RegionCounters.Seeds(1785L+i,0);
                        var o=owner(level,disk,ids,seeds,a[7]!=0,climate,cols);CompoundTag row=null;
                        for(int t=1;t<=6;t++){
                            if(cold&&t==4){
                                check(new ItemEntityAnvil(bodyPath).read(at).entities().getFirst().equals(row),"physical cold history");
                                o=owner(level,new ItemEntityAnvil(bodyPath),ids,seeds,a[7]!=0,climate,cols);
                                check(row.children().get("Pos").equals(vec(o.blazeFireballViews().getFirst().position())),"cold admitted body");reopens++;
                            }
                            level.settleBetweenTicks();before(level,i*100L+t);
                            o.tick(List.of(at),t,2);o.flush(t,()->{});
                            var b=o.blazeFireballViews().getFirst();var next=ChunkPos.containing(b.position().x(),b.position().z());
                            if(!next.equals(at)){check(new ItemEntityAnvil(bodyPath).read(at).entities().isEmpty(),"physical source transfer");transfers++;}
                            at=next;row=new ItemEntityAnvil(bodyPath).read(at).entities().getFirst();var f=row.children();
                            check(f.get("Pos").equals(vec(b.position()))&&f.get("Motion").equals(vec(b.velocity())),"physical body");
                            var rot=((ListTag)f.get("Rotation")).elements();
                            String actual=i+"\t"+cold+"\t"+t+"\t"+b.entity()+"\t"+bits(b.position())+"\t"+bits(b.velocity())+"\t"+
                                    bits(((DoubleTag)f.get("fall_distance")).value())+"\t"+bits(((FloatTag)rot.get(0)).value())+"\t"+bits(((FloatTag)rot.get(1)).value())+"\t"+
                                    ((ShortTag)f.get("Fire")).value()+"\t"+(b.onFire()?1:0)+"\t"+o.bodyRandomState(ID).orElseThrow().seed()+"\t0\t"+snapshot(level);
                            if(emit)System.out.println(actual);else check(actual.equals(expected.get(lines)),"native "+i+"/"+cold+"/"+t+"\n"+actual+"\n"+expected.get(lines));
                            lines++;
                            var pending=level.pendingResidentReadRows();level.settleBetweenTicks();
                            for(var read:pending){check(level.hasReadTicket(ChunkPos.unpack(read.key()),33),"actual ordinary UNKNOWN");issued++;}
                        }
                        level.ageTickets(true);level.ageTickets(true);
                        for(var k:cols)check(!level.hasReadTicket(k,33),"actual UNKNOWN expiry");
                    }
                    if(i==1)for(String control:List.of("foreign-row","opaque-neighbor")){
                        var disk=new ItemEntityAnvil(dir.resolve(control));var row=source(a);
                        if(control.equals("foreign-row")){
                            var f=new LinkedHashMap<>(row.children());f.put("Tags",new ListTag(8,List.of(new StringTag("foreign"))));
                            row=new CompoundTag(f);
                        }
                        var rows=new ArrayList<CompoundTag>();rows.add(row);
                        var opaque=new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                                "UUID",LiveItemEntities.uuidTag(new UUID(1785,87)),"Pos",vec(new Vec3(.5,-47,.5)),
                                "Motion",vec(new Vec3(0,0,0))));
                        if(control.equals("opaque-neighbor"))rows.add(opaque);
                        var at=ChunkPos.containing(a[0],a[2]);disk.initializeIfAbsent(at,rows,0,()->{});
                        var o=owner(level,disk,new AtomicInteger(),new RegionCounters.Seeds(1785L+i,0),true,climate,cols);
                        level.settleBetweenTicks();before(level,114);
                        String prefix=snapshot(level);
                        o.tick(List.of(at),1,2);o.flush(1,()->{});
                        var b=o.blazeFireballViews().getFirst();var next=ChunkPos.containing(b.position().x(),b.position().z());
                        var saved=disk.read(next).entities().stream().filter(r->r.children().get("UUID").equals(LiveItemEntities.uuidTag(ID))).findFirst().orElseThrow();
                        check(saved.children().get("fall_distance").equals(row.children().get("fall_distance"))
                                &&o.bodyRandomState(ID).isEmpty()&&snapshot(level).equals(prefix),"no foreign native read receipt "+control);
                        if(control.equals("opaque-neighbor"))check(disk.read(at).entities().contains(opaque),"opaque source unchanged");
                        level.settleBetweenTicks();
                    }
                    for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"physical terrain unchanged");
                    check(store.loads==loads,"speculative terrain load");
                }
            }
            check(emit||lines==expected.size(),"native row coverage");
            System.err.println("StockSmallFireballDryTickTest: "+lines+" native frames, "+reopens+" cold physical reopens, "+transfers+" actual chunk body transfers, "+issued+" UNKNOWN tickets, expiry, unchanged terrain and two exact native-source refusals");
        }finally{StockInsideReadOrderTest.cleanup(root);}
    }
}
