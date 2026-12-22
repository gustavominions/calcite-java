package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.SavedRandomSequences;
import calcite.world.VanillaWorldRegistries;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

/** Run in clean JVMs with identical bundles. No profiler in the timed loop. */
public final class StockLootHotPathBenchmark {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int[] STATES=java.util.stream.Stream.of("stone","gravel","candle","oak_slab","wheat","potatoes","diamond_ore","melon")
            .mapToInt(s->R.blockStates().decode(new StringTag("minecraft:"+s))).toArray();
    private static final ThreadMXBean ALLOC=(ThreadMXBean)ManagementFactory.getThreadMXBean();
    private record Result(String digest,long elapsed,long allocated){}
    private static Result run(StockBlockLoot base,int count)throws Exception {
        var data=SavedRandomSequences.load(42,Optional.empty());
        var loot=base.withSequences(()->data);
        var digest=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(8);
        var forbidden=(java.util.random.RandomGenerator)()->{throw new AssertionError("wrong sequence");};
        long thread=Thread.currentThread().threadId(),before=ALLOC.getThreadAllocatedBytes(thread),start=System.nanoTime();
        for(int i=0;i<count;i++){
            var stacks=loot.drops(STATES[i%STATES.length],null,forbidden);
            digest.update((byte)stacks.size());
            for(var s:stacks){
                bytes.clear();bytes.putInt(s.item()).putInt(s.count());digest.update(bytes.array());
            }
        }
        long elapsed=System.nanoTime()-start,allocated=ALLOC.getThreadAllocatedBytes(thread)-before;
        digest.update(NbtCodec.writeNamed(new Named("",data.packed())));
        return new Result(HexFormat.of().formatHex(digest.digest()),elapsed,allocated);
    }
    public static void main(String[] args)throws Exception {
        var base=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        for(int i=0;i<3;i++)run(base,100_000);
        for(int i=0;i<5;i++){
            var r=run(base,200_000);
            System.out.printf("%s %.3f ms %.1f bytes/roll%n",r.digest,r.elapsed/1e6,r.allocated/200000.0);
        }
    }
}
