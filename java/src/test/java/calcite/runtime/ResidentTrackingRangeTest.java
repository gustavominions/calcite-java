package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityPackets;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentTrackingRangeTest {
    private static final Vec3 VIEWER=new Vec3(0,-200,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        ChunkPos hidden;
        public boolean available(ChunkPos pos){return !pos.equals(hidden);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 v){throw new AssertionError();}
        public LiveItemEntities.Fluid fluid(Vec3 pos){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 pos){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private record Mob(int id,String type,double x,double z) {
        CompoundTag save(){
            return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"UUID",LiveItemEntities.uuidTag(new UUID(1,id)),
                    "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(80),new DoubleTag(z))),
                    "Motion",new IntArrayTag(new int[]{0,0,0})));
        }
    }
    private static void equal(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    public static void main(String[] args)throws Exception{
        var path=Files.createTempDirectory("resident-tracking-range");
        try{
            var store=new ItemEntityAnvil(path);var groups=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
            for(var m:List.of(new Mob(1,"cow",160,0),new Mob(2,"blaze",129,0),new Mob(3,"zombie",128,0),
                    new Mob(4,"chicken",96,128),new Mob(5,"sheep",Math.nextUp(96.0),128),new Mob(6,"pig",64,0),
                    new Mob(7,"mooshroom",-64,0)))
                groups.computeIfAbsent(ChunkPos.containing(m.x(),m.z()),k->new ArrayList<>()).add(m.save());
            var world=new World();var ids=new AtomicInteger();
            var owner=new LiveItemEntities(world,store,ids::incrementAndGet,()->new UUID(2,ids.get()));
            for(var group:groups.entrySet()){
                store.initializeIfAbsent(group.getKey(),group.getValue(),0,()->{});owner.activate(group.getKey());
            }
            var tracker=new LiveResidentMobTracker(PinnedVanillaRegistrySnapshot.load(Path.of(args[0])));
            var add=tracker.refresh(owner,VIEWER,12,c->true);
            var paired=new ArrayList<Integer>();
            for(int i=0;i<add.size();i+=2)paired.add(((PlayEntityPackets.Spawn)PlayEntityPackets.read(add.get(i))).entity());
            equal(paired,List.of(1,3,4,6,7));
            equal(tracker.refresh(owner,VIEWER,12,c->true),List.of());
            var shrink=tracker.refresh(owner,VIEWER,4,c->true);
            equal(shrink.size(),1);equal(Set.copyOf(((PlayEntityPackets.Remove)PlayEntityPackets.read(shrink.getFirst())).entities()),Set.of(1,3,4));
            equal(tracker.knows(6)&&tracker.knows(7),true);
            world.hidden=new ChunkPos(4,0);
            var lost=tracker.refresh(owner,VIEWER,4,c->c.x()!=-4);
            equal(Set.copyOf(((PlayEntityPackets.Remove)PlayEntityPackets.read(lost.getFirst())).entities()),Set.of(6,7));
            equal(tracker.knows(6)||tracker.knows(7),false);
            world.hidden=null;
            equal(tracker.refresh(owner,new Vec3(Double.NaN,0,0),12,c->{throw new AssertionError("outside range");}),List.of());
            equal(tracker.refresh(owner,VIEWER,-1,c->{throw new AssertionError("no active view");}),List.of());
        }finally{try(var rows=Files.walk(path)){for(var p:rows.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
