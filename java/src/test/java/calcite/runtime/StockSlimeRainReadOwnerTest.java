package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

/** Actual stock weather authority, generated flat terrain and physical saved
 * slime groups. The native FULL/BIOMES four-slot replay witness is separate. */
public final class StockSlimeRainReadOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static void run(Path root,String biome,StockSpawnSettings climate)throws Exception{
        long seed=155;int size=4,surface=64;
        var disk=new ItemEntityAnvil(root);var initial=new LinkedHashMap<Integer,ChunkPos>();
        for(int id=1;id<=4;id++){
            var f=new LinkedHashMap<>(row(size,true,false).children());
            f.remove("NoAI");f.remove("Invulnerable");f.put("PersistenceRequired",new ByteTag((byte)1));
            var pos=StockSlimeFlatReadOwnerTest.start(id,seed,surface);var col=ChunkPos.containing(pos.x(),pos.z());initial.put(id,col);
            f.put("UUID",LiveItemEntities.uuidTag(StockSlimeFlatReadOwnerTest.uuid(id)));f.put("Pos",vec(pos));
            f.put("Motion",vec(StockSlimeFlatReadOwnerTest.velocity(id)));f.put("wasOnGround",new ByteTag((byte)1));
            disk.initializeIfAbsent(col,List.of(new CompoundTag(f)),0,()->{});
        }
        List<String[]> rows;
        try(var in=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                StockSlimeRainReadOwnerTest.class.getResourceAsStream("stock-slime-group-seam-source.tsv.gz")))))){
            rows=in.lines().map(s->s.split(" ")).filter(r->r[0].equals("t")&&r[1].equals("4")&&r[2].equals("155")).toList();
        }
        try(var level=StockSlimeFlatReadOwnerTest.level(seed,surface,biome);var held=level.holdSpawn(initial.get(1))){
            var tickets=initial.values().stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList();
            level.restoreTickets(tickets);
            var cols=new ArrayList<ChunkPos>();
            for(int z=-2;z<=3;z++)for(int x=-2;x<=3;x++){
                var pos=new ChunkPos(x,z);cols.add(pos);StockLocalBlockCommandOwnerTest.load(level,pos);
            }
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
            owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
            owner.bindResidentIdleAmbient(sound->{});
            var start=new SavedWorldStart.StockWeatherStart(new PreparedOverworldEnvironment.Weather(0,30,30,true,false,false),
                    Map.of(),Set.of(DIM),false);
            var weather=new StockWeatherCycle(start,Map.of(DIM,new Random(1)));
            java.util.function.BooleanSupplier raining=()->weather.levels(DIM).orElseThrow().raining();
            owner.residentRain(at->raining.getAsBoolean()&&level.light(at,true)==15&&level.skyExposed(at)
                    &&level.biome(at).map(b->climate.rains(b,at.x(),at.y(),at.z(),63)).orElse(false));
            owner.nativeSlimeRainFacts(raining,climate,63);
            for(var pos:cols)if(!initial.containsValue(pos))owner.activate(pos);
            for(var pos:initial.values())owner.activate(pos);
            for(int tick=1;tick<=3;tick++){
                if(tick==3){
                    weather.pluginWeather(DIM,StockWeatherCommands.Kind.CLEAR,120);
                    for(int i=0;i<120;i++)weather.advance(DIM,true);
                    eq(raining.getAsBoolean(),false);
                }
                level.clearResidentReadSlots();owner.tick(initial.values(),tick,2);
                eq(owner.mobViews().size(),4);eq(ids.get(),4);
                for(var body:owner.mobViews()){
                    var r=rows.get((tick-1)*4+body.entity()-1);eq(Integer.parseInt(r[4]),body.entity());
                    var p=body.position();var v=body.velocity();double[] xyz={p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                    for(int j=0;j<xyz.length;j++)eq(Double.doubleToRawLongBits(xyz[j]),Long.parseUnsignedLong(r[5+j]));
                    eq(Float.floatToRawIntBits(body.yaw()),Integer.parseUnsignedInt(r[11]));
                    eq(body.ground(),Boolean.valueOf(r[12]));eq(owner.bodyRandomState(body.uuid()).orElseThrow().seed(),Long.parseLong(r[14]));
                }
                if(tick==2){
                    eq(raining.getAsBoolean(),true);
                    var slots=level.residentReadStatusSlots();
                    if(slots.stream().noneMatch(NativeResidentChunkReads.Slot::biome))
                        throw new AssertionError("no BIOMES status in actual wet body turn");
                    eq(slots.size(),4);
                    // The same four slots now include a status besides FULL:
                    // they cannot be mistaken for all four distinct FULL chunks.
                    if(slots.stream().filter(r->!r.biome()).count()>=4)throw new AssertionError("separate biome cache: "+slots);
                    var nativeAt=owner.mobViews().getFirst().position();
                    var p=new BlockPos((int)Math.floor(nativeAt.x()),(int)Math.floor(nativeAt.y()),(int)Math.floor(nativeAt.z()));
                    eq(level.light(p,true),15);eq(level.skyExposed(p),true);
                    eq(climate.rains(level.biome(p).orElseThrow(),p.x(),p.y(),p.z(),63),biome.equals("minecraft:plains"));
                }
                if(tick==3&&level.residentReadStatusSlots().stream().anyMatch(NativeResidentChunkReads.Slot::biome))
                    throw new AssertionError("clear weather made a BIOMES read");
                owner.flush(tick,()->{});
                var cold=new ItemEntityAnvil(root);
                var expected=new HashMap<UUID,LiveResidentMobs.View>();
                for(var body:owner.mobViews())expected.put(body.uuid(),body);
                for(var pos:initial.values())for(var saved:cold.read(pos).entities()){
                    var got=expected.remove(calcite.game.EntityUuids.read(saved.children().get("UUID")));
                    if(got==null)throw new AssertionError("unexpected physical root");
                    eq(ChunkPos.containing(got.position().x(),got.position().z()),pos);
                    eq(saved.children().get("Pos"),vec(got.position()));eq(saved.children().get("Motion"),vec(got.velocity()));
                }
                eq(expected.size(),0);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-slime-rain-read");
        try{
            var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_JIGSAW_BUNDLE")));
            for(String b:List.of("minecraft:plains","minecraft:snowy_plains"))run(root.resolve(b.substring(10)),b,climate);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("24 native-exact actual body/RNG turns through stock rain, snowfall and clear transitions; shared FULL/BIOMES cache and physical Anvil ownership preserved");
    }
}
