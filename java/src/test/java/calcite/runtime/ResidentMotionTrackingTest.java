package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PackedVelocity;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentMotionTrackingTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(1,64,1), ZERO=new Vec3(0,0,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        double velocity;Vec3 position=AT;
        public boolean available(ChunkPos pos){return true;}
        public LiveItemEntities.Move move(Vec3 at,Vec3 v){return new LiveItemEntities.Move(position,new Vec3(velocity/.91,0,0),true);}
        public LiveItemEntities.Fluid fluid(Vec3 pos){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 pos){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private static List<byte[]> refresh(LiveResidentMobTracker tracker,LiveItemEntities owner)throws Exception{
        return tracker.refresh(owner.mobViews(),List.of(),AT,c->true);
    }
    private static void equal(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void velocity(byte[] packet,int entity,Vec3 actual)throws Exception{
        var expected=new PlayEntityPackets.Velocity(entity,false,new PackedVelocity.Vec(actual.x(),actual.y(),actual.z()));
        equal(Arrays.equals(packet,PlayEntityPackets.write(expected)),true);
        equal(((PlayEntityPackets.Velocity)PlayEntityPackets.read(packet)).entity(),entity);
    }
    public static void main(String[] args)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var directory=Files.createTempDirectory("resident-motion");
        try{
            var store=new ItemEntityAnvil(directory);
            var cow=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(1,1)),
                    "Pos",new IntArrayTag(new int[]{1,64,1}),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(.25f))),
                    "Motion",new ListTag(6,List.of(new DoubleTag(.0001),new DoubleTag(0),new DoubleTag(0))),
                    "OnGround",new ByteTag((byte)1)));
            store.initializeIfAbsent(COLUMN,List.of(cow),0,()->{});
            var world=new World();var ids=new AtomicInteger();
            var owner=new LiveItemEntities(world,store,ids::incrementAndGet,()->new UUID(2,ids.get()));
            owner.activate(COLUMN);
            var watcher=new LiveResidentMobTracker(registry);
            int entity=owner.mobViews().getFirst().entity();
            equal(refresh(watcher,owner).size(),2);
            owner.tick(List.of(COLUMN),1,2);
            var stop=refresh(watcher,owner);equal(stop.size(),1);velocity(stop.getFirst(),entity,ZERO);
            for(int i=1;i<=2;i++){
                world.velocity=i*.00012;owner.tick(List.of(COLUMN),i+1,2);
                equal(refresh(watcher,owner),List.of());
            }
            var late=new LiveResidentMobTracker(registry);equal(refresh(late,owner).size(),2);
            world.velocity=.00036;owner.tick(List.of(COLUMN),4,2);
            var accumulated=refresh(watcher,owner);equal(accumulated.size(),1);
            velocity(accumulated.getFirst(),entity,owner.mobViews().getFirst().velocity());
            equal(refresh(late,owner),List.of());
            world.velocity=.01;world.position=new Vec3(2,64,1);owner.tick(List.of(COLUMN),5,2);
            for(var tracker:List.of(watcher,late)){
                var moved=refresh(tracker,owner);equal(moved.size(),2);
                velocity(moved.getFirst(),entity,owner.mobViews().getFirst().velocity());
                equal(((PlayEntityPackets.Sync)PlayEntityPackets.read(moved.getLast())).entity(),entity);
                equal(refresh(tracker,owner),List.of());
            }
        }finally{try(var paths=Files.walk(directory)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
