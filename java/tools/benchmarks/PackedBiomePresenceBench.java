package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import com.sun.management.ThreadMXBean;

/** Compares retained presence on real quart palettes. Palette generation is outside timed samples. */
public final class PackedBiomePresenceBench {
    private static volatile long witness;
    private record Input(List<List<List<RuntimePalette>>> windows,int[] widths) {}
    private static final int SECTIONS=24;

    private static Input input() {
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var windows=new ArrayList<List<List<RuntimePalette>>>();
        int[] widths=new int[33];
        for(var center:List.of(new ChunkPos(-1,-1),new ChunkPos(31,13),new ChunkPos(-300,301))) {
            var resolver=source.resolver(new ClimateRouter("minecraft:overworld",center.x()==-1?42:-1837523));
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var pass:FeatureDependencyPlan.passes(center,1)) {
                var local=new ArrayList<List<RuntimePalette>>();
                for(var near:FeatureDependencyPlan.window(pass,1)) local.add(quarts.computeIfAbsent(near,p->{
                    var sections=resolver.quartPalettes(p,-64,384);
                    for(var section:sections)widths[section.bits()]++;
                    return sections;
                }));
                windows.add(List.copyOf(local));
            }
        }
        return new Input(List.copyOf(windows),widths);
    }

    private static Set<String> reference(List<List<RuntimePalette>> window) {
        var ids=new HashSet<Integer>();
        for(var c:window)for(var s:c)for(int i=0;i<64;i++)ids.add(s.get(i));
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var names=new HashSet<String>();
        for(int id:ids)names.add(((StringTag)registry.encode(id)).value());
        return names;
    }

    public static void main(String[] args)throws Exception {
        var input=input();
        var facts=FeatureFacts.open(Path.of(args[0]));
        var schedule=facts.schedule(ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld")).possibleBiomes());
        var sha=MessageDigest.getInstance("SHA-256"); long checked=0;
        for(var window:input.windows) {
            var reference=reference(window); var actual=StockDecorator.presentBiomes(window,SECTIONS);
            if(!actual.equals(reference))throw new AssertionError("observed ids differ");
            var expected=schedule.forBiomes(reference); var got=schedule.forBiomes(actual);
            if(!expected.equals(got))throw new AssertionError("schedule differs");
            for(var entry:got){checked++;sha.update((entry+"\n").getBytes(StandardCharsets.UTF_8));}
        }
        System.out.printf("windows=%d sections_per_width=%s checked_ranks=%d sha256=%s%n",
            input.windows.size(),Arrays.toString(input.widths),checked,HexFormat.of().formatHex(sha.digest()));
        var meter=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        meter.setThreadAllocatedMemoryEnabled(true);meter.setThreadCpuTimeEnabled(true);
        long[] wall=new long[31],cpu=wall.clone(),alloc=wall.clone();
        for(int r=-32;r<31;r++) {
            long sum=0,t=System.nanoTime(),c=meter.getCurrentThreadCpuTime(),a=meter.getCurrentThreadAllocatedBytes();
            for(int repeat=0;repeat<32;repeat++)for(var window:input.windows)
                sum+=StockDecorator.presentBiomes(window,SECTIONS).hashCode();
            if(r>=0){wall[r]=System.nanoTime()-t;cpu[r]=meter.getCurrentThreadCpuTime()-c;alloc[r]=meter.getCurrentThreadAllocatedBytes()-a;}
            witness=sum;
        }
        Arrays.sort(wall);Arrays.sort(cpu);Arrays.sort(alloc);
        System.out.printf(Locale.ROOT,"wall_p50=%.4f cpu_p50=%.4f p95=%.4f bytes=%d witness=%d repeats=32%n",
            wall[15]/1e6,cpu[15]/1e6,wall[29]/1e6,alloc[15],witness);
    }
}
