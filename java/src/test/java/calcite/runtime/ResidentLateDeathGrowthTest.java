package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native AgeableMob/Chicken late step rechecks current life after movement. */
public final class ResidentLateDeathGrowthTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(8.5,65.125,8.5);
    private static final UUID COW=new UUID(3051,20),CHICKEN=new UUID(3051,21);
    private static ListTag vector(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag row(String kind,UUID uuid,float health,int age){
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+kind));
        fields.put("UUID",LiveItemEntities.uuidTag(uuid));fields.put("Pos",vector(AT.x(),AT.y(),AT.z()));
        fields.put("Motion",vector(0,-1,0));fields.put("NoGravity",new ByteTag((byte)1));
        fields.put("Health",new FloatTag(health));fields.put("Age",new IntTag(age));
        fields.put("fall_distance",new DoubleTag(5.875));
        if(kind.equals("chicken")){
            fields.put("EggLayTime",new IntTag(1));fields.put("variant",new StringTag("minecraft:temperate"));
            fields.put("sound_variant",new StringTag("minecraft:classic"));
        }
        return new CompoundTag(fields);
    }
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static CompoundTag mob(ItemEntityAnvil store,UUID id)throws Exception{
        return store.read(COLUMN).entities().stream().filter(e->id.equals(LiveItemEntities.uuid(e.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void calf(Path root,TicketedStockLevel level,boolean lethal)throws Exception{
        var store=new ItemEntityAnvil(root);
        store.initializeIfAbsent(COLUMN,List.of(row("cow",COW,lethal?1F:10F,-1)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,false);
        if(lethal){
            // The forced particle timer starts for a fed baby even if the
            // rounded seconds of this feed leave its age unchanged.
            var target=owner.mobTarget(owner.mobViews().getFirst().entity()).orElseThrow();
            eq(owner.feedMob(target,new Stack(StockItemData.id("minecraft:wheat"),1,List.of()),new UUID(1,1)),AnimalGrowth.Feeding.FED_BABY);
        }
        owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
        var view=owner.mobViews().getFirst();
        eq(view.health(),lethal?0F:7F);
        eq(view.baby(),lethal);
        var saved=mob(store,COW).children();
        eq(saved.get("Age"),new IntTag(lethal?-1:0));eq(saved.get("fall_distance"),new DoubleTag(0));
        if(lethal){
            eq(view.growthParticles().size(),1);
            eq(view.growthParticles().getFirst().effect(),AnimalGrowth.Effect.HAPPY_VILLAGER);
        }
        owner.unload(COLUMN);owner.activate(COLUMN);
        eq(owner.mobViews().getFirst().baby(),lethal);
    }
    /** The real owner damage callback is invoked at the movement boundary,
     * to exercise a mid-turn death for this fall-immune stock species. */
    private static final class ContactDeath implements LiveItemEntities.World,ExperienceOrb.World{
        final LiveItemPhysics physics;
        final boolean lethal;
        LiveItemEntities owner;
        boolean called,fail,failPost;
        int groundPosts;
        ContactDeath(LiveItemPhysics physics,boolean lethal){this.physics=physics;this.lethal=lethal;}
        public boolean available(ChunkPos p){return physics.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return physics.move(p,v);}
        public LiveItemEntities.Move moveBody(Vec3 p,Vec3 v,double width,double height){
            var moved=physics.moveBody(p,v,width,height);
            if(!called){
                called=true;
                var live=owner.mobViews().getFirst();int entity=live.entity();
                eq(owner.residentBodyLent(entity),true);
                eq(owner.entityState(entity).orElseThrow().uuid(),live.uuid());
                eq(owner.mobTarget(entity).orElseThrow().uuid(),live.uuid());
                var saved=owner.pluginEntityNbt(entity,live.uuid());
                eq(saved.children().get("Health"),new FloatTag(live.health()));
                if(fail)throw new IllegalStateException("fixture interrupted the live movement callback");
                if(lethal)try{
                    owner.mobEffectPulse(entity,MobEffects.Kind.WITHER,0);
                    eq(owner.residentBodyLent(entity),true);
                    eq(owner.entityState(entity).orElseThrow().health(),0F);
                    eq(owner.mobViews().getFirst().health(),0F);
                }catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return moved;
        }
        public void finishNativeHitGround(){
            // The post effect is reduced against the same lent body after
            // its actual late growth/egg and before any next source turn.
            if(++groundPosts!=1)throw new AssertionError("duplicate resident ground post");
            var live=owner.mobViews().getFirst();
            eq(owner.residentBodyLent(live.entity()),true);
            eq(owner.entityState(live.entity()).orElseThrow().health(),lethal?0F:1F);
            eq(live.eggSequence(),lethal?0L:1L);
            eq(owner.views().size(),lethal?0:1);
            if(failPost)throw new IllegalStateException("fixture interrupted the resident post callback");
        }
        public LiveItemEntities.Fluid fluid(Vec3 p){return physics.fluid(p);}
        public double groundFriction(Vec3 p){return physics.groundFriction(p);}
        public int minY(){return physics.minY();}
        public boolean mobDrops(){return false;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return physics.blocks(area);}
    }
    private static void chicken(Path root,TicketedStockLevel level,boolean lethal)throws Exception{
        var store=new ItemEntityAnvil(root);
        store.initializeIfAbsent(COLUMN,List.of(row("chicken",CHICKEN,1F,0)),0,()->{});
        var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
        var world=new ContactDeath(physics,lethal);var count=new AtomicInteger();
        var owner=new LiveItemEntities(world,store,count::incrementAndGet,()->new UUID(44,count.incrementAndGet()));
        world.owner=owner;owner.activate(COLUMN);
        owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
        if(!world.called)throw new AssertionError("fixture didn't reach the movement phase");
        eq(world.groundPosts,1);
        var view=owner.mobViews().getFirst();eq(owner.residentBodyLent(view.entity()),false);
        eq(view.health(),lethal?0F:1F);
        var saved=mob(store,CHICKEN).children();
        int egg=EntityNumbers.intOr(saved.get("EggLayTime"),0);
        if(lethal){
            eq(egg,1);eq(view.eggSequence(),0L);eq(view.eggSound(),null);eq(owner.views().size(),0);
        }else{
            if(egg<6000||egg>=12000||view.eggSequence()!=1||view.eggSound()==null||owner.views().size()!=1)
                throw new AssertionError("living chicken egg control: "+egg+" "+owner.views());
        }
        owner.unload(COLUMN);owner.activate(COLUMN);
        eq(EntityNumbers.intOr(mob(store,CHICKEN).children().get("EggLayTime"),0),egg);
    }
    private static void interruptedBody(Path root,TicketedStockLevel level,boolean post)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COLUMN,List.of(row("chicken",CHICKEN,1F,0)),0,()->{});
        var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
        var world=new ContactDeath(physics,false);world.fail=!post;world.failPost=post;var count=new AtomicInteger();
        var owner=new LiveItemEntities(world,disk,count::incrementAndGet,()->new UUID(44,count.incrementAndGet()));
        world.owner=owner;owner.activate(COLUMN);
        int id=owner.mobViews().getFirst().entity();
        try{
            owner.tick(List.of(COLUMN),1,2);
            throw new AssertionError("fixture interruption swallowed");
        }catch(IllegalStateException correct){
            eq(correct.getMessage(),post?"fixture interrupted the resident post callback":"fixture interrupted the live movement callback");
        }
        eq(owner.residentBodyLent(id),false);
        eq(owner.entityState(id).orElseThrow().uuid(),CHICKEN);
        eq(owner.mobViews().getFirst().uuid(),CHICKEN);
        eq(owner.mobTarget(id).orElseThrow().uuid(),CHICKEN);
        eq(owner.pluginEntityNbt(id,CHICKEN).children().get("Health"),new FloatTag(1F));
        // No re-admission or regenerated ID was allowed during exceptional
        // return; the real existing owner still has its same resident.
        // A failed callback does not roll back the already accepted egg,
        // replay the post, or create a new resident identity.
        eq(world.groundPosts,post?1:0);
        eq(owner.mobViews().getFirst().eggSequence(),post?1L:0L);
        eq(owner.views().size(),post?1:0);
        eq(count.get(),post?3:1);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("late-resident-death");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            if(args.length==0||!args[0].equals("chicken-only")){
                calf(Files.createDirectory(root.resolve("dead-calf")),level,true);
                calf(Files.createDirectory(root.resolve("living-calf")),level,false);
            }
            chicken(Files.createDirectory(root.resolve("dead-chicken")),level,true);
            chicken(Files.createDirectory(root.resolve("living-chicken")),level,false);
            interruptedBody(Files.createDirectory(root.resolve("interrupted")),level,false);
            interruptedBody(Files.createDirectory(root.resolve("interrupted-post")),level,true);
            System.out.println("late death: actual calf growth, mid-movement Wither and chicken egg controls; Anvil reopen; typed ground-post once against the full live loan; interrupted body/post return");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
