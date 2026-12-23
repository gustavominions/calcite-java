package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class ResidentBodyRandomTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final UUID SAVED=new UUID(44,58);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Random constructed(long seed,boolean chicken){
        var r=new Random(seed);r.nextLong();r.nextLong();r.nextFloat();if(chicken)r.nextInt(6000);return r;
    }
    private static void vectors(){
        int n=0;
        for(String type:List.of("cow","mooshroom","pig","sheep","chicken","zombie","blaze"))for(int i=0;i<512;i++){
            long seed=i*0x761bc22131L;var r=new Random(seed);
            var uuid=new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);
            var live=new Legacy(seed);eq(ResidentBodyRandom.uuid(live),uuid);
            var birth=ResidentBodyRandom.afterUuid("minecraft:"+type,live.snapshot());
            eq(birth.constructorYaw(),r.nextFloat()*360F);
            eq(birth.eggTime(),type.equals("chicken")?6000+r.nextInt(6000):0);
            eq(Legacy.fromState(birth.state()).nextInt(),r.nextInt());n++;
        }
        System.out.println(n+" body constructor vectors (UUID, initial yaw, chicken timer, next RNG)");
    }
    private static final class Air implements LiveItemEntities.World,calcite.game.ExperienceOrb.World {
        public boolean available(ChunkPos p){return p.equals(CENTER);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,new Vec3(0,0,0),true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb a){return List.of();}
    }
    private static CompoundTag chicken(){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:chicken"));f.put("UUID",LiveItemEntities.uuidTag(SAVED));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(2.5),new DoubleTag(64),new DoubleTag(2.5))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(12),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("NoAI",new ByteTag((byte)1));f.put("Age",new IntTag(0));
        f.put("EggLayTime",new IntTag(1));f.put("variant",new StringTag("minecraft:temperate"));
        f.put("sound_variant",new StringTag("minecraft:classic"));return new CompoundTag(f);
    }
    private static void stock(Path root)throws Exception{
        var store=new ItemEntityAnvil(root);store.initializeIfAbsent(CENTER,List.of(chicken()),0,()->{});
        var ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(0x556677L,0);var next=new java.util.concurrent.atomic.AtomicInteger();
        var owner=new LiveItemEntities(new Air(),store,ids,()->new UUID(77,next.incrementAndGet()));
        owner.bindBodySeeds(seeds,()->1234L);owner.activate(CENTER);
        var mob=owner.mobViews().getFirst();eq(mob.uuid(),SAVED);eq(mob.entity(),1);eq(mob.yaw(),12F);
        var oracle=constructed(RegionCounters.mix(0x556677L^mob.entity()),true);
        eq(Legacy.fromState(owner.bodyRandomState(SAVED).orElseThrow()).nextInt(),constructed(RegionCounters.mix(0x556677L^mob.entity()),true).nextInt());
        owner.tick(List.of(CENTER),1,2);
        // A loaded chicken draws the constructor timer before applying the saved 1.
        // The actual egg draws from that same body state.
        oracle.nextFloat();oracle.nextFloat();int nextEgg=6000+oracle.nextInt(6000);
        eq(owner.mobViews().getFirst().eggSequence(),1L);
        eq(Legacy.fromState(owner.bodyRandomState(SAVED).orElseThrow()).nextInt(),oracle.nextInt());
        owner.flush(1,()->{});
        var rows=store.read(CENTER).entities();
        var saved=rows.stream().filter(r->LiveItemEntities.uuid(r.children().get("UUID")).equals(SAVED)).findFirst().orElseThrow();
        eq(saved.children().get("EggLayTime"),new IntTag(nextEgg));
        if(saved.children().containsKey("RandomSeed")||saved.children().containsKey("BodyRandom"))throw new AssertionError("non-native random state written");
        owner.unload(CENTER);owner.activate(CENTER);
        var reloaded=owner.mobViews().getFirst();eq(reloaded.uuid(),SAVED);
        eq(Legacy.fromState(owner.bodyRandomState(SAVED).orElseThrow()).nextInt(),constructed(RegionCounters.mix(0x556677L^reloaded.entity()),true).nextInt());
        owner.flush(2,()->{});eq(store.read(CENTER).entities(),rows);
        // Bind the actual item's owner to the same cohort allocator. While it is lent,
        // an ordinary same-owner ID is invalid and a foreign admission must wait.
        var layout=new RegionLayout();layout.update(List.of(new RegionLayout.Player(1,0,0,0,4,0),
                new RegionLayout.Player(2,0,64,0,4,1)),List.of());var draws=new RegionalSpawnDraws(0);
        draws.relayout(layout.snapshot());
        try(var worker=Executors.newSingleThreadExecutor();var batch=owner.beginRegionalDraws(draws,List.of(RegionLayout.GLOBAL),seeds,1234L)){
            try{ids.getAsInt();throw new AssertionError("owner drew ordinary ID");}catch(IllegalStateException expected){}
            var started=new CountDownLatch(1);var admission=worker.submit(()->{started.countDown();return ids.getAsInt();});
            if(!started.await(10,TimeUnit.SECONDS))throw new AssertionError("admission did not start");
            if(admission.isDone())throw new AssertionError("foreign admission drew from reserved counter");
            var slot=batch.slot(RegionLayout.GLOBAL);slot.take();int highest=slot.take().entity();batch.giveBack(slot.finish());
            eq(batch.finish(),highest);eq(admission.get(10,TimeUnit.SECONDS),highest+1);eq(ids.getAsInt(),highest+2);
        }
        System.out.println("actual owner chicken EggLayTime "+nextEgg+", native NBT retained and reloaded from new body seed; cohort reservation returns highest stride");
    }
    public static void main(String[] args)throws Exception{
        vectors();var root=Files.createTempDirectory("resident-body-random");
        try{stock(root);}finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
