package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityPackets;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentLookControlTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final class Empty implements LiveItemEntities.World,calcite.game.ExperienceOrb.World {
        public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb box){return List.of();}
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 pos,Vec3 motion){return new LiveItemEntities.Move(pos,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 pos){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 pos){return .6;}
        public int minY(){return -64;}
    }
    private static CompoundTag cow(int id,double x,double y,boolean still){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(1,id)),
                "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(3.5))),
                "Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))),
                "Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(22.5f))),
                "OnGround",new ByteTag((byte)1),"InLove",new IntTag(600),"NoAI",new ByteTag((byte)(still?1:0))));
    }
    private static void equal(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    public static void main(String[] args)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var directory=Files.createTempDirectory("resident-look");
        try{
            var store=new ItemEntityAnvil(directory);
            store.initializeIfAbsent(COLUMN,List.of(cow(1,2.5,64,false),cow(2,6.5,69,true)),0,()->{});
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(new Empty(),store,ids::incrementAndGet,()->new UUID(2,ids.get()));
            owner.activate(COLUMN);
            var tracker=new LiveResidentMobTracker(registry);
            var rows=owner.mobViews();var eye=rows.getFirst().position();int first=rows.getFirst().entity();
            var spawn=(PlayEntityPackets.Spawn) PlayEntityPackets.read(tracker.refresh(rows,List.of(),eye,c->true).getFirst());
            equal(spawn.pitch(),(byte)16);
            equal(spawn.headYaw(),(byte)0);
            owner.tick(List.of(COLUMN),1,2);
            rows=owner.mobViews();
            equal(rows.getFirst().yaw(),0f);equal(rows.getFirst().headYaw(),-10f);equal(rows.getFirst().pitch(),-40f);
            equal(rows.getLast().pitch(),22.5f);
            var sync=(PlayEntityPackets.Sync)PlayEntityPackets.read(tracker.refresh(rows,List.of(),eye,c->true).getFirst());
            equal(sync.angles(),new PlayEntityPackets.Angles(0,-40,-10));
            owner.tick(List.of(COLUMN),2,2);
            rows=owner.mobViews();
            equal(rows.getFirst().yaw(),0f);equal(rows.getFirst().headYaw(),-20f);
            var head=tracker.refresh(rows,List.of(),eye,c->true);equal(head.size(),1);
            equal(PlayEntityPackets.read(head.getFirst()),new PlayEntityPackets.Head(first,(byte)-15));
            equal(tracker.refresh(rows,List.of(),eye,c->true),List.of());
            owner.flush(2,()->{});
            var reopened=new LiveItemEntities(new Empty(),store,ids::incrementAndGet,()->new UUID(2,ids.get()));
            reopened.activate(COLUMN);
            equal(reopened.mobViews().getFirst().yaw(),0f);equal(reopened.mobViews().getFirst().pitch(),-40f);
            equal(reopened.mobViews().getFirst().headYaw(),0f);
        }finally{try(var paths=Files.walk(directory)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
