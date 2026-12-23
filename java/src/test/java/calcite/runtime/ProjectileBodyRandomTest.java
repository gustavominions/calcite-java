package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

public final class ProjectileBodyRandomTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(4.5,65.5,8.5),KNOWN=new Vec3(.06,-.12,.04),ZERO=new Vec3(0,0,0);
    private static final UUID PLAYER=new UUID(1,3);
    private static final long BASE=0x379352911759L,NOW=1511,GOLDEN=0x9e3779b97f4a7c15L;
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long seed(boolean fixed,int id){return fixed?mix(BASE^id):mix(NOW+1+GOLDEN*id);}
    private static UUID uuid(Random r){return new UUID((r.nextLong()&-61441L)|16384L,(r.nextLong()&4611686018427387903L)|Long.MIN_VALUE);}
    private static double triangle(Random r,double spread){return (r.nextDouble()-r.nextDouble())*spread;}
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static Snapshot player(boolean ground){
        var physics=new Physics(AT,KNOWN,ground,false,false,false,null,false);
        return new Snapshot(physics,new Angles(0,0),Profile.SURVIVAL,AT,AT,KNOWN,0,0,0,false,0,true,false);
    }
    private static void stock(Path root,boolean fixed)throws Exception {
        var storage=new ItemEntityAnvil(root);var seeds=new RegionCounters.Seeds(fixed?BASE:null,0);
        var owner=new LiveItemEntities(new Level(),storage,new StockEntityIds(),()->{throw new AssertionError("used non-native UUID supplier");});
        owner.bindBodySeeds(seeds,()->NOW);owner.activate(COL);
        var snow=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
        var rocket=new Stack(StockItemData.id("minecraft:firework_rocket"),1,List.of());
        int flight=ScalarItemStacks.builtin().effective(rocket,ScalarItemStacks.Component.FIREWORKS) instanceof ScalarItemStacks.Fireworks f?f.flight():1;
        var level=new Random(431);var witness=new Random(431);int id=0;
        var rocketLives=new HashMap<UUID,Integer>();
        for(int i=0;i<128;i++){
            int n=++id;var r=new Random(seed(fixed,n));var u=uuid(r);
            boolean ground=(i&2)==0;
            if((i&1)==0){
                var s=player(ground);if(!owner.launchSnowball(PLAYER,snow,s,level))throw new AssertionError("snowball refused");
                var view=owner.snowballViews().getLast();eq(view.entity(),n);eq(view.uuid(),u);
                eq(view.position(),new Vec3(AT.x(),AT.y()+s.profile().body().pose().eyeHeight(s.profile().body().scale())-.1F,AT.z()));
                eq(view.velocity(),new Vec3(triangle(r,.0172275)*1.5+KNOWN.x(),triangle(r,.0172275)*1.5+(ground?0:KNOWN.y()),
                        (1+triangle(r,.0172275))*1.5+KNOWN.z()));
                var sound=owner.snowballBursts().getLast();eq(sound.pitch(),.4F/(witness.nextFloat()*.4F+.8F));
            }else{
                if(!owner.launchFirework(rocket,AT,level))throw new AssertionError("rocket refused");
                var view=owner.fireworkViews().getLast();eq(view.entity(),n);eq(view.uuid(),u);
                eq(view.velocity(),new Vec3(triangle(r,.002297),.05,triangle(r,.002297)));eq(view.position(),AT);
                rocketLives.put(u,10*(1+flight)+r.nextInt(6)+r.nextInt(7));
            }
            eq(Legacy.fromState(owner.bodyRandomState(u).orElseThrow()).nextLong(),r.nextLong());
        }
        eq(level.nextLong(),witness.nextLong());eq(seeds.snapshot().next(),fixed?0L:NOW+1+GOLDEN*id);
        owner.flush(1,()->{});var before=storage.read(COL).entities();eq(before.size(),128);
        var bytes=new java.io.ByteArrayOutputStream();
        for(var row:before){
            var f=row.children();if(f.containsKey("BodyRandom")||f.containsKey("RandomSeed"))throw new AssertionError("non-native body RNG NBT");
            var u=LiveItemEntities.uuid(f.get("UUID"));if(rocketLives.containsKey(u))eq(f.get("LifeTime"),new IntTag(rocketLives.get(u)));
            bytes.write(NbtCodec.writeNetwork(row));
        }
        var digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        owner.unload(COL);owner.activate(COL);
        int startId=id;
        var loadedIds=new HashMap<UUID,Integer>();for(var r:owner.fireworkViews())loadedIds.put(r.uuid(),r.entity());for(var b:owner.snowballViews())loadedIds.put(b.uuid(),b.entity());
        var seen=new HashSet<Integer>();
        for(var row:before){
            var u=LiveItemEntities.uuid(row.children().get("UUID"));int loaded=loadedIds.get(u);
            if(!seen.add(loaded)||loaded<=startId||loaded>startId+128)throw new AssertionError("bad allocated ID after load");
            var expected=new Random(seed(fixed,loaded));uuid(expected); // read uses made, no spread/lifetime draws
            eq(Legacy.fromState(owner.bodyRandomState(u).orElseThrow()).nextLong(),expected.nextLong());
        }
        owner.flush(2,()->{});eq(storage.read(COL).entities(),before);eq(seeds.snapshot().next(),fixed?0L:NOW+1+GOLDEN*(id+128));
        // Attached path has the exact same rocket constructor, then records the target.
        var r=new Random(seed(fixed,id+129));var u=uuid(r);if(!owner.launchFirework(rocket,AT,level,811))throw new AssertionError("attached rocket refused");
        var attached=owner.fireworkViews().getLast();eq(attached.uuid(),u);eq(attached.attached(),811);
        eq(attached.velocity(),new Vec3(triangle(r,.002297),.05,triangle(r,.002297)));r.nextInt(6);r.nextInt(7);
        eq(Legacy.fromState(owner.bodyRandomState(u).orElseThrow()).nextLong(),r.nextLong());
        System.out.println((fixed?"fixed":"clock")+" source-matched 128 owned throws/rockets + 128 load streams + attached rocket; "+bytes.size()+" NBT bytes SHA-256 "+digest);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("projectile-body-random");
        try{stock(root.resolve("fixed"),true);stock(root.resolve("clock"),false);}
        finally{try(var list=Files.walk(root)){for(var p:list.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
