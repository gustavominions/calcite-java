package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentHostileSightTest {
    static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World,MovementCollisionWorld.Geometry{
        Vec3 seenFrom,seenTo;
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,new Vec3(0,0,0),true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb b,MovementCollisionWorld.Query q){return List.of();}
        public boolean isAir(Snapshot s,BlockPos p){return true;}
        public BlockRaycast.Hit traceProjectile(Vec3 a,Vec3 b){seenFrom=a;seenTo=b;return null;}
    }
    private static Stack stack(String name){return new Stack(StockItemData.id("minecraft:"+name),1,List.of());}
    static void vectors(ResidentHostileSight.Masks masks)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        var feet=new Vec3(0,0,0);
        for(float eyes:new float[]{1.74F,.775F,1.53F})for(double range:new double[]{0,2,16,35,48,50.125,128})
            for(double meters:new double[]{.5,2,5,16,34,35,39,48,50.125,128,129})for(boolean shift:List.of(false,true))
            for(boolean invisible:List.of(false,true))for(int armor:new int[]{0,1,4})for(boolean mask:List.of(false,true)){
                var eq=new EnumMap<Equipment,Stack>(Equipment.class);
                if(armor!=0)eq.put(Equipment.HEAD,stack(mask?"zombie_head":"iron_helmet"));
                if(armor==4){
                    eq.put(Equipment.CHEST,stack("iron_chestplate"));eq.put(Equipment.LEGS,stack("iron_leggings"));
                    eq.put(Equipment.FEET,stack("iron_boots"));
                }
                var sight=ResidentHostileSight.worn(shift,invisible,eq,masks);
                // An authored follower may have a mask independently of its armor-cover input.
                if(armor==0&&mask)sight=new ResidentHostileSight(sight.zombie()*.5,sight.blaze());
                int found=-1;double best=Double.POSITIVE_INFINITY;
                for(int id:new int[]{2,3,4}){
                    var pos=new Vec3(meters,id==2?0:2,0);
                    var score=sight.score(eyes==1.53F,feet,eyes,pos,range);
                    double dy=eyes-(pos.y()+1.62F);
                    if(score<best&&meters*meters+dy*dy<=16384){found=id;best=score;}
                }
                digest.update((n+++" "+found+"\n").getBytes(StandardCharsets.US_ASCII));
            }
        String hash=HexFormat.of().formatHex(digest.digest());
        check(hash.equals("e09ca9a698d03027f9438c88ca6e7cbe5420672c09807be83877d9f63a2fae72"),n+" native nearest-enemy rows "+hash);
        var main=ResidentHostileSight.worn(false,false,Map.of(Equipment.MAINHAND,stack("zombie_head")),masks);
        check(main.equals(ResidentHostileSight.PLAIN),"head in hand is not worn");
    }
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag attr(double base,double amount){
        var modifier=new CompoundTag(Map.of("id",new StringTag("minecraft:random_spawn_bonus"),
                "amount",new DoubleTag(amount),"operation",new StringTag("add_multiplied_base")));
        return new CompoundTag(Map.of("id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(base),"modifiers",new ListTag(10,List.of(modifier))));
    }
    private static void owner(Path dir,ResidentHostileSight.Masks masks,boolean withMask,boolean customRange)throws Exception{
        var uuid=new UUID(7,2);var playerId=new UUID(3,4);var at=new Vec3(.5,64,.5);var chunk=new ChunkPos(0,0);
        var terrain=new Terrain();var ids=new AtomicInteger();
        var mob=new CompoundTag(Map.of("id",new StringTag("minecraft:blaze"),"UUID",LiveItemEntities.uuidTag(uuid),
                "Pos",pos(at.x(),at.y(),at.z()),"Health",new FloatTag(20),"attributes",new ListTag(10,List.of(attr(48,customRange?-.5:0)))));
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(chunk,List.of(mob),0,()->{});
        var owner=new LiveItemEntities(terrain,disk,ids::incrementAndGet,UUID::randomUUID);owner.activate(chunk);
        var mover=new MovementCollisionWorld(terrain);var atPlayer=new Vec3(35.5,64,.5);
        var movement=new AuthoritativeMovement(mover,atPlayer,new Angles(0,0));movement.markLoaded();
        var sight=ResidentHostileSight.worn(false,withMask,Map.of(),masks);
        owner.followSnowballs(playerId,99,movement.snapshot(),-1,-1,sight);
        owner.tick(List.of(chunk),1,2);
        var view=owner.mobViews().getFirst();
        check(view.charged()==(!withMask&&!customRange),"live 35-block blaze range/visibility");
        if(view.charged()){
            check(terrain.seenFrom.y()==64+((double)1.53F)&&terrain.seenTo.y()==64+((double)1.62F),"actual sight eye endpoints");
            int shot=0;
            for(int t=2;t<=61&&shot==0;t++){
                owner.followSnowballs(playerId,99,movement.snapshot(),-1,-1,sight);
                owner.tick(List.of(chunk),t,2);
                if(!owner.blazeFireballViews().isEmpty()||!owner.blazeFireballShots().isEmpty())shot=t;
            }
            check(shot==61,"35-block volley should fire on tick 61, got "+shot);
        }
    }
    public static void main(String[] args)throws Exception{
        var pinned=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");if(pinned==null)StandaloneSkip.missing("stock registry snapshot");
        var masks=ResidentHostileSight.Masks.read(PinnedVanillaRegistrySnapshot.load(Path.of(pinned)));
        vectors(masks);
        var dir=Files.createTempDirectory("resident-sight-");
        try{owner(dir.resolve("ordinary"),masks,false,false);owner(dir.resolve("invisible"),masks,true,false);
            owner(dir.resolve("reduced"),masks,false,true);}
        finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("native hostile acquisition matrix and Anvil blaze volley through the resident owner");
    }
}
