package calcite.runtime;

import calcite.game.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPInputStream;

/** CAL-3259 positive original-mob pack and its actual generated-MCA admission.
 * Each witness is from a native Calx scalar reproduction of the wholly open
 * stock plains geometry, not a claim about arbitrary terrain or all mobs.
 */
public final class StockGenerationFarmTest {
    private static final String HOME="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(3,-2);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int GRASS=REG.blockStates().decode(new StringTag("minecraft:grass_block"));
    // Native random.worldgen / AnyRandom, source pinned to bdaf2b5b, 3 independent own-world seeds,
    // native raw x/z f64, yaw f32, color, baby, follow modifier f64 and left-hand flag.
    private static final String NATIVE="""
2	4632937379169042432	13852790978814935040	1115956138	0	false	4588746383519332639	false
2	4632655904192331776	13852790978814935040	1129368119	0	false	13804081182089366189	false
2	4632655904192331776	13852509503838224384	1127030015	8	true	4580277353966553232	false
2	4632374429215621120	13852790978814935040	1100536355	0	true	4576342122674494952	false
9	4632796641680687104	13850257704024539136	1134713001	0	false	4587314765564292217	false
9	4632796641680687104	13849413279094407168	1119342295	0	false	13810064959330368702	false
9	4632796641680687104	13849694754071117824	1116724290	0	false	13804815383327895718	false
9	4632655904192331776	13850257704024539136	1102722500	0	false	13808817381780401223	false
10	4633922541587529728	13851946553884803072	1129982412	0	false	4581969797335501293	false
10	4633781804099174400	13850820653977960448	1099612336	0	false	13781045916907003648	false
10	4634063279075885056	13850820653977960448	1109840752	0	false	4586216883015042891	false
10	4634063279075885056	13851946553884803072	1134088500	8	false	13793723839164282466	false
""";
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static Map<ChunkPos,FreshStockDecoration.Column> columns(long seed){
        var props=ChunkProperties.vanilla26_4_1();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
        var quart=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++)quart.put(new ChunkPos(AT.x()+x,AT.z()+z),Collections.nCopies(24,plains));
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        int[] layers=new int[128];Arrays.fill(layers,1);layers[127]=GRASS;
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(AT.x()+x,AT.z()+z);
            var nearby=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                var p=new ChunkPos(at.x()+dx,at.z()+dz);nearby.put(p,quart.get(p));
            }
            var noise=TerrainHandoff.assembleFlat(at,new NoiseTerrain.Level(-64,384),layers,seed,nearby,props);
            columns.put(at,new FreshStockDecoration.Column(noise,new SavedChunkTicks.Queues(List.of(),List.of())));
        }
        return columns;
    }
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb box){return List.of();}
    }
    private static LiveItemEntities owner(ItemEntityAnvil disk,AtomicInteger ids){
        var items=new LiveItemEntities(new World(),disk,ids::incrementAndGet,UUID::randomUUID);
        items.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(777L,0),0));
        return items;
    }
    private static String nativeRow(long seed,StockGenerationFarm.Animal animal){
        var t=animal.traits();
        return seed+"\t"+Long.toUnsignedString(Double.doubleToRawLongBits(animal.position().x()))+"\t"
            +Long.toUnsignedString(Double.doubleToRawLongBits(animal.position().z()))+"\t"
            +Integer.toUnsignedString(Float.floatToRawIntBits(animal.yaw()))+"\t"+t.color()+"\t"+t.baby()+"\t"
            +Long.toUnsignedString(Double.doubleToRawLongBits(t.followBonus()))+"\t"+t.leftHanded();
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        var output=new ArrayList<String>();var first=new HashSet<UUID>();
        for(long seed:new long[]{2,9,10}){
            var decorated=columns(seed);
            var world=decorated.get(AT).terrain().column();
            var plan=StockGenerationFarm.plan(seed,settings,AT,world).orElseThrow();
            check(plan.size()==4,"positive pack");
            for(var a:plan){
                check(a.type().equals("minecraft:sheep")&&a.position().y()==64,"native grass geometry");
                output.add(nativeRow(seed,a));
            }
            // A sampled blocked position must withdraw the whole unowned plan.
            var firstAnimal=plan.getFirst().position();
            world.setBlock((int)Math.floor(firstAnimal.x())-48,64,(int)Math.floor(firstAnimal.z())+32,1);
            check(StockGenerationFarm.plan(seed,settings,AT,world).isEmpty(),"unsupported body was materialized");
            world.setBlock((int)Math.floor(firstAnimal.x())-48,64,(int)Math.floor(firstAnimal.z())+32,0);
            var generated=FreshStockLighting.finish(AT,decorated,true,TICKS,0);
            Path root=Files.createTempDirectory("calcite-stock-generation-farm");
            try{
                SavedWorldStartTest.setUp(root);
                Files.delete(root.resolve("dimensions/minecraft/overworld/region/r.0.-1.mca"));
                CompoundTag savedSettings;
                try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                    savedSettings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
                }
                List<CompoundTag> rows;
                try(var save=SavedWorldStart.open(root)){
                    var storage=save.openStockChunkStorage(HOME,savedSettings,TICKS,FreshStockLighting::project);
                    var disk=save.stockEntityStorage(HOME);var ids=new AtomicInteger();var items=owner(disk,ids);
                    rows=items.generateFarmRows(plan);
                    check(rows.size()==4&&ids.get()==4&&items.mobViews().isEmpty(),"regional constructor leaked live bodies before FULL");
                    var reservations=new RegionCounters.Seeds(777L,0);
                    for(int i=0;i<4;i++){
                        var row=rows.get(i);
                        UUID want=ResidentBodyRandom.uuid(new WorldgenRandom.Legacy(reservations.take(i+1,0)));
                        check(want.equals(calcite.game.EntityUuids.read(row.children().get("UUID"))),"constructor did not own exact UUID");
                        first.add(want);
                    }
                    var body=new FreshStockLighting.Generated(generated.full(),generated.document(),rows,generated.pois());
                    check(storage.publishForTicket(AT,body,new AtomicBoolean(true),won->check(won,"fresh terrain not written")).isPresent(),"FULL publish");
                    check(disk.read(AT).entities().equals(rows),"entity sidecar changed");
                    items.activate(AT);
                    check(items.mobViews().size()==4&&ids.get()==8,"FULL handoff not admitted through new constructors");
                    var before=disk.read(AT).digest();
                    check(storage.publishForTicket(AT,body,new AtomicBoolean(true),won->check(!won,"duplicate publish")).isPresent()
                            &&disk.read(AT).digest().equals(before),"second FULL duplicated generated mobs");
                }
                try(var save=SavedWorldStart.open(root)){
                    save.openStockChunkStorage(HOME,savedSettings,TICKS,FreshStockLighting::project);
                    var cold=save.stockEntityStorage(HOME);check(cold.read(AT).entities().equals(rows),"cold physical generated entities");
                    var ids=new AtomicInteger();var items=owner(cold,ids);items.activate(AT);
                    check(items.mobViews().size()==4,"cold FULL resident activation");
                }
            }finally{try(var all=Files.walk(root)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        }
        check(String.join("\n",output).equals(NATIVE.strip()),"native position/yaw/traits bit mismatch");
        check(first.size()==4,"constructor seed source changed with different generator seed");
        System.out.println("12 native sheep generation rows, 12 actual owner constructor reservations, physical FULL sidecars and cold resident activation, three geometry withdrawals");
    }
}
