package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EnvironmentOracle;
import calcite.world.ItemEntityAnvil;
import calcite.world.VanillaWorldRegistries;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native burnUndead: environment gate, exact f32 roll, after travel, one burning_time scale. */
public final class ResidentZombieSunburnTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID MOB=new UUID(63,1);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static Random born(long base){var r=new Random(mix(base^1));r.nextLong();r.nextLong();r.nextFloat();return r;}
    private static long seed(boolean active){
        for(long b=0;b<1000000;b++){
            var r=born(b);
            if(active){r.nextInt(10);if(r.nextInt(120)==0)continue;}
            if(r.nextFloat()<.0005F)return b;
        }
        throw new AssertionError("no fixture seed");
    }
    private static class World implements LiveItemEntities.World,ExperienceOrb.World{
        int block,sky=15,afterSky=15,afterBlock;
        boolean wet,oldPowder,newPowder,active;
        final List<BlockPos> lightReads=new ArrayList<>(),rainReads=new ArrayList<>();
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){
            if(!active)throw new AssertionError("NoAI moved");
            return new LiveItemEntities.Move(new Vec3(p.x()+1,p.y(),p.z()),ZERO,true);
        }
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public boolean residentInWater(Aabb b){return wet;}
        public boolean residentPowderEndpoint(Aabb b,double fall){return b.center().x()<5?oldPowder:newPowder;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public boolean mobDrops(){return false;}
        public int light(BlockPos p,boolean sky){
            lightReads.add(p);return p.x()<5?(sky?this.sky:block):(sky?afterSky:afterBlock);
        }
    }
    private static CompoundTag row(double scale,boolean active,boolean head,boolean baby,int fire){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:zombie"));
        f.put("UUID",LiveItemEntities.uuidTag(MOB));f.put("Pos",new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(64),new DoubleTag(8))));
        f.put("Motion",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0))));
        f.put("NoAI",new ByteTag((byte)(active?0:1)));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)1));f.put("Fire",new ShortTag((short)fire));
        if(baby)f.put("IsBaby",new ByteTag((byte)1));
        f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:burning_time"),"base",new DoubleTag(scale))))));
        if(head)f.put("equipment",new CompoundTag(Map.of("head",new CompoundTag(Map.of("id",new StringTag("minecraft:carved_pumpkin"),"count",new IntTag(1))))));
        return new CompoundTag(f);
    }
    private static void scene(Path dir,StockSpawnSettings settings,int mode)throws Exception{
        boolean active=mode>=10,rule=mode!=1,head=mode==6,baby=mode==8;
        var world=new World();world.active=active;world.wet=mode==3||mode==12;world.oldPowder=mode==7;world.newPowder=mode==13;
        int dark=mode==2?4:0;double scale=mode==0?.5:mode==9?0:1;int fire=mode==14?91:0;
        if(mode==4){world.sky=0;world.block=15;}
        if(mode==11){world.sky=0;world.block=0;}
        if(mode==10){world.afterSky=0;world.afterBlock=15;}
        if(mode==14)scale=.5;
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(row(scale,active,head,baby,fire)),0,()->{});
        var owner=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);
        owner.bindBodySeeds(new RegionCounters.Seeds(seed(active),0),()->0L);
        owner.spawnSettings(settings);owner.spawnRules(()->false,()->false);
        var darkCalls=new AtomicInteger();var ruleCalls=new AtomicInteger();
        owner.skyDarkening(()->{darkCalls.incrementAndGet();return dark;});
        owner.spawnLight("minecraft:overworld",()->false);
        owner.sunBurning(()->{ruleCalls.incrementAndGet();return rule;});
        owner.residentRain(p->{world.rainReads.add(p);return mode==5&&p.y()==65;});
        owner.activate(COL);var expected=Legacy.fromState(owner.bodyRandomState(MOB).orElseThrow());
        if(active){expected.nextInt(10);eq(expected.nextInt(120)!=0,true);}
        float v=(Math.max(active?world.afterBlock:world.block,(active?world.afterSky:world.sky)-dark))/15F;
        float brightness=v/(4F-3F*v);
        if(rule&&brightness>.5F)eq(expected.nextFloat()*30F<(brightness-.4F)*2F,true);
        owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
        eq(ruleCalls.get(),1);eq(darkCalls.get(),1);
        eq(owner.bodyRandomState(MOB).orElseThrow(),expected.snapshot());
        int wanted=switch(mode){case 0->80;case 8,11->160;case 14->90;default->0;};
        var f=store.read(COL).entities().getFirst().children();
        eq(f.get("Fire"),new ShortTag((short)wanted));
        int eyeY=baby?64:65;eq(world.lightReads.getFirst(),new BlockPos(4,eyeY,8));
        if(rule&&brightness>.5F)eq(world.lightReads.contains(new BlockPos(active?5:4,eyeY,8)),true);
        if(mode==5)eq(world.rainReads,List.of(new BlockPos(4,64,8),new BlockPos(4,65,8)));
        if(mode==3||mode==12||mode==1||mode==2)eq(world.rainReads,List.of());
        if(active)eq(owner.mobViews().getFirst().position().x(),5.5);
    }
    private static void environment(Path jar)throws Exception{
        var e=EnvironmentOracle.open(jar);int n=0;
        for(String type:List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end")){
            var input=ByteBuffer.allocate(16*20);for(long tick:new long[]{0,6000,12000,18000,23999})
                for(float rain:new float[]{0,1})for(float thunder:new float[]{0,1})input.putLong(tick).putFloat(rain).putFloat(thunder);
            byte[] expected=e.run(Map.of("type",type,"weather",true,"read",List.of("minecraft:gameplay/monsters_burn")),List.of(input.array()));
            input.flip();int i=0;while(input.hasRemaining()){
                boolean got=e.monstersBurn(type,input.getLong(),input.getFloat(),input.getFloat());
                eq(got,expected[i++]!=0);n++;
            }
            System.out.println(type+" monsters_burn bytes "+HexFormat.of().formatHex(expected));
        }
        eq(n,60);
    }
    private static void powder()throws Exception{
        int powder=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:powder_snow"));
        try(var level=ResidentWaterFallTest.level(powder);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);
            eq(physics.residentPowderEndpoint(new Aabb(8.1,64.2,8.1,8.8,65.2,8.8),0),true);
            eq(physics.residentPowderEndpoint(new Aabb(8.1,64.94,8.1,8.8,66.3,8.8),3),false);
            eq(physics.residentPowderEndpoint(new Aabb(8.1,64.94,8.1,8.8,66.3,8.8),0),true);
            eq(physics.residentPowderEndpoint(new Aabb(9,64.2,8.1,9.8,65.2,8.8),0),false);
        }
    }
    private static void legacyWitness(Path dir)throws Exception{
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(row(.5,false,false,false,0)),0,()->{});
        var owner=new LiveItemEntities(new World(),store,new StockEntityIds(),UUID::randomUUID);
        owner.bindBodySeeds(new RegionCounters.Seeds(seed(false),0),()->0L);owner.sunlight(at->1);owner.activate(COL);
        owner.tick(List.of(COL),1,2);owner.flush(1,()->{});eq(store.read(COL).entities().getFirst().children().get("Fire"),new ShortTag((short)80));
    }
    public static void main(String[] args)throws Exception{
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(jar==null)jar=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(jar==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_JIGSAW_BUNDLE or CALCITE_TEST_SERVER_JAR");return;}
        var root=Files.createTempDirectory("resident-zombie-sunburn");
        try{
            legacyWitness(root.resolve("legacy"));
            if(args.length==0){var settings=StockSpawnSettings.load(Path.of(jar));environment(Path.of(jar));powder();
                for(int i=0;i<15;i++)scene(root.resolve("case"+i),settings,i);}
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("native undead burn gate, post-travel f32 draws and burning duration through actual resident owner; 15 Anvil cases");
    }
}
