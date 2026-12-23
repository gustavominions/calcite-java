package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentBurningTest {
    private static final UUID MOB=new UUID(1,2);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(.5,65,.5),ZERO=new Vec3(0,0,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static final String[] SLOTS={"mainhand","offhand","feet","legs","chest","head","body","saddle"};
    private static CompoundTag mod(String id,String op,double amount){
        return new CompoundTag(Map.of("id",new StringTag(id),"operation",new StringTag(op),"amount",new DoubleTag(amount)));
    }
    private static CompoundTag item(int kit){
        var c=new HashMap<String,Tag>();
        if(kit!=0)c.put("minecraft:enchantments",new CompoundTag(Map.of("minecraft:fire_protection",new IntTag(kit==2?255:3))));
        if(kit==3||kit==4)c.put("minecraft:damage",new IntTag(999));
        if(kit==4)c.put("minecraft:unbreakable",new CompoundTag(Map.of()));
        if(kit==5||kit==6){
            var m=new HashMap<>(mod(kit==5?"rig:scale":"minecraft:enchantment.fire_protection/body","add_value",2.25).children());
            m.put("type",new StringTag("minecraft:burning_time"));m.put("slot",new StringTag("armor"));
            c.put("minecraft:attribute_modifiers",new ListTag(10,List.of(new CompoundTag(m))));
        }
        return new CompoundTag(Map.of("id",new StringTag("minecraft:iron_helmet"),"count",new IntTag(1),"components",new CompoundTag(c)));
    }
    private static CompoundTag mob(int preset,int selected,int kit){
        var gear=new HashMap<String,Tag>();
        for(int i=0;i<8;i++)if(i==selected||selected==8)gear.put(SLOTS[i],item(kit));
        var pos=new ListTag(6,List.of(new DoubleTag(AT.x()),new DoubleTag(AT.y()),new DoubleTag(AT.z())));
        var fields=new HashMap<String,Tag>(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(MOB),"Pos",pos,
                "equipment",new CompoundTag(gear),"NoAI",new ByteTag((byte)1),"OnGround",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1)));
        if(preset!=0)fields.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:burning_time"),
                "base",new DoubleTag(new double[]{0,.455,1.375,2048}[preset]),"modifiers",new ListTag(10,List.of(
                    mod("rig:base","add_multiplied_base",.125),mod("rig:total","add_multiplied_total",.375),
                    mod("minecraft:enchantment.fire_protection/body","add_value",.5))))))));
        return new CompoundTag(fields);
    }
    private static void vectors()throws Exception {
        int n=0;var digest=MessageDigest.getInstance("SHA-256");
        for(int preset=0;preset<4;preset++)for(int slot=0;slot<9;slot++)for(int kit=0;kit<7;kit++){
            var attrs=ResidentCombatAttributes.read(mob(preset,slot,kit),"minecraft:cow",10);
            for(var d:List.of(attrs.beforeGear(),attrs.equipped()))for(int old:new int[]{0,90})for(int ticks:new int[]{80,100,160}){
                int next=Math.max(old,ticks==100?d.burning(ticks):d.burning(d.burning(ticks)));
                String line=n+++" "+Long.toUnsignedString(Double.doubleToRawLongBits(d.burningTime()))+" "+next+"\n";
                digest.update(line.getBytes(StandardCharsets.US_ASCII));
            }
        }
        String hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("4297330ede44ea520bc56c2ff442e9ae25db6b0da0ca219b70a5bf0e43565000"))throw new AssertionError(n+" native duration rows "+hash);
    }
    private static void disk(Path dir,int preset,int kit,boolean tick,boolean projectile,int expected)throws Exception {
        var w=new World();var store=new ItemEntityAnvil(dir);
        var row=mob(preset,6,kit);store.initializeIfAbsent(COL,List.of(row),0,()->{});
        var o=new LiveItemEntities(w,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COL);
        if(tick)o.tick(List.of(COL),1,2);
        if(projectile)o.smallFireballHit(o.mobViews().getFirst().entity(),new Vec3(1,0,1),new UUID(0,3));
        else o.igniteMob(MOB,80);
        o.flush(2,()->{});var saved=new ItemEntityAnvil(dir).read(COL).entities().getFirst().children();
        if(!new ShortTag((short)expected).equals(saved.get("Fire"))||!saved.get("equipment").equals(row.children().get("equipment")))
            throw new AssertionError("saved fire "+saved.get("Fire")+" expected "+expected);
    }
    public static void main(String[]args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-burning-");
        try{
            disk(dir.resolve("before"),0,1,false,true,100);
            disk(dir.resolve("after"),0,1,true,true,55);
            disk(dir.resolve("aspect"),0,1,true,false,25);
            disk(dir.resolve("modified"),1,1,true,true,43);
            disk(dir.resolve("broken"),0,3,true,true,100);
        }finally{try(var s=Files.walk(dir)){for(var f:s.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        System.out.println("3024 native burning-time and ignition rows; five Anvil fireball/fire-aspect saves");
    }
}
