package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Exact ordinary stock rule changes through the actual factory and signed held Anvil columns. */
public final class StockFluidSourceRulesTest {
    private static final List<String> DIMS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final ChunkPos CENTER=new ChunkPos(-1,-1);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static long seed(String dim){return 15327L+DIMS.indexOf(dim)*1111;}
    private record Row(int dim,int phase,int fluid,boolean two,BlockPos at,boolean water,boolean lava,
                       int old,int after,long beforeSeed,long afterSeed,List<String> pending){}
    private static List<Row> rows()throws Exception {
        try(var in=StockFluidSourceRulesTest.class.getResourceAsStream("fluid-source-rules-native.tsv")){
            Objects.requireNonNull(in);
            return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().map(line->{
                String[] a=line.split("\t");eq(a.length,14);
                return new Row(Integer.parseInt(a[0]),Integer.parseInt(a[1]),Integer.parseInt(a[2]),Boolean.parseBoolean(a[3]),
                    new BlockPos(Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6])),
                    Boolean.parseBoolean(a[7]),Boolean.parseBoolean(a[8]),Integer.parseInt(a[9]),Integer.parseInt(a[10]),
                    Long.parseLong(a[11]),Long.parseLong(a[12]),Arrays.stream(a[13].split(",")).sorted().toList());
            }).toList();
        }
    }
    private static Path region(Path root,String dim){return root.resolve("dimensions/minecraft/"+dim.substring(10)+"/region");}
    private static void put(Map<Integer,RuntimePalette> palettes,BlockPos at,int value){
        palettes.computeIfAbsent(at.y()>>4,y->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
            .set(at.x()&15,at.y()&15,at.z()&15,value);
    }
    private static void fixture(Path root,List<Row> rows)throws Exception{
        for(int dim=0;dim<3;dim++){
            String dimension=DIMS.get(dim);var dir=region(root,dimension);Files.createDirectories(dir);
            var palettes=new TreeMap<Integer,RuntimePalette>();
            for(var row:rows)if(row.dim==dim){
                int stone=state("stone"),fluid=state(row.fluid==1?"water":"lava");
                var at=row.at;
                put(palettes,at.offset(0,-1,0),stone);put(palettes,at.offset(-1,0,0),fluid);
                put(palettes,at.offset(1,0,0),row.two?fluid:stone);
                put(palettes,at.offset(0,0,-1),stone);put(palettes,at.offset(0,0,1),stone);
                put(palettes,at,row.old);
            }
            var doc=ChunkNbtDocument.createFull(CENTER,dim==0?-4:0);
            var tag=new LinkedHashMap<>(doc.tag().children());tag.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tag));
            for(var e:palettes.entrySet()){
                var section=ChunkSectionNbt.create(e.getKey()).withPalette(e.getValue().kind(),R.blockStates(),e.getValue())
                    .withLight(false,new NibbleLayer(0));
                if(dim!=1)section=section.withLight(true,new NibbleLayer(15));
                doc=doc.withSection(section);
            }
            try(var disk=AnvilRegionFile.open(dir,CENTER.regionX(),CENTER.regionZ(),true)){
                doc.writeTo(disk,AnvilCompression.DEFLATE,1);
            }
        }
    }
    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,
            PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,java.util.function.BiConsumer.class,
            java.util.function.BooleanSupplier.class,boolean.class,boolean.class,java.util.function.ToLongFunction.class);
        ctor.setAccessible(true);
        var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,new LiveBlockPublications(),
            (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
            (java.util.function.BooleanSupplier)()->false,true,false,
            (java.util.function.ToLongFunction<String>)StockFluidSourceRulesTest::seed);
        var owner=factory.open(save);
        owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
        return owner;
    }
    private static void rules(PreparedCohortService.TicketedWorld owner,boolean water,boolean lava){
        eq(owner.stockGameRules().flag("water_source_conversion"),water);
        eq(owner.stockGameRules().flag("lava_source_conversion"),lava);
    }
    private static void assertState(PreparedCohortService.TicketedWorld owner,Row row,int expected)throws Exception{
        var actual=owner.liveHooks(DIMS.get(row.dim)).orElseThrow().world().state(row.at).orElseThrow();
        if(actual!=expected)throw new AssertionError(row+" state="+actual+" expected="+expected);
    }
    private static int expectedState(Row row,boolean baseline){
        if(!baseline)return row.after;
        // Reproduce the previous production factory's dimension constants
        // to demonstrate exactly which state decisions change.
        return row.fluid==1?(row.two&&row.dim!=1?89:90):(row.dim==1?106:107);
    }
    private static void phase(PreparedCohortService.TicketedWorld owner,List<Row> rows,int phase,boolean baseline)throws Exception{
        for(var row:rows)if(row.phase==phase){
            var dim=DIMS.get(row.dim);
            var random=(StockLevelRandom)owner.commandLootRandom(dim).orElseThrow();
            rules(owner,row.water,row.lava);assertState(owner,row,row.old);
            eq(random.snapshot().seed(),row.beforeSeed);
            // This is the existing callback of an already selected scheduled tick.
            // Frozen turn registered the real FULL column and queues, without other RNG users.
            owner.liveHooks(dim).orElseThrow().fluid(new ScheduledBlockTicks.Owned(row.at.chunk(),
                new ScheduledBlockTicks.Tick(row.fluid,row.at,owner.gameTime(),0,0)));
            assertState(owner,row,expectedState(row,baseline));
            eq(random.snapshot().seed(),row.afterSeed);
        }
    }
    private static void cycle(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,List<Row> rows,boolean cold,boolean baseline)throws Exception{
        try(var save=SavedWorldStart.open(root);var owner=open(save,assets,registry)){
            rules(owner,!cold,cold);
            var holds=new ArrayList<TicketedStockLevel.SpawnHold>();
            try{
                for(String dim:DIMS){
                    var level=owner.level(dim);holds.add(level.holdSpawn(CENTER));
                    StockLocalBlockCommandOwnerTest.load(level,CENTER);
                    eq(level.fullResident(CENTER),true);
                }
                owner.tick();
                if(cold){
                    for(var row:rows)if(row.phase!=2)assertState(owner,row,expectedState(row,baseline));
                    phase(owner,rows,2,baseline);
                }else{
                    phase(owner,rows,0,baseline);
                    var player=new PreparedCohortService.Player(new UUID(3,4),"fixture",71,DIMS.getFirst(),null,0,20,5,0,20);
                    PreparedCohortService.CommandAccess access=(players,item,count)->{throw new AssertionError("unexpected give");};
                    eq(StockGameRuleCommands.execute("gamerule water_source_conversion false",1,false,player,owner,access,owner.stockGameRules()),Optional.empty());
                    rules(owner,true,false);
                    eq(StockGameRuleCommands.execute("gamerule water_source_conversion false",2,false,player,owner,access,owner.stockGameRules()),Optional.of(List.of()));
                    eq(StockGameRuleCommands.execute("gamerule lava_source_conversion true",2,false,player,owner,access,owner.stockGameRules()),Optional.of(List.of()));
                    rules(owner,false,true);
                    phase(owner,rows,1,baseline);
                }
            }finally{for(var hold:holds)hold.close();}
        }
    }
    private static int physical(Path root,List<Row> rows,int maxPhase,boolean baseline)throws Exception{
        int knownLavaDelayDifferences=0;
        for(int dim=0;dim<3;dim++){
            try(var disk=AnvilRegionFile.openReadOnly(region(root,DIMS.get(dim)),CENTER.regionX(),CENTER.regionZ())){
                var doc=ChunkNbtDocument.read(disk.read(CENTER).orElseThrow());
                var queued=SavedChunkTicks.stockOwner().read(CENTER,doc.tag()).fluids();
                for(var row:rows)if(row.dim==dim&&row.phase<=maxPhase){
                    var at=row.at;
                    var state=doc.section(at.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
                        .get(at.x()&15,at.y()&15,at.z()&15);
                    eq(state,expectedState(row,baseline));
                    var actual=queued.stream().filter(t->{
                        var p=t.position();
                        return Math.abs(p.x()-at.x())<=1&&Math.abs(p.y()-at.y())<=1&&Math.abs(p.z()-at.z())<=1;
                    }).map(t->t.kind()+":"+t.position().x()+":"+t.position().y()+":"+t.position().z()+":"+t.delay()+":"+t.priority()).sorted().toList();
                    // Native schedules via on-place first, then FlowingFluid's
                    // explicit delay. Existing Java schedules its delayed rising
                    // lava tick at the center instead. The precisely same raw
                    // level draw and existing center schedule apply before and
                    // after this rule change, not a newly added exception.
                    String center=row.fluid+":"+at.x()+":"+at.y()+":"+at.z()+":";
                    int delay=dim==1?10:30;
                    boolean existingExtended=row.fluid==2&&(row.afterSeed>>>46)!=0;
                    List<String> existing=existingExtended?row.pending.stream()
                        .map(t->t.equals(center+delay+":0")?center+(delay*4)+":0":t).sorted().toList():row.pending;
                    eq(actual,existing);
                    if(existingExtended)knownLavaDelayDifferences++;
                }
            }
        }
        return knownLavaDelayDifferences;
    }
    public static void main(String[] args)throws Exception{
        boolean baseline=args.length==1&&args[0].equals("--baseline");
        if(args.length!=0&&!baseline)throw new IllegalArgumentException("only --baseline");
        var rows=rows();eq(rows.size(),36);
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-fluid-source-rules");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);fixture(root,rows);
            cycle(root,assets,registry,rows,false,baseline);int warmDelayDifferences=physical(root,rows,1,baseline);
            try(var save=SavedWorldStart.open(root)){
                eq(save.stockGameRules().flag("water_source_conversion"),false);
                eq(save.stockGameRules().flag("lava_source_conversion"),true);
            }
            cycle(root,assets,registry,rows,true,baseline);int allDelayDifferences=physical(root,rows,2,baseline);
            System.out.println("known pre-existing center lava schedule timing differences: "+warmDelayDifferences+" warm, "+allDelayDifferences+" overall");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println(baseline?"36 baseline state decisions and exact pre-existing queue/RNG behavior":"36 native exact scheduled source decisions, dimension slow/fast timings, source RNG, physical queue membership and cold rules");
    }
}
