package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.world.ChunkPos;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import calcite.wire.NbtCodec.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentSpawnRoomTest {
    private static final BlockPos POS=new BlockPos(1,70,1);
    private static final Vec3 AT=new Vec3(1.5,70,1.5);
    private static final class World implements LiveItemEntities.World{
        int sky,block,ground,fluidY=-1,fluidType;boolean solid,fortress=true;StringBuilder calls;
        void mark(char c){if(calls!=null)calls.append(c);}
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){throw new AssertionError("use the block's fluid");}
        public boolean drySpawnCell(int x,int y,int z){mark('f');return x!=1||z!=1||y!=fluidY||fluidType==0;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 69;}
        public boolean grassBelow(BlockPos p){return ground==1;}
        public boolean myceliumBelow(BlockPos p){return ground==2;}
        public int light(BlockPos p,boolean skylight){mark(skylight?'s':'b');return skylight?sky:block;}
        public Optional<String> biome(BlockPos p){return Optional.of(fortress?"minecraft:nether_wastes":"minecraft:plains");}
        public boolean spawnOriginOpen(BlockPos p){return true;}
        public boolean spawnPosition(String type,BlockPos p){mark('p');return true;}
        public boolean canSpawnBody(BlockPos p,double w,double h){mark('c');return !solid;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(70);}
        public Optional<List<String>> structureReferences(BlockPos p){return Optional.of(fortress?List.of("minecraft:fortress"):List.of());}
        public boolean netherBricksBelow(BlockPos p){return true;}
        public boolean structureContains(BlockPos p,String id,boolean piece,int pad){return true;}
    }
    private static final class Picks extends Random {
        final World world;boolean finalizing;Picks(World world){super(517);this.world=world;}
        public int nextInt(int bound){if(bound==32)world.mark('R');if(bound==8)world.mark('L');
            return bound==515?100:bound==16?8:bound==2?1:0;}
        public double nextDouble(){world.mark('d');finalizing=true;return super.nextDouble();}
        public float nextFloat(){world.mark('r');if(finalizing){finalizing=false;return .01F;}return .75F;}
    }
    private static void add(MessageDigest digest,int n,boolean allowed){
        digest.update((n+" "+allowed+"\n").getBytes(StandardCharsets.US_ASCII));
    }
    private static void blazeVectors()throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        for(int difficulty=1;difficulty<=3;difficulty++)for(int seed=0;seed<512;seed++){
            var r=new Random(seed*93811L+1295);
            for(int i=0;i<3;i++){
                var trait=calcite.world.StockMobSpawn.draw(r);
                var spawn=new LiveResidentMobs.NaturalMob(1,new UUID(0,1),"minecraft:blaze").finish(AT,0,null,null,trait);
                double base=48,range=base+base*trait.followBonus();
                var row=seed+" "+i+" "+Double.doubleToRawLongBits(base)+" "+Double.doubleToRawLongBits(range)+" "+
                        trait.leftHanded()+" "+spawn.ground()+" "+r.nextInt()+"\n";
                digest.update(row.getBytes(StandardCharsets.US_ASCII));
            }
        }
        if(!HexFormat.of().formatHex(digest.digest()).equals("5d0d44d431a632b4761cfcaf9c56765a58dd6480cb32aeb25381ee80c191a69c"))
            throw new AssertionError("4608 native blaze finalizations");
    }
    private static void savedBlaze(CompoundTag saved,World world,ChunkPos column)throws Exception{
        var fields=saved.children();
        var follow=(CompoundTag)((ListTag)fields.get("attributes")).elements().getFirst();
        var mod=(CompoundTag)((ListTag)follow.children().get("modifiers")).elements().getFirst();
        var seeded=new Random(517);double amount=.11485000000000001*(seeded.nextDouble()-seeded.nextDouble());
        if(!follow.children().get("base").equals(new DoubleTag(48))
                ||!follow.children().get("id").equals(new StringTag("minecraft:follow_range"))
                ||!mod.children().equals(Map.of("id",new StringTag("minecraft:random_spawn_bonus"),
                "amount",new DoubleTag(amount),"operation",new StringTag("add_multiplied_base")))
                ||!new ByteTag((byte)1).equals(fields.get("LeftHanded"))||!new ByteTag((byte)0).equals(fields.get("OnGround")))
            throw new AssertionError("fresh blaze traits");
        var snapshot=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(snapshot==null)StandaloneSkip.missing("stock registry snapshot");
        var dir=Files.createTempDirectory("resident-blaze-spawn");
        try{
            var store=new calcite.world.ItemEntityAnvil(dir);
            store.write(Map.of(column,store.read(column)),Map.of(column,List.of(saved)),1,()->{});
            var record=new calcite.world.ItemEntityAnvil(dir).read(column).entities().getFirst();
            var mobs=new LiveResidentMobs(world,()->1,UUID::randomUUID,new HashSet<>());
            if(!mobs.load(record,column)||!mobs.save(column).getFirst().children().get("attributes").equals(fields.get("attributes")))
                throw new AssertionError("permanent blaze modifier not retained");
            var view=mobs.views().getFirst();
            var registry=calcite.wire.PinnedVanillaRegistrySnapshot.load(Path.of(snapshot));
            var packets=new LiveResidentMobTracker(registry).refresh(List.of(view),List.of(),view.position(),c->true);
            var meta=calcite.wire.PlayEntityMetadata.read(packets.get(1));
            if(!meta.fields().contains(new calcite.wire.PlayEntityMetadata.Field(15,new calcite.wire.PlayEntityMetadata.Tiny((byte)2))))
                throw new AssertionError("left-handed blaze not in paired metadata");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }

    public static void main(String[] args)throws Exception{
        blazeVectors();
        var path=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(path==null)StandaloneSkip.missing("stock bundle");
        var settings=StockSpawnSettings.load(Path.of(path));var world=new World();
        var ids=new AtomicInteger();var mobs=new LiveResidentMobs(world,ids::incrementAndGet,UUID::randomUUID,new HashSet<>());
        var natural=new LiveNaturalSpawning(world,mobs,settings);
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        for(String name:List.of("cow","mooshroom","sheep","chicken","pig","zombie","blaze")){
            String key="minecraft:"+name;var type=LiveResidentMobs.type(key);
            for(String dim:List.of("overworld","overworld_caves","the_nether","the_end")){
                natural.spawnLight("minecraft:"+dim,()->false);
                for(int dark:new int[]{0,4,10,11}){
                    world.fluidType=0;
                    for(int sky=0;sky<16;sky++)for(int block:new int[]{0,8,11,12,13,14,15})for(int ground=0;ground<3;ground++){
                        world.sky=sky;world.block=block;world.ground=ground;
                        add(digest,n++,natural.spawnWalkTarget(key,POS,dark)&&world.spawnFluidFree(AT,type.width(),type.height()));
                    }
                    if(dark==0)for(int fluid=1;fluid<=3;fluid++)for(int y:new int[]{70,71,72})for(boolean clear:new boolean[]{false,true}){
                        world.fluidType=fluid;world.fluidY=y;
                        add(digest,n++,world.spawnFluidFree(AT,type.width(),type.height())&&clear);
                    }
                }
            }
        }
        String sum=HexFormat.of().formatHex(digest.digest());
        if(!sum.equals("0d26734805077170452e48b0b19479b1e323a38911b5b5a0fba385044f5a1727"))throw new AssertionError(n+" native spawn room rows: "+sum);

        String blaze="minecraft:blaze";
        natural.spawnLight("minecraft:the_nether",()->true);
        var here=new ChunkPos(0,0);var players=List.of(new Vec3(57,70,8));var ticking=Set.of(here);
        world.sky=15;world.block=0;world.fluidType=0;world.solid=true;world.calls=new StringBuilder();
        natural.attempt(here,"monster",players,ticking,0,2,new Picks(world),ignored->{},new int[1]);
        if(ids.get()!=0||!world.calls.toString().equals("rpcpcpcrpcpcpcrpcpcpc"))throw new AssertionError("solid block should reject before yaw: "+world.calls);
        world.solid=false;world.calls.setLength(0);
        int bright=natural.attempt(here,"monster",players,ticking,0,2,new Picks(world),ignored->{},new int[1]);
        if(bright!=0||ids.get()!=9||world.calls.indexOf("pcrsb")<0||world.calls.indexOf("f")>=0)
            throw new AssertionError("bright blaze should reject after yaw but before obstruction: "+world.calls);
        world.calls.setLength(0);
        int dark=natural.attempt(here,"monster",players,ticking,10,2,new Picks(world),ignored->{},new int[1]);
        if(dark!=1||ids.get()!=18||world.calls.indexOf("pcrsbf")<0||mobs.save(here).stream().noneMatch(
                m->m.children().get("id").equals(new calcite.wire.NbtCodec.StringTag(blaze))))
            throw new AssertionError("dark, unobstructed fortress should own one saved blaze: "+world.calls);
        savedBlaze(mobs.save(here).getFirst(),world,here);
        natural.spawnLight("minecraft:overworld",()->false);
        world.fortress=false;world.sky=world.block=0;world.solid=true;world.calls.setLength(0);
        natural.attempt(here,"monster",players,ticking,0,1,new Picks(world),ignored->{},new int[1]);
        if(!world.calls.toString().equals(("r"+"psRbLc".repeat(4)).repeat(3)))
            throw new AssertionError("blocked zombies must spend both normal light rolls before the box, not yaw: "+world.calls);
        System.out.println(n+" native spawn-room decisions; 4608 native blaze finalizations, constructor order and Anvil + pairing");
    }
}
