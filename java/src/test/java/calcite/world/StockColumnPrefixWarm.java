package calcite.world;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

/** Actual base material column owner with reused stock model per seed.
 * The exact native wire comparator is deliberately outside the timer. */
public final class StockColumnPrefixWarm {
    record Cut(NoiseTerrain model,int x,int z,NoiseTerrain.Level level){}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static Cut[] cuts(Path input)throws Exception{
        var models=new LinkedHashMap<Long,NoiseTerrain>();
        var lines=Files.readAllLines(input);
        var cuts=new Cut[lines.size()];
        for(int i=0;i<cuts.length;i++){
            var row=lines.get(i).split("\t");
            long seed=Long.parseLong(row[0]);
            var model=models.computeIfAbsent(seed,s->new NoiseTerrain("overworld",s));
            cuts[i]=new Cut(model,Integer.parseInt(row[1]),Integer.parseInt(row[2]),
                    new NoiseTerrain.Level(Integer.parseInt(row[3]),Integer.parseInt(row[4])));
        }
        check(models.size()==7&&cuts.length==392,"wrong stock workload");
        return cuts;
    }
    private static NoiseTerrain.Column[] run(Cut[] cuts){
        var rows=new NoiseTerrain.Column[cuts.length];
        for(int i=0;i<cuts.length;i++){
            var c=cuts[i];
            rows[i]=c.model().column(c.x(),c.z(),c.level());
        }
        return rows;
    }
    private static void exact(byte[] nativeBytes,NoiseTerrain.Column[] rows){
        var b=ByteBuffer.wrap(nativeBytes);
        for(var c:rows){
            check(b.getInt()==c.height()&&b.getInt()==c.minY(),"extent differs");
            for(int y=c.minY();y<c.minY()+c.height();y++)check(b.getInt()==c.state(y),"material differs");
            for(int i=0;i<6;i++)check(b.getInt()==(i<2?c.worldSurface():c.oceanFloor()),"height differs");
        }
        check(!b.hasRemaining(),"unexpected native suffix");
    }
    public static void main(String[] args)throws Exception{
        var cuts=cuts(Path.of(args[0]));
        byte[] expected=Files.readAllBytes(Path.of(args[1]));
        var thread=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var process=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
        check(thread.isCurrentThreadCpuTimeSupported()&&thread.isThreadAllocatedMemorySupported(),"unavailable counters");
        thread.setThreadCpuTimeEnabled(true);thread.setThreadAllocatedMemoryEnabled(true);
        exact(expected,run(cuts));
        long start=System.nanoTime(),c0=process.getProcessCpuTime();
        for(int i=0;i<30;i++)exact(expected,run(cuts));
        System.out.printf("warm\t30\t%d\t%d%n",System.nanoTime()-start,process.getProcessCpuTime()-c0);
        for(int i=0;i<7;i++){
            long p=process.getProcessCpuTime(),a=thread.getCurrentThreadAllocatedBytes(),
                    c=thread.getCurrentThreadCpuTime(),t=System.nanoTime();
            var made=run(cuts);
            long wall=System.nanoTime()-t,main=thread.getCurrentThreadCpuTime()-c,
                    alloc=thread.getCurrentThreadAllocatedBytes()-a,proc=process.getProcessCpuTime()-p;
            exact(expected,made);
            System.out.printf("sample\t%d\t%d\t%d\t%d\t%d%n",i+1,wall,main,proc,alloc);
        }
        exact(expected,run(cuts));
    }
}
