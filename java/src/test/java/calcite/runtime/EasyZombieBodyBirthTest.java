package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class EasyZombieBodyBirthTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(4.5,64,8.5);
    private static final String HASH="43b13c3909fa5b35402180674ebd437811ded543b153d900c448fc301e91e2a4";
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final class Air implements LiveItemEntities.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 60;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(64);}
        public Optional<String> biome(BlockPos p){return Optional.of("minecraft:plains");}
        public boolean spawnOriginOpen(BlockPos p){return true;}
        public boolean spawnPosition(String name,BlockPos p){return name.equals("minecraft:zombie");}
        public boolean canStand(BlockPos p,double w,double h){return true;}
        public int light(BlockPos p,boolean sky){return 0;}
    }
    private static double base(CompoundTag attr,String name){
        eq(attr.children().get("id"),new StringTag("minecraft:"+name));
        return ((DoubleTag)attr.children().get("base")).value();
    }
    private static double[] attributes(CompoundTag saved){
        var attrs=((ListTag)saved.children().get("attributes")).elements();
        eq(attrs.size(),3);base((CompoundTag)attrs.get(0),"follow_range");
        var reinf=(CompoundTag)attrs.get(1);eq(reinf.children().keySet(),Set.of("id","base"));
        double chance=base(reinf,"spawn_reinforcements");
        var resist=(CompoundTag)attrs.get(2);eq(base(resist,"knockback_resistance"),0.0);
        var mods=((ListTag)resist.children().get("modifiers")).elements();eq(mods.size(),1);
        var m=((CompoundTag)mods.getFirst()).children();
        eq(m.get("operation"),new StringTag("add_value"));eq(m.get("id"),new StringTag("minecraft:random_spawn_bonus"));
        double resistance=((DoubleTag)m.get("amount")).value();
        eq(ResidentCombatAttributes.read(saved,"minecraft:zombie",20).beforeGear().resistance(),resistance);
        eq(saved.children().get("CanBreakDoors"),new ByteTag((byte)0));
        eq(saved.children().get("Health"),new FloatTag(20));
        return new double[]{chance,resistance};
    }
    private static long seed(int i){return (i-256L)*938119L+1295L;}
    private static long bits(double n){return Double.doubleToRawLongBits(n);}
    private static void physical(Path dir,CompoundTag saved,UUID uuid,long seed)throws Exception{
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COLUMN,List.of(saved),0,()->{});
        var persisted=new ItemEntityAnvil(dir).read(COLUMN).entities().getFirst();eq(persisted,saved);
        var fresh=new LiveResidentMobs(new Air(),()->97,()->{throw new AssertionError("fallback uuid");},new HashSet<>());
        fresh.bindBodySeeds(id->seed);
        eq(fresh.load(persisted,COLUMN),true);
        eq(fresh.bodyRandomState(uuid).orElseThrow(),ResidentBodyRandom.fromSeed("minecraft:zombie",seed).state());
        eq(fresh.save(COLUMN).getFirst().children().get("attributes"),saved.children().get("attributes"));
    }
    private static void natural()throws Exception{
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(jar==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(jar));var world=new Air();var ticking=new HashSet<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)ticking.add(new ChunkPos(x,z));
        var dirty=new HashSet<ChunkPos>();var ids=new java.util.concurrent.atomic.AtomicInteger();
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->{throw new AssertionError("fallback uuid");},dirty);
        mobs.bindBodySeeds(id->seed(id));
        var owner=new LiveNaturalSpawning(world,mobs,settings);
        for(int i=0;i<256&&dirty.isEmpty();i++)
            owner.attempt(COLUMN,"monster",List.of(new Vec3(70,64,0)),ticking,15,1,new Random(i),ignored->{},new int[1]);
        int count=0;for(var p:dirty)for(var row:mobs.save(p)){attributes(row);count++;}
        if(count==0)throw new AssertionError("no admitted natural zombie");
    }
    public static void main(String[] args)throws Exception{
        boolean trace=args.length==1&&args[0].equals("--witness");var text=new StringBuilder();
        var dir=Files.createTempDirectory("easy-zombie-body");try{
            for(int i=0;i<512;i++){
                long seed=seed(i);var mobs=new LiveResidentMobs(new Air(),()->1,()->{throw new AssertionError("fallback uuid");},new HashSet<>());
                mobs.bindBodySeeds(id->seed);var birth=mobs.constructor("minecraft:zombie");
                var lvl=new WorldgenRandom.Legacy(i+783L);var z=StockZombieSpawn.draw(null,false,lvl);
                if(z.rider()!=StockZombieSpawn.Rider.NONE)z=StockZombieSpawn.draw(false,false,lvl);
                var levelState=lvl.snapshot();
                eq(mobs.spawn(birth.finish(AT,47,null,z,null)),true);eq(lvl.snapshot(),levelState);
                var saved=mobs.save(COLUMN).getFirst();var pair=attributes(saved);var u=birth.uuid();
                eq(calcite.game.EntityUuids.read(saved.children().get("UUID")),u);
                var state=mobs.bodyRandomState(u).orElseThrow();eq(state.hasGaussian(),false);
                text.append(i+":"+u.getMostSignificantBits()+":"+u.getLeastSignificantBits()+":"+
                    Float.floatToRawIntBits(birth.birth().constructorYaw())+":"+birth.birth().state().seed()+":"+
                    bits(pair[0])+":"+bits(pair[1])+":"+state.seed()+"\n");
                if((i&127)==0)physical(dir.resolve("slot"+i),saved,u,~seed);
            }
            var plain=new LiveResidentMobs(new Air(),()->1,()->new UUID(1,2),new HashSet<>());
            var p=plain.constructor("minecraft:zombie");plain.spawn(p.finish(AT,47,null,StockZombieSpawn.draw(false,false,new Random(33)),null));
            eq(plain.bodyRandomState(p.uuid()).isEmpty(),true);
            eq(((ListTag)plain.save(COLUMN).getFirst().children().get("attributes")).elements().size(),1);
            var reserve=new LiveResidentMobs(new Air(),()->2,()->{throw new AssertionError();},new HashSet<>());
            reserve.bindBodySeeds(id->78);var generic=reserve.reserve("minecraft:zombie",AT,0,0);reserve.spawn(generic);
            eq(reserve.save(COLUMN).getFirst().children().containsKey("attributes"),false);
            eq(reserve.bodyRandomState(generic.uuid()).orElseThrow(),generic.birth().state());
            natural();
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.US_ASCII))),HASH);
        if(trace)System.out.print(text);else System.out.println("512 Easy zero-special body vectors, natural admission and four Anvil reloads exact: "+HASH);
    }
}
