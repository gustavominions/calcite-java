package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveSpawnPlayerGridTest {
    private static final String EXPECTED="f7643b9070b7c42843d18348b647be04c91fbc209c770f89934f9bee6ae3d57a";
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null){StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(Path.of(bundle));
        var sha=MessageDigest.getInstance("SHA-256");
        int total=0,attempts=0;
        for(int scenario=0;scenario<3;scenario++){
            var world=new Terrain();var ids=new AtomicInteger();var dirty=new HashSet<ChunkPos>();
            var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(91,ids.get()+1),dirty);
            var picker=new LiveNaturalSpawning(world,mobs,settings);
            var players=new ArrayList<Vec3>();
            players.add(new Vec3(70,64,0));players.add(new Vec3(-90,64,0));
            if(scenario==1)players.add(new Vec3(.5,64,.5));
            if(scenario==2)players.add(new Vec3(5.5,150,6.5));
            for(int i=0;i<80;i++)players.add(new Vec3(1000+i*512,64,-2048+i*32));
            var ticking=new HashSet<ChunkPos>();
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)ticking.add(new ChunkPos(x,z));
            var local=new int[players.size()];
            final int section=scenario;
            picker.gate(spawn->{
                sha.update((section+":"+spawn.type()+":"+spawn.entity()+":"+spawn.position()+":"+spawn.yaw()+":"+spawn.baby()+"\n").getBytes(StandardCharsets.UTF_8));
                return true;
            });
            for(int seed=0;seed<64;seed++){
                var random=new Random(seed*62119L+section*171);
                int made=picker.attempt(new ChunkPos(0,0),"creature",players,ticking,0,1,random,ignored->{},local);
                total+=made;attempts++;
                sha.update((made+":"+random.nextInt()+"\n").getBytes(StandardCharsets.US_ASCII));
            }
            sha.update(Arrays.toString(local).getBytes(StandardCharsets.US_ASCII));
            for(var pos:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList()){
                for(var row:mobs.save(pos))sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
            }
        }
        String hash=HexFormat.of().formatHex(sha.digest());
        if(total==0||!hash.equals(EXPECTED))throw new AssertionError("spawn/save/RNG "+hash);
        actualTick(settings);
        System.out.println("live natural spawn: "+attempts+" seeded attempts, "+total+" actual mobs, canonical save bytes, local cap and next RNG sha "+hash);
    }
    private static void actualTick(StockSpawnSettings settings)throws Exception{
        var requested=new ArrayList<ChunkPos>();
        var world=new Terrain(){
            @Override public OptionalInt surface(int x,int z){
                requested.add(new ChunkPos(x>>4,z>>4));return OptionalInt.empty();
            }
        };
        var ids=new AtomicInteger();
        var mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(13,ids.get()+1),new HashSet<>());
        var picker=new LiveNaturalSpawning(world,mobs,settings);
        var ticking=new LinkedHashSet<ChunkPos>();var expected=new HashSet<ChunkPos>();
        for(int i=0;i<12;i++){
            int cx=i*32;var p=new Vec3(cx*16+8,64,8);
            var zero=new Vec3(0,0,0);
            var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,
                    AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER);
            var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
            var snap=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),profile,p,p,
                    zero,0,0,0,false,0,true,false);
            mobs.follow(new UUID(17,i),200+i,snap);
            var c=new ChunkPos(cx,0);var inside=new ChunkPos(cx+7,0);var diagonal=new ChunkPos(cx+8,8);
            ticking.add(c);ticking.add(inside);ticking.add(diagonal);
            if(i>0){expected.add(c);expected.add(inside);}
        }
        // One player is at the local monster cap. This excludes both of their
        // candidate chunks but leaves every other eligible player unaffected.
        for(int i=0;i<70;i++)if(!mobs.spawn(mobs.reserve("minecraft:zombie",new Vec3(8,64,8),0,0)))
            throw new AssertionError("no population fixture");
        picker.tick(ticking,1,2,ignored->{},category->0);
        if(requested.size()!=expected.size()||!new HashSet<>(requested).equals(expected))
            throw new AssertionError("tick local cap / tracked area mismatch "+requested);
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var sorted=new TreeMap<String,Tag>();c.children().forEach((k,v)->sorted.put(k,canonical(v)));
            return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(LiveSpawnPlayerGridTest::canonical).toList());
        return tag;
    }
    private static class Terrain implements LiveItemEntities.World {
        public boolean available(ChunkPos at){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return 60;}
        public OptionalInt surface(int x,int z){return OptionalInt.of(64);}
        public Optional<String> biome(BlockPos at){return Optional.of("minecraft:savanna");}
        public boolean spawnOriginOpen(BlockPos at){return true;}
        public boolean spawnPosition(String type,BlockPos at){return true;}
        public boolean canStand(BlockPos at,double width,double height){return true;}
        public boolean grassBelow(BlockPos at){return true;}
    }
}
