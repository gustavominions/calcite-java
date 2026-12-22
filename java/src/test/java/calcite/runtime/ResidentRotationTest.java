package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityPackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.AnvilRegionFile;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
    private static final UUID ITEM=new UUID(1,1),MOB=new UUID(1,2),ODD_ITEM=new UUID(1,3);
    private static final UUID ORB=new UUID(1,4),BALL=new UUID(1,5),ODD_BALL=new UUID(1,6);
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
        // Calx 87e5c913: each nonfinite saved angle is discarded independently.
        var expected=new LinkedHashMap<String,ResidentRotation>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentRotationTest.class.getResourceAsStream("/world/resident-rotation.txt")),StandardCharsets.US_ASCII))){
            for(String line:r.lines().toList()){
                var fields=line.split(" ");
                expected.put(fields[0],new ResidentRotation(
                        Float.intBitsToFloat(Integer.parseUnsignedInt(fields[1])),
                        Float.intBitsToFloat(Integer.parseUnsignedInt(fields[2]))));
            }
        }
        equal(expected.keySet(),inputs.keySet());
        for(var entry:inputs.entrySet())equal(ResidentRotation.load(entry.getValue()),expected.get(entry.getKey()));
        var outlier=vector(new Vec3(10,-10.000001,-3.75));
        var motion=checkMotion(outlier);

        var directory=Files.createTempDirectory("calcite-resident-rotation");
        try{
            var store=new ItemEntityAnvil(directory);
            var oddItem=row("minecraft:item",ODD_ITEM,nonfinite,vector(ZERO));
            var oddBall=row("minecraft:snowball",ODD_BALL,nonfinite,vector(ZERO));
            store.initializeIfAbsent(COLUMN,List.of(row("minecraft:item",ITEM,angled,outlier),
                    row("minecraft:cow",MOB,clamped,null),oddItem,
                    row("minecraft:experience_orb",ORB,clamped,null),
                    row("minecraft:snowball",BALL,angled,new LongArrayTag(new long[]{12,-6,5,3})),
                    oddBall),1,()->{});
            var owner=owner(store);
            owner.activate(COLUMN);
            persistedFacts(owner,expected,motion);
            owner.drop(null,APPLE,POSITION,ZERO,10).orElseThrow();
            owner.flush(2,()->{});
            var byId=new LinkedHashMap<UUID,CompoundTag>();
            for(var saved:store.read(COLUMN).entities())byId.put(LiveItemEntities.uuid(saved.children().get("UUID")),saved);
            equal(byId.get(ITEM).children().get("Rotation"),expected.get("angled").save());
            equal(byId.get(MOB).children().get("Rotation"),expected.get("clamped").save());
            equal(byId.get(ITEM).children().get("Motion"),vector(motion));
            equal(byId.get(MOB).children().get("Motion"),vector(ZERO));
            equal(byId.get(ODD_ITEM).children().get("Rotation"),expected.get("nonfinite").save());
            equal(byId.get(ODD_BALL).children().get("Rotation"),expected.get("nonfinite").save());
            equal(byId.get(ORB).children().get("Rotation"),expected.get("clamped").save());
            equal(byId.get(ORB).children().get("Motion"),vector(ZERO));
            equal(byId.get(ORB).children().get("OnGround"),new ByteTag((byte)1));
            equal(byId.get(BALL).children().get("Rotation"),expected.get("angled").save());
            equal(byId.get(BALL).children().get("Motion"),vector(new Vec3(0,-6,5)));
            var reopened=owner(store);
            reopened.activate(COLUMN);
            persistedFacts(reopened,expected,motion);
            savedPositionArrays(directory.resolve("positions"));
            savedRocketRotation(directory.resolve("rockets"));
        }finally{
            try(var paths=Files.walk(directory)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
        System.out.println("resident motion and rotation: saved fields, prior state, Anvil save and reopen");
    }

    private static void savedRocketRotation(Path directory)throws Exception {
        var store = new ItemEntityAnvil(directory);
        var id = new UUID(9,1);
        var invalid = new UUID(9,2);
        var attached = new UUID(9,3);
        var fields = new LinkedHashMap<>(row("minecraft:firework_rocket",id,floats(725.25F,-44.5F),
                vector(new Vec3(0,.05,0))).children());
        fields.put("Life",new IntTag(7));
        fields.put("LifeTime",new IntTag(25));
        fields.put("FireworksItem",StockItemData.toSavedPlay(
                new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of())));
        var bad = new LinkedHashMap<>(fields);
        bad.put("UUID",LiveItemEntities.uuidTag(invalid));
        bad.put("Rotation",floats(13,Float.POSITIVE_INFINITY));
        var mounted = new LinkedHashMap<>(fields);
        mounted.put("UUID",LiveItemEntities.uuidTag(attached));
        mounted.put("AttachedToEntity",new IntTag(3));
        var badAngle = new CompoundTag(bad);
        var notOwned = new CompoundTag(mounted);
        store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(fields),badAngle,notOwned),20,()->{});
        byte[] original = Files.readAllBytes(directory.resolve("r.0.0.mca"));

        var expected = new ResidentRotation(5.25F,-44.5F);
        var live = owner(store);
        live.activate(COLUMN);
        var rocket = live.fireworkViews().stream().filter(r->r.uuid().equals(id)).findFirst().orElseThrow();
        equal(new ResidentRotation(rocket.yaw(),rocket.pitch()),expected);
        equal(live.fireworkViews().size(),2);
        var frames = new LiveFireworkTracker(1).refresh(live.fireworkViews(),List.of(),POSITION,c->true);
        var paired = (PlayEntityPackets.Spawn)PlayEntityPackets.read(frames.getFirst());
        equal(paired.yaw(),(byte)3);
        equal(paired.pitch(),(byte)-32);
        if(!Arrays.equals(original,Files.readAllBytes(directory.resolve("r.0.0.mca"))))
            throw new AssertionError("loading the rocket wrote the MCA");

        live.drop(null,APPLE,POSITION,ZERO,10).orElseThrow();
        live.flush(21,()->{});
        var saved = new LinkedHashMap<UUID,CompoundTag>();
        for(var item:store.read(COLUMN).entities())saved.put(LiveItemEntities.uuid(item.children().get("UUID")),item);
        equal(saved.get(id).children().get("Rotation"),expected.save());
        equal(saved.get(id).children().get("Life"),new IntTag(7));
        equal(saved.get(invalid).children().get("Rotation"),new ResidentRotation(13,0).save());
        equal(saved.get(attached),notOwned);
        var reopened = owner(store);
        reopened.activate(COLUMN);
        equal(reopened.fireworkViews().size(),2);
        var full = reopened.fireworkViews().stream().filter(r->r.uuid().equals(id)).findFirst().orElseThrow();
        equal(new ResidentRotation(full.yaw(),full.pitch()),expected);
    }

    private static void savedPositionArrays(Path directory)throws Exception {
        var store = new ItemEntityAnvil(directory);
        var neighbor = new ChunkPos(1,0);
        var sameColumn = List.of(new Vec3(3,-22,5),new Vec3(10,64,8),new Vec3(14,70,11));
        var tags = List.of(new ByteArrayTag(new byte[]{3,-22,5}),
                new IntArrayTag(new int[]{10,64,8,99}),new LongArrayTag(new long[]{14,70,11}),
                new IntArrayTag(new int[]{8,64}),new IntArrayTag(new int[]{16,64,1}));
        var rows = new java.util.ArrayList<CompoundTag>();
        for(int i=0;i<tags.size();i++){
            var fields = new LinkedHashMap<>(row("minecraft:item",new UUID(8,i),floats(0,0),null).children());
            fields.put("Pos",tags.get(i));
            rows.add(new CompoundTag(fields));
        }
        var residentPositions = List.of(new Vec3(2,65,8),new Vec3(4,66,9),new Vec3(6,67,10),new Vec3(8,68,11));
        rows.add(positioned("minecraft:cow",20,new ByteArrayTag(new byte[]{2,65,8}),null));
        rows.add(positioned("minecraft:experience_orb",21,new IntArrayTag(new int[]{4,66,9,100}),null));
        rows.add(positioned("minecraft:snowball",22,new LongArrayTag(new long[]{6,67,10}),null));
        rows.add(positioned("minecraft:firework_rocket",23,new IntArrayTag(new int[]{8,68,11}),vector(ZERO)));
        var wrongColumn = positioned("minecraft:cow",24,new IntArrayTag(new int[]{16,65,8}),null);
        var shortPosition = positioned("minecraft:snowball",25,new IntArrayTag(new int[]{6,67}),null);
        var wrongMotion = positioned("minecraft:firework_rocket",26,new IntArrayTag(new int[]{8,68,11}),
                new ByteArrayTag(new byte[]{0,0,0}));
        rows.addAll(List.of(wrongColumn,shortPosition,wrongMotion));

        var adjacentFields = new LinkedHashMap<>(row("minecraft:item",new UUID(8,10),floats(0,0),null).children());
        adjacentFields.put("Pos",vector(new Vec3(17,64,1)));
        store.initializeIfAbsent(COLUMN,rows,15,()->{});
        store.initializeIfAbsent(neighbor,List.of(new CompoundTag(adjacentFields)),16,()->{});
        Path file = directory.resolve("r.0.0.mca");
        byte[] original = Files.readAllBytes(file);

        var live = owner(store);
        live.activate(COLUMN);
        equal(live.views().stream().map(LiveItemEntities.View::position).toList(),sameColumn);
        equal(residentPositions(live),residentPositions);
        if(!Arrays.equals(original,Files.readAllBytes(file)))throw new AssertionError("activation wrote the MCA");
        live.drop(null,APPLE,POSITION,ZERO,10).orElseThrow();
        live.flush(17,()->{});
        var saved = new LinkedHashMap<UUID,CompoundTag>();
        for(var item:store.read(COLUMN).entities())saved.put(LiveItemEntities.uuid(item.children().get("UUID")),item);
        for(int i=0;i<sameColumn.size();i++)
            equal(saved.get(new UUID(8,i)).children().get("Pos"),vector(sameColumn.get(i)));
        for(int i=sameColumn.size();i<tags.size();i++)equal(saved.get(new UUID(8,i)),rows.get(i));
        for(int i=0;i<residentPositions.size();i++)
            equal(saved.get(new UUID(8,20+i)).children().get("Pos"),vector(residentPositions.get(i)));
        equal(saved.get(new UUID(8,24)),wrongColumn);
        equal(saved.get(new UUID(8,25)),shortPosition);
        equal(saved.get(new UUID(8,26)),wrongMotion);

        var reopened = owner(store);
        reopened.activate(COLUMN);
        equal(reopened.views().stream().filter(v->v.uuid().getMostSignificantBits()==8)
                .map(LiveItemEntities.View::position).toList(),sameColumn);
        equal(residentPositions(reopened),residentPositions);
        byte[] published = Files.readAllBytes(file);
        equal(frame(original,neighbor),frame(published,neighbor));
        try(var region=AnvilRegionFile.openReadOnly(directory,0,0)){
            equal(region.timestamp(neighbor),16);
        }
    }

    private static CompoundTag positioned(String kind,int id,Tag position,Tag motion)throws Exception{
        var fields = new LinkedHashMap<>(row(kind,new UUID(8,id),floats(0,0),motion).children());
        fields.put("Pos",position);
        if(kind.equals("minecraft:firework_rocket")){
            fields.put("Life",new IntTag(4));
            fields.put("LifeTime",new IntTag(25));
            fields.put("FireworksItem",StockItemData.toSavedPlay(
                    new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of())));
        }
        return new CompoundTag(fields);
    }

    private static List<Vec3> residentPositions(LiveItemEntities live){
        var positions = new java.util.ArrayList<Vec3>();
        live.mobViews().forEach(v->positions.add(v.position()));
        live.orbViews().forEach(v->positions.add(v.position()));
        live.snowballViews().forEach(v->positions.add(v.position()));
        live.fireworkViews().forEach(v->positions.add(v.position()));
        return positions;
    }

    private static ByteBuffer frame(byte[] file,ChunkPos chunk){
        var header = ByteBuffer.wrap(file);
        int start = (header.getInt(4*chunk.regionIndex())>>>8)*AnvilRegionFile.SECTOR_BYTES;
        return ByteBuffer.wrap(file,start,4+header.getInt(start));
    }

    private static Vec3 checkMotion(Tag outlier)throws Exception{
        var inputs=new LinkedHashMap<String,Tag>();
        inputs.put("outlier",outlier);
        inputs.put("exact",vector(new Vec3(10,-10,.125)));
        inputs.put("array",new LongArrayTag(new long[]{12,-6,5,3}));
        inputs.put("missing",null);
        inputs.put("short",floats(2,3));
        inputs.put("infinity",vector(new Vec3(Double.POSITIVE_INFINITY,-0.0,6)));
        var expected=new LinkedHashMap<String,Vec3>();
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentRotationTest.class.getResourceAsStream("/world/resident-motion.txt")),StandardCharsets.US_ASCII))){
            for(String line:r.lines().toList()){
                var fields=line.split(" ");
                expected.put(fields[0],new Vec3(Double.longBitsToDouble(Long.parseUnsignedLong(fields[1])),
                        Double.longBitsToDouble(Long.parseUnsignedLong(fields[2])),
                        Double.longBitsToDouble(Long.parseUnsignedLong(fields[3]))));
            }
        }
        equal(expected.keySet(),inputs.keySet());
        for(var entry:inputs.entrySet())equal(LiveItemEntities.savedMotion(entry.getValue()),expected.get(entry.getKey()));
        equal(LiveItemEntities.savedMotion(vector(new Vec3(Double.NaN,0.5,0.25))),ZERO);
        var prior=new Vec3(0.1,-0.2,0.3);
        equal(SavedBodyMotion.load(vector(new Vec3(0.5,Double.NaN,0.25)),prior),prior);
        equal(SavedBodyMotion.load(vector(new Vec3(Double.POSITIVE_INFINITY,-12,0.25)),prior),new Vec3(0,0,0.25));
        equal(SavedBodyMotion.load(null,prior),ZERO);
        equal(SavedBodyMotion.load(vector(new Vec3(Double.NaN,0.5,Double.POSITIVE_INFINITY)),prior),prior);
        equal(SavedBodyMotion.load(new IntArrayTag(new int[]{1,2,3,4}),prior),new Vec3(1,2,3));
        equal(ResidentRotation.load(floats(Float.NaN,45),new ResidentRotation(33,10)),new ResidentRotation(33,45));
        equal(ResidentRotation.load(floats(400,Float.NaN),new ResidentRotation(33,10)),new ResidentRotation(40,10));
        equal(ResidentRotation.load(floats(Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY),
                new ResidentRotation(-12,-5)),new ResidentRotation(-12,-5));
        return expected.get("outlier");
    }

    private static void persistedFacts(LiveItemEntities owner,Map<String,ResidentRotation> expected,Vec3 motion)throws java.io.IOException{
        var item=owner.views().stream().filter(v->v.uuid().equals(ITEM)).findFirst().orElseThrow();
        var mob=owner.mobViews().getFirst();
        var itemPose=owner.entityState(item.entity()).orElseThrow();
        var mobPose=owner.entityState(mob.entity()).orElseThrow();
        equal(new ResidentRotation(itemPose.yaw(),itemPose.pitch()),expected.get("angled"));
        equal(new ResidentRotation(mobPose.yaw(),mobPose.pitch()),expected.get("clamped"));
        equal(itemPose.velocity(),motion);
        equal(mobPose.velocity(),ZERO);
        var orb=owner.orbViews().getFirst();
        equal(owner.orbViews().size(),1);
        equal(owner.entityState(orb.entity()).orElseThrow().velocity(),ZERO);
        equal(new ResidentRotation(orb.yaw(),orb.pitch()),expected.get("clamped"));
        equal(orb.ground(),true);
        var packets=new LiveOrbTracker(1).refresh(owner.orbViews(),owner.orbCollections(),POSITION,c->true);
        var spawn=(PlayEntityPackets.Spawn)PlayEntityPackets.read(packets.getFirst());
        equal(spawn.pitch(),(byte)Math.floor(expected.get("clamped").pitch()*256/360));
        var ball=owner.snowballViews().stream().filter(v->v.uuid().equals(BALL)).findFirst().orElseThrow();
        equal(owner.snowballViews().size(),2);
        equal(new ResidentRotation(ball.yaw(),ball.pitch()),expected.get("angled"));
        equal(ball.velocity(),new Vec3(0,-6,5));
        var odd=owner.views().stream().filter(v->v.uuid().equals(ODD_ITEM)).findFirst().orElseThrow();
        var pose=owner.entityState(odd.entity()).orElseThrow();
        equal(new ResidentRotation(pose.yaw(),pose.pitch()),expected.get("nonfinite"));
    }

    private static CompoundTag row(String kind,UUID uuid,Tag rotation,Tag motion)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag(kind));
        f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vector(POSITION));
        if(motion!=null)f.put("Motion",motion);
        f.put("Rotation",rotation);
        if(kind.equals("minecraft:item"))f.put("Item",StockItemData.toSavedPlay(APPLE));
        if(kind.equals("minecraft:snowball"))f.put("Item",StockItemData.toSavedPlay(
                new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
        if(kind.equals("minecraft:experience_orb"))f.put("OnGround",new IntTag(1));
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
