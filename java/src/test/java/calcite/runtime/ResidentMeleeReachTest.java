package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentMeleeReachTest {
    private static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World,MovementCollisionWorld.Geometry{
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,new Vec3(0,0,0),true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb b,MovementCollisionWorld.Query q){return List.of();}
        public boolean isAir(Snapshot s,BlockPos p){return true;}
    }
    private static ResidentMeleeReach worn(String name,Equipment slot,List<Change> patch){
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+name));fields.put("count",new IntTag(1));
        if(!patch.isEmpty()){
            var change=patch.getFirst();
            var raw=change.value()==null?new CompoundTag(Map.of()):((StockItemUseData.Range)change.value()).saved();
            fields.put("components",new CompoundTag(Map.of((change.value()==null?"!":"")+"minecraft:attack_range",raw)));
        }
        return ResidentMeleeReach.from(new CompoundTag(Map.of("equipment",new CompoundTag(Map.of(slot.saveKey(),new CompoundTag(fields))))));
    }
    private static Change range(float min,float max,float factor,float margin){
        return new Change(Component.ATTACK_RANGE,new StockItemUseData.Range(min,max,0,5,margin,factor));
    }
    private static void vectors()throws Exception{
        var spear=worn("iron_spear",Equipment.MAINHAND,List.of());
        check(spear.minimum()==1&&spear.maximum()==2.25,"stock spear holder range");
        check(worn("iron_spear",Equipment.OFFHAND,List.of()).equals(ResidentMeleeReach.DEFAULT),"wrong hand");
        check(worn("iron_spear",Equipment.MAINHAND,List.of(new Change(Component.ATTACK_RANGE,null))).equals(ResidentMeleeReach.DEFAULT),"removed range");
        var ranges=List.of(ResidentMeleeReach.DEFAULT,spear,worn("iron_sword",Equipment.MAINHAND,List.of(range(.17F,1.2F,.7F,.99F))),
                worn("iron_sword",Equipment.MAINHAND,List.of(range(3,1,1,.3F))),
                worn("iron_sword",Equipment.MAINHAND,List.of(range(0,4,0,.3F))));
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        for(boolean young:List.of(false,true)){
            double r=(young?.49F:.6F)*.5,h=young?.98F:1.95F;
            var body=new Aabb(-r,0,-r,r,h,r);
            for(var reach:ranges)for(double x:new double[]{-3,-1.60,-1.45,-1.42,0,.50,1.10,1.42,1.43,1.60,1.61,2.3,2.84,2.86,3})
                for(double y:new double[]{-2,-1.8,-1.79,0,.98,1.1,1.94,1.96,2.2})for(double z:new double[]{0,1.2,2}){
                    boolean yes=reach.meets(body,new Aabb(x-.3,y,z-.3,x+.3,y+1.8,z+.3));
                    digest.update((n+++" "+yes+"\n").getBytes(StandardCharsets.US_ASCII));
                }
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        check(hash.equals("27fe418a5f8dcf102de5a25121c4d63c62aff15d4eda02945f1445b8a9c5fa64"),n+" native attack boxes "+hash);
    }
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static void owner(Path dir,double x,double y,boolean armed,boolean expected)throws Exception{
        var uuid=new UUID(7,2);var player= new UUID(3,4);var chunk=new ChunkPos(0,0);
        var terrain=new Terrain();var ids=new AtomicInteger();
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:zombie"));fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",pos(.5,64,.5));fields.put("Health",new FloatTag(20));
        if(armed){
            // A sword with an attack range, not a kinetic weapon.
            var reach=new StockItemUseData.Range(2,4.5F,0,5,.125F,.5F);
            var item=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_sword"),"count",new IntTag(1),
                    "components",new CompoundTag(Map.of("minecraft:attack_range",reach.saved()))));
            fields.put("equipment",new CompoundTag(Map.of("mainhand",item)));
        }
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(chunk,List.of(new CompoundTag(fields)),0,()->{});
        var owner=new LiveItemEntities(terrain,disk,ids::incrementAndGet,UUID::randomUUID);owner.activate(chunk);
        var movement=new AuthoritativeMovement(new MovementCollisionWorld(terrain),new Vec3(.5+x,64+y,.5),new Angles(0,0));movement.markLoaded();
        owner.followSnowballs(player,99,movement.snapshot());owner.tick(List.of(chunk),1,2);
        check(owner.mobAttacks().stream().anyMatch(a->a.target().equals(player))==expected,"Anvil zombie "+x+","+y+" armed="+armed);
    }
    public static void main(String[] args)throws Exception{
        vectors();
        var dir=Files.createTempDirectory("resident-melee-");
        try{owner(dir.resolve("near"),1.42,0,false,true);owner(dir.resolve("wide"),1.5,0,false,false);
            owner(dir.resolve("overhead"),0,2,false,false);owner(dir.resolve("under"),0,-1.9,false,false);
            owner(dir.resolve("far"),2.7,0,true,true);owner(dir.resolve("blindspot"),1.2,0,true,false);}
        finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("native melee geometry and saved zombie attack range through the resident owner");
    }
}
