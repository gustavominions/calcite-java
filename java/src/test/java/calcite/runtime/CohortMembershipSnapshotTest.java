package calcite.runtime;

import calcite.wire.PreparedCohortListener;
import java.lang.invoke.*;
import java.util.*;
import java.util.concurrent.*;

/** The list is a membership snapshot, not a snapshot of mutable Slot state. */
public final class CohortMembershipSnapshotTest {
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Throwable {
        Class<?> g=Class.forName("calcite.runtime.PreparedCohortService$Gates"),s=Class.forName("calcite.runtime.PreparedCohortService$Slot");
        var lookup=MethodHandles.privateLookupIn(g,MethodHandles.lookup());var sl=MethodHandles.privateLookupIn(s,MethodHandles.lookup());
        var make=lookup.findConstructor(g,MethodType.methodType(void.class));
        var add=lookup.findVirtual(g,"add",MethodType.methodType(s,PreparedCohortListener.Connection.class));
        var remove=lookup.findVirtual(g,"remove",MethodType.methodType(void.class,s));
        var snapshot=lookup.findVirtual(g,"snapshot",MethodType.methodType(List.class));
        var stop=lookup.findVirtual(g,"stop",MethodType.methodType(List.class));
        var sequence=sl.findVarHandle(s,"sequence",long.class);var finished=sl.findVarHandle(s,"finished",boolean.class);
        var owner=make.invoke();var members=new ArrayDeque<Object>();
        for(int i=0;i<4;i++)members.add(add.invoke(owner,(PreparedCohortListener.Connection)null));
        var initial=(List<?>)snapshot.invoke(owner);check(initial.equals(new ArrayList<>(members)),"initial order");
        finished.setVolatile(members.getFirst(),true);check((boolean)finished.getVolatile(initial.getFirst()),"mutable state visible");
        var ready=new CountDownLatch(1);var done=new CountDownLatch(1);var errors=new ConcurrentLinkedQueue<Throwable>();
        var reader=Thread.ofPlatform().start(()->{try{
            ready.countDown();
            while(done.getCount()!=0){
                var current=(List<?>)snapshot.invoke(owner);check(current.size()==3||current.size()==4,"partial membership");
                long prev=0;for(var slot:current){long id=(long)sequence.get(slot);check(id>prev,"order or duplicate");prev=id;}
            }
        }catch(Throwable t){errors.add(t);}});
        try {check(ready.await(5,TimeUnit.SECONDS),"reader start");
            for(int i=0;i<1000;i++){remove.invoke(owner,members.removeFirst());members.addLast(add.invoke(owner,(PreparedCohortListener.Connection)null));}
        }finally{done.countDown();reader.join();}
        check(errors.isEmpty(),"concurrent membership "+errors);check(((List<?>)snapshot.invoke(owner)).equals(new ArrayList<>(members)),"final membership");
        check((long)sequence.get(initial.getFirst())==1L&&(long)sequence.get(initial.getLast())==4L,"previous snapshot mutated");
        try{initial.clear();throw new AssertionError("mutable");}catch(UnsupportedOperationException expected){}
        check(((List<?>)stop.invoke(owner)).equals(new ArrayList<>(members)),"stop membership");
        check(add.invoke(owner,(PreparedCohortListener.Connection)null)==null,"stopped admission changed");
        System.out.println("Cohort membership: order, retained immutable snapshots, live slot state, concurrent add/remove, and stop");
    }
}
