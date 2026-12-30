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
    private static Map<ChunkPos,FreshStockDecoration.Column> columns(long seed,ChunkPos center){return columns(seed,center,"minecraft:plains");}
    private static Map<ChunkPos,FreshStockDecoration.Column> columns(long seed,ChunkPos center,String biome){
        var props=ChunkProperties.vanilla26_4_1();
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,props.biomeCount(),REG.biomes().decode(new StringTag(biome)));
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
        provePhysical(seed,at,plan,assets,FreshStockLighting.finish(at,decorated,true,TICKS,0));
    }
    private static void provePhysical(long seed,ChunkPos at,List<StockGenerationFarm.Animal> plan,Path assets,FreshStockLighting.Generated body)throws Exception{
        Path root=Files.createTempDirectory("stock-generation-farm-retry");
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
    /** Actual new forest normal-noise result: the old source refused an
     * authored leaf-litter collision cell, now proved dry/static/empty. */
    private static void generatedForestCells(StockSpawnSettings settings,Path assets)throws Exception{
        long seed=5;var at=new ChunkPos(1,14);
        var prior=new CompoundTag(Map.of("dimensions",new CompoundTag(Map.of())));
        var bundle=assets.resolve("server-26.4.1.jar");
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.json.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        var generation=StockWorldGeneration.open(normalSettings(seed,prior),HOME,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
        var cohort=generation.begin(at);int steps=0;while(cohort.advance())steps++;
        var columns=cohort.take().orElseThrow();var center=columns.get(at);var terrain=center.terrain().column();
        check(generation.seed()==seed&&generation.stockInitialFarmGeneration()&&center.entities().isEmpty(),"actual forest generation owner");
        check(REG.biomes().encode(terrain.biome(0,terrain.maxYExclusive()-1,0)).equals(new StringTag("minecraft:forest")),"native forest corner");
        check(REG.commandText(35825).equals("minecraft:leaf_litter[facing=east,segment_amount=1]")
                &&StockGenerationFarm.CellShapes.shape(35825)==0,"actual previously refused native leaf litter collision cell");
        var lit=FreshStockLighting.finishWithCenterLight(at,columns,true,TICKS,0);
        var plan=StockGenerationFarm.plan(seed,settings,at,columns,lit.centerLight()).orElseThrow();
        check(steps==319&&plan.size()==1,"actual forest stock positive pack");
        var animal=plan.getFirst();
        check(animal.type().equals("minecraft:sheep")&&animal.position().equals(new Vec3(24,64,228)),"actual forest sheep block");
        check(retryRow(4,seed,animal).equals("4|5|4627448617123184640,4642226053400494080,1126584128,0,false,4584352642258596453,false"),
                "actual forest existing native selection/trait receipt");
        provePhysical(seed,at,plan,assets,lit.generated());
        System.out.println("actual forest normal noise seed5 chunk 1,14: 319 generation steps, one newly proved sheep, actual center LIGHT, FULL/entity sidecar and cold ordinary owner");
    }

    private static final String NATIVE_PROBABILITY="""
0|chance|1022739087,1023487616
1|chance|1022739087,1023487616
2|chance|1025758986,1032696088
3|chance|1032805417,1034445704
4|chance|1032805417,1034445704
5|chance|1022739087,996859904
5|1|4632374429215621120,13852509503838224384,1133679211,2,2,false,4582625290328956899,false
5|1|4632515166703976448,13851383603931381760,1110834448,2,1,false,4579213805310475567,false
5|1|4632937379169042432,13850820653977960448,1118871873,2,1,false,13794343923160261150,false
5|1|4632796641680687104,13850820653977960448,1121170476,2,2,false,4586332747426719591,false
6|chance|1022739087,1014265792
6|2|4632655904192331776,13851946553884803072,1132277938,2,0,false,13804047482390492493,true
6|2|4633218854145753088,13850820653977960448,1127398399,2,0,false,4576309457011943705,false
6|2|4633218854145753088,13851946553884803072,1127714367,2,0,false,13810402101528754624,false
6|2|4633359591634108416,13852228028861513728,1119498881,2,1,false,4591100492688199534,false
7|chance|1025758986,1025550064
7|3|4632233691727265792,13849694754071117824,1122964488,2,0,false,4585044077936038178,false
7|3|4632515166703976448,13849694754071117824,1135196276,2,0,false,13809042914766206736,false
7|3|4633078116657397760,13849976229047828480,1119242381,2,0,false,13810120327865054423,false
7|3|4633500329122463744,13849413279094407168,1120736580,2,1,false,4582583325869428953,false
8|chance|1025758986,1025550064
8|3|4632233691727265792,13849694754071117824,1122964488,1,0,false,4585044077936038178,false
8|3|4632515166703976448,13849694754071117824,1135196276,1,0,false,13809042914766206736,false
8|3|4633078116657397760,13849976229047828480,1119242381,1,0,false,13810120327865054423,false
8|3|4633500329122463744,13849413279094407168,1120736580,1,1,false,4582583325869428953,false
9|chance|1022739087,1010807232
9|unknown|4
10|chance|1032805417,992234240
10|unknown|6
11|chance|1025758986,1019453888
11|1|4632092954238910464,13852509503838224384,1119731036,2,1,false,4567408233221951343,false
11|1|4632233691727265792,13852228028861513728,1119897693,2,0,false,13814854162248047304,false
11|1|4632092954238910464,13851946553884803072,1119163040,2,0,false,4585421507337345118,false
11|1|4632515166703976448,13852790978814935040,1125156443,2,1,false,13796558410663545958,false
12|chance|1025758986,1008722432
12|2|4633078116657397760,13852790978814935040,1116694869,2,0,false,13813734811536417212,false
12|2|4632937379169042432,13852959863799283712,1126082876,2,1,false,4589792631536055340,false
12|2|4632796641680687104,13852790978814935040,1133313748,2,1,false,13810406518351280194,false
12|2|4632655904192331776,13851665078908092416,1131341656,2,1,false,13812917814566384952,false
12|3|4633078116657397760,13852228028861513728,1134477663,2,1,false,4585879586974139212,false
12|3|4632515166703976448,13852790978814935040,1127887625,2,0,false,4572996968079036313,false
12|3|4632655904192331776,13852228028861513728,1120436563,2,0,false,4585232216347054139,false
12|3|4632515166703976448,13851383603931381760,1119501131,2,0,false,4585633713085067564,false
""";
    private static String probabilityRow(int mode,StockGenerationFarm.Animal a){
        var t=a.traits();
        int type=switch(a.type()){case "minecraft:pig"->1;case "minecraft:chicken"->2;case "minecraft:cow"->3;default->-1;};
        int variant=List.of("minecraft:cold","minecraft:temperate","minecraft:warm").indexOf(t.variant());
        int sound=(type==1?List.of("minecraft:big","minecraft:classic","minecraft:mini"):
                List.of("minecraft:classic",type==2?"minecraft:picky":"minecraft:moody")).indexOf(t.sound());
        check(a.position().y()==64&&type>0&&variant>=0&&sound>=0,"native stock chance trait family");
        return mode+"|"+type+"|"+Long.toUnsignedString(Double.doubleToRawLongBits(a.position().x()))+","+
                Long.toUnsignedString(Double.doubleToRawLongBits(a.position().z()))+","+Integer.toUnsignedString(Float.floatToRawIntBits(a.yaw()))+
                ","+variant+","+sound+","+t.baby()+","+Long.toUnsignedString(Double.doubleToRawLongBits(t.followBonus()))+","+t.leftHanded();
    }
    private static void probability(StockSpawnSettings settings,Path assets)throws Exception{
        var out=new ArrayList<String>();
        String[] biomes={"badlands","eroded_badlands","wooded_badlands","ice_spikes","snowy_plains","badlands","eroded_badlands",
                "wooded_badlands","wooded_badlands","badlands","snowy_plains","wooded_badlands","wooded_badlands"};
        long[] seeds={20,20,81,153,153,17,80,152,152,519,2,318,336};
        check(settings.stockGenerationProbability(HOME,"minecraft:plains").orElseThrow()==.1f,"default stock chance");
        check(settings.stockGenerationProbability(HOME,"example:unknown").isEmpty()&&
                settings.stockGenerationProbability("example:unknown","minecraft:plains").isEmpty(),"unknown attributes not defaulted");
        for(int mode=0;mode<biomes.length;mode++){
            String biome="minecraft:"+biomes[mode];long seed=seeds[mode];
            var decorated=columns(seed,AT,mode==8?"minecraft:plains":biome);
            var world=decorated.get(AT).terrain().column();
            // Exact corner-at-top query chooses the pack from one biome;
            // the body below it independently gets its own variant biome.
            if(mode==8){
                int corner=REG.biomes().decode(new StringTag(biome));
                int top=world.maxYExclusive()-1;
                for(int y=top-15;y<=top;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)world.setBiome(x,y,z,corner);
            }
            float chance=settings.stockGenerationProbability(HOME,biome).orElseThrow();
            var probe=WorldgenRandom.legacy(0);probe.setDecorationSeed(seed,AT.x()*16,AT.z()*16);
            float first=probe.nextFloat();
            out.add(mode+"|chance|"+Integer.toUnsignedString(Float.floatToRawIntBits(chance))+","+
                    Integer.toUnsignedString(Float.floatToRawIntBits(first)));
            // The private managed/negative-only gate must NOT inherit this
            // scope. It remains the stock default-only receipt predicate.
            check(!settings.provesNoInitialFarm(seed,AT,world),"managed chance boundary changed");
            var plan=StockGenerationFarm.plan(seed,settings,AT,decorated);
            if(mode<5){
                check(first>=chance&&first<.1f&&plan.orElseThrow().isEmpty(),"actual overridden negative branch "+biome);
            }else if(mode<=8||mode>=11){
                check(first<chance&&plan.orElseThrow().size()==(mode==12?8:4),"positive overridden stock branch "+biome);
                for(var animal:plan.orElseThrow())out.add(probabilityRow(mode,animal));
                if(mode==12){
                    var bodies=plan.orElseThrow();
                    check(bodies.subList(0,4).stream().allMatch(a->a.type().equals("minecraft:chicken"))&&
                            bodies.subList(4,8).stream().allMatch(a->a.type().equals("minecraft:cow"))&&
                            !bodies.get(4).traits().baby(),"the second native pack gets a fresh ageable group");
                }
                if(mode!=8)provePhysical(seed,AT,decorated,plan.orElseThrow(),assets);
            }else{
                check(first<chance&&plan.isEmpty(),"unknown stock species must remain unproved");
                var entries=settings.entries(biome,"creature");int pick=probe.nextInt(entries.stream().mapToInt(StockSpawnSettings.Entry::weight).sum());
                String selected=null;for(var row:entries){pick-=row.weight();if(pick<0){selected=row.type();break;}}
                check(Objects.equals(selected,mode==9?"minecraft:armadillo":"minecraft:rabbit"),"unproved native selected species");
                out.add(mode+"|unknown|"+(mode==9?4:6));
            }
        }
        check(String.join("\n",out).equals(NATIVE_PROBABILITY.strip()),"native chance/pack/trait rows differ: "+out);
        System.out.println("five non-default stock scalar probabilities; five exact negative own seed rolls, 24 positive pig/chicken/cow native rows with physical FULL/cold sidecars, four independent corner/body biome rows, second-roll cutoff and two-pack reset, two unknown species refusals; managed gate unchanged");
    }
    private static final String NATIVE_LIGHT="""
4|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
4|12|4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false
4|12|4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false
4|12|4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false
7|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
7|12|4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false
7|12|4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false
7|12|4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false
8|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
""";
    private static void light(StockSpawnSettings settings,Path assets)throws Exception{
        var at=new ChunkPos(2,2);long seed=12;
        int leaves=id("oak_leaves"),lamp=id("light");
        var out=new ArrayList<String>();
        for(int mode=4;mode<=8;mode++){
            var cols=columns(seed,at);
            int roof=mode==4?69:mode==5?70:73;
            for(var e:cols.entrySet()){
                var w=e.getValue().terrain().column();
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    w.setBlock(x,roof,z,leaves);
                    if(mode==6||mode==7)w.setBlock(x,mode==6?71:70,z,lamp);
                }
            }
            if(mode==8)cols.get(at).terrain().column().setBlock(14,70,1,lamp);
            var body=FreshStockLighting.finishWithCenterLight(at,cols,true,TICKS,0);
            var owned=body.centerLight();var w=cols.get(at).terrain().column();
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int wx=32+x,wz=32+z;
                check(w.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z)==64,"roof altered spawn height");
                check(owned.level(true,wx,64,wz)==(mode==4?9:mode==5?8:5),"sky threshold witness "+mode+"/"+x+","+z);
                int block=mode==6?8:mode==7?9:mode==8?Math.max(0,9-Math.abs(wx-46)-Math.abs(wz-33)):0;
                check(owned.level(false,wx,64,wz)==block,"block light witness "+mode+"/"+x+","+z);
            }
            check(StockGenerationFarm.plan(seed,settings,at,cols).isEmpty(),"shaded detached fixture has no light owner");
            check(StockGenerationFarm.plan(seed,settings,at,new LinkedHashMap<>(cols),owned).isEmpty(),"mismatched neighborhood receipt");
            var plan=StockGenerationFarm.plan(seed,settings,at,cols,owned).orElseThrow();
            check(plan.size()==(mode==4||mode==7?4:mode==8?1:0),"shade/native retry population "+mode);
            for(var a:plan)out.add(retryRow(mode,seed,a));
            provePhysical(seed,at,plan,assets,body.generated());
        }
        check(String.join("\n",out).equals(NATIVE_LIGHT.strip()),"native brightness packs/positions/traits differed: "+out);
        System.out.println("post-light generation: 1280 ground cells, sky 8/9 and block 8/9 plus mixed point-light retries; 9 native rows; five FULL/Anvil cold admissions; mismatched and detached shaded inputs refused");
    }
    private static final String NATIVE_SURFACE="""
9|5|4631248529308778496,4642964925214359552,1128327364,0,false,4584384613215848922,false
9|5|4630685579355357184,4642964925214359552,1130350478,0,false,4577253665529176036,false
9|5|4630544841867001856,4643105662702714880,1133951741,8,false,4587870023544202139,false
9|5|4630826316843712512,4643140847074803712,1135008191,8,false,4589415420479620175,false
10|5|4631248529308778496,4642964925214359552,1128327364,0,false,4584384613215848922,false
10|5|4630685579355357184,4642964925214359552,1130350478,0,false,4577253665529176036,false
10|5|4630544841867001856,4643105662702714880,1133951741,8,false,4587870023544202139,false
10|5|4630826316843712512,4643140847074803712,1135008191,8,false,4589415420479620175,false
11|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
11|12|4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false
11|12|4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false
11|12|4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false
12|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
13|5|4631248529308778496,4642964925214359552,1128327364,0,false,4584384613215848922,false
13|5|4630685579355357184,4642964925214359552,1130350478,0,false,4577253665529176036,false
13|5|4630544841867001856,4643105662702714880,1133951741,8,false,4587870023544202139,false
13|5|4630826316843712512,4643140847074803712,1135008191,8,false,4589415420479620175,false
14|12|4631670741773844480,4629841154425225216,1130280835,0,false,13804741181595855758,false
14|12|4631389266797133824,4630263366890291200,1108668170,0,false,4557486384172380720,false
14|12|4631530004285489152,4630544841867001856,1128370468,0,false,4578187035332584588,false
14|12|4631670741773844480,4630122629401935872,1134480119,0,false,4585935271155528185,false
""";
    private static void surface(StockSpawnSettings settings,Path assets)throws Exception{
        var out=new ArrayList<String>();
        int snowOne=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:snow"),"properties",new CompoundTag(Map.of("layers",new StringTag("1"))))));
        int snowTwo=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:snow"),"properties",new CompoundTag(Map.of("layers",new StringTag("2"))))));
        for(int mode=9;mode<=15;mode++){
            boolean firstFailure=mode==9||mode==10||mode==13;
            long seed=firstFailure?5:12;var at=firstFailure?new ChunkPos(2,15):new ChunkPos(2,2);
            var cols=columns(seed,at);var w=cols.get(at).terrain().column();
            if(mode==9)w.setBlock(11,64,13,id("water"));
            if(mode==10)w.setBlock(11,64,13,id("lava"));
            if(mode==11)for(var c:cols.values())for(int z=0;z<16;z++)for(int x=0;x<16;x++)c.terrain().column().setBlock(x,64,z,snowOne);
            if(mode==12)w.setBlock(12,64,4,snowTwo);
            if(mode==13)w.setBlock(11,64,13,id("dirt_path"));
            if(mode==14)w.setBlock(15,64,1,id("water"));
            if(mode==15)w.setBlock(13,64,1,id("water"));
            var lit=FreshStockLighting.finishWithCenterLight(at,cols,true,TICKS,0);
            if(firstFailure)check(w.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,11,13)==65,"native raw surface height "+mode);
            if(mode==11||mode==12)check(w.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,12,4)==64,"snow must not raise heightmap");
            var plan=StockGenerationFarm.plan(seed,settings,at,cols,lit.centerLight());
            if(mode==15){
                check(plan.isEmpty(),"post-construction liquid obstruction must refuse without spending owners");
                continue;
            }
            var rows=plan.orElseThrow(()->new AssertionError("surface withdrew ordinary native witness"));
            check(rows.size()==(mode==12?1:4),"native ordinary surface population "+mode+": "+rows.size());
            for(var row:rows){
                check(row.position().y()==64,"native adjusted arrival y");
                out.add(retryRow(mode,seed,row));
            }
            provePhysical(seed,at,rows,assets,lit.generated());
        }
        check(String.join("\n",out).equals(NATIVE_SURFACE.strip()),"native path/snow/water/dirt rows differ: "+out);
        System.out.println("native surface/placement: 21 exact sheep rows, water-down/lava-no-down, dirt path wandering, thin snow no collision / layered snow no-draw rejection, external water collar; six FULL and cold reopens, fluid overlap retains constructor gate");
    }
    public static void main(String[] args)throws Exception{
        var bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));
        if(args.length==1&&args[0].equals("probability")){probability(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        if(args.length==1&&args[0].equals("surface")){surface(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        if(args.length==1&&args[0].equals("light")){light(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        if(args.length==1&&args[0].equals("noise")){generatedNoise(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
        if(args.length==1&&args[0].equals("forest_cells")){generatedForestCells(settings,Path.of(bundle).toAbsolutePath().getParent());return;}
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
            world.setBlock((int)Math.floor(firstAnimal.x())-48,64,(int)Math.floor(firstAnimal.z())+32,id("powder_snow"));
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
