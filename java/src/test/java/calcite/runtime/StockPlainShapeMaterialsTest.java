package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Native plain-shape material dispatch: exact fixed state eligibility,
 * all-stock fallback comparison and actual held FULL no-op recipients. */
public final class StockPlainShapeMaterialsTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COL=new ChunkPos(124,104);
    private static final int AIR=0,STONE=state("stone");
    private static final Direction[] D=Direction.values();
    private static volatile long sink;
    private record Case(BlockPos pos,Direction direction,int before,int trigger,int after){}
    private record Notice(BlockPos pos,int state,int flags){}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String name,String... values){
        var props=new HashMap<String,Tag>();for(int i=0;i<values.length;i+=2)props.put(values[i],new StringTag(values[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static int[] nativeRows(StockFluidFacts facts)throws Exception{
        var ids=new ArrayList<Integer>();var types=new HashSet<Integer>();var rows=new StringBuilder();
        for(int s=0;s<R.blockStates().size();s++)if(facts.inertPlainShape(s)){
            int type=R.blockType(s);types.add(type);ids.add(s);
            require(!R.hasBlockEntity(s)&&facts.fluid(s)==0,"dry non-BE mask "+s);
            rows.append(s).append('\t').append(type).append('\t').append(R.blockName(type)).append('\t').append(s).append('\n');
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(rows.toString().getBytes(StandardCharsets.US_ASCII)));
        require(ids.size()==250&&types.size()==192&&hash.equals("671c44be954ca7eded21e0e08317524b4d047f478772846851b641eef7a9e1ff"),
                "actual native plain-shape IDs "+ids.size()+" "+types.size()+" "+hash);
        require(!facts.inertPlainShape(-1)&&!facts.inertPlainShape(R.blockStates().size()),"unknown state is not a proof");
        System.out.println("250 exact native no-op state IDs, 192 material owners");
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }
    private static void compareAll(LiveBlockUpdates blocks,StockFluidFacts facts){
        int none=0,active=0;
        for(int s=0;s<R.blockStates().size();s++){
            boolean old=blocks.needsShapeSlow(s),now=blocks.needsShape(s);
            require(old==now,"complete stock dispatch equality at "+s);
            if(facts.inertPlainShape(s)){require(!old,"only actual old no-op can be skipped "+s);none++;}
            if(old)active++;
        }
        require(none==250&&active>0,"no positive shape owner altered");
        System.out.println("37,840 actual old/new live dispatch decisions equal; "+active+" active retained, 250 proven negative");
    }
    private record Sample(long wall,long cpu,long bytes,long hash){}
    private static Sample run(LiveBlockUpdates blocks,int[] inputs,boolean fast,int sweeps,com.sun.management.ThreadMXBean bean){
        long thread=Thread.currentThread().threadId();
        long startBytes=bean.getThreadAllocatedBytes(thread),startCpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime(),sum=0;
        for(int k=0;k<sweeps;k++)for(int s:inputs)sum=sum*31+((fast?blocks.needsShape(s):blocks.needsShapeSlow(s))?1:0);
        long wall=System.nanoTime()-start,cpu=bean.getCurrentThreadCpuTime()-startCpu,bytes=bean.getThreadAllocatedBytes(thread)-startBytes;
        sink=sum;return new Sample(wall,cpu,bytes,sum);
    }
    private static void benchmark(LiveBlockUpdates blocks,int[] ids){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        require(bean.isThreadAllocatedMemorySupported()&&bean.isCurrentThreadCpuTimeSupported(),"measurement counters");
        bean.setThreadAllocatedMemoryEnabled(true);bean.setThreadCpuTimeEnabled(true);
        int[] controls={state("oak_fence"),state("glass_pane"),state("oak_stairs"),state("grass_block"),
                state("mushroom_stem"),state("short_grass"),state("cobblestone_wall"),state("oak_log")};
        // A distinct representative mix retains fallbacks rather than timing
        // only a no-op table hit. No dynamic/wet/power receiver is simulated.
        var mix=new ArrayList<Integer>();for(int i=0;i<ids.length;i++){
            mix.add(ids[i]);if(i%3==2)mix.add(controls[(i/3)%controls.length]);
        }
        int[] mixed=mix.stream().mapToInt(Integer::intValue).toArray();
        for(int[] input:List.of(ids,mixed)){
            String label=input==ids?"plain":"mixed";int sweeps=160;
            for(int i=0;i<4;i++){run(blocks,input,false,80,bean);run(blocks,input,true,80,bean);}
            long want=0;for(int k=0;k<sweeps;k++)for(int s:input)want=want*31+(blocks.needsShapeSlow(s)?1:0);
            for(int i=0;i<8;i++){
                boolean fast=i%4==1||i%4==2;var sample=run(blocks,input,fast,sweeps,bean);
                require(sample.hash()==want,"exact same measured result");
                System.out.printf(Locale.ROOT,"%s\t%s\t%d\t%.3f\t%.3f\t%d\t%d%n",label,fast?"typed":"old",input.length*sweeps,
                        sample.wall()/1e6,sample.cpu()/1e6,sample.bytes(),sample.hash());
            }
        }
    }
    private static BlockPos at(int i){
        return new BlockPos(COL.x()*16+2+4*(i%4),-44+8*(i/16),COL.z()*16+2+4*((i/4)%4));
    }
    private static List<Case> cases(int[] ids){
        var chosen=new LinkedHashSet<Integer>();
        chosen.addAll(List.of(AIR,state("cave_air"),state("void_air"),state("stone"),state("dirt"),state("deepslate"),state("netherrack"),state("glass")));
        for(int i=0;i<ids.length&&chosen.size()<48;i+=5)chosen.add(ids[i]);
        require(chosen.size()==48,"representative material set");
        var out=new ArrayList<Case>();
        for(int s:chosen){int i=out.size();out.add(new Case(at(i),D[i%6],s,STONE,s));}
        for(String name:List.of("grass_block","podzol","mycelium")){
            int s=state(name,"snowy","false");
            out.add(new Case(at(out.size()),Direction.UP,s,state("snow_block"),state(name,"snowy","true")));
        }
        for(String name:List.of("oak_fence","glass_pane","brown_mushroom_block")){
            int s=name.endsWith("mushroom_block")?state(name,"east","true"):state(name,"east","false","waterlogged","false");
            int trigger=name.endsWith("mushroom_block")?s:STONE;
            int after=name.endsWith("mushroom_block")?LiveDryShapeProjection.face(s,Direction.EAST,false):LiveDryShapeProjection.face(s,Direction.EAST,true);
            out.add(new Case(at(out.size()),Direction.EAST,s,trigger,after));
        }
        return List.copyOf(out);
    }
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,Map<BlockPos,Integer> cells)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var col=new ChunkPos(COL.x()+dx,COL.z()+dz);var doc=ChunkNbtDocument.createFull(col,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
            if(col.equals(COL)){
                var palettes=new TreeMap<Integer,RuntimePalette>();
                for(var e:cells.entrySet()){
                    var p=e.getKey();palettes.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0))
                            .set(p.x()&15,p.y()&15,p.z()&15,e.getValue());
                }
                for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
            }
            try(var file=AnvilRegionFile.open(region(root),col.regionX(),col.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4);if(section.isEmpty())return AIR;
        return section.orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.settleBetweenTicks();
        for(var c:level.fullDemand().stream().filter(p->Math.abs(p.x()-COL.x())<=2&&Math.abs(p.z()-COL.z())<=2).toList()){
            long end=System.nanoTime()+30_000_000_000L;
            while(!level.available(c)){
                level.startWork(c,true);level.startWork(c,false);
                if(System.nanoTime()>end)throw new AssertionError("held material column unavailable "+c);
                Thread.sleep(1);
            }
        }
        level.promoteWaitingBodies();level.settleBetweenTicks();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        boolean bench=args.length==1&&args[0].equals("--bench");
        var assets=Path.of(config);var facts=StockFluidFacts.open(assets.resolve("features.gz"));var ids=nativeRows(facts);
        var cases=cases(ids);var cells=new LinkedHashMap<BlockPos,Integer>();var targets=new HashSet<BlockPos>();
        for(var c:cases){cells.put(c.pos(),c.before());targets.add(c.pos());}
        var temp=Files.createTempDirectory("stock-plain-shapes");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);if(!bench)seed(root,cells);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var edits=new ArrayList<Notice>();var ref=new AtomicReference<LivePlayWorld>();var pubs=new LiveBlockPublications();
            var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
            ctor.setAccessible(true);
            var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                        if(dim.equals(DIM)&&e.block()!=null&&ref.get()!=null){
                            var p=BlockPos.unpack(e.block().packedPosition());
                            if(targets.contains(p))edits.add(new Notice(p,e.block().stateId(),ref.get().updateFlags()));
                        }
                    },(java.util.function.BooleanSupplier)()->false,true);
            try(var save=SavedWorldStart.open(root);var owner=factory.open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();var world=live.world();ref.set(world);
                compareAll(live.blocks(),facts);
                if(bench){benchmark(live.blocks(),ids);return;}
                try(var hold=level.holdSpawn(COL)){
                    load(level);owner.tick();require(level.blocksTicking(COL),"actual held FULL body");
                    var random=(StockLevelRandom)live.blocks().stationLevelRandom();var mark=random.snapshot();
                    for(var c:cases){
                        var p=c.pos();var neighbor=c.direction().move(p);
                        require(world.state(p).orElseThrow()==c.before(),"actual material state "+c+" "+world.state(p));
                        edits.clear();world.replace(neighbor,c.trigger(),3).orElseThrow();
                        var want=c.before()==c.after()?List.<Notice>of():List.of(new Notice(p,c.after(),2));
                        require(edits.equals(want)&&world.state(p).orElseThrow()==c.after(),"exact no-op/active recipient "+c+" "+edits);
                    }
                    require(random.snapshot().equals(mark)&&owner.liveItems(DIM).orElseThrow().views().isEmpty()&&pubs.drain().isEmpty(),
                            "no additional RNG, items or effects");
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(region(root),COL.regionX(),COL.regionZ())){
                var doc=ChunkNbtDocument.read(file.read(COL).orElseThrow());
                for(var c:cases){
                    int neighbor=saved(doc,c.direction().move(c.pos()));
                    // An actual same-kind huge mushroom neighbor may also hide
                    // its own facing side. Its block kind remains unchanged.
                    require(saved(doc,c.pos())==c.after()&&R.blockType(neighbor)==R.blockType(c.trigger()),"cold state/trigger "+c);
                }
                var ticks=SavedChunkTicks.stockOwner().read(COL,doc.tag());
                require(ticks.blocks().stream().noneMatch(t->targets.contains(t.position()))&&ticks.fluids().stream().noneMatch(t->targets.contains(t.position())),
                        "no timers on inert and dry shape targets");
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("48 held ordinary no-op material recipients, six active flags2 controls, 54 exact cold targets");
    }
}
