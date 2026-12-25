package calcite.runtime;

import java.lang.invoke.*;
import java.lang.management.ManagementFactory;
import java.util.*;
import calcite.wire.PreparedCohortListener;

/** Measures actual private membership snapshots without real connections or auth changes. */
public final class CohortMembershipBench {
    static final Class<?> G,S;
    static final MethodHandle NEW,ADD,REMOVE,SNAPSHOT,STOP;
    static final VarHandle SEQUENCE,FINISHED;
    static {
        try {
            G=Class.forName("calcite.runtime.PreparedCohortService$Gates");S=Class.forName("calcite.runtime.PreparedCohortService$Slot");
            var l=MethodHandles.privateLookupIn(G,MethodHandles.lookup());var sl=MethodHandles.privateLookupIn(S,MethodHandles.lookup());
            NEW=l.findConstructor(G,MethodType.methodType(void.class));
            ADD=l.findVirtual(G,"add",MethodType.methodType(S,PreparedCohortListener.Connection.class));
            REMOVE=l.findVirtual(G,"remove",MethodType.methodType(void.class,S));
            SNAPSHOT=l.findVirtual(G,"snapshot",MethodType.methodType(List.class));
            STOP=l.findVirtual(G,"stop",MethodType.methodType(List.class));
            SEQUENCE=sl.findVarHandle(S,"sequence",long.class);FINISHED=sl.findVarHandle(S,"finished",boolean.class);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    static Object add(Object g)throws Throwable{return ADD.invoke(g,(PreparedCohortListener.Connection)null);}
    @SuppressWarnings("unchecked") static List<Object> snapshot(Object g)throws Throwable{return (List<Object>)SNAPSHOT.invoke(g);}
    static long sequence(Object slot){return (long)SEQUENCE.get(slot);}
    static void require(boolean v,String name){if(!v)throw new AssertionError(name);}
    static void check()throws Throwable{
        Object g=NEW.invoke();Object a=add(g),b=add(g);var first=snapshot(g);require(first.equals(List.of(a,b)),"initial order");
        FINISHED.setVolatile(a,true);require((boolean)FINISHED.getVolatile(snapshot(g).getFirst()),"live lifecycle");
        REMOVE.invoke(g,a);Object c=add(g);require(first.equals(List.of(a,b)),"old snapshot immutable");
        require(snapshot(g).equals(List.of(b,c)),"new snapshot order");
        try{first.clear();throw new AssertionError("mutable");}catch(UnsupportedOperationException expected){}
        require(((List<?>)STOP.invoke(g)).equals(List.of(b,c)),"stop membership");require(add(g)==null,"stopped add");
        REMOVE.invoke(g,b);require(snapshot(g).equals(List.of(c)),"remove after stop");
    }
    static long run(Object gates,int reads,ArrayDeque<Object> expected,int interval)throws Throwable{
        long sum=0;
        for(int r=0;r<reads;r++){
            if(r%interval==0){REMOVE.invoke(gates,expected.removeFirst());expected.addLast(add(gates));}
            List<Object> members=snapshot(gates);sum+=members.size()+sequence(members.getFirst())+sequence(members.getLast());
        }return sum;
    }
    public static void main(String[] args)throws Throwable{
        check();int n=Integer.parseInt(args[0]),reads=Integer.parseInt(args[1]),interval=Integer.parseInt(args[2]);
        Object gates=NEW.invoke();var curr=new ArrayDeque<Object>();for(int i=0;i<n;i++)curr.add(add(gates));
        long digest=0;for(int i=0;i<8;i++)digest^=run(gates,reads,curr,interval);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
        var wall=new long[12];var cpu=new long[12];var alloc=new long[12];
        for(int i=0;i<12;i++){
            long w=System.nanoTime(),c=bean.getCurrentThreadCpuTime(),a=bean.getThreadAllocatedBytes(tid);
            digest^=run(gates,reads,curr,interval);wall[i]=System.nanoTime()-w;cpu[i]=bean.getCurrentThreadCpuTime()-c;alloc[i]=bean.getThreadAllocatedBytes(tid)-a;
        }
        require(snapshot(gates).equals(new ArrayList<>(curr)),"membership witness");Arrays.sort(wall);Arrays.sort(cpu);Arrays.sort(alloc);
        System.out.printf(Locale.ROOT,"members=%d reads=%d churn_every=%d wall_ms=%.6f cpu_ms=%.6f alloc=%d digest=%016x%n",n,reads,interval,(wall[5]+wall[6])/2e6,(cpu[5]+cpu[6])/2e6,(alloc[5]+alloc[6])/2,digest);
    }
}
