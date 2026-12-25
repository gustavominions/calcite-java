package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Owner removal and current-roster attribution with no other live entities in the level. */
public final class StockGoneVibrationSourcesTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID P=new UUID(1,2),Q=new UUID(1,3);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final Stack SNOW=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag saved(int i,UUID owner,Vec3 at,Vec3 velocity)throws Exception{
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(7,i)));
        if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
        f.put("Item",StockItemData.toSavedPlay(SNOW));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Pos",vec(at));f.put("Motion",vec(velocity));return new CompoundTag(f);
    }
    private static Snapshot shooter(){
        var p=new Vec3(7.25,63,8.5);
        return new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),
                new Angles(-90,0),new Profile(Mode.SURVIVAL,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                p,p,ZERO,0,0,0,false,0,true,false);
    }
    private static void exercise(LiveItemPhysics physics,Path path)throws Exception{
        var store=new ItemEntityAnvil(path);
        var rows=new ArrayList<CompoundTag>();
        for(int i=1;i<=65;i++)rows.add(saved(i,i==65?Q:P,new Vec3(3,64.5,8.5),new Vec3(7,0,0)));
        rows.add(saved(66,null,new Vec3(3,64.5,8.5),new Vec3(7,0,0)));
        store.initializeIfAbsent(COL,rows,0,()->{});
        var ids=new AtomicInteger();var authored=new UUID(7,99);
        var owner=new LiveItemEntities(physics,store,ids::incrementAndGet,()->authored);
        owner.activate(COL);
        // Native EventSource for live entities, plus an owner that is not currently online.
        var byP=owner.responsibleSnowballSources(99,Set.of(P));eq(byP.size(),64);
        var byAll=owner.responsibleSnowballSources(99,Set.of(P,Q));eq(byAll.size(),65);
        for(int i=0;i<65;i++){
            var s=byAll.get(i);UUID uuid=new UUID(7,i+1);
            eq(s,new LiveSnowballs.ResponsibleSource(owner.snowballViews().get(i).entity(),uuid,i==64?Q:P,i==64?Q:P));
        }
        eq(owner.responsibleSnowballSources(99,Set.of()),List.of());
        var hit=new ArrayList<Integer>();
        owner.projectileImpact(h->{eq(h.block(),new calcite.game.BlockPos(8,64,8));eq(h.entity(),null);hit.add(h.projectile());return true;});
        owner.tick(List.of(COL),100,2);
        eq(owner.snowballViews().size(),0);eq(owner.mobViews().size(),0);eq(owner.views().size(),0);eq(hit.size(),66);
        // The native bug #1753 was dropping the gone-source list when there are no live residents.
        var removed=owner.responsibleSnowballSources(100,Set.of(Q,P));eq(removed,byAll);
        eq(removed.stream().map(LiveSnowballs.ResponsibleSource::entity).toList(),hit.subList(0,65));
        eq(owner.responsibleSnowballSources(199,Set.of(P)),byP);
        eq(owner.responsibleSnowballSources(199,Set.of(Q)),byAll.subList(64,65));
        eq(owner.responsibleSnowballSources(200,Set.of(P,Q)),List.of());
        owner.flush(100,()->{});eq(store.read(COL).entities(),List.of());
        // Retention not saved in entity NBT; a fresh owner cannot resurrect the removed source.
        var reopened=new LiveItemEntities(physics,new ItemEntityAnvil(path),ids::incrementAndGet,UUID::randomUUID);
        reopened.activate(COL);eq(reopened.responsibleSnowballSources(100,Set.of(P,Q)),List.of());

        // A second, real player-launched snowball. Its admission precedes the gone rows;
        // actual removal on the next tick is the point at which expired records are pruned.
        eq(owner.launchSnowball(Q,SNOW,shooter(),new Random(5)),true);
        var recent=owner.responsibleSnowballSources(199,Set.of(P,Q));eq(recent.size(),66);
        var launched=recent.getFirst();eq(launched.uuid(),authored);eq(launched.responsible(),Q);
        eq(recent.subList(1,66),byAll);
        owner.tick(List.of(COL),200,2);eq(owner.snowballViews().size(),0);eq(hit.size(),67);eq(hit.getLast(),launched.entity());
        eq(owner.responsibleSnowballSources(200,Set.of(P,Q)),List.of(launched));
        eq(owner.responsibleSnowballSources(299,Set.of(Q)),List.of(launched));
        eq(owner.responsibleSnowballSources(300,Set.of(Q)),List.of());
        owner.flush(200,()->{});eq(store.read(COL).entities(),List.of());
    }
    private static void unloadAndVeto(LiveItemPhysics physics,Path dir)throws Exception{
        var store=new ItemEntityAnvil(dir);
        var row=saved(1,P,new Vec3(3,64.5,8.5),new Vec3(7,0,0));
        store.initializeIfAbsent(COL,List.of(row),0,()->{});
        var o=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COL);
        var source=o.responsibleSnowballSources(5,Set.of(P));eq(source.size(),1);
        o.projectileImpact(h->false);o.tick(List.of(COL),5,2);
        eq(o.snowballViews().size(),1);eq(o.responsibleSnowballSources(5,Set.of(P)),source);
        o.flush(5,()->{});o.unload(COL);eq(o.responsibleSnowballSources(5,Set.of(P)),List.of());
        eq(store.read(COL).entities().size(),1);
        o.activate(COL);var renewed=o.responsibleSnowballSources(5,Set.of(P));eq(renewed.size(),1);
        eq(renewed.getFirst().uuid(),source.getFirst().uuid());
        if(renewed.getFirst().entity()==source.getFirst().entity())throw new AssertionError("unloaded id reused");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-gone-sources");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            exercise(physics,dir.resolve("gone"));unloadAndVeto(physics,dir.resolve("veto"));
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("stock vibration sources: 67 real block collisions, 65 same-tick owned removals, empty-level roster cuts, expiry 99/100, real player launch, unload/veto and Anvil reopen");
    }
}
