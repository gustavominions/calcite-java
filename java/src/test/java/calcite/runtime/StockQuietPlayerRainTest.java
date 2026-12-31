package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

import static calcite.runtime.StockInsideReadOrderTest.check;

/** Physical held FULL reads, accepted packets, and an actual player file reopened after each quiet tick. */
public final class StockQuietPlayerRainTest {
    private static final double[][] LEGS={{8.5,8.5},{15.9,15.9},{-.1,-.1},{15.6,16.2},{.375,-.25},{8.2,8.5}};
    private static final String DIM="minecraft:overworld";
    private static CompoundTag layer(int h,String name){return new CompoundTag(Map.of("height",new IntTag(h),"block",new StringTag("minecraft:"+name)));}
    private static StockWorldGeneration gen(int mode,Path assets)throws Exception{
        var layers=new ArrayList<Tag>();layers.add(layer(128,"stone"));
        if(mode==3){layers.add(layer(16,"air"));layers.add(layer(1,"stone"));}
        var flat=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                "layers",new ListTag(10,layers),"biome",new StringTag(mode==2?"minecraft:snowy_plains":"minecraft:plains")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(3053),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",flat))))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    private static String slots(TicketedStockLevel l){return String.join(",",l.residentReadStatusSlots().stream()
            .map(r->r.key()+":"+r.status()).toList());}
    private static String pending(TicketedStockLevel l){return String.join(",",l.pendingResidentReadRows().stream().map(r->r.key()+"@"+r.level()).toList());}
    private static StockPlayVitals body(int fire,int frozen)throws Exception{return new StockPlayVitals(new CompoundTag(Map.of(
            "Fire",new ShortTag((short)fire),"TicksFrozen",new IntTag(frozen))));}
    private static int fire(StockPlayVitals p){return ((ShortTag)p.snapshot().children().get("Fire")).value();}
    private static int guards;
    public static void main(String[] args)throws Exception{
        boolean emit=args.length!=0;
        List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockQuietPlayerRainTest.class.getResourceAsStream("stock-quiet-player-rain-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        var shapes=MovementShapeCatalog.builtin();var root=Files.createTempDirectory("player-rain-owner");
        int rows=0,issued=0,moves=0;
        try{for(int mode=0;mode<4;mode++){
            var dir=root.resolve(Integer.toString(mode));var store=new StockInsideReadOrderTest.Store(dir.resolve("terrain"),gen(mode,assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=List.of(new ChunkPos(-1,0),new ChunkPos(0,0),new ChunkPos(1,0));
                level.restoreTickets(cols.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                var images=new HashMap<ChunkPos,byte[]>();
                for(var at:cols){StockLocalBlockCommandOwnerTest.load(level,at);images.put(at,store.raw(at));}
                level.promoteWaitingBodies();level.settleBetweenTicks();int physicalLoads=store.loads;
                var weather=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                        new PreparedOverworldEnvironment.Weather(0,30,30,mode!=0,false,false),Map.of(),Set.of(DIM),false),Map.of(DIM,new Random(3053)));
                java.util.function.BooleanSupplier wet=()->weather.levels(DIM).orElseThrow().raining();
                var rain=level.stockRainAt(wet,climate,63);var calls=new ArrayList<Integer>();
                level.bindStockPlayerRain(wet,(p,r)->{calls.add(p.y());return rain.test(p,r);});
                var files=new PlayerSaveFiles(dir.resolve("players/data"),Clock.systemUTC());
                for(int leg=0;leg<LEGS.length;leg++)for(int initial:new int[]{-20,-5,0,1}){
                    var start=new Vec3(LEGS[leg][0],75,8.5);var end=new Vec3(LEGS[leg][1],75,8.5);
                    var phys=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var v=body(initial,0);var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
                    var collision=new MovementCollisionWorld(phys){
                        public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 from,boolean ground,boolean accepted,boolean up){
                            if(accepted)v.environmentMove(1,m,from,level,null,inv);
                        }
                    };
                    var player=new AuthoritativeMovement(collision,start,new AuthoritativeMovement.Angles(0,0));
                    var packets=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));packets.beginOwnerTick();
                    if(!start.equals(end)){
                        var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y(),end.z(),0)));
                        check(result.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&player.snapshot().position().equals(end),"accepted stock packet");moves++;
                    }
                    level.clearResidentReadSlots();calls.clear();
                    var output=v.environmentTick(1,player.snapshot(),level,inv,p->{throw new AssertionError("unexpected tracked packet");});
                    var id=new UUID(3053,rows);var save=PlayerSaveFiles.withPose(v.snapshot(),DIM,
                            new SavedPlayerPosition.Position(end.x(),end.y(),end.z()),new SavedPlayerPosition.Rotation(0,0));
                    files.save(id,save);var cold=PlayerSaveFiles.readOnly(dir.resolve("players/data")).load(id).orElseThrow().data();
                    check(cold.children().get("Pos").equals(save.children().get("Pos"))&&fire(new StockPlayVitals(cold))==-20,"cold actual player "+mode+" "+leg+" "+initial+"="+fire(v));
                    check(output.isEmpty()&&v.health()==20&&v.status().air()==300,"quiet phase");
                    var row=mode+"\t"+leg+"\t"+initial+"\t"+String.join("",calls.stream().map(y->y+",").toList())+"\t"+fire(v)+"\t"+output.size()+"\t"+slots(level)+"\t"+pending(level);
                    var footKey=ChunkPos.containing(end.x(),end.z()).pack();
                    String[] probes={"0","0,1","4294967295,0","0,1","0,4294967295","0"};
                    var asked=List.of(probes[leg].split(","));
                    var expectedSlots=new ArrayList<String>();
                    if(mode==1||mode==2)expectedSlots.add(footKey+":1");
                    for(var k:asked.reversed())expectedSlots.add(k+":0");
                    check(slots(level).equals(String.join(",",expectedSlots)),"held read order "+row);
                    check(pending(level).equals(String.join(",",asked.stream().map(k->k+"@33").toList())),"UNKNOWN read order "+row);
                    check(calls.equals(mode==0?List.of():mode==1?List.of(75):List.of(75,76)),"short-circuit "+row);
                    if(emit&&nativeRows.isEmpty())System.out.println(row);
                    if(!nativeRows.isEmpty())check(row.equals(nativeRows.get(rows)),"native row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                    var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                    for(var read:asks){check(level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"physical UNKNOWN");issued++;}
                    level.ageTickets(true);level.ageTickets(true);
                    for(var read:asks)check(!level.hasReadTicket(ChunkPos.unpack(read.key()),read.level()),"UNKNOWN expired");
                    if(initial==1&&leg==0){
                        level.clearResidentReadSlots();calls.clear();var positive=body(2,0);
                        positive.environmentTick(1,player.snapshot(),level,inv,p->{});
                        check(fire(positive)==1&&calls.isEmpty()&&slots(level).isEmpty(),"no guessed positive hiss/RNG");
                        var frozen=body(-5,140);frozen.environmentTick(1,player.snapshot(),level,inv,p->{});
                        check(fire(frozen)==-4&&calls.isEmpty()&&slots(level).isEmpty(),"frozen lane unchanged");guards+=2;
                    }
                    rows++;
                }
                for(var at:cols)check(Arrays.equals(images.get(at),store.raw(at)),"terrain untouched");
                check(store.loads==physicalLoads,"no extra loads");
            }
        }}finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==96&&moves==48&&issued>0&&guards==8,"fixture size");
        if(!nativeRows.isEmpty())check(nativeRows.size()==rows,"native witness row count");
        if(!emit||!nativeRows.isEmpty()){System.out.println(rows+" quiet body ticks and cold player saves; "+moves+
                " accepted moves, "+issued+" real UNKNOWN issues/expiries, "+guards+" unsupported controls");}
    }
}
