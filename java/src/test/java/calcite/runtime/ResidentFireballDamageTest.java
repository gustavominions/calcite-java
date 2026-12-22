package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentFireballDamageTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID PLAYER=new UUID(1,2),MOB=new UUID(7,2),BALL=new UUID(7,3);
    private static final Vec3 ZERO=new Vec3(0,0,0),WAY=new Vec3(3,0,4);
    private static ListTag vec(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag mob(String species,boolean inv,double duration,int old){
        var f=new HashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Pos",vec(8,65,8));f.put("Motion",vec(.125,.0625,-.25));f.put("NoAI",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)1));
        f.put("Invulnerable",new ByteTag((byte)(inv?1:0)));
        f.put("Fire",new ShortTag((short)old));
        f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:burning_time"),
                "base",new DoubleTag(duration))))));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil store)throws Exception{
        var o=new LiveItemEntities(physics,store,new AtomicInteger()::incrementAndGet,UUID::randomUUID);o.activate(COLUMN);return o;
    }
    private static CompoundTag saved(ItemEntityAnvil store)throws Exception{
        return store.read(COLUMN).entities().stream().filter(r->MOB.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void vectors(Path dir,LiveItemPhysics physics)throws Exception{
        int n=0;ItemEntityAnvil store=null;LiveItemEntities o=null;
        try(var in=Objects.requireNonNull(ResidentFireballDamageTest.class.getResourceAsStream("resident-fireball-damage-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;
                var v=line.split(" ");int who=Integer.parseInt(v[1]);
                if(v[5].equals("0")){
                    store=new ItemEntityAnvil(dir.resolve("v"+n));store.initializeIfAbsent(COLUMN,List.of(
                            mob(List.of("cow","zombie","blaze").get(Integer.parseInt(v[0])),v[2].equals("1"),new double[]{0,.455,1}[Integer.parseInt(v[3])],Integer.parseInt(v[4]))),0,()->{});
                    o=owner(physics,store);
                }
                var before=o.mobViews().getFirst();
                if(who!=0)o.followSnowballs(PLAYER,90,player(who==2?Mode.CREATIVE:Mode.SURVIVAL));
                o.smallFireballHit(before.entity(),WAY,PLAYER);
                var after=o.mobViews().getFirst();o.flush(n,()->{});
                var f=saved(store).children();int memory=f.get("last_hurt_by_player_memory_time") instanceof IntTag t?t.value():0;
                eq(Float.floatToRawIntBits(after.health()),Integer.parseInt(v[6]));
                eq(f.get("HurtTime") instanceof ShortTag t?(int)t.value():0,Integer.parseInt(v[7]));
                eq(memory,Integer.parseInt(v[8]));eq(EntityUuids.read(f.get("last_hurt_by_player")),memory>0?PLAYER:null);
                eq(f.get("Fire"),new ShortTag(Short.parseShort(v[9])));
                eq(Double.doubleToRawLongBits(after.velocity().x()),Long.parseUnsignedLong(v[10]));
                eq(Double.doubleToRawLongBits(after.velocity().y()),Long.parseUnsignedLong(v[11]));
                eq(Double.doubleToRawLongBits(after.velocity().z()),Long.parseUnsignedLong(v[12]));n++;
            }
        }eq(n,324);
    }
    private static Snapshot player(Mode mode){
        var p=new Vec3(4,65,8);var physics=new Physics(p,ZERO,true,false,false,false,null,false);
        return new Snapshot(physics,new Angles(0,0),new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),p,p,ZERO,0,0,0,false,0,true,false);
    }
    private static CompoundTag projectile(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:small_fireball"),"UUID",LiveItemEntities.uuidTag(BALL),
                "Pos",vec(3,65.5,8),"Motion",vec(7,0,0),"LeftOwner",new ByteTag((byte)1),
                "Owner",new IntArrayTag(new int[]{0,1,0,2,99}),"acceleration_power",new DoubleTag(0)));
    }
    private static void actual(Path dir,LiveItemPhysics physics,Mode mode,int resistance,boolean inv,double duration)throws Exception{
        var store=new ItemEntityAnvil(dir);var t=new HashMap<>(mob("cow",inv,duration,0).children());
        t.put("Health",new FloatTag(2));t.put("Motion",vec(0,0,0));
        if(resistance!=0)t.put("active_effects",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:fire_resistance"),
                "duration",new IntTag(resistance))))));
        store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(t),projectile()),0,()->{});
        var o=owner(physics,store);
        if(mode!=null){
            var s=player(mode);if(mode!=Mode.SPECTATOR){
                var p=new Vec3(4,65,12);s=new Snapshot(new Physics(p,ZERO,true,false,false,false,null,false),s.facing(),s.profile(),p,p,ZERO,0,0,0,false,0,true,false);
            }
            o.followSnowballs(PLAYER,90,s);
        }
        o.tick(List.of(COLUMN),1,2);o.flush(1,()->{});
        var reopened=owner(physics,new ItemEntityAnvil(dir));var fields=saved(store).children();
        boolean lethal=(resistance==0||resistance==1)&&(!inv||mode==Mode.CREATIVE);
        eq(fields.get("Health"),new FloatTag(lethal?0:2));eq(EntityUuids.read(fields.get("last_hurt_by_player")),lethal&&mode!=null?PLAYER:null);
        eq(reopened.blazeFireballViews().size(),0);eq(!reopened.orbViews().isEmpty(),lethal&&mode!=null);
        var effects=MobEffects.readAll(fields.get("active_effects"));
        if(resistance==1||resistance==0)eq(effects.size(),0);else eq(effects.getFirst().duration(),resistance<0?-1:resistance-1);
        var meat=lethal&&duration>0?"minecraft:cooked_beef":"minecraft:beef";
        var drops=store.read(COLUMN).entities().stream().filter(row->new StringTag("minecraft:item").equals(row.children().get("id")))
                .map(row->((CompoundTag)row.children().get("Item")).children().get("id")).toList();
        eq(drops.contains(new StringTag(meat)),lethal);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-fireball-damage");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            vectors(dir,physics);
            actual(dir.resolve("live"),physics,Mode.SURVIVAL,0,false,1);actual(dir.resolve("unlit"),physics,null,0,false,0);
            actual(dir.resolve("immune"),physics,Mode.SURVIVAL,0,true,1);actual(dir.resolve("creative"),physics,Mode.CREATIVE,0,true,1);
            actual(dir.resolve("spectator"),physics,Mode.SPECTATOR,0,false,1);actual(dir.resolve("expiry"),physics,Mode.SURVIVAL,1,false,1);
            actual(dir.resolve("remaining"),physics,Mode.SURVIVAL,2,false,1);actual(dir.resolve("infinite"),physics,Mode.SURVIVAL,-1,false,1);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
