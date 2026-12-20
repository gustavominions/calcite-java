package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayJoinBootstrap;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentDeathLifecycleTest {
    private static final Vec3 POSITION=new Vec3(.5,64,.5);
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID CORPSE=new UUID(3,7), EFFECT=new UUID(3,8);

    public static void main(String[] args)throws Exception {
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var directory=Files.createTempDirectory("calcite-resident-death");
        try {
            var store=new ItemEntityAnvil(directory);
            var corpse=row(CORPSE,false);
            var effect=row(EFFECT,true);
            store.initializeIfAbsent(COLUMN,List.of(corpse,effect),1,()->{});
            var before=owner(store);
            before.activate(COLUMN);
            equal(before.mobViews().size(),1);
            equal(before.mobViews().getFirst().health(),0F);
            equal(before.mobTarget(before.mobViews().getFirst().entity()).isEmpty(),true);
            before.tick(List.of(),1,2);
            before.flush(2,()->{});
            equal(field(store,CORPSE,"DeathTime"),new IntTag(18));
            before.tick(List.of(COLUMN),2,2);
            before.flush(3,()->{});
            equal(field(store,CORPSE,"DeathTime"),new ShortTag((short)19));
            equal(before.mobDeaths(),List.of());

            var reopened=owner(store);
            reopened.activate(COLUMN);
            var first=new LiveResidentMobTracker(registry);
            var second=new LiveResidentMobTracker(registry);
            var newcomer=new LiveResidentMobTracker(registry);
            int entity=reopened.mobViews().getFirst().entity();
            equal(first.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true).size(),2);
            equal(second.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true).size(),2);
            reopened.tick(List.of(COLUMN),3,2);
            reopened.flush(4,()->{});
            equal(reopened.mobViews(),List.of());
            equal(reopened.views(),List.of());
            equal(reopened.orbViews(),List.of());
            equal(store.read(COLUMN).entities(),List.of(effect));
            for(var watcher:List.of(first,second)){
                var packets=watcher.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true);
                equal(packets.size(),2);
                equal(PlayJoinBootstrap.readEntityEvent(packets.getFirst()),new PlayJoinBootstrap.EntityEvent(entity,(byte)60));
                equal(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(entity)));
                equal(watcher.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true),List.of());
            }
            equal(newcomer.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true),List.of());
        } finally {
            try(var paths=Files.walk(directory)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("Saved resident death: frozen tick, 18→19 on disk, reopen, then event 60 and remove for paired viewers");
    }

    private static Tag field(ItemEntityAnvil store,UUID id,String name)throws Exception {
        return store.read(COLUMN).entities().stream()
                .filter(row->id.equals(LiveItemEntities.uuid(row.children().get("UUID"))))
                .findFirst().orElseThrow().children().get(name);
    }

    private static CompoundTag row(UUID uuid,boolean effect) {
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:pig"));
        fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(.5),new DoubleTag(64),new DoubleTag(.5))));
        fields.put("Health",new FloatTag(0));
        fields.put("DeathTime",new IntTag(18));
        if(effect)fields.put("active_effects",new ListTag(10,List.of(new CompoundTag(java.util.Map.of(
                "id",new StringTag("minecraft:wind_charged"),"duration",new IntTag(60))))));
        return new CompoundTag(fields);
    }

    private static LiveItemEntities owner(ItemEntityAnvil store) {
        var ids=new AtomicInteger();
        return new LiveItemEntities(new Floor(),store,ids::incrementAndGet,()->new UUID(4,ids.get()));
    }

    private static final class Floor implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 motion){throw new AssertionError("death tick ran movement");}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }

    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
