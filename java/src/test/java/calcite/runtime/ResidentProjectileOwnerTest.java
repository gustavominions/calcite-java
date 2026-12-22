package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentProjectileOwnerTest {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos pos){return pos.equals(CHUNK);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 v){return new LiveItemEntities.Move(at,v,true);}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
    }
    private static UUID uuid(int n){return new UUID(45,n);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static Map<String,Tag> body(int id,String type,double x,double z){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+type));fields.put("UUID",LiveItemEntities.uuidTag(uuid(id)));
        fields.put("Pos",vec(x,64,z));fields.put("Motion",vec(0,0,0));fields.put("NoGravity",new ByteTag((byte)1));
        return fields;
    }
    private static CompoundTag mob(int id,String type,double x,double z){
        var f=body(id,type,x,z);f.put("NoAI",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static CompoundTag ball(int id,int owner,double x,double z,double speed,boolean left)throws Exception{
        var f=body(id,"snowball",x,z);
        f.put("Motion",vec(speed,0,0));f.put("Owner",LiveItemEntities.uuidTag(uuid(owner)));
        f.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of())));
        if(left)f.put("LeftOwner",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static LiveItemEntities open(ItemEntityAnvil store,int start)throws Exception{
        var ids=new AtomicInteger(start);
        var level=new LiveItemEntities(new World(),store,ids::incrementAndGet,()->uuid(ids.get()));
        level.activate(CHUNK);return level;
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("projectile-owners");
        try{
            var store=new ItemEntityAnvil(dir);
            store.initializeIfAbsent(CHUNK,List.of(mob(1,"cow",2,.5),mob(2,"blaze",6,4),mob(3,"blaze",8,4),
                    ball(4,1,2,.5,0,false),ball(5,2,6,4,3,false),ball(6,1,.5,.5,2,true),
                    ball(7,1,2,.5,3,false),ball(8,99,2,10,0,false)),1,()->{});
            var level=open(store,0);var collisions=new LinkedHashMap<UUID,Integer>();
            level.projectileImpact(hit->{collisions.put(hit.projectileUuid(),hit.entity());return true;});
            var mobIds=new HashMap<UUID,Integer>();for(var row:level.mobViews())mobIds.put(row.uuid(),row.entity());
            level.tick(List.of(CHUNK),1,2);
            eq(collisions,Map.of(uuid(5),mobIds.get(uuid(3)),uuid(6),mobIds.get(uuid(1))));
            eq(level.mobTarget(mobIds.get(uuid(2))).orElseThrow().health(),20f);
            eq(level.mobTarget(mobIds.get(uuid(3))).orElseThrow().health(),17f);
            level.flush(2,()->{});
            var surviving=new HashMap<UUID,CompoundTag>();
            for(var row:store.read(CHUNK).entities())surviving.put(LiveItemEntities.uuid(row.children().get("UUID")),row);
            eq(surviving.get(uuid(4)).children().get("LeftOwner"),null);
            eq(surviving.get(uuid(7)).children().get("LeftOwner"),new ByteTag((byte)1));
            eq(surviving.get(uuid(8)).children().get("LeftOwner"),new ByteTag((byte)1));
            var reopened=open(store,200);reopened.tick(List.of(CHUNK),2,2);
            eq(reopened.snowballViews().stream().map(LiveSnowballs.View::uuid).collect(java.util.stream.Collectors.toSet()),
                    Set.of(uuid(4),uuid(7),uuid(8)));
        }finally{try(var walk=Files.walk(dir)){for(var file:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
}
