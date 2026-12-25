package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual resident spawn attempt: source FAR is selected-type behavior, not an origin gate. */
public final class NaturalFarSpawnTest {
    private static final ChunkPos ORIGIN=new ChunkPos(0,0);
    private static final Set<ChunkPos> TICKING=new TreeSet<>(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z));
    static{for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)TICKING.add(new ChunkPos(x,z));}
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static final class Terrain implements LiveItemEntities.World{
        final String biome;final boolean fortress;final LiveItemPhysics physical;final int light;
        int biomes,positions,constructChecks;
        Terrain(String biome,boolean fortress,int light,LiveItemPhysics physical){this.biome=biome;this.fortress=fortress;this.light=light;this.physical=physical;}
        public boolean available(ChunkPos p){return TICKING.contains(p)&&(physical==null||physical.available(p));}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("spawns must not tick yet");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public OptionalInt surface(int x,int z){return physical==null?OptionalInt.of(-63):physical.surface(x,z);}
        public boolean spawnOriginOpen(BlockPos at){return physical==null||physical.spawnOriginOpen(at);}
        public boolean spawnPosition(String type,BlockPos at){positions++;return physical==null||physical.spawnPosition(type,at);}
        public boolean canSpawnBody(BlockPos at,double w,double h){constructChecks++;return physical==null||physical.canSpawnBody(at,w,h);}
        public boolean spawnFluidFree(Vec3 at,double w,double h){return physical==null||physical.spawnFluidFree(at,w,h);}
        public boolean grassBelow(BlockPos at){return physical==null||physical.grassBelow(at);}
        public boolean myceliumBelow(BlockPos at){return physical==null||physical.myceliumBelow(at);}
        public int light(BlockPos at,boolean sky){return light;}
        public Optional<String> biome(BlockPos at){biomes++;return Optional.of(biome);}
        public Optional<List<String>> structureReferences(BlockPos at){return Optional.of(fortress?List.of("minecraft:fortress"):List.of());}
        public boolean netherBricksBelow(BlockPos at){return fortress;}
        public boolean structureContains(BlockPos at,String name,boolean piece){return fortress&&name.equals("minecraft:fortress");}
    }
    private record Receipt(int made,int ids,int local,long raw,String nbt,List<String> species,List<LiveItemEntities.NaturalSpawn> anatomy,int biomes,int positions,int constructs){}
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var map=new TreeMap<String,Tag>();c.children().forEach((k,v)->map.put(k,canonical(v)));return new CompoundTag(map);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(NaturalFarSpawnTest::canonical).toList());
        return tag;
    }
    private static Receipt run(StockSpawnSettings settings,String biome,String category,boolean fortress,double playerY,long seed,LiveItemPhysics physics)throws Exception{
        var terrain=new Terrain(biome,fortress,category.equals("creature")?15:0,physics);var ids=new AtomicInteger();var dirty=new HashSet<ChunkPos>();
        var mobs=new LiveResidentMobs(terrain,ids::incrementAndGet,()->new UUID(3203,ids.get()+1),dirty);mobs.bindBodySeeds(i->123456L+i);
        var colors=new Random(149);mobs.sheepColors(StockSheepColors.stock(),colors::nextBoolean);
        var owner=new LiveNaturalSpawning(terrain,mobs,settings);var admitted=new ArrayList<LiveItemEntities.NaturalSpawn>();
        owner.gate(row->{admitted.add(row);return true;});var random=new WorldgenRandom.Legacy(seed);int[] local={0};
        var players=List.of(new Vec3(64,playerY,8));
        int made=owner.attempt(ORIGIN,category,players,TICKING,0,1,random,p->{},local);
        var digest=MessageDigest.getInstance("SHA-256");var names=new ArrayList<String>();
        for(var p:dirty.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList())for(var row:mobs.save(p)){
            digest.update(NbtCodec.writeNamed(new Named("",canonical(row))));names.add(((StringTag)row.children().get("id")).value());
        }
        eq(names.size(),made);eq(local[0],made);
        return new Receipt(made,ids.get(),local[0],random.rawSeed(),HexFormat.of().formatHex(digest.digest()),List.copyOf(names),List.copyOf(admitted),terrain.biomes,terrain.positions,terrain.constructChecks);
    }
    private static void farm(StockSpawnSettings settings)throws Exception{
        var all=new HashSet<String>();int pairs=0,made=0;
        for(String biome:List.of("minecraft:plains","minecraft:mushroom_fields"))for(int seed=0;seed<128;seed++){
            var near=run(settings,biome,"creature",false,-63,seed,null);
            var far=run(settings,biome,"creature",false,256,seed,null);
            // Same horizontal chunk, physically admissible resident types, but
            // every far 3-D distance exceeds 128: native FAR admits those same packs.
            eq(far,near);made+=near.made();pairs++;all.addAll(near.species());
        }
        eq(all,Set.of("minecraft:cow","minecraft:pig","minecraft:sheep","minecraft:chicken","minecraft:mooshroom"));
        System.out.println(pairs+" actual farm attempt pairs, "+made+" byte-identical saved near/far residents (all five stock FAR species)");
    }
    /** Source-derived far rejection tape: origin draws, each pack's float/steps,
     * then weighted species and count exactly once, no body or light after FAR=0. */
    private record Rejected(long raw,int packs){}
    private static Rejected oracleFar(long seed,List<StockSpawnSettings.Entry> entries,String wanted){
        var r=new WorldgenRandom.Legacy(seed);r.nextInt(16);r.nextInt(16);if(r.nextInt(2)==0)return null;
        int packs=0;
        for(int pack=0;pack<3;pack++){
            int steps=(int)Math.ceil(r.nextFloat()*4);boolean selected=false;
            for(int step=0;step<steps;step++){
                for(int k=0;k<4;k++)r.nextInt(6);
                if(!selected){
                    int total=entries.stream().mapToInt(StockSpawnSettings.Entry::weight).sum();int roll=r.nextInt(total);
                    StockSpawnSettings.Entry pick=null;for(var entry:entries)if((roll-=entry.weight())<0){pick=entry;break;}
                    if(pick==null||!pick.type().equals(wanted))return null;
                    steps=pick.uniform()?pick.min()+r.nextInt(pick.max()-pick.min()+1):pick.min();
                    selected=true;packs++;
                }
            }
        }
        return packs==3?new Rejected(r.rawSeed(),packs):null;
    }
    private static void monsters(StockSpawnSettings settings,boolean fortress,String wanted)throws Exception{
        var entries=fortress?StockSpawnSettings.FORTRESS_ENEMIES:settings.entries("minecraft:plains","monster");int witnessed=0;
        for(int seed=0;seed<100000&&witnessed<16;seed++){
            var expected=oracleFar(seed,entries,wanted);if(expected==null)continue;
            var actual=run(settings,"minecraft:plains","monster",fortress,256,seed,null);
            eq(actual.raw(),expected.raw());eq(actual.biomes(),expected.packs());eq(actual.made(),0);eq(actual.ids(),0);eq(actual.positions(),0);eq(actual.constructs(),0);witnessed++;
        }
        eq(witnessed,16);System.out.println(witnessed+" "+wanted+" source-derived rejected-after-selection RNG tapes, no position/constructor draws");
    }
    private static void bands(){
        var at=new Vec3(0,0,0);var distant=new ArrayList<Vec3>();for(int i=0;i<9;i++)distant.add(new Vec3(1000+i,0,1000));
        for(var more:List.of(List.<Vec3>of(),distant))for(double y:new double[]{24,Math.nextUp(24.0),128,Math.nextUp(128.0),300}){
            var players=new ArrayList<>(more);players.add(new Vec3(0,y,0));var index=new SpawnPlayerIndex(players);
            var want=y==24?SpawnPlayerIndex.SpawnBand.BLOCKED:y<=128?SpawnPlayerIndex.SpawnBand.WITHIN:SpawnPlayerIndex.SpawnBand.FAR;
            eq(index.spawnBand(at),want);eq(index.canSpawn(at),want==SpawnPlayerIndex.SpawnBand.WITHIN);
        }
        eq(new SpawnPlayerIndex(List.of()).spawnBand(at),SpawnPlayerIndex.SpawnBand.BLOCKED);
        eq(new SpawnPlayerIndex(distant).spawnBand(at),SpawnPlayerIndex.SpawnBand.FAR);
        distant.add(new Vec3(0,2,0));eq(new SpawnPlayerIndex(distant).spawnBand(at),SpawnPlayerIndex.SpawnBand.BLOCKED);
    }
    private static void physical(StockSpawnSettings settings)throws Exception{
        try(var level=TicketedStockReadinessTest.level()){
            var restored=new ArrayList<TicketSavedData.Restored>();for(var p:TICKING)restored.add(new TicketSavedData.Restored(p,new Ticket(Type.PREGEN,33)));
            level.restoreTickets(restored);for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.settleBetweenTicks();
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(var p:TICKING){var w=level.editable(p).orElseThrow().world();for(int x=0;x<16;x++)for(int z=0;z<16;z++)w.setBlock(x,-64,z,grass);}
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);int actual=0;
            for(int seed=0;seed<64&&actual<12;seed++){
                var near=run(settings,"minecraft:plains","creature",false,-63,seed,physics);
                var far=run(settings,"minecraft:plains","creature",false,256,seed,physics);
                eq(far,near);actual+=near.made();
            }
            check(actual>=12,"no actual held stock terrain spawns: "+actual);
            System.out.println(actual+" additional physical grass/full-column owner admissions exactly identical, near and far");
        }
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(bundle==null){StandaloneSkip.missing("stock server bundle");return;}
        var settings=StockSpawnSettings.load(Path.of(bundle));farm(settings);monsters(settings,false,"minecraft:zombie");monsters(settings,true,"minecraft:blaze");bands();physical(settings);
    }
}
