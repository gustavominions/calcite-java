package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.file.*;
import java.util.*;

/** Animal.actuallyHurt resets love on the settled hit rather than the incoming offer or health loss. */
public final class ResidentAnimalHurtLoveTest {
    private static final UUID ID=new UUID(11,1),CAUSE=new UUID(23,4),ATTACKER=new UUID(23,9);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final String[] SPECIES={"cow","mooshroom","pig","sheep","chicken"};
    private static final String[] FOOD={"wheat","wheat","carrot","wheat","wheat_seeds"};
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public boolean mobDrops(){return false;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag row(String species,int mode,UUID uuid,double x,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(uuid));f.put("LoveCause",LiveItemEntities.uuidTag(CAUSE));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(8))));
        f.put("Health",new FloatTag(4));f.put("InLove",new IntTag(600));f.put("Age",new IntTag(0));
        f.put("NoAI",new ByteTag((byte)(noAi?1:0)));f.put("NoGravity",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)1));
        if(mode==2)f.put("active_effects",new ListTag(10,List.of(new Active(Kind.RESISTANCE,100,4).saved())));
        if(mode==3){
            f.put("AbsorptionAmount",new FloatTag(4));
            f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:max_absorption"),"base",new DoubleTag(4))))));
        }
        if(mode==5)f.put("Invulnerable",new ByteTag((byte)1));
        if(mode==6)f.put("active_effects",new ListTag(10,List.of(new Active(Kind.FIRE_RESISTANCE,100,0).saved())));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(ItemEntityAnvil store)throws Exception{
        var o=new LiveItemEntities(new World(),store,new StockEntityIds(),UUID::randomUUID);o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o,UUID id){
        var m=o.mobViews().stream().filter(v->v.uuid().equals(id)).findFirst().orElseThrow();return o.mobTarget(m.entity()).orElseThrow();
    }
    private static Runnable hit(LiveItemEntities o,float amount)throws Exception{
        var t=target(o,ID);return o.prepareMobStrike(t,amount,t.position(),ATTACKER);
    }
    private static Map<String,Tag> saved(ItemEntityAnvil store,UUID id)throws Exception{
        return store.read(COL).entities().stream().filter(r->id.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    // Each case has its own explicit path; no inspection of an internal store path is needed.
    private static void verify(Path dir,ItemEntityAnvil store,LiveItemEntities o,int love,float health,UUID cause,int tick)throws Exception{
        o.flush(tick,()->{});var f=saved(store,ID);
        eq(f.get("InLove"),new IntTag(love));eq(f.get("LoveCause"),LiveItemEntities.uuidTag(cause));
        eq(f.get("Health"),new FloatTag(health));eq(f.get("Age"),new IntTag(0));
        eq(owner(new ItemEntityAnvil(dir)).mobViews().getFirst().health(),health);
    }
    private static void cases(Path root,boolean behaviorOnly)throws Exception{
        for(int k=0;k<(behaviorOnly?1:SPECIES.length);k++)for(int mode=0;mode<(behaviorOnly?1:10);mode++){
            var dir=root.resolve(k+"-"+mode);var store=new ItemEntityAnvil(dir);
            store.initializeIfAbsent(COL,List.of(row(SPECIES[k],mode,ID,4,true)),0,()->{});
            var o=owner(store);int love=0;float health=4;
            switch(mode){
                case 0->{var pending=Objects.requireNonNull(hit(o,1));verify(dir,store,o,600,4,CAUSE,0);pending.run();health=3;}
                case 1->o.snowballHit(target(o,ID).entity(),new Vec3(1,0,0),ATTACKER);
                case 2,3->Objects.requireNonNull(hit(o,2)).run();
                case 4->{
                    var detach=o.onResidentDamage(r->new LiveItemEntities.DamageDecision(true,r.amount(),r.knockback()));
                    eq(hit(o,1),null);detach.run();love=600;
                }
                case 5->{eq(hit(o,1),null);love=600;}
                case 6->{o.mobBurned(target(o,ID));love=600;}
                case 7->{
                    var detach=o.onResidentDamage(r->new LiveItemEntities.DamageDecision(false,0,0));
                    Objects.requireNonNull(hit(o,2)).run();detach.run();
                }
                case 8->{o.mobLanded(target(o,ID),1);if(SPECIES[k].equals("chicken"))love=600;else health=3;}
                case 9->{Objects.requireNonNull(hit(o,8)).run();health=0;}
                default->throw new AssertionError();
            }
            verify(dir,store,o,love,health,CAUSE,1);
            if(mode==3)eq(saved(store,ID).get("AbsorptionAmount"),new FloatTag(2));
            if(mode==0&&!behaviorOnly){
                var meal=new Stack(StockItemData.id("minecraft:"+FOOD[k]),1,List.of());
                eq(o.feedMob(target(o,ID),meal,ATTACKER),AnimalGrowth.Feeding.STARTED_LOVE);
                eq(hit(o,.5F),null);verify(dir,store,o,600,3,ATTACKER,2);
                Objects.requireNonNull(hit(o,2)).run();verify(dir,store,o,0,2,ATTACKER,3);
            }
        }
        System.out.println("50 Anvil cases, five ordinary animal species, accepted/cancelled/zero/resistance/absorption/immune/fall/death, re-feed and ignored/excess hits");
    }
    private static void held(Path dir)throws Exception{
        UUID mate=new UUID(11,2),other=new UUID(11,3);
        var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(COL,List.of(row("cow",0,ID,4,false),row("cow",0,mate,5,true),row("cow",0,other,1,true)),0,()->{});
        var o=owner(store);o.tick(List.of(COL),1,2);eq(o.residentKinTarget(ID,true),mate);
        o.snowballHit(target(o,mate).entity(),new Vec3(1,0,0),ATTACKER); // no health damage, still actuallyHurt
        o.flush(1,()->{});eq(saved(store,mate).get("InLove"),new IntTag(0));eq(saved(store,mate).get("Health"),new FloatTag(4));
        for(int t=2;t<=4;t++)o.tick(List.of(COL),t,2);
        eq(o.residentKinTarget(ID,true),other);
        System.out.println("actual selected mate hit by zero-damage snowball; reacquires eligible partner, no premature offspring");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-hurt-love");
        try{cases(root,args.length>0);if(args.length==0)held(root.resolve("held"));}
        finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
