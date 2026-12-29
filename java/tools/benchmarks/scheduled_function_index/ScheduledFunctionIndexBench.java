import calcite.world.SavedScheduledFunctions;
import calcite.world.SavedScheduledFunctions.Callback;
import calcite.world.SavedScheduledFunctions.Kind;
import calcite.wire.NbtCodec;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.util.*;

/** Same actual SavedScheduledFunctions before/after; measures independent queue phases. */
public final class ScheduledFunctionIndexBench {
    private static final int N=16384, REPLACE=4096;
    private static final com.sun.management.ThreadMXBean MX=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final long THREAD=Thread.currentThread().threadId();
    private static final String[] NAMES=new String[N];
    private static final Callback[] CALLBACKS=new Callback[N];
    static{MX.setThreadAllocatedMemoryEnabled(true);for(int i=0;i<N;i++){
        NAMES[i]="fixture:q"+i;CALLBACKS[i]=new Callback(Kind.FUNCTION,NAMES[i]);
    }}
    private record Sample(long cpu,long wall,long allocation){}
    private static Sample measure(Runnable run){
        long a=MX.getThreadAllocatedBytes(THREAD),c=MX.getCurrentThreadCpuTime(),w=System.nanoTime();
        run.run();return new Sample(MX.getCurrentThreadCpuTime()-c,System.nanoTime()-w,MX.getThreadAllocatedBytes(THREAD)-a);
    }
    private static SavedScheduledFunctions fresh(){return SavedScheduledFunctions.load(Optional.empty());}
    private static long time(int n){return 20000L+(n*137L)%N;}
    private static String digest(SavedScheduledFunctions q)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(NbtCodec.writeNamed(new NbtCodec.Named("",q.packed()))));
    }
    private static long sink;
    private static void row(String phase,Sample s,String proof){System.out.printf(Locale.ROOT,"%s\t%.6f\t%.6f\t%d\t%s%n",phase,s.cpu/1e6,s.wall/1e6,s.allocation,proof);}
    private static void run(boolean emit)throws Exception{
        var q=fresh();
        var admission=measure(()->{for(int i=0;i<N;i++)q.schedule(NAMES[i],time(i),CALLBACKS[i]);});
        var selective=measure(()->{for(int i=0;i<REPLACE;i++){
            int at=(i*8191+61)&(N-1);
            if(q.remove(NAMES[at])!=1)throw new AssertionError();
            q.schedule(NAMES[at],40000+i,CALLBACKS[at]);
        }});
        if(q.ids().size()!=N)throw new AssertionError();
        String proof=emit?digest(q):"-";
        var drain=measure(()->q.runDue(50000,c->sink=sink*33+c.id().hashCode()));
        if(!q.packed().children().equals(fresh().packed().children()))throw new AssertionError();
        var bulk=fresh();
        for(int i=0;i<N;i++)bulk.schedule(i<N/2?"fixture:bulk":NAMES[i],time(i),CALLBACKS[i]);
        var clear=measure(()->{if(bulk.remove("fixture:bulk")!=N/2)throw new AssertionError();});
        if(emit){row("admission",admission,"-" );row("selective",selective,proof);row("drain",drain,Long.toUnsignedString(sink));row("bulk-clear",clear,digest(bulk));}
    }
    public static void main(String[] args)throws Exception{
        int warmup=Integer.parseInt(args[0]),rounds=Integer.parseInt(args[1]);
        for(int i=0;i<warmup;i++)run(false);
        sink=0;
        for(int i=0;i<rounds;i++)run(true);
    }
}
