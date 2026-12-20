package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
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

public final class ResidentItemMergeTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID FIRST=new UUID(1,1),SECOND=new UUID(1,2);

    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentItemMergeTest.class.getResourceAsStream("/world/resident-item-join.txt")),StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        var folder=Files.createTempDirectory("calcite-item-join");
        try{
            for(int test=0;test<3;test++){
                var a=stack("minecraft:apple",3,7,false);
                var b=stack(test==2?"minecraft:carrot":"minecraft:apple",5,test==1?8:7,true);
                if(test==0&&StockItemData.fromSavedPlay(a).stack().patch().equals(StockItemData.fromSavedPlay(b).stack().patch()))
                    throw new AssertionError("fixture did not vary component order");
                var store=new ItemEntityAnvil(Files.createDirectory(folder.resolve(""+test)));
                store.initializeIfAbsent(COLUMN,List.of(row(FIRST,a,5,60),row(SECOND,b,200,50)),1,()->{});
                var ids=new AtomicInteger();
                var owner=new LiveItemEntities(new Level(),store,ids::incrementAndGet,()->new UUID(2,ids.get()));
                owner.activate(COLUMN);
                for(int tick=1;tick<=40;tick++)owner.tick(List.of(COLUMN),tick,2);
                boolean joined=Boolean.parseBoolean(expected.get(test));
                equal(owner.views().size(),joined?1:2);
                equal(owner.views().stream().mapToInt(v->v.stack().count()).sum(),8);
                if(joined){
                    equal(owner.views().getFirst().uuid(),SECOND);
                    owner.flush(2,()->{});
                    var row=store.read(COLUMN).entities().getFirst().children();
                    equal(row.get("Age"),new ShortTag((short)45));
                    equal(row.get("PickupDelay"),new ShortTag((short)19));
                }
            }
        }finally{
            try(var paths=Files.walk(folder)){
                for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
        System.out.println("Resident item merge: native component comparison, survivor, youngest age and longer delay");
    }

    private static CompoundTag stack(String item,int count,int repair,boolean reverse){
        var patch=new LinkedHashMap<String,Tag>();
        if(reverse)patch.put("minecraft:repair_cost",new IntTag(repair));
        patch.put("minecraft:max_stack_size",new IntTag(32));
        if(!reverse)patch.put("minecraft:repair_cost",new IntTag(repair));
        return new CompoundTag(Map.of("id",new StringTag(item),"count",new IntTag(count),"components",new CompoundTag(patch)));
    }

    private static CompoundTag row(UUID uuid,CompoundTag item,int age,int delay){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(uuid),
                "Pos",new ListTag(6,List.of(new DoubleTag(5),new DoubleTag(64),new DoubleTag(5))),
                "NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)age),
                "PickupDelay",new ShortTag((short)delay),"Item",item));
    }

    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 v){return new LiveItemEntities.Move(at,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }

    private static void equal(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
}
