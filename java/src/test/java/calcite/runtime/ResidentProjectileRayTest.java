package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentProjectileRayTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final double[][] CASES={
        {0,.5,.5,4,.5,.5},{1.5,.5,.5,4,.5,.5},{1.5,.5,.5,1.5,.5,.5},{0,.5,.5,1,.5,.5},
        {0,1.15,.5,4,1.15,.5},{0,1.3000002,.5,4,1.3000002,.5},{1,.5,.5,4,.5,.5},{4,.5,.5,-1,.5,.5},
        {1.5,3,.5,1.5,-2,.5},{1.5,.5,-2,1.5,.5,3},{.1,.2,.3,4.31,1.01,.99},{2.9,4.1,2.8,.4,-.7,.2},
        {0,1.00000009,.5,4,1.00000009,.5},{.999999995,.5,.5,1.000000005,.5,.5}
    };
    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void vectors()throws Exception{
        var bounds=new Aabb(1,0,0,2,1,1);var far=new Aabb(2.5,0,0,3,1,1);int n=0;
        try(var in=Objects.requireNonNull(ResidentProjectileRayTest.class.getResourceAsStream("resident-projectile-rays-26.4.1.tsv"))){
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(row.startsWith("#"))continue;
                String[] fields=row.split(" ");int tick=Integer.parseInt(fields[0]);var m=CASES[Integer.parseInt(fields[1])];
                equal(Float.floatToRawIntBits(ResidentProjectileRay.margin(tick)),Integer.parseInt(fields[2]));
                var ray=new ResidentProjectileRay(new Vec3(m[0],m[1],m[2]),new Vec3(m[3],m[4],m[5]),tick);
                ray.consider(11,uuid(11),true,far);ray.consider(57,uuid(57),false,bounds);ray.consider(23,uuid(23),true,bounds);
                var hit=ray.hit();equal(hit==null?0:hit.entity(),Integer.parseInt(fields[3]));
                var p=hit==null?new Vec3(0,0,0):hit.point();
                equal(Double.doubleToRawLongBits(p.x()),Long.parseUnsignedLong(fields[4]));
                equal(Double.doubleToRawLongBits(p.y()),Long.parseUnsignedLong(fields[5]));
                equal(Double.doubleToRawLongBits(p.z()),Long.parseUnsignedLong(fields[6]));
                n++;
            }
        }
        equal(n,112);
    }
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        boolean wall;BlockPos burned;
        public void ignite(BlockPos at,calcite.game.FlowingFluid.Direction face){burned=at;}
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("noai movement");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
        public BlockRaycast.Hit traceProjectile(Vec3 a,Vec3 b){return !wall?null:BlockRaycast.trace(new BlockRaycast.Shapes(){
            public List<Aabb> boxes(BlockPos p,BlockRaycast.ShapeKind k){
                return p.equals(new BlockPos(5,64,8))?List.of(new Aabb(0,0,0,1,1,1)):List.of();
            }
        },a,b,BlockRaycast.ShapeKind.COLLIDER,BlockRaycast.FluidMode.NONE);}
    }
    private static UUID uuid(int i){return new UUID(2,i);}
    private static ListTag vec(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag mob(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:blaze"),"UUID",LiveItemEntities.uuidTag(uuid(1)),
                "Pos",vec(10,64,8),"Motion",vec(0,0,0),"NoAI",new ByteTag((byte)1)));
    }
    private static CompoundTag ball(double x,double z,double speed)throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:snowball"),"UUID",LiveItemEntities.uuidTag(uuid(2)),
                "Pos",vec(x,64.5,z),"Motion",vec(speed,0,0),"NoGravity",new ByteTag((byte)1),"life",new IntTag(300),
                "Item",StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of()))));
    }
    private static LiveItemEntities owner(World w,ItemEntityAnvil store)throws Exception{
        var o=new LiveItemEntities(w,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COLUMN);return o;
    }
    private static void follow(LiveItemEntities owner){
        var p=new Vec3(10,64,8);var zero=new Vec3(0,0,0);
        var physics=new Physics(p,zero,true,false,false,false,null,false);
        owner.followSnowballs(uuid(3),90,new Snapshot(physics,new Angles(0,0),Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false));
    }
    private static void stock(Path root)throws Exception{
        var w=new World();var store=new ItemEntityAnvil(root.resolve("aging"));
        store.initializeIfAbsent(COLUMN,List.of(mob(),ball(1,8.45,1)),0,()->{});
        var owner=owner(w,store);
        for(int i=1;i<=8;i++)owner.tick(List.of(COLUMN),i,2);
        equal(owner.snowballViews().size(),1);owner.flush(8,()->{});
        var saved=store.read(COLUMN).entities();
        var restored=new ItemEntityAnvil(root.resolve("reopened"));restored.initializeIfAbsent(COLUMN,saved,8,()->{});
        equal(saved.stream().filter(r->r.children().get("id").equals(new StringTag("minecraft:snowball"))).findFirst()
                .orElseThrow().children().get("life"),null);
        owner.tick(List.of(COLUMN),9,2);equal(owner.snowballViews().size(),0);equal(owner.mobViews().getFirst().health(),17F);
        var cold=owner(w,restored);
        cold.tick(List.of(COLUMN),9,2);equal(cold.snowballViews().size(),1);equal(cold.mobViews().getFirst().health(),20F);

        for(boolean wall:new boolean[]{false,true}){
            w.wall=wall;var overlap=new ItemEntityAnvil(root.resolve("wall-"+wall));
            overlap.initializeIfAbsent(COLUMN,List.of(mob(),ball(2,8,9)),0,()->{});var scene=owner(w,overlap);
            var hits=new ArrayList<LiveItemEntities.ProjectileImpact>();scene.projectileImpact(h->{hits.add(h);return true;});
            follow(scene);scene.tick(List.of(COLUMN),1,2);equal(hits.size(),1);
            if(wall){equal(hits.getFirst().block(),new BlockPos(5,64,8));equal(hits.getFirst().entity(),null);}
            else{equal(hits.getFirst().entity(),scene.mobViews().getFirst().entity());equal(scene.mobViews().getFirst().health(),17F);}
        }
        for(boolean wall:new boolean[]{false,true}){
            w.wall=wall;w.burned=null;var store2=new ItemEntityAnvil(root.resolve("fire-"+wall));
            var cow=new HashMap<>(mob().children());cow.put("id",new StringTag("minecraft:cow"));
            var ball=new CompoundTag(Map.of("id",new StringTag("minecraft:small_fireball"),"UUID",LiveItemEntities.uuidTag(uuid(2)),
                    "Pos",vec(2,64.5,8),"Motion",vec(9,0,0),"acceleration_power",new DoubleTag(0)));
            store2.initializeIfAbsent(COLUMN,List.of(new CompoundTag(cow),ball),0,()->{});var scene=owner(w,store2);
            scene.tick(List.of(COLUMN),1,2);equal(scene.blazeFireballViews().size(),0);
            equal(w.burned,wall?new BlockPos(5,64,8):null);equal(scene.mobViews().getFirst().health(),wall?10F:5F);
        }
        w.wall=false;var inside=new ItemEntityAnvil(root.resolve("inside"));
        inside.initializeIfAbsent(COLUMN,List.of(mob(),ball(10,8,0)),0,()->{});var stationary=owner(w,inside);
        stationary.tick(List.of(COLUMN),1,2);equal(stationary.snowballViews().size(),1);equal(stationary.mobViews().getFirst().health(),20F);
    }
    public static void main(String[] args)throws Exception{
        vectors();var root=Files.createTempDirectory("resident-projectile-rays");
        try{stock(root);}finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
