package calcite.runtime;

import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Real owned-item merger/expiry lifetime, distinct pickup owner and thrower, unload and cold re-admission. */
public final class StockGoneItemSourceTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID P=new UUID(1,2),Q=new UUID(1,3);
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(int i,String kind,int count,int age,double x,UUID thrower,UUID owner){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(7,i)));f.put("Pos",vec(new Vec3(x,64.5,8.5)));
        f.put("Motion",vec(new Vec3(0,0,0)));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Age",new ShortTag((short)age));f.put("PickupDelay",new ShortTag((short)0));f.put("Health",new ShortTag((short)5));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"count",new IntTag(count))));
        if(thrower!=null)f.put("Thrower",LiveItemEntities.uuidTag(thrower));if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
        return new CompoundTag(f);
    }
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static List<UUID> sources(LiveItemEntities owner,long at,Set<UUID> online){return owner.responsibleItemSources(at,online).stream().map(LiveItemEntities.ResponsibleItemSource::uuid).toList();}
    private static List<UUID> ids(int... values){return java.util.Arrays.stream(values).mapToObj(i->new UUID(7,i)).toList();}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-gone-items");
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            var disk=new ItemEntityAnvil(root);var ids=new AtomicInteger();
            disk.initializeIfAbsent(COL,List.of(row(1,"stone",1,0,4.5,P,null),row(2,"stone",2,0,4.75,Q,null),
                    row(3,"dirt",1,5960,7.5,P,Q),row(4,"dirt",1,5960,10.5,null,P)),0,()->{});
            var live=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);live.activate(COL);
            eq(sources(live,0,Set.of(P)),ids(1,3));eq(sources(live,0,Set.of(Q)),ids(2));eq(sources(live,0,Set.of(P,Q)),ids(1,2,3));
            for(int tick=1;tick<=40;tick++)live.tick(List.of(COL),tick,2);
            eq(live.views().size(),1);eq(live.views().getFirst().stack().count(),3);
            // Live source 2 first, then source 1 merged into it, then the later physical expiry 3.
            eq(sources(live,40,Set.of(P,Q)),ids(2,1,3));eq(sources(live,139,Set.of(P)),ids(1,3));
            eq(sources(live,140,Set.of(P)),List.of());eq(sources(live,140,Set.of(Q)),ids(2));
            live.flush(40,()->{});eq(disk.read(COL).entities().size(),1);
            live.unload(COL);eq(sources(live,40,Set.of(P,Q)),ids(1,3));eq(sources(live,140,Set.of(P,Q)),List.of());
            var reopened=new LiveItemEntities(physics,new ItemEntityAnvil(root),ids::incrementAndGet,UUID::randomUUID);reopened.activate(COL);
            eq(sources(reopened,40,Set.of(P,Q)),ids(2));eq(sources(reopened,40,Set.of(P)),List.of());
            eq(reopened.views().getFirst().stack().count(),3);
            System.out.println("StockGoneItemSourceTest: 160 body opportunities, real same-tick merge and expiry, live-then-removal order, distinct thrower/owner, exact 99/100 cutoff, unload not gone, cold physical retained count3");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
