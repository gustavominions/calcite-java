package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentRotationTest {
    private static final Vec3 POSITION=new Vec3(.5,64,.5),ZERO=new Vec3(0,0,0);
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID ITEM=new UUID(1,1),MOB=new UUID(1,2),UNSUPPORTED=new UUID(1,3);
    private static final Stack APPLE=new Stack(StockItemData.id("minecraft:apple"),3,List.of());

    public static void main(String[] args)throws Exception {
        var angled=floats(725.25F,-44.5F);
        var clamped=new IntArrayTag(new int[]{-421,271,42});
        var nonfinite=floats(13,Float.POSITIVE_INFINITY);
        Map<String,Tag> inputs=new LinkedHashMap<>();
        inputs.put("angled",angled);
        inputs.put("clamped",clamped);
        inputs.put("negative",new LongArrayTag(new long[]{15111,-500}));
        inputs.put("missing",null);
        inputs.put("short",floats(13));
        inputs.put("zero",floats(-0.0F,-0.0F));
        inputs.put("nonfinite",nonfinite);
        var expected=new LinkedHashMap<String,ResidentRotation>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentRotationTest.class.getResourceAsStream("/world/resident-rotation.txt")),StandardCharsets.US_ASCII))){
            for(String line:r.lines().toList()){
                var fields=line.split(" ");
                expected.put(fields[0],fields.length==2?null:new ResidentRotation(
                        Float.intBitsToFloat(Integer.parseUnsignedInt(fields[1])),
                        Float.intBitsToFloat(Integer.parseUnsignedInt(fields[2]))));
            }
        }
        equal(expected.keySet(),inputs.keySet());
        for(var entry:inputs.entrySet())equal(ResidentRotation.load(entry.getValue()),expected.get(entry.getKey()));

        var directory=Files.createTempDirectory("calcite-resident-rotation");
        try{
            var store=new ItemEntityAnvil(directory);
            var malformed=row("minecraft:item",UNSUPPORTED,nonfinite);
            store.initializeIfAbsent(COLUMN,List.of(row("minecraft:item",ITEM,angled),row("minecraft:cow",MOB,clamped),malformed),1,()->{});
            var owner=owner(store);
            owner.activate(COLUMN);
            persistedFacts(owner,expected);
            owner.drop(null,APPLE,POSITION,ZERO,10).orElseThrow();
            owner.flush(2,()->{});
            var byId=new LinkedHashMap<UUID,CompoundTag>();
            for(var saved:store.read(COLUMN).entities())byId.put(LiveItemEntities.uuid(saved.children().get("UUID")),saved);
            equal(byId.get(ITEM).children().get("Rotation"),expected.get("angled").save());
            equal(byId.get(MOB).children().get("Rotation"),expected.get("clamped").save());
            equal(byId.get(UNSUPPORTED),malformed);
            var reopened=owner(store);
            reopened.activate(COLUMN);
            persistedFacts(reopened,expected);
        }finally{
            try(var paths=Files.walk(directory)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("Resident rotation: 7 native load/save cases and actual item/mob Anvil save and reopen");
    }

    private static void persistedFacts(LiveItemEntities owner,Map<String,ResidentRotation> expected){
        var item=owner.views().stream().filter(v->v.uuid().equals(ITEM)).findFirst().orElseThrow();
        var mob=owner.mobViews().getFirst();
        var itemPose=owner.entityState(item.entity()).orElseThrow();
        var mobPose=owner.entityState(mob.entity()).orElseThrow();
        equal(new ResidentRotation(itemPose.yaw(),itemPose.pitch()),expected.get("angled"));
        equal(new ResidentRotation(mobPose.yaw(),mobPose.pitch()),expected.get("clamped"));
        equal(owner.views().stream().noneMatch(v->v.uuid().equals(UNSUPPORTED)),true);
    }

    private static CompoundTag row(String kind,UUID uuid,Tag rotation)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(kind));
        f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vector(POSITION));
        f.put("Motion",vector(ZERO));
        f.put("Rotation",rotation);
        if(kind.equals("minecraft:item"))f.put("Item",StockItemData.toSavedPlay(APPLE));
        return new CompoundTag(f);
    }

    private static ListTag vector(Vec3 v){
        return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));
    }

    private static ListTag floats(float... values){
        var tags=new java.util.ArrayList<Tag>();
        for(float value:values)tags.add(new FloatTag(value));
        return new ListTag(5,tags);
    }

    private static LiveItemEntities owner(ItemEntityAnvil store){
        var ids=new AtomicInteger();
        return new LiveItemEntities(new EmptyLevel(),store,ids::incrementAndGet,()->new UUID(2,ids.get()));
    }

    private static final class EmptyLevel implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 motion){return new LiveItemEntities.Move(at,motion,false);}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }

    private static void equal(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
