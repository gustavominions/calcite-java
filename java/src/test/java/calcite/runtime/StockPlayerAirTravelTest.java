package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;

/** Real held player ticket, body loan, environment/inside and local view
 * publication; physical native air-path frames and cold player saves. */
public final class StockPlayerAirTravelTest {
    private static final String DIM="minecraft:overworld";
    private static final double[] SPEEDS={-.7,-.5,-.125,-.003,-.0029,-0.0,0,.0029,.003,.125,.5,.85};
    private static final int ENTITY=1;
    static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    static String bits(double v){return Long.toUnsignedString(Double.doubleToRawLongBits(v));}
    static String pattern(TicketedStockLevel l){return String.join(",",l.residentReadStatusSlots().stream().map(v->v.key()+":"+v.status()).toList());}
    static String pending(TicketedStockLevel l){return String.join(",",l.pendingResidentReadRows().stream().map(v->v.key()+"@"+v.level()).toList());}
    static int fire(StockPlayVitals v){return ((ShortTag)v.snapshot().children().get("Fire")).value();}
    static StockWorldGeneration gen(Path assets)throws Exception{
        var flat=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                "layers",new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(128),"block",new StringTag("minecraft:stone"))))),
                "biome",new StringTag("minecraft:plains")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(4081),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",flat))))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    static AuthoritativeMovement body(TicketedStockLevel level,Vec3 at,CompoundTag nbt)throws Exception{
        var world=new MovementCollisionWorld(new LiveMovementGeometry(level::block,MovementShapeCatalog.builtin(),BlockRaycast.Border.widest(),-64,320));
        var motion=SavedPlayerPosition.stockJoinMotion(world,at,new AuthoritativeMovement.Angles(0,0),nbt);
        var wire=new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        wire.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        wire.beginOwnerTick();
        return motion;
    }
    static StockPlayInventoryOwner emptyInventory()throws Exception{
        var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();return inv;
    }
    static int refusals(TicketedStockLevel level,LiveItemEntities items)throws Exception{
        int checked=0;
        for(int guard=0;guard<8;guard++){
            var p=new Vec3(guard==0?15.5:8.5,guard==1?64.5:75.25,8.5);
            var f=new LinkedHashMap<String,Tag>();f.put("Motion",vec(guard==2?.125:0,-.125,0));
            f.put("Fire",new ShortTag((short)-5));f.put("fall_distance",new DoubleTag(3.25));
            if(guard==3)f.put("OnGround",new ByteTag((byte)1));
            if(guard==4)f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                    "id",new StringTag("minecraft:gravity"),"base",new DoubleTag(.04))))));
            var nbt=new CompoundTag(f);var motion=body(level,p,nbt);var vitals=new StockPlayVitals(nbt);var inventory=emptyInventory();
            if(guard==5)inventory.inventory().setMenuSlot(9,new calcite.wire.ScalarItemStacks.Stack(StockItemData.id("minecraft:stone"),1,List.of()));
            level.enter(ENTITY,motion.snapshot());level.settleBetweenTicks();
            if(guard==6){level.enter(2,motion.snapshot());level.settleBetweenTicks();}
            if(guard==7)level.bindStockPlayerRain(()->true,(pos,plan)->false);
            // Across movement is now owned when its continuous native
            // meter is known. Preserve the previous refusal for the
            // unrepresented client/source history, not the new exact path.
            if(guard==2)motion.retireDryServerEmission();
            var before=motion.snapshot();
            var source=new StockPlayerTravel.Source(motion,level,items,BlockRaycast.Border.widest(),v->{throw new AssertionError("refused view");});
            vitals.environmentTick(ENTITY,before,level,inventory,packet->{},source);
            check(motion.snapshot().equals(before)&&level.ownsLocalRelativeStart(ENTITY,before),"source refusal "+guard);
            if(guard==7)level.bindStockPlayerRain(()->false,(pos,plan)->false);
            if(guard==6)level.leave(2);
            level.leave(ENTITY);level.settleBetweenTicks();checked++;
        }
        // Interruption of the actual moved view returns the body and
        // source ticket to the original feet, without repeating travel.
        var p=new Vec3(8.5,75.25,8.5);var nbt=new CompoundTag(Map.of("Motion",vec(0,-.125,0)));
        var motion=body(level,p,nbt);level.enter(ENTITY,motion.snapshot());level.settleBetweenTicks();
        var before=motion.snapshot();var calls=new java.util.concurrent.atomic.AtomicInteger();
        var source=new StockPlayerTravel.Source(motion,level,items,BlockRaycast.Border.widest(),v->{
            if(calls.incrementAndGet()==1)throw new IllegalStateException("interrupted player view");
            check(v.position().equals(p),"failure restored actual source view");
        });
        try{source.begin(ENTITY,before,level);throw new AssertionError("view interruption lost");}
        catch(IllegalStateException expected){check(expected.getMessage().equals("interrupted player view"),"exact view interruption");}
        check(calls.get()==2&&motion.snapshot().position().equals(p)&&level.ownsLocalRelativeStart(ENTITY,motion.snapshot())
                &&motion.snapshot().physics().velocity().y()==(-.125-.08)*(double).98F,"interrupted body return retains exact velocity");
        level.leave(ENTITY);level.settleBetweenTicks();
        return checked+1;
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;
        List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerAirTravelTest.class.getResourceAsStream("stock-player-air-travel-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-air-travel");
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,views=0,issued=0,refused=0;
        try{
            var store=new StockInsideReadOrderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                var images=new HashMap<ChunkPos,byte[]>();
                for(var at:cols){StockLocalBlockCommandOwnerTest.load(level,at);images.put(at,store.raw(at));}
                level.promoteWaitingBodies();level.settleBetweenTicks();
                level.bindStockPlayerRain(()->false,(p,r)->{throw new AssertionError("not raining");});
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var at:cols)disk.initializeIfAbsent(at,List.of(),0,()->{});
                var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
                var items=new LiveItemEntities(physics,disk,()->{throw new AssertionError("no new entity");},()->{throw new AssertionError("no UUID");});
                for(var at:cols)items.activate(at);
                var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int physicalLoads=store.loads;
                for(int scene=0;scene<SPEEDS.length;scene++)for(int col=0;col<2;col++){
                    var at=new Vec3(col==0?8.5:-7.5,75.25+col*.5,8.5);
                    var nbt=new CompoundTag(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                            "Motion",vec(0,SPEEDS[scene],0)));
                    var motion=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inventory=emptyInventory();
                    level.enter(ENTITY,motion.snapshot());level.settleBetweenTicks();
                    var published=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var source=new StockPlayerTravel.Source(motion,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(ENTITY,p),"owner view at published body");
                        published.add(p);
                    });
                    for(int turn=1;turn<=3;turn++){
                        published.clear();level.clearResidentReadSlots();
                        var before=motion.snapshot();
                        var output=vitals.environmentTick(ENTITY,before,level,inventory,p->{throw new AssertionError("no tracked event");},source);
                        var after=motion.snapshot();var speed=after.physics().velocity();
                        check(output.isEmpty()&&vitals.health()==20&&vitals.status().air()==300,"quiet player own tick");
                        check(after.position().equals(at)&&!after.awaitingTeleport()&&
                                after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())
                                &&after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()
                                &&after.tick()==before.tick()&&vitals.fallDistance()==3.25,"snap retains authority and client fall");
                        double moved=at.y()+(Math.abs(before.physics().velocity().y())<.003?0:before.physics().velocity().y());
                        if(moved==at.y()){check(published.isEmpty(),"unchanged native view");}
                        else{
                            check(published.size()==2&&published.getFirst().position().y()==moved&&published.getLast().equals(after),
                                    "real body_back view then snap-back");
                            views+=2;
                        }
                        var feet=PlayerSaveFiles.withPose(vitals.snapshot(),DIM,
                                new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0));
                        var fields=new LinkedHashMap<>(feet.children());fields.put("Motion",vec(speed.x(),speed.y(),speed.z()));
                        fields.put("OnGround",new ByteTag((byte)(after.physics().onGround()?1:0)));
                        var coldId=new UUID(4081,rows);saves.save(coldId,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(coldId).orElseThrow().data();
                        var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,
                                MovementShapeCatalog.builtin(),BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        check(restored.snapshot().physics().velocity().equals(speed)&&new StockPlayVitals(cold).fallDistance()==3.25&&
                                fire(new StockPlayVitals(cold))==-20,"physical cold motion, fall and fire");
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(moved)+"\t"+bits(after.position().y())+"\t"+bits(speed.x())+
                                "\t"+bits(speed.y())+"\t"+bits(speed.z())+"\t"+bits(vitals.fallDistance())+"\t"+fire(vitals)+"\t"+
                                after.physics().onGround()+"\t"+after.physics().horizontalCollision()+"\t"+after.physics().verticalCollision()+
                                "\t"+after.physics().verticalBelow()+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);
                        else check(row.equals(nativeRows.get(rows)),"native source row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var asks=level.pendingResidentReadRows();check(!asks.isEmpty(),"actual full read");
                        level.settleBetweenTicks();for(var req:asks){check(level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"physical UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var req:asks)check(!level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"UNKNOWN expiry");
                        motion.beginServerTick();rows++;
                    }
                    level.leave(ENTITY);level.settleBetweenTicks();
                }
                refused=refusals(level,items);
                for(var at:cols)check(Arrays.equals(images.get(at),store.raw(at)),"terrain bytes untouched");
                check(store.loads==physicalLoads,"no new physical terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==72&&views>0&&issued>0&&refused==9,"witness count");
        if(!emit){check(nativeRows.size()==rows,"all native rows");System.out.println(rows+" exact native player travel turns and cold files; "+views+" real view publications, "+issued+" UNKNOWN receipts, "+refused+" refusal/interruption controls");}
    }
}
