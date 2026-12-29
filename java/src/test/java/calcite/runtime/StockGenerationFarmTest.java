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
    private static Map<ChunkPos,FreshStockDecoration.Column> columns(long seed){return columns(seed,AT);}
    private static Map<ChunkPos,FreshStockDecoration.Column> columns(long seed,ChunkPos center){
        var props=ChunkProperties.vanilla26_4_1();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),props.plainsBiome());
        var quart=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++)quart.put(new ChunkPos(center.x()+x,center.z()+z),Collections.nCopies(24,plains));
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        int[] layers=new int[128];Arrays.fill(layers,1);layers[127]=GRASS;
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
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
    private static final String NATIVE_RETRIES="""
0|5|4631248529308778496,4642964925214359552,1128327364,0,false,4584384613215848922,false
0|5|4630685579355357184,4642964925214359552,1130350478,0,false,4577253665529176036,false
0|5|4630544841867001856,4643105662702714880,1133951741,8,false,4587870023544202139,false
0|5|4630826316843712512,4643140847074803712,1135008191,8,false,4589415420479620175,false
1|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
2|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
3|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
3|12|4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false
3|12|4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false
3|12|4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false
""";
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static String retryRow(int mode,long seed,StockGenerationFarm.Animal a){
        var t=a.traits();return mode+"|"+seed+"|"+Long.toUnsignedString(Double.doubleToRawLongBits(a.position().x()))+","+
                Long.toUnsignedString(Double.doubleToRawLongBits(a.position().z()))+","+Integer.toUnsignedString(Float.floatToRawIntBits(a.yaw()))+
                ","+t.color()+","+t.baby()+","+Long.toUnsignedString(Double.doubleToRawLongBits(t.followBonus()))+","+t.leftHanded();
    }
    private static CompoundTag normalSettings(long seed,CompoundTag prior){
        var fields=new LinkedHashMap<String,Tag>(prior.children());fields.put("seed",new LongTag(seed));fields.put("generate_structures",new ByteTag((byte)0));
        var dims=new LinkedHashMap<String,Tag>(((CompoundTag)fields.get("dimensions")).children());
        var biome=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(HOME)));
        var gen=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(HOME),"biome_source",biome));
        dims.put(HOME,new CompoundTag(Map.of("type",new StringTag(HOME),"generator",gen)));
        fields.put("dimensions",new CompoundTag(dims));return new CompoundTag(fields);
    }
    private static void provePhysical(long seed,ChunkPos at,Map<ChunkPos,FreshStockDecoration.Column> decorated,List<StockGenerationFarm.Animal> plan,Path assets)throws Exception{
        var body=FreshStockLighting.finish(at,decorated,true,TICKS,0);Path root=Files.createTempDirectory("stock-generation-farm-retry");
        try{
            SavedWorldStartTest.setUp(root);
            var settingsFile=root.resolve("data/minecraft/world_gen_settings.dat");CompoundTag saved;CompoundTag metadata;
            try(var in=new GZIPInputStream(Files.newInputStream(settingsFile))){
                metadata=(CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();saved=(CompoundTag)metadata.children().get("data");
            }
            var settings=normalSettings(seed,saved);
            var fields=new LinkedHashMap<String,Tag>(metadata.children());fields.put("data",settings);
            try(var out=new java.util.zip.GZIPOutputStream(Files.newOutputStream(settingsFile))){
                out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(fields))));
            }
            Files.deleteIfExists(root.resolve("dimensions/minecraft/overworld/region/r."+(at.x()>>5)+"."+(at.z()>>5)+".mca"));
            List<CompoundTag> rows;
            try(var save=SavedWorldStart.open(root)){
                var generation=save.stockGeneration(HOME,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
                check(generation.seed()==seed&&generation.stockInitialFarmGeneration(),"actual stock generator seed/owner differs");
                var storage=save.openStockChunkStorage(HOME,settings,TICKS,FreshStockLighting::project);var disk=save.stockEntityStorage(HOME);
                var ids=new AtomicInteger();var items=owner(disk,ids);rows=items.generateFarmRows(plan);
                check(rows.size()==plan.size()&&ids.get()==rows.size()&&items.mobViews().isEmpty(),"failed attempts reserved constructor IDs or leaked live bodies");
                var published=new FreshStockLighting.Generated(body.full(),body.document(),rows,body.pois());
                check(storage.publishForTicket(at,published,new AtomicBoolean(true),won->check(won,"fresh retry terrain not written")).isPresent(),"retry FULL publish");
                items.activate(at);check(items.mobViews().size()==rows.size(),"physical retry body admission");
                var digest=disk.read(at).digest();storage.publishForTicket(at,published,new AtomicBoolean(true),won->check(!won,"duplicate retry FULL"));
                check(disk.read(at).digest().equals(digest),"duplicate retry FULL altered entity sidecar");
            }
            try(var save=SavedWorldStart.open(root)){
                save.openStockChunkStorage(HOME,settings,TICKS,FreshStockLighting::project);
                var disk=save.stockEntityStorage(HOME);check(disk.read(at).entities().equals(rows),"cold retry physical entities");
                var items=owner(disk,new AtomicInteger());items.activate(at);check(items.mobViews().size()==plan.size(),"cold retry admission");
                check(save.commandSeed()==seed,"cold actual stock generator seed");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void retries(StockSpawnSettings settings,Path assets)throws Exception{
        var out=new ArrayList<String>();
        for(int mode=0;mode<4;mode++){
            long seed=mode==0?5:12;var at=mode==0?new ChunkPos(2,15):new ChunkPos(2,2);
            var decorated=columns(seed,at);var world=decorated.get(at).terrain().column();
            if(mode==0)world.setBlock(11,63,13,id("glass")); // positionOk false: wander without yaw
            if(mode==1)world.setBlock(12,63,4,id("stone")); // placement ok, spawn tag false: no wander
            if(mode==2)world.setBlock(11,64,4,id("stone")); // higher adjacent column clips the box: no wander
            if(mode==3)for(int z=0;z<16;z++)for(int x=0;x<16;x++)world.setBlock(x,64,z,id("short_grass"));
            var plan=StockGenerationFarm.plan(seed,settings,at,decorated).orElseThrow();
            check(plan.size()==(mode==1||mode==2?1:4),"native retry count "+mode);
            check(!StockSpawnSettings.zeroInitialFarmRoll(seed,at),"actual positive generation seed");
            for(var row:plan){check(row.type().equals("minecraft:sheep")&&row.position().y()==64,"native retry sheep");out.add(retryRow(mode,seed,row));}
            provePhysical(seed,at,decorated,plan,assets);
        }
        check(String.join("\n",out).equals(NATIVE_RETRIES.strip()),"native bounded retry rows differ: "+out);
        var edge=new ChunkPos(0,11);var edgeTerrain=columns(12,edge);
        check(StockGenerationFarm.plan(12,settings,edge,edgeTerrain).orElseThrow().size()==4,"actual edge chicken baseline");
        // Its first bbox is wholly inside the chunk, but its collision
        // cursor also reads the adjacent generated column. Never fake air.
        edgeTerrain.remove(new ChunkPos(0,10));
        check(StockGenerationFarm.plan(12,settings,edge,edgeTerrain).isEmpty(),"unproved halo admitted");
        System.out.println("native 10 seed5/12 farm retries: glass placement wandering, stone tag and adjacent collision no-draw retry, transparent grass; actual FULL publication/constructor count and cold sidecars, no duplicate rows");
    }
    private static void generatedNoise(StockSpawnSettings settings,Path assets)throws Exception{
        long seed=12;var at=new ChunkPos(2,2);
        var prior=new CompoundTag(Map.of("dimensions",new CompoundTag(Map.of())));
        var bundle=assets.resolve("server-26.4.1.jar");
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var generation=StockWorldGeneration.open(normalSettings(seed,prior),HOME,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
        var cohort=generation.begin(at);int steps=0;while(cohort.advance())steps++;
        var columns=cohort.take().orElseThrow();var center=columns.get(at);
        check(generation.seed()==seed&&generation.stockInitialFarmGeneration()&&center.entities().isEmpty(),"actual generated terrain is not the stock original-mob lane");
        var plan=StockGenerationFarm.plan(generation.seed(),settings,at,columns).orElseThrow();
        check(plan.size()==4,"actual positive stock normal noise pack");
        var out=new ArrayList<String>();int[] heights={71,72,72,72};
        for(int i=0;i<plan.size();i++){
            var animal=plan.get(i);check(animal.position().y()==heights[i]&&animal.type().equals("minecraft:sheep"),"actual generated stock sheep height");
            out.add(retryRow(3,seed,animal));
        }
        var expected=NATIVE_RETRIES.lines().filter(row->row.startsWith("3|")).toList();
        check(out.equals(expected),"actual noise/native seed selection differs");
        provePhysical(seed,at,columns,plan,assets);
        System.out.println("actual stock normal noise seed12 chunk 2,2: "+steps+" real generator/decorator steps, four native positive sheep at y71/72, actual FULL entities and cold admission");
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        if(args.length==1&&args[0].equals("noise")){generatedNoise(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        if(args.length==1&&args[0].equals("retries")){retries(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        var output=new ArrayList<String>();var first=new HashSet<UUID>();
        for(long seed:new long[]{2,9,10}){
            var decorated=columns(seed);
            var world=decorated.get(AT).terrain().column();
            var plan=StockGenerationFarm.plan(seed,settings,AT,decorated).orElseThrow();
            check(plan.size()==4,"positive pack");
            for(var a:plan){
                check(a.type().equals("minecraft:sheep")&&a.position().y()==64,"native grass geometry");
                output.add(nativeRow(seed,a));
            }
            // An unproved fluid/top-noncolliding placement still withdraws the plan.
            var firstAnimal=plan.getFirst().position();
            world.setBlock((int)Math.floor(firstAnimal.x())-48,64,(int)Math.floor(firstAnimal.z())+32,id("water"));
            check(StockGenerationFarm.plan(seed,settings,AT,decorated).isEmpty(),"unsupported body was materialized");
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
