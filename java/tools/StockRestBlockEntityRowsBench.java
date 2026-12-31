package calcite.runtime;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
public class StockRestBlockEntityRowsBench {
    record Query(BlockPos pos,CompoundTag expected) {}
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[1]);
        if(args[0].equals("seed")){Files.createDirectories(root);StockRestBlockEntityRowsTest.seed(root);return;}
        var mx=(ThreadMXBean)ManagementFactory.getThreadMXBean();long thread=Thread.currentThread().threadId();
        mx.setThreadAllocatedMemoryEnabled(true);
        try(var held=new StockRestBlockEntityRowsTest.Opened(root)){
            var mixed=new ArrayList<Query>();var empty=new ArrayList<Query>();var dense=new ArrayList<Query>();
            for(int n=0;n<StockRestBlockEntityRowsTest.COUNTS.length;n++){
                var at=StockRestBlockEntityRowsTest.column(n);var full=held.level.full(at).orElseThrow().document();
                // All 9 physical holders equally represented for the mixed
                // cut; dense isolates the high-row actual native rest.
                var own=new ArrayList<Query>();for(int i=0;i<272;i++){
                    var pos=StockRestBlockEntityRowsTest.position(at,i);own.add(new Query(pos,StockRestBlockEntityRowsTest.scalar(full,pos)));
                }
                mixed.addAll(own);if(n==0)empty.addAll(own);if(n==8)dense.addAll(own);
            }
            for(var q:List.of(mixed,dense,empty))Collections.shuffle(q,new Random(42));
            for(String kind:List.of("mixed","dense","empty")){
                List<Query> q=switch(kind){case "mixed"->mixed;case "dense"->dense;default->empty;};
                int count=65536;
                for(int round=0;round<9;round++){
                    long sum=0,alloc=mx.getThreadAllocatedBytes(thread),cpu=mx.getCurrentThreadCpuTime(),start=System.nanoTime();
                    for(int i=0;i<count;i++){
                        Query ask=q.get(i%q.size());var actual=held.world.blockEntity(ask.pos).orElse(null);
                        if(actual!=ask.expected)throw new AssertionError("source identity");
                        boolean unique=held.world.uniqueBlockEntity(ask.pos,ask.expected);
                        if(unique!=(ask.expected!=null))throw new AssertionError("unique source");
                        if(actual!=null)sum+=actual.children().size();
                    }
                    long wall=System.nanoTime()-start,elapsedCpu=mx.getCurrentThreadCpuTime()-cpu,allocated=mx.getThreadAllocatedBytes(thread)-alloc;
                    if(round>=4)System.out.printf(Locale.ROOT,"%s\t%d\t%.6f\t%.6f\t%d\t%d%n",kind,round-3,wall/1e6,elapsedCpu/1e6,allocated,sum);
                }
            }
        }
    }
}
