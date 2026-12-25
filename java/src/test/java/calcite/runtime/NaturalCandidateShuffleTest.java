package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.*;
import calcite.test.StandaloneSkip;
import calcite.world.ChunkPos;
import calcite.world.WorldgenRandom;
import java.nio.file.Path;
import java.util.*;

/** The list from native spawning_chunks is shuffled before any attempt eligibility. */
public final class NaturalCandidateShuffleTest {
    // Already owner-filtered sendable+horizontal candidates, in deliberately
    // non-coordinate tracker order. Includes a non-entity-ticking holder,
    // partial and wholly outside-border holders, and two legal holders.
    private static final List<ChunkPos> ORDER=List.of(new ChunkPos(1,0),new ChunkPos(-1,0),new ChunkPos(-2,0),new ChunkPos(2,0),new ChunkPos(0,0));
    private static final Set<ChunkPos> ACTIVE=Set.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(-2,0),new ChunkPos(2,0));
    private static final Set<ChunkPos> LEGAL=Set.of(new ChunkPos(0,0),new ChunkPos(-2,0));
    private static final Vec3 PLAYER=new Vec3(64,-63,8);
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static final class Terrain implements LiveItemEntities.World{
        final boolean closed,forbidReads;final List<String> origins=new ArrayList<>();int factReads;boolean requireInhabited;ChunkPos lastInhabited;
        Terrain(boolean closed,boolean forbidReads){this.closed=closed;this.forbidReads=forbidReads;}
        public boolean available(ChunkPos p){if(forbidReads)throw new AssertionError("disabled shuffle touched a world column");return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError();}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){if(requireInhabited)eq(lastInhabited,new ChunkPos(x>>4,z>>4));origins.add(x+":"+z);return OptionalInt.of(-60);}
        public boolean spawnOriginOpen(BlockPos p){return !closed;}
        public boolean spawnPosition(String type,BlockPos p){factReads++;return false;}
        public Optional<String> biome(BlockPos p){factReads++;if(!closed)throw new AssertionError("partial neighbor must be rejected before selection");return Optional.of("minecraft:plains");}
    }
    private record Fixture(Terrain world,LiveNaturalSpawning spawner,List<String> globalReads){}
    private static Fixture fixture(StockSpawnSettings settings,boolean closed,boolean forbidReads,boolean followPlayer)throws Exception{
        var terrain=new Terrain(closed,forbidReads);var mobs=new LiveResidentMobs(terrain,()->{throw new AssertionError("unexpected constructor");},UUID::randomUUID,new HashSet<>());
        if(followPlayer){
            var zero=new Vec3(0,0,0);var profile=new Profile(Mode.SURVIVAL,new Abilities(false,false,.05f),Posture.ON_FOOT,Body.PLAYER);
            mobs.follow(new UUID(0,1),1,new Snapshot(new Physics(PLAYER,zero,false,false,false,false,null,false),new Angles(0,0),profile,PLAYER,PLAYER,zero,0,0,0,false,0,true,false));
        }
        var spawner=new LiveNaturalSpawning(terrain,mobs,settings);spawner.spawnArea(at->{if(forbidReads)throw new AssertionError("disabled shuffle tested border");return at.x()<=20;},null);
        return new Fixture(terrain,spawner,new ArrayList<>());
    }
    private static List<String> nativeOrigins(WorldgenRandom.Legacy r,List<ChunkPos> batch,Set<ChunkPos> allowed){
        var order=new ArrayList<>(batch);for(int i=order.size();i>1;i--)Collections.swap(order,i-1,r.nextInt(i));
        var out=new ArrayList<String>();for(var chunk:order)if(allowed.contains(chunk)){
            out.add((chunk.x()*16+r.nextInt(16))+":"+(chunk.z()*16+r.nextInt(16)));r.nextInt(5);
        }return out;
    }
    private static void tapes(StockSpawnSettings settings)throws Exception{
        for(int seed=0;seed<64;seed++){
            var actual=new WorldgenRandom.Legacy(seed);var reference=new WorldgenRandom.Legacy(seed);
            var f=fixture(settings,true,false,true);
            var expected=nativeOrigins(reference,ORDER,LEGAL);
            final var ordinary=f;
            f.spawner.tickCandidates(289,ORDER,ACTIVE,1,1,p->{},c->{ordinary.globalReads.add(c);return 0;},actual);
            eq(f.world.origins,expected);eq(actual.rawSeed(),reference.rawSeed());eq(f.world.factReads,0);eq(f.globalReads,List.of("monster"));
            // No category eligible: use the supplied actual tracker count,
            // not a new 289 based on this observed player. 70*28/289=6.
            actual=new WorldgenRandom.Legacy(seed);reference=new WorldgenRandom.Legacy(seed);f=fixture(settings,true,true,true);
            final var capped=f;expected=nativeOrigins(reference,ORDER,Set.of());
            f.spawner.tickCandidates(28,ORDER,ACTIVE,1,1,p->{},c->{capped.globalReads.add(c);return 6;},actual);
            eq(f.world.origins,expected);eq(actual.rawSeed(),reference.rawSeed());eq(f.globalReads,List.of("monster"));
            // spawn_mobs false still shuffles, but does not touch borders or terrain.
            actual=new WorldgenRandom.Legacy(seed);reference=new WorldgenRandom.Legacy(seed);f=fixture(settings,true,true,true);f.spawner.rules(()->false,()->false);
            expected=nativeOrigins(reference,ORDER,Set.of());
            f.spawner.tickCandidates(289,ORDER,ACTIVE,400,1,p->{},c->{throw new AssertionError("disabled category");},actual);
            eq(f.world.origins,expected);eq(actual.rawSeed(),reference.rawSeed());
            // No eligible entity-ticking holder, yet the owner batch shuffles.
            actual=new WorldgenRandom.Legacy(seed);reference=new WorldgenRandom.Legacy(seed);f=fixture(settings,true,false,true);expected=nativeOrigins(reference,ORDER,Set.of());
            f.spawner.tickCandidates(289,ORDER,Set.of(),1,1,p->{},c->0,actual);eq(f.world.origins,expected);eq(actual.rawSeed(),reference.rawSeed());
            // A supplied owner list is not rebuilt from the narrower live-mob
            // player roster (e.g. a non-spectating dead player). No local
            // admissible player here, but the earlier shuffle remains.
            actual=new WorldgenRandom.Legacy(seed);reference=new WorldgenRandom.Legacy(seed);f=fixture(settings,true,false,false);expected=nativeOrigins(reference,ORDER,Set.of());
            f.spawner.tickCandidates(289,ORDER,ACTIVE,1,1,p->{},c->0,actual);eq(f.world.origins,expected);eq(actual.rawSeed(),reference.rawSeed());
        }
        System.out.println("320 source-derived candidate tapes: all ordered sendables shuffled, only ticking/whole-border/local eligible attempts; disabled/cap/no-player retain draws");
    }
    private static void boundary(StockSpawnSettings settings)throws Exception{
        var f=fixture(settings,true,true,true);var r=new WorldgenRandom.Legacy(3203);long before=r.rawSeed();
        f.spawner.tickCandidates(0,List.of(),Set.of(),1,1,p->{},c->0,r);eq(r.rawSeed(),before);
        f.spawner.spawnLight("minecraft:overworld",()->true);
        try{f.spawner.tickCandidates(289,ORDER,ACTIVE,1,1,p->{},c->0,r);throw new AssertionError("unowned thunder accepted");}
        catch(IllegalStateException expected){eq(r.rawSeed(),before);}
    }
    /** Native pack crosses from x=15 to x=16. That block is inside, but
     * its chunk's far corner x=31 is outside: reject before any species draw. */
    private static final class Tape extends Random {
        final int[][] ints={{16,15},{16,8},{5,1},{6,1},{6,0},{6,0},{6,0}};final float[] floats={.25F,0,0};int i,j;
        @Override public int nextInt(int bound){if(i>=ints.length)throw new AssertionError("unexpected int draw "+bound);eq(bound,ints[i][0]);return ints[i++][1];}
        @Override public float nextFloat(){if(j>=floats.length)throw new AssertionError("unexpected float draw");return floats[j++];}
    }
    private static void crossedBorder(StockSpawnSettings settings)throws Exception{
        var f=fixture(settings,false,false,true);var rng=new Tape();
        int made=f.spawner.attempt(new ChunkPos(0,0),"monster",List.of(PLAYER),Set.of(new ChunkPos(0,0),new ChunkPos(1,0)),0,1,rng,p->{},new int[1]);
        eq(made,0);eq(rng.i,rng.ints.length);eq(rng.j,rng.floats.length);eq(f.world.factReads,0);
        System.out.println("crossed partial-border neighbor rejected before biome/spawner RNG");
    }
    private static void inhabitBeforeAttempt(StockSpawnSettings settings)throws Exception{
        var f=fixture(settings,true,false,true);f.world.requireInhabited=true;
        var touched=new ArrayList<ChunkPos>();var level=new WorldgenRandom.Legacy(1103);long before=level.rawSeed();
        f.spawner.tickOwnedCandidates(289,ORDER,ACTIVE,ACTIVE,1,1,p->{},c->0,level,at->{
            touched.add(at);f.world.lastInhabited=at;
        });
        eq(new HashSet<>(touched),new HashSet<>(ORDER));eq(touched.size(),ORDER.size());
        eq(f.world.origins.size(),LEGAL.size());eq(level.rawSeed(),before);
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null){StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(Path.of(bundle));if(args.length==1&&args[0].equals("edge")){crossedBorder(settings);return;}
        tapes(settings);boundary(settings);crossedBorder(settings);inhabitBeforeAttempt(settings);
    }
}
