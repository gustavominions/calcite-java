package calcite.runtime;

import calcite.wire.PlayStatsPackets;
import calcite.world.StockItemData;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Existing stock inventory award calls, same counters on old/new Java, isolated owner CPU/alloc. */
public final class PlayerStatisticsCellsBench {
    private static final com.sun.management.ThreadMXBean MX=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final long THREAD=Thread.currentThread().threadId();
    private static final int OPS=250_000;
    private static final String[] BLOCKS={"minecraft:stone","minecraft:dirt","minecraft:grass_block","minecraft:sand"};
    private static final String[] ITEMS={"minecraft:paper","minecraft:stick","minecraft:stone","minecraft:diamond"};
    private static final String[] CUSTOM={"jump","drop","interact_with_crafting_table","interact_with_furnace"};
    private static final int[] ITEM_IDS=Arrays.stream(ITEMS).mapToInt(StockItemData::id).toArray();
    static{MX.setThreadAllocatedMemoryEnabled(true);}
    private static long sink;
    private record Sample(long cpu,long wall,long allocated){}
    private static Sample measure(Runnable f){
        long a=MX.getThreadAllocatedBytes(THREAD),c=MX.getCurrentThreadCpuTime(),w=System.nanoTime();f.run();
        return new Sample(MX.getCurrentThreadCpuTime()-c,System.nanoTime()-w,MX.getThreadAllocatedBytes(THREAD)-a);
    }
    private static void run(boolean scoring,int warm,int rounds)throws Exception{
        var stats=new PlayerStatistics(scoring);
        var owner=new StockPlayInventoryOwner(null,0,()->true);owner.bindStatistics(stats);
        for(int r=0;r<warm+rounds;r++){
            var sample=measure(()->{
                for(int i=0;i<OPS;i++){
                    int n=(i>>>2)&3;
                    switch(i&3){
                        case 0 -> owner.countMined(BLOCKS[n]);
                        case 1 -> owner.countUsed(ITEM_IDS[n]);
                        case 2 -> owner.countPickup(ITEM_IDS[n],(i&7)+1);
                        default -> owner.countCustom(CUSTOM[n]);
                    }
                    if((i&255)==0)sink=sink*31+stats.value("minecraft:mined",BLOCKS[n]);
                }
            });
            var packet=PlayStatsPackets.writeAward(stats.takeAward());var score=stats.takeScored();
            if(score.size()!=(scoring?OPS:0))throw new AssertionError("scored "+score.size());
            if(r>=warm){
                var hash=MessageDigest.getInstance("SHA-256");hash.update(packet);hash.update(stats.saveJson().getBytes(StandardCharsets.UTF_8));
                for(var c:score){hash.update(c.stat().getBytes(StandardCharsets.UTF_8));hash.update(c.increment().orElseThrow().byteValue());}
                System.out.printf(Locale.ROOT,"%s\t%.6f\t%.6f\t%d\t%s\t%s%n",scoring?"scoring":"ordinary",sample.cpu/1e6,sample.wall/1e6,
                        sample.allocated,HexFormat.of().formatHex(hash.digest()),Long.toUnsignedString(sink));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        int warm=Integer.parseInt(args[0]),rounds=Integer.parseInt(args[1]);
        run(false,warm,rounds);run(true,warm,rounds);
    }
}
