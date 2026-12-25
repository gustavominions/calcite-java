package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native global-category snapshot then per-chunk category order, with one caller RNG. */
public final class NaturalChunkCategoryOrderTest {
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static final class Terrain implements LiveItemEntities.World{
        final boolean closed,fortress;final List<String> origins=new ArrayList<>();
        Terrain(boolean closed,boolean fortress){this.closed=closed;this.fortress=fortress;}
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("no entity tick during spawn");}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){origins.add(x+":"+z);return OptionalInt.of(-60);}
        public boolean spawnOriginOpen(BlockPos p){return !closed;}
        public boolean spawnPosition(String type,BlockPos at){return true;}
        public boolean canStand(BlockPos at,double width,double height){return true;}
        public boolean grassBelow(BlockPos at){return true;}
        public boolean myceliumBelow(BlockPos at){return true;}
        public Optional<String> biome(BlockPos p){return Optional.of("minecraft:mushroom_fields");}
        public int light(BlockPos p,boolean sky){return sky?15:0;}
        public Optional<List<String>> structureReferences(BlockPos p){return Optional.of(fortress?List.of("minecraft:fortress"):List.of());}
        public boolean netherBricksBelow(BlockPos p){return fortress;}
        public boolean structureContains(BlockPos p,String name,boolean piece){return fortress&&name.equals("minecraft:fortress");}
    }
    private static final class Fixture {
        final Terrain world;final LiveResidentMobs mobs;final LiveNaturalSpawning picker;final List<Vec3> players;final AtomicInteger ids=new AtomicInteger();
        final Set<ChunkPos> dirty=new HashSet<>();final ArrayList<LiveItemEntities.NaturalSpawn> events=new ArrayList<>();final ArrayList<String> globalReads=new ArrayList<>();
        Fixture(StockSpawnSettings settings,List<Vec3> players,boolean closed,boolean fortress,boolean creaturesOnly,boolean populated)throws Exception{
            this.players=players;world=new Terrain(closed,fortress);mobs=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(3051,ids.get()+1),dirty);
            mobs.bindBodySeeds(i->100000L+i);var colors=new Random(149);mobs.sheepColors(StockSheepColors.stock(),colors::nextBoolean);
            for(int i=0;i<players.size();i++){
                var at=players.get(i);var zero=new Vec3(0,0,0);var profile=new Profile(Mode.SURVIVAL,new Abilities(false,false,.05f),Posture.ON_FOOT,Body.PLAYER);
                var snap=new Snapshot(new Physics(at,zero,false,false,false,false,null,false),new Angles(0,0),profile,at,at,zero,0,0,0,false,0,true,false);
                mobs.follow(new UUID(0,500+i),500+i,snap);
            }
            eq(mobs.playerPositions(),players);
            if(populated){
                for(int i=0;i<13;i++){
                    var at=new Vec3(i<7?-28+i:160+i,-63,96);
                    var made=mobs.reserve("minecraft:cow",at,0,0);check(mobs.spawn(made),"initial population");
                }
            }
            picker=new LiveNaturalSpawning(world,mobs,settings);picker.skyDarkening(()->15);picker.rules(()->true,()->!creaturesOnly);
            picker.gate(e->{events.add(e);return true;});
        }
        long untouched(String category){globalReads.add(category);return 0;}
        Receipt receipt(long raw,StockSpawnSettings settings)throws Exception{
            var sha=MessageDigest.getInstance("SHA-256");
            for(var p:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())for(var row:mobs.save(p))sha.update(NbtCodec.writeNamed(new Named("",canonical(row))));
            return new Receipt(raw,ids.get(),List.copyOf(world.origins),List.copyOf(events),List.copyOf(globalReads),HexFormat.of().formatHex(sha.digest()),mobs.population("creature",settings).size());
        }
    }
    private record Receipt(long raw,int ids,List<String> origins,List<LiveItemEntities.NaturalSpawn> events,List<String> globalReads,String nbt,int creatures){}
    private static Tag canonical(Tag tag){if(tag instanceof CompoundTag c){var m=new TreeMap<String,Tag>();c.children().forEach((k,v)->m.put(k,canonical(v)));return new CompoundTag(m);}if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(NaturalChunkCategoryOrderTest::canonical).toList());return tag;}
    private static Set<ChunkPos> chunks(ChunkPos... rows){return new LinkedHashSet<>(List.of(rows));}
    private static void closedOrigins(StockSpawnSettings settings)throws Exception{
        var active=chunks(new ChunkPos(-2,0),new ChunkPos(-1,0),new ChunkPos(0,0));var players=List.of(new Vec3(64,-63,8));
        for(long seed=0;seed<64;seed++){
            var f=new Fixture(settings,players,true,false,false,false);var random=new WorldgenRandom.Legacy(seed);var reference=new WorldgenRandom.Legacy(seed);
            var order=new ArrayList<>(active);for(int i=order.size();i>1;i--)Collections.swap(order,i-1,reference.nextInt(i));
            var expected=new ArrayList<String>();for(var p:order)for(int c=0;c<2;c++){
                expected.add((p.x()*16+reference.nextInt(16))+":"+(p.z()*16+reference.nextInt(16)));reference.nextInt(5);
            }
            f.picker.tick(active,400,1,ignored->{},f::untouched,random);
            eq(f.world.origins,expected);eq(random.rawSeed(),reference.rawSeed());eq(f.globalReads,List.of("monster","creature"));eq(f.ids.get(),0);
        }
        System.out.println("64 source-derived closed-origin tapes: chunk-major category draws and final raw RNG");
    }
    /** Independent orchestration of the supported actual attempt kernel by the native
     * per-chunk loop: global categories retained once, local counts live throughout. */
    private static Receipt run(StockSpawnSettings settings,Set<ChunkPos> ticking,List<Vec3> players,boolean creaturesOnly,boolean populated,boolean manual,long seed)throws Exception{
        var f=new Fixture(settings,players,false,!creaturesOnly,creaturesOnly,populated);var random=new WorldgenRandom.Legacy(seed);
        if(manual){
            var index=new SpawnPlayerIndex(players);var tracked=index.tracked();
            record Category(String name,int cap,int[] local){}
            var allowed=new ArrayList<Category>();
            for(String c:creaturesOnly?List.of("creature"):List.of("monster","creature")){
                var pop=f.mobs.population(c,settings);int cap=c.equals("monster")?70:10;long current=pop.size()+f.untouched(c);
                if(current>=cap*tracked.size()/289)continue;
                int[] local=new int[players.size()];for(var mob:pop)index.charge(local,ChunkPos.containing(mob.x(),mob.z()));
                allowed.add(new Category(c,cap,local));
            }
            var order=new ArrayList<>(ticking);for(int i=order.size();i>1;i--)Collections.swap(order,i-1,random.nextInt(i));
            for(var chunk:order)for(var c:allowed)if(index.allowed(chunk,c.local(),c.cap()))f.picker.attempt(chunk,c.name(),players,ticking,15,1,random,ignored->{},c.local());
        }else f.picker.tick(ticking,400,1,ignored->{},f::untouched,random);
        return f.receipt(random.rawSeed(),settings);
    }
    private static void mixed(StockSpawnSettings settings)throws Exception{
        var active=chunks(new ChunkPos(-2,0),new ChunkPos(-1,0),new ChunkPos(0,0));var players=List.of(new Vec3(64,-63,8));var seen=new HashSet<String>();int total=0;
        for(int seed=0;seed<96;seed++){
            var expected=run(settings,active,players,false,false,true,seed);
            var actual=run(settings,active,players,false,false,false,seed);
            eq(actual,expected);for(var row:actual.events()){seen.add(row.type());total++;}
        }
        check(seen.contains("minecraft:blaze")&&seen.contains("minecraft:mooshroom"),"both categories must actually spawn: "+seen);
        System.out.println("96 mixed-category owner tapes, "+total+" actual admissions with identical IDs, saves and raw RNG");
    }
    private static void caps(StockSpawnSettings settings)throws Exception{
        var active=chunks(new ChunkPos(-5,0),new ChunkPos(12,0));var players=List.of(new Vec3(0,-63,8),new Vec3(128,-63,8));
        eq(new SpawnPlayerIndex(players).tracked().size()*10/289,14);int count=0;
        for(int seed=0;seed<512&&count<16;seed++){
            var expected=run(settings,active,players,true,true,true,seed);
            // Native global initial 13 < 14, then both different local regions
            // admit something, though the first already crossed the initial cap.
            boolean left=expected.events().stream().anyMatch(e->e.position().x()<0),right=expected.events().stream().anyMatch(e->e.position().x()>128);
            if(!left||!right)continue;
            var actual=run(settings,active,players,true,true,false,seed);eq(actual,expected);
            check(actual.creatures()>14,"global-category snapshot not witnessed");count++;
        }
        eq(count,16);System.out.println("16 actual two-player initial-global-cap 13/14 witnesses: later eligible local chunk still spawns, exact state/RNG");
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null){StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(Path.of(bundle));
        if(args.length==1&&args[0].equals("caps")){caps(settings);return;}
        closedOrigins(settings);mixed(settings);caps(settings);
    }
}
