package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockItemRainReadOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID ID=new UUID(1785,1);
    private static CompoundTag item(Vec3 at,Vec3 v)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(at));f.put("Motion",vec(v));f.put("Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)10));f.put("PickupDelay",new ShortTag((short)8));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:apple"),1,List.of())));
        f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static String slots(TicketedStockLevel level){
        return String.join(" ",level.residentReadStatusSlots().stream().map(r->r.key()+":"+(r.biome()?1:0)).toList());
    }
    private static void run(Path root,boolean ground,StockSpawnSettings climate)throws Exception{
        var disk=new ItemEntityAnvil(root);
        var p=ground?new Vec3(8.5,64.06,8.5):new Vec3(15.7,80,15.7);
        var v=ground?new Vec3(0,-.1,0):new Vec3(.1,0,.1);
        var row=item(p,v);var col=ChunkPos.containing(p.x(),p.z());
        disk.initializeIfAbsent(col,List.of(row),0,()->{});
        try(var level=StockSlimeFlatReadOwnerTest.level(155,64,"minecraft:plains");var keep=level.holdSpawn(col)){
            var cols=new ArrayList<ChunkPos>();
            for(int z=-2;z<=3;z++)for(int x=-2;x<=3;x++){
                var at=new ChunkPos(x,z);cols.add(at);StockLocalBlockCommandOwnerTest.load(level,at);
            }
            level.restoreTickets(cols.stream().filter(at->at.x()>=0&&at.x()<=1&&at.z()>=0&&at.z()<=1)
                    .map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            var owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
            var weather=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                    new PreparedOverworldEnvironment.Weather(0,30,30,true,false,false),Map.of(),Set.of(DIM),false),
                    Map.of(DIM,new Random(1)));
            java.util.function.BooleanSupplier raining=()->weather.levels(DIM).orElseThrow().raining();
            owner.nativeSlimeRainFacts(raining,climate,63);
            for(var at:cols)owner.activate(at);
            List<String> expected;
            try(var in=Objects.requireNonNull(StockItemRainReadOwnerTest.class.getResourceAsStream("stock-item-rain-read-source.tsv"))){
                expected=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines()
                        .map(s->s.substring(s.indexOf(' ',s.indexOf(' ')+1)+1)).toList();
            }
            for(int tick=1;tick<=(ground?8:4);tick++){
                level.clearResidentReadSlots();
                if(!ground&&(tick==2||tick==3)){
                    if(tick==3){
                        weather.pluginWeather(DIM,StockWeatherCommands.Kind.CLEAR,120);
                        for(int j=0;j<120;j++)weather.advance(DIM,true);
                        eq(raining.getAsBoolean(),false);
                    }
                    var before=new NativeResidentChunkReads.Plan(key->level.fullResidencyOrder(ChunkPos.unpack(key)));
                    for(int z=1;z>=0;z--)for(int x=1;x>=0;x--)before.peek(new BlockPos(x*16,80,z*16));
                    eq(level.acceptResidentReads(before),true);eq(slots(level),expected.getFirst());
                }
                owner.tick(cols,tick,2);
                eq(owner.views().size(),1);var body=owner.views().getFirst();
                if(!ground){
                    v=new Vec3(v.x(),v.y()-.04,v.z());p=new Vec3(p.x()+v.x(),p.y()+v.y(),p.z()+v.z());
                    v=new Vec3(v.x()*(double).98F,v.y()*(double).98F,v.z()*(double).98F);
                    eq(body.position(),p);eq(body.velocity(),v);eq(body.onGround(),false);
                    if(tick==1)eq(slots(level),expected.get(5));
                    if(tick==2)eq(slots(level),expected.get(2));
                    if(tick==3)eq(slots(level),expected.getFirst());
                    if(tick==4)eq(slots(level),expected.get(6));
                }else if(tick>=4){
                    eq(body.position(),new Vec3(8.5,64,8.5));eq(body.onGround(),true);
                    eq(slots(level),expected.get((tick+body.entity())%4==0?4:3));
                }
                owner.flush(tick,()->{});
                var physical=new ItemEntityAnvil(root).read(ChunkPos.containing(body.position().x(),body.position().z())).entities();
                eq(physical.size(),1);eq(physical.getFirst().children().get("Pos"),vec(body.position()));
                eq(physical.getFirst().children().get("Motion"),vec(body.velocity()));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-item-rain-reads");
        try {
            var climate=StockSpawnSettings.load(Path.of(System.getenv("CALCITE_TEST_JIGSAW_BUNDLE")));
            run(root.resolve("air"),false,climate);run(root.resolve("ground"),true,climate);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("12 actual saved-item turns: native air rain/clear cache order; resting and fourth-turn support rain reads, real Anvil positions/motion");
    }
}
