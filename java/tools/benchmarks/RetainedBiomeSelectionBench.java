package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** Isolated retained biome selection on the same concrete Overworld palettes/actual pass order; not chunk time. */
public final class RetainedBiomeSelectionBench {
    private static final int SECTIONS=24;
    private static volatile long sink;
    private record Run(Map<ChunkPos,List<RuntimePalette>> columns,List<List<ChunkPos>> windows) {}
    // Reference from StockDecorator before the retained index.
    private static Set<String> scan(List<List<RuntimePalette>> columns) {
        var ids=new HashSet<Integer>();
        for(var column:columns) for(var section:column) for(int cell=0;cell<64;cell++) ids.add(section.get(cell));
        var registry=VanillaWorldRegistries.v26_4_1().biomes(); var names=new HashSet<String>();
        for(int id:ids) names.add(((StringTag)registry.encode(id)).value());
        return names;
    }
    private static Run run(ChunkPos center,long seed) {
        var spec=Map.of("type","minecraft:multi_noise","preset","minecraft:overworld");
        var source=ClimateBiomeSource.read(spec);
        var resolver=source.resolver(new ClimateRouter("minecraft:overworld",seed));
        var map=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        var passes=FeatureDependencyPlan.passes(center,1);
        var windows=new ArrayList<List<ChunkPos>>();
        for(var pass:passes) {
            var window=FeatureDependencyPlan.window(pass,1); windows.add(window);
            for(var near:window) map.computeIfAbsent(near,p->resolver.quartPalettes(p,-64,384));
        }
        return new Run(map,windows);
    }
    public static void main(String[] args) throws Exception {
        String mode=args[0];
        var rs=List.of(run(new ChunkPos(-1,-1),42),run(new ChunkPos(31,13),-1837523));
        var reg=VanillaWorldRegistries.v26_4_1().biomes();
        // A local key may no longer be in use; high IDs cross the 64-bit word boundary.
        var mutable=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.size(),0);
        mutable.set(0,1); mutable.set(0,0);
        var edge=Collections.nCopies(9,Collections.nCopies(24,mutable));
        if(!scan(edge).equals(StockDecorator.presentBiomes(edge,24))) throw new AssertionError("unused dictionary key");
        for(int i=0;i<64;i++) mutable.set(i,reg.size()-1-i);
        if(!scan(edge).equals(StockDecorator.presentBiomes(edge,24))) throw new AssertionError("global palette and high ids");
        var wrong=Collections.nCopies(9,Collections.nCopies(24,new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.size(),0)));
        try {StockDecorator.presentBiomes(wrong,24);throw new AssertionError("accepted wrong palette");}
        catch(IllegalArgumentException expected) {}
        var custom=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.size()+200,0);
        var wider=Collections.nCopies(9,Collections.nCopies(24,custom));
        if(!scan(wider).equals(StockDecorator.presentBiomes(wider,24))) throw new AssertionError("valid stock IDs in wider registry");
        custom.set(0,reg.size()+159);
        try {StockDecorator.presentBiomes(wider,24);throw new AssertionError("unknown stock id");}
        catch(IndexOutOfBoundsException expected) {}
        var broken=new ArrayList<>(wider); broken.set(8,List.of());
        try {StockDecorator.presentBiomes(broken,24);throw new AssertionError("invalid shape skipped");}
        catch(IllegalArgumentException expected) {
            if(!"retained biome height mismatch".equals(expected.getMessage())) throw expected;
        }
        var schedule=FeatureFacts.open(Path.of(args[1])).schedule(ClimateBiomeSource.read(
            Map.of("type","minecraft:multi_noise","preset","minecraft:overworld")).possibleBiomes());
        var sha=MessageDigest.getInstance("SHA-256"); int ranks=0,mono=0,total=0;
        for(var r:rs) {
            for(var col:r.columns.entrySet()) {
                for(var section:col.getValue()) {if(section.bits()==0) mono++; total++;}
            }
            for(var pos:r.windows) {
                var original=scan(pos.stream().map(r.columns::get).toList());
                var candidate=StockDecorator.presentBiomes(pos.stream().map(r.columns::get).toList(),24);
                if(!candidate.equals(original)||!schedule.forBiomes(original).equals(schedule.forBiomes(candidate)))
                    throw new AssertionError(pos);
                for(var feature:schedule.forBiomes(candidate)) {
                    sha.update((feature+"\n").getBytes(StandardCharsets.UTF_8)); ranks++;
                }
            }
        }
        System.out.printf("windows=%d columns=%d sections=%d zero_bit=%d ranks=%d sha256=%s%n",
            rs.stream().mapToInt(r->r.windows.size()).sum(),rs.stream().mapToInt(r->r.columns.size()).sum(),
            total,mono,ranks,HexFormat.of().formatHex(sha.digest()));
        if(mode.equals("check"))return;
        if(!Set.of("base","cand").contains(mode))throw new IllegalArgumentException(mode);
        var meter=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        meter.setThreadCpuTimeEnabled(true); meter.setThreadAllocatedMemoryEnabled(true);
        long[] cpu=new long[31], wall=cpu.clone(), bytes=cpu.clone();
        for(int i=-24;i<cpu.length;i++) {
            long start=System.nanoTime(),beforeCpu=meter.getCurrentThreadCpuTime(),alloc=meter.getCurrentThreadAllocatedBytes(),sum=0;
            for(var r:rs) {
                for(var pos:r.windows) {
                    var window=pos.stream().map(r.columns::get).toList();
                    sum+=(mode.equals("base")?scan(window):StockDecorator.presentBiomes(window,SECTIONS)).hashCode();
                }
            }
            if(i>=0) {bytes[i]=meter.getCurrentThreadAllocatedBytes()-alloc;cpu[i]=meter.getCurrentThreadCpuTime()-beforeCpu;
                      wall[i]=System.nanoTime()-start;}
            sink=sum;
        }
        Arrays.sort(cpu);Arrays.sort(wall);Arrays.sort(bytes);
        System.out.printf(Locale.ROOT,"%s p50_ms=%.4f cpu_ms=%.4f p95_ms=%.4f bytes=%d sink=%d%n",
            mode,wall[15]/1e6,cpu[15]/1e6,wall[29]/1e6,bytes[15],sink);
    }
}
