package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native Monster.updateNoActionTime and magic_light, through real resident ticks and despawn. */
public final class ResidentMonsterIdleLightTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static UUID uuid(int id){return new UUID(71,id);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static Random body(long base,int id){var r=new Random(mix(base^id));r.nextLong();r.nextLong();r.nextFloat();return r;}
    private static long baseForZero(){for(long seed=0;seed<100000;seed++)if(body(seed,1).nextInt(800)==0)return seed;throw new AssertionError("could not find fixture seed");}
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        final AtomicInteger reads=new AtomicInteger();
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("NoAI moved");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
        public int light(BlockPos p,boolean sky){
            reads.incrementAndGet();eq(p.y(),65);return switch(p.x()){
                case 4->sky?0:14;case 6->sky?15:0;case 8->sky?14:0;default->0;
            };
        }
    }
    private static CompoundTag row(int id,String type,int x,boolean persistent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+type));f.put("UUID",LiveItemEntities.uuidTag(uuid(id)));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(x+.5),new DoubleTag(64),new DoubleTag(5.5))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));f.put("NoAI",new ByteTag((byte)1));
        if(persistent)f.put("PersistenceRequired",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static LiveItemEntities owner(Path root,Level level,StockSpawnSettings settings,long base,List<CompoundTag> rows,AtomicInteger darkness)throws Exception{
        var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,rows,0,()->{});
        var o=new LiveItemEntities(level,store,new StockEntityIds(),()->{throw new AssertionError("seeded resident UUID supplier");});
        o.bindBodySeeds(new RegionCounters.Seeds(base,0),()->0L);o.spawnSettings(settings);o.spawnRules(()->false,()->false);
        o.skyDarkening(()->{darkness.incrementAndGet();return 3;});o.spawnLight("minecraft:overworld",()->false);o.activate(COL);return o;
    }
    private static void follow(LiveItemEntities owner,int id,double x){
        var p=new Vec3(x,64,5.5);var physics=new Physics(p,ZERO,true,false,false,false,null,false);
        var snap=new Snapshot(physics,new Angles(0,0),Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(29,id),id,snap);
    }
    private static float source(int raw,float ambient){float v=raw/15F;float curved=v/(4F-3F*v);return curved+ambient*(1F-curved);}
    private static void lights(Path path,StockSpawnSettings settings)throws Exception{
        var level=new Level();var dark=new AtomicInteger();long base=0x117758L;
        var owner=owner(path,level,settings,base,List.of(row(1,"blaze",2,false),row(2,"zombie",4,false),row(3,"zombie",6,false),
                row(4,"zombie",8,false),row(5,"cow",10,true)),dark);
        float ambient=settings.monsterLight("minecraft:overworld").ambient();
        int[] expected={2,2,source(12,ambient)>.5F?2:0,source(11,ambient)>.5F?2:0,0};
        for(int tick=1;tick<=3;tick++){
            owner.tick(List.of(COL),tick,2);eq(dark.get(),tick);eq(level.reads.get(),6*tick);
            for(int k=0;k<expected.length;k++)eq(owner.residentIdleTicks(uuid(k+1)),expected[k]*tick);
        }
        // checkDespawn resets a near resident before updateNoActionTime; NoAI still gains +2.
        for(int i=0;i<16;i++)follow(owner,100+i,5.5+i*.1);
        owner.tick(List.of(COL),4,2);eq(dark.get(),4);
        for(int k=0;k<expected.length;k++)eq(owner.residentIdleTicks(uuid(k+1)),expected[k]);
        for(int k=1;k<=CASES;k++)eq(Legacy.fromState(owner.bodyRandomState(uuid(k)).orElseThrow()).nextLong(),body(base,k).nextLong());
        System.out.println("actual NoAI blaze full magic light, block/skylight zombies at threshold, cow unchanged, nearest reset, one world darken sample per turn");
    }
    private static final int CASES=5;
    private static void farRoll(Path path,StockSpawnSettings settings,boolean behaviorOnly)throws Exception{
        var level=new Level();var dark=new AtomicInteger();long base=baseForZero();var owner=owner(path,level,settings,base,List.of(row(1,"blaze",2,false)),dark);
        for(int tick=1;tick<=301;tick++)owner.tick(List.of(COL),tick,2);
        if(!behaviorOnly){
            eq(owner.residentIdleTicks(uuid(1)),602);eq(dark.get(),0);eq(level.reads.get(),0);
            eq(Legacy.fromState(owner.bodyRandomState(uuid(1)).orElseThrow()).nextInt(800),0);
        }
        follow(owner,100,66.5);owner.tick(List.of(COL),302,2);eq(owner.mobViews().size(),0);
        owner.flush(302,()->{});eq(new ItemEntityAnvil(path).read(COL).entities(),List.of());
        System.out.println("NoAI blaze reaches 602 idle ticks and actual next native body roll discards on tick 302 at 64 blocks");
    }
    public static void main(String[] args)throws Exception{
        boolean behaviorOnly=args.length>0;
        if(!behaviorOnly)for(float ambient:new float[]{0F,.1F,.3F,1F})for(int raw=0;raw<=15;raw++)eq(LiveResidentMobs.magicBrightness(raw,ambient),source(raw,ambient));
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(jar==null)jar=System.getenv("CALCITE_TEST_SERVER_JAR");if(jar==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_JIGSAW_BUNDLE or CALCITE_TEST_SERVER_JAR");return;}
        var settings=StockSpawnSettings.load(Path.of(jar));var root=Files.createTempDirectory("resident-monster-idle");
        try{if(!behaviorOnly)lights(root.resolve("lights"),settings);farRoll(root.resolve("far"),settings,behaviorOnly);}
        finally{try(var list=Files.walk(root)){for(var p:list.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ok");
    }
}
