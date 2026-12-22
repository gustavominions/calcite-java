package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.StockItemUseData;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentRetaliationTest {
    private static final UUID PLAYER=new UUID(1,2),VICTIM=new UUID(3,4),ALLY=new UUID(5,6);
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static Snapshot player(Vec3 at,int mode){
        var p=new Profile(switch(mode){case 1->Mode.CREATIVE;case 2->Mode.SPECTATOR;default->Mode.SURVIVAL;},
                Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER);
        return new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),p,at,at,ZERO,0,0,0,false,0,true,false);
    }
    private static Map<String,Tag> fields(boolean blaze,UUID who,Vec3 p){
        var f=new HashMap<String,Tag>();
        f.put("id",new StringTag(blaze?"minecraft:blaze":"minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(who));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z()))));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("Health",new FloatTag(20));
        return f;
    }
    private static void equip(Map<String,Tag> f){
        var reach=new StockItemUseData.Range(0,8,0,5,.125F,1);
        var item=new CompoundTag(Map.of("id",new StringTag("minecraft:iron_sword"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:attack_range",reach.saved()))));
        f.put("equipment",new CompoundTag(Map.of("mainhand",item)));
    }
    private static final ResidentHostileSight DIM=new ResidentHostileSight(0,0);
    private static boolean intent(LiveItemEntities o,UUID who){
        var v=o.mobViews().stream().filter(m->m.uuid().equals(who)).findFirst().orElseThrow();
        return v.charged()||o.mobAttacks().stream().anyMatch(a->a.attacker()==v.entity()&&a.target().equals(PLAYER));
    }
    private static void vectors(Path dir)throws Exception{
        int n=0;var hash=MessageDigest.getInstance("SHA-256");var w=new Terrain();
        for(boolean blaze:List.of(false,true))for(int id:new int[]{5,6})for(int pre:new int[]{0,1,2,3})
            for(int age:new int[]{-1,0,2})for(boolean rule:List.of(false,true))for(int radius:new int[]{-1,0,4,5})for(int mode:new int[]{0,1,2}){
                var f=fields(blaze,VICTIM,new Vec3(.5,1,.5));if(!blaze)equip(f);
                if(age>=0){f.put("last_hurt_by_mob",LiveItemEntities.uuidTag(PLAYER));f.put("ticks_since_last_hurt_by_mob",new IntTag(age));}
                if(radius>=0){f.put("home_radius",new IntTag(radius));f.put("home_pos",new IntArrayTag(new int[]{0,1,0,999}));}
                var store=new ItemEntityAnvil(dir.resolve(""+n));store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(f)),0,()->{});
                var o=new LiveItemEntities(w,store,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
                o.universalAnger(()->rule);o.activate(COLUMN);
                for(int t=0;t<pre;t++)o.tick(List.of(COLUMN),t+1,2);
                if(age<0){var v=o.mobViews().getFirst();Objects.requireNonNull(o.prepareMobStrike(o.mobTarget(v.entity()).orElseThrow(),1,v.position(),PLAYER)).run();}
                int first=-1;var player=player(new Vec3(4.99,1,.5),mode);
                for(int t=1;t<=3;t++){
                    o.followSnowballs(PLAYER,91,player,-1,-1,DIM);o.tick(List.of(COLUMN),pre+t,2);
                    if(first<0&&intent(o,VICTIM))first=t;
                }
                hash.update((n+++" "+first+"\n").getBytes(StandardCharsets.US_ASCII));
            }
        String sum=HexFormat.of().formatHex(hash.digest());
        if(!sum.equals("6f9d43207ae39e36602261f5784be01f952c26d600e9884a0196ef5679db70c7"))throw new AssertionError(n+" native goal turns "+sum);
    }
    private static void group(Path dir,double dx,double dy,double range,boolean other,boolean noAi,boolean expected)throws Exception{
        var pos=new Vec3(.75,64,.75);var a=fields(true,VICTIM,pos);
        a.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:follow_range"),"base",new DoubleTag(range))))));
        a.put("last_hurt_by_mob",LiveItemEntities.uuidTag(PLAYER));a.put("ticks_since_last_hurt_by_mob",new IntTag(3));
        if(noAi)a.put("NoAI",new ByteTag((byte)1));
        var near=new Vec3(pos.x()+dx,pos.y()+dy,pos.z());var b=fields(!other,ALLY,near);equip(b);
        var col=ChunkPos.containing(near.x(),near.z());var disk=new ItemEntityAnvil(dir);var cs=new LinkedHashSet<ChunkPos>();
        cs.add(COLUMN);cs.add(col);
        if(cs.size()==1)disk.initializeIfAbsent(COLUMN,List.of(new CompoundTag(a),new CompoundTag(b)),0,()->{});
        else{disk.initializeIfAbsent(COLUMN,List.of(new CompoundTag(a)),0,()->{});disk.initializeIfAbsent(col,List.of(new CompoundTag(b)),0,()->{});}
        var o=new LiveItemEntities(new Terrain(),disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);for(var c:cs)o.activate(c);
        // Outside natural sight for both, within the alerted ally's unweighted follow range.
        var p=player(new Vec3(near.x()+4,near.y(),near.z()),0);
        for(int i=1;i<=3;i++){o.followSnowballs(PLAYER,91,p,-1,-1,DIM);o.tick(cs,i,2);}
        if(intent(o,ALLY)!=expected)throw new AssertionError("alert "+dx+","+dy+" range="+range+" other="+other+" noAi="+noAi);
    }
    private static void erase(Path d)throws Exception{try(var s=Files.walk(d)){for(var f:s.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-retaliation-");
        try{
            vectors(dir);group(dir.resolve("far"),23,0,25,false,false,true);
            group(dir.resolve("short"),7,0,5,false,false,false);
            group(dir.resolve("edge"),6.299,0,5,false,false,true);
            group(dir.resolve("outside"),6.301,0,5,false,false,false);
            group(dir.resolve("vertical"),3,11,25,false,false,false);
            group(dir.resolve("low"),3,-11.5,25,false,false,true);
            group(dir.resolve("other"),3,0,25,true,false,false);
            group(dir.resolve("no-ai"),3,0,25,false,true,false);
        }finally{erase(dir);}
        System.out.println("1152 native hurt-goal turns and eight saved resident alert groups");
    }
}
