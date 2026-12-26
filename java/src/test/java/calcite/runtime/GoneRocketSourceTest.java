package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The actual free rocket owner: launch UUID, block collision, expiry and Anvil. */
public final class GoneRocketSourceTest {
    static final ChunkPos COL=new ChunkPos(0,0);
    static final UUID P=new UUID(1,2),Q=new UUID(1,3);
    static final String HASH="acc30531ef6cec85543fa93b91d0d8ad5a58dca56b04a603fa40ce758e3e4508";
    static final Vec3 AT=new Vec3(4.5,67,4.5);
    static final Stack STOCK=new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of());
    static final Stack COLORED=new Stack(STOCK.item(),1,List.of(new Change(Component.FIREWORKS,
            new Fireworks(1,List.of(new FireworkExplosion(FireworkShape.SMALL_BALL,List.of(0x123456),List.of(),false,false))))));
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    static CompoundTag row(int i,UUID owner,boolean hit,int life,int lifetime)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:firework_rocket"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(7,i)));
        if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
        f.put("Pos",vec(hit?new Vec3(7.5,64.5,8.5):AT));f.put("Motion",vec(hit?new Vec3(1,0,0):new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Life",new IntTag(life));f.put("LifeTime",new IntTag(lifetime));
        f.put("FireworksItem",Objects.requireNonNull(StockItemData.toSavedPlay(hit?COLORED:STOCK)));
        return new CompoundTag(f);
    }
    static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil store,AtomicInteger ids,UUID next){
        return new LiveItemEntities(physics,store,ids::incrementAndGet,()->next);
    }
    static String u(UUID u){return u.getMostSignificantBits()+"/"+u.getLeastSignificantBits();}
    static StringBuilder witnesses(LiveItemPhysics physics,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);var ids=new AtomicInteger();var launch=new UUID(8,12);
        // A real owned colored block collision, two lifetime removals and an unowned control.
        disk.initializeIfAbsent(COL,List.of(row(1,P,false,3,3),row(2,Q,false,3,3),row(3,P,true,1,99),row(4,null,false,3,3)),0,()->{});
        var live=owner(physics,disk,ids,launch);live.activate(COL);
        var sources=live.responsibleFireworkSources(99,Set.of(P,Q));
        eq(sources.size(),3);eq(live.fireworkViews().size(),4);eq(live.responsibleFireworkSources(99,Set.of(P)).size(),2);
        eq(live.responsibleFireworkSources(99,Set.of()),List.of());
        live.tick(List.of(COL),100,2);eq(live.fireworkViews().size(),0);
        var events=live.fireworkEvents();eq(events.stream().filter(LiveFireworks.Event::burst).count(),4L);
        eq(events.stream().filter(e->e.entity()==3&&e.burst()).findFirst().orElseThrow().explosions(),1);
        var trace=new StringBuilder();var online=List.of(Set.of(P),Set.of(Q),Set.of(P,Q),Set.<UUID>of());
        for(long t:List.of(100L,199L,200L))for(int i=0;i<online.size();i++){
            var found=live.responsibleFireworkSources(t,online.get(i));
            trace.append(t+":"+i+":"+found.size());
            for(var s:found)trace.append(":"+s.entity()+"/"+u(s.uuid())+"/"+u(s.owner())+"/"+u(s.responsible()));
            trace.append('\n');
        }
        live.flush(100,()->{});eq(disk.read(COL).entities(),List.of());
        var cold=owner(physics,new ItemEntityAnvil(dir),ids,launch);cold.activate(COL);
        eq(cold.responsibleFireworkSources(100,Set.of(P,Q)),List.of());

        // The free-player launch path used by block-use ingress preserves the profile UUID.
        eq(live.launchOwnedFirework(Q,STOCK,AT,new Random(5)),true);
        var launched=live.responsibleFireworkSources(199,Set.of(P,Q)).getFirst();
        eq(launched.uuid(),launch);eq(launched.owner(),Q);eq(launched.responsible(),Q);
        live.flush(199,()->{});eq(disk.read(COL).entities().getFirst().children().get("Owner"),LiveItemEntities.uuidTag(Q));
        live.unload(COL);
        eq(live.responsibleFireworkSources(200,Set.of(Q)),List.of());
        live.activate(COL);var reloaded=live.responsibleFireworkSources(200,Set.of(Q)).getFirst();
        eq(reloaded.uuid(),launch);
        if(reloaded.entity()==launched.entity())throw new AssertionError("unloaded id reused");
        long tick=200;
        for(;tick<250&&!live.fireworkViews().isEmpty();tick++)live.tick(List.of(COL),tick,2);
        eq(live.fireworkViews().size(),0);long removed=tick-1;
        eq(live.responsibleFireworkSources(removed,Set.of(Q)),List.of(reloaded));
        eq(live.responsibleFireworkSources(removed+99,Set.of(Q)),List.of(reloaded));
        eq(live.responsibleFireworkSources(removed+100,Set.of(Q)),List.of());
        live.flush((int)tick,()->{});eq(disk.read(COL).entities(),List.of());
        return trace;
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("gone-rocket-source");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        String trace;
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            trace=witnesses(physics,dir).toString();
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        else System.out.println("12 native gone-rocket roster/expiry rows exact; real free launch, collision, lifetime removal and Anvil: "+HASH);
    }
}
