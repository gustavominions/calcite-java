package calcite.plugin;

import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Actual ABI scheduler callbacks under the existing trusted cohort's shared raw clock.
 * Native loader.fire / services.Scheduler.put_back: skipped one-shots retain their original
 * schedule, repeats advance, and an entered fault is never mistaken for a skipped callback. */
public final class CalciteV1SharedTaskBudgetTest {
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static abstract class Module implements CalciteV1PluginRuntime.Module {
        public int abiVersion(){return 0x10001;}
        public void close(){}
        public int onLoad(CalciteV1.ContextToken ctx,CalciteV1Core core){
            return core.dispatch(74,ctx,new byte[8],39,1,0);
        }
    }
    private static long schedule(CalciteV1Core core,CalciteV1.ContextToken ctx,int callback,int period){
        var memory=ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        memory.putInt(0,callback);
        eq(core.dispatch(90,ctx,memory.array(),0,0,1,period,callback,0,4,4),0);
        // Capture bytes live on the scheduler; mutation of the caller buffer cannot affect them.
        memory.putInt(0,0xf00d);
        return memory.getLong(4);
    }
    private static int input(CalciteV1Core core,CalciteV1.ContextToken ctx,int len){
        eq(len,4);
        var bytes=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        eq(core.dispatch(6,ctx,bytes.array(),0,4),4);
        return bytes.getInt(0);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("shared-task-budget");
        var clock=new AtomicLong();
        var observed=new ArrayList<String>();
        var now=new int[1];
        var handles=new LinkedHashMap<Integer,Long>();
        var tasks=new CalciteV1GlobalTaskService(8);
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,tasks),null,clock::get)){
            eq(host.loadTrusted("sender",33,1,()->new Module(){
                public int onCall(CalciteV1.ContextToken ctx,int kind,long target,int len,CalciteV1Core core){
                    if(now[0]!=1)return 0;
                    byte[] payload=ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                            .put("receiver".getBytes(StandardCharsets.US_ASCII)).putInt(42).array();
                    eq(core.dispatch(93,ctx,payload,0,8,42,8,4),0);
                    return 0;
                }
            },0).status(),0);
            eq(host.loadTrusted("receiver",1,1,()->new Module(){
                public boolean rawTickBudget(){return true;}
                public int onCall(CalciteV1.ContextToken ctx,int kind,long target,int len,CalciteV1Core core){
                    if(kind==0){
                        if(now[0]==1){
                            for(int id:new int[]{101,102,103,104,105})
                                handles.put(id,schedule(core,ctx,id,id==105?3:0));
                        }else if(now[0]==3){
                            // A deferred one-shot still has its original live handle.
                            eq(core.dispatch(91,ctx,new byte[0],handles.get(103)),0);
                            handles.put(106,schedule(core,ctx,106,0));
                        }else if(now[0]==2)throw new AssertionError("hard-spent tick-start entered");
                        return 0;
                    }
                    eq(input(core,ctx,len),(int)target);
                    if(kind==3){
                        eq(now[0],2);eq(target,42L);
                        observed.add("mail:2");
                        clock.addAndGet(10_000_000L); // exactly used, not a fault
                        return 0;
                    }
                    eq(kind,2);
                    observed.add(target+":"+now[0]);
                    if(target==101){
                        eq(now[0],3);clock.addAndGet(10_000_000L);
                    }else if(target==102){
                        eq(now[0],4);schedule(core,ctx,999,0);
                        eq(core.dispatch(91,ctx,new byte[0],handles.get(104)),0);
                        clock.addAndGet(10_500_000L); // actually entered: fault, roll back, don't retry
                    }else if(target==104){
                        eq(core.dispatch(91,ctx,new byte[0],handles.get(102)),-3);
                    }
                    return 0;
                }
            },0).status(),0);
            eq(host.loadTrusted("other",1,1,()->new Module(){
                public int onCall(CalciteV1.ContextToken ctx,int kind,long target,int len,CalciteV1Core core){
                    if(kind==0&&now[0]==1)schedule(core,ctx,201,0);
                    if(kind==2){
                        eq(input(core,ctx,len),201);
                        observed.add(target+":"+now[0]);
                    }
                    return 0;
                }
            },0).status(),0);
            host.start(0);
            var taskStatuses=new ArrayList<String>();
            for(int t=1;t<=8;t++){
                now[0]=t;
                for(var d:host.tick(t,t)){
                    eq(d.fault(),Optional.empty());
                    if(d.kind()==2)taskStatuses.add(d.target()+":"+t+":"+d.status());
                }
                if(t==2)eq(tasks.ready(2),List.of(1L,2L,3L,4L)); // 105 advances to tick 5
                if(t==3)eq(tasks.ready(3),List.of(2L,4L)); // 103 cancelled, 101 spent the tick
                if(t==4)eq(tasks.ready(4),List.of(4L,7L)); // failed 102 did not cancel 104 or publish 999
                if(t==5)eq(tasks.ready(7),List.of()); // no repeat catch-up despite skipped tick 2
            }
            eq(observed,List.of("mail:2","201:2","101:3","102:4","104:5","106:5","105:5","105:8"));
            eq(taskStatuses,List.of("201:2:0","101:3:0","102:4:-15","104:5:0","106:5:0","105:5:0","105:8:0"));
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("shared cohort task budget: retained/cancelled original one-shot IDs, repeated next-period scheduling, faulted callback rollback, independent owner progress; 8 ticks");
    }
}
