package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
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

public final class ResidentItemBodyTimersTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final List<String> NAMES=List.of("positive","negative","missing");

    public static void main(String[] args)throws Exception{
        List<String> expected;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                ResidentItemBodyTimersTest.class.getResourceAsStream("/world/resident-item-body-timers.txt")),
                StandardCharsets.US_ASCII))){
            expected=reader.lines().toList();
        }
        if(expected.size()!=9)throw new AssertionError("missing native timer rows");
        var folder=Files.createTempDirectory("calcite-body-timers");
        try{
            var store=new ItemEntityAnvil(folder);
            store.initializeIfAbsent(COLUMN,List.of(row(1,new FloatTag(3.9F),new LongTag(4294967298L)),
                    row(2,new ShortTag((short)-2),new IntTag(-3)),row(3,null,null)),1,()->{});
            var items=owner(store);
            for(int tick=1;tick<=3;tick++){
                items.tick(List.of(COLUMN),tick,2);
                items.flush(tick+1,()->{});
                var snapshot=store.read(COLUMN);
                if(snapshot.entities().size()!=3)throw new AssertionError("lost resident");
                for(var tag:snapshot.entities()){
                    var f=tag.children();
                    int row=(int)LiveItemEntities.uuid(f.get("UUID")).getLeastSignificantBits()-1;
                    int portal=((IntTag)f.get("PortalCooldown")).value();
                    int unhurt=f.get("invulnerable_time") instanceof IntTag n?n.value():-1;
                    String actual=NAMES.get(row)+" "+tick+" "+portal+" "+unhurt;
                    if(!expected.get(row*3+tick-1).equals(actual))throw new AssertionError(actual);
                }
                items.tick(List.of(),tick,2);
                items.flush(tick+1,()->{throw new AssertionError("inactive column aged");});
                if(!snapshot.digest().equals(store.read(COLUMN).digest()))throw new AssertionError("idle save changed");
                items=owner(store);
            }
            numericBodyFlags(new ItemEntityAnvil(folder.resolve("flags")));
        }finally{
            try(var paths=Files.walk(folder)){
                for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
        System.out.println("Resident item body timers: 9 native saves, expiry, inactive column and reopening");
    }

    private static void numericBodyFlags(ItemEntityAnvil store)throws Exception {
        var inputs=List.of(new IntTag(257),new IntTag(256),new FloatTag(-0.5f),new StringTag("1"));
        var expected=List.of(true,false,true,false);
        var inputRows=new java.util.ArrayList<CompoundTag>();
        for(int i=0;i<inputs.size();i++){
            var fields=new LinkedHashMap<>(row(i+1,null,null).children());
            fields.put("NoGravity",inputs.get(i));
            fields.put("OnGround",inputs.get(i));
            inputRows.add(new CompoundTag(fields));
        }
        store.initializeIfAbsent(COLUMN,inputRows,1,()->{});
        var items=owner(store);
        items.activate(COLUMN);
        if(items.views().size()!=inputs.size())throw new AssertionError("lost item body");
        for(var view:items.views()){
            int i=(int)view.uuid().getLeastSignificantBits()-1;
            if(view.onGround()!=expected.get(i))throw new AssertionError("wrong saved OnGround for "+inputs.get(i));
        }
        items.tick(List.of(COLUMN),1,2);
        items.flush(2,()->{});
        for(var item:store.read(COLUMN).entities()){
            var fields=item.children();
            int i=(int)LiveItemEntities.uuid(fields.get("UUID")).getLeastSignificantBits()-1;
            if(fields.containsKey("NoGravity")!=expected.get(i))
                throw new AssertionError("wrong saved NoGravity for "+inputs.get(i));
        }
    }

    private static CompoundTag row(int id,Tag portal,Tag unhurt){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:item"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(1,id)));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(id*3),new DoubleTag(64),new DoubleTag(5))));
        f.put("NoGravity",new ByteTag((byte)1));
        if(portal!=null)f.put("PortalCooldown",portal);
        if(unhurt!=null)f.put("invulnerable_time",unhurt);
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(1))));
        return new CompoundTag(f);
    }

    private static LiveItemEntities owner(ItemEntityAnvil store){
        var ids=new AtomicInteger();
        return new LiveItemEntities(new Level(),store,ids::incrementAndGet,()->new UUID(2,ids.get()));
    }

    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
}
