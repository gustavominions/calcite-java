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

public final class ResidentMeleeAttributesTest {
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
    private static Tag modifier(int i){
        String op=new String[]{"add_value","add_multiplied_base","add_multiplied_total"}[(i/32)%3];
        double amount=i<32?(i==0?1.0e16:i==2?-1.0e16:.13):i%2==0?.01:-.003;
        return new CompoundTag(Map.of("id",new StringTag(i==0?"minecraft:base_attack_damage":"a:b"+i),
                "operation",new StringTag(op),"amount",new DoubleTag(amount)));
    }
    private static CompoundTag gear(String tool,Equipment slot,int mode){
        var item=new HashMap<String,Tag>();
        item.put("id",new StringTag("minecraft:"+tool));item.put("count",new IntTag(1));
        if(mode>0){
            var patch=new HashMap<String,Tag>();patch.put("minecraft:damage",new IntTag(2031));
            if(mode==2)patch.put("minecraft:unbreakable",new CompoundTag(Map.of()));
            item.put("components",new CompoundTag(patch));
        }
        return new CompoundTag(Map.of(slot.saveKey(),new CompoundTag(item)));
    }
    private static void vectors()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        for(boolean blaze:List.of(false,true))for(int count:new int[]{-1,0,3,31,32,64,96}){
            var fields=new HashMap<String,Tag>();
            if(count>=0){
                var mods=new ArrayList<Tag>();for(int i=0;i<count;i++)mods.add(modifier(i));
                var saved=new CompoundTag(Map.of("id",new StringTag("minecraft:attack_damage"),
                        "base",new DoubleTag(7.25),"modifiers",new ListTag(10,mods)));
                fields.put("attributes",new ListTag(10,List.of(saved)));
            }
            for(String tool:List.of("air","iron_sword","iron_shovel","diamond_axe","netherite_sword","iron_spear","mace","stone"))
                for(var slot:List.of(Equipment.MAINHAND,Equipment.OFFHAND,Equipment.HEAD))for(int mode:new int[]{0,1,2}){
                    if(tool.equals("air"))fields.remove("equipment");else fields.put("equipment",gear(tool,slot,mode));
                    var damage=ResidentCombatAttributes.read(new CompoundTag(fields),blaze).damage();
                    var line=n+++" "+Double.doubleToRawLongBits(damage)+"\n";
                    digest.update(line.getBytes(StandardCharsets.US_ASCII));
                }
        }
        var hash=HexFormat.of().formatHex(digest.digest());
        check(hash.equals("9a3ad291f59f27cc02878a3ef6511d8e0d2325b0e5bfe9a263ea00762c43d648"),n+" native damage attribute values "+hash);
    }
    private static ListTag pos(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static void owner(Path dir,String species,String tool,Equipment slot,int mode,Double base,float expected)throws Exception{
        var uuid=new UUID(7,2);var player=new UUID(3,4);var chunk=new ChunkPos(0,0);
        var terrain=new Terrain();var ids=new AtomicInteger();
        var fields=new HashMap<String,Tag>();fields.put("equipment",gear(tool,slot,mode));
        fields.put("id",new StringTag("minecraft:"+species));fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",pos(.5,64,.5));fields.put("Health",new FloatTag(20));
        if(base!=null)fields.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of(
                "id",new StringTag("minecraft:attack_damage"),"base",new DoubleTag(base))))));
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(chunk,List.of(new CompoundTag(fields)),0,()->{});
        var owner=new LiveItemEntities(terrain,disk,ids::incrementAndGet,UUID::randomUUID);owner.activate(chunk);
        var movement=new AuthoritativeMovement(new MovementCollisionWorld(terrain),new Vec3(1.7,64,.5),new Angles(0,0));movement.markLoaded();
        owner.followSnowballs(player,99,movement.snapshot());owner.tick(List.of(chunk),1,2);
        var attack=owner.mobAttacks().stream().filter(a->a.target().equals(player)).findFirst().orElseThrow();
        check(attack.damage()==expected,"Anvil attack. expected "+expected+" got "+attack.damage());
    }
    public static void main(String[] args)throws Exception{
        vectors();
        // A weapon override can provide the attribute from the wrong stock slot, by slot group.
        var mod=new CompoundTag(Map.of("id",new StringTag("calcite:fixture"),"type",new StringTag("minecraft:attack_damage"),
                "operation",new StringTag("add_multiplied_base"),"amount",new DoubleTag(.5),"slot",new StringTag("hand")));
        var sword=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_sword"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:attribute_modifiers",new ListTag(10,List.of(mod))))));
        var row=new CompoundTag(Map.of("equipment",new CompoundTag(Map.of("offhand",sword))));
        check(ResidentCombatAttributes.read(row,false).damage()==4.5,"trusted offhand group modifier replaces stock defaults");
        var dir=Files.createTempDirectory("resident-attributes-");
        try{
            owner(dir.resolve("sword"),"zombie","iron_sword",Equipment.MAINHAND,0,null,8);
            owner(dir.resolve("broken"),"zombie","iron_sword",Equipment.MAINHAND,1,null,3);
            owner(dir.resolve("unbreakable"),"zombie","iron_sword",Equipment.MAINHAND,2,null,8);
            owner(dir.resolve("offhand"),"zombie","iron_sword",Equipment.OFFHAND,0,null,3);
            owner(dir.resolve("blaze"),"blaze","iron_sword",Equipment.MAINHAND,0,7.25,12.25F);
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("native attribute table and saved zombie/blaze melee damage through Anvil owner");
    }
}
