package calcite.plugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native isolation Guard.settle chooses its budget fault before a backend's negative return.
 * Exercise actual trusted cohort service loans and fault history, not a standalone clock formula. */
public final class CalciteV1BudgetFaultSettlementTest {
    private static void eq(Object got,Object expected){
        if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("native-fault-verdict");
        var clock=new AtomicLong();
        var rawCalls=new int[1];
        var stderr=new ByteArrayOutputStream();
        var prior=System.err;
        var tasks=new CalciteV1GlobalTaskService(4);
        var statuses=new ArrayList<Integer>();
        try(var log=new PrintStream(stderr,true,StandardCharsets.UTF_8);
            var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                public UUID player(long h){return null;}public String world(long h){return null;}
            });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                    new CalciteV1PermissionService(h->null,null),data,tasks),null,clock::get)){
            System.setErr(log);
            eq(host.loadTrusted("raw",1,1,()->new CalciteV1PluginRuntime.Module(){
                public int abiVersion(){return 0x10001;}
                public boolean rawTickBudget(){return true;}
                public int onLoad(CalciteV1.ContextToken ctx,CalciteV1Core core){
                    return core.dispatch(74,ctx,new byte[8],39,1,0);
                }
                public int onCall(CalciteV1.ContextToken ctx,int kind,long target,int len,CalciteV1Core core){
                    eq(kind,0);
                    var n=++rawCalls[0];
                    var mem=new byte[]{12,0,0,0,0,0,0,0,0,0,0,0};
                    if(n==5){
                        // Four earlier faults, not five. This real callback must still run.
                        return core.dispatch(7,ctx,mem,0,1);
                    }
                    eq(core.dispatch(90,ctx,mem,0,0,1,0,77,0,4,4),0);
                    eq(core.dispatch(7,ctx,mem,0,1),0);
                    core.lastError("backend conflict "+n);
                    return switch(n){
                        case 1 -> {clock.addAndGet(9_000_000L);yield -12;}
                        case 2 -> {clock.addAndGet(10_500_000L);yield -12;}
                        case 3 -> {clock.addAndGet(10_500_000L);yield 0;}
                        case 4 -> {clock.addAndGet(10_000_000L);yield -12;}
                        case 6 -> {clock.addAndGet(10_500_000L);yield -1;}
                        default -> throw new AssertionError("retired backend reentered");
                    };
                }
                public void close(){}
            },0).status(),0);
            eq(host.loadTrusted("ordinary",1,1,()->new CalciteV1PluginRuntime.Module(){
                int entered;
                public int abiVersion(){return 0x10001;}
                public int onLoad(CalciteV1.ContextToken ctx,CalciteV1Core core){
                    return core.dispatch(74,ctx,new byte[8],39,1,0);
                }
                public int onCall(CalciteV1.ContextToken ctx,int kind,long target,int len,CalciteV1Core core){
                    if(++entered==1){
                        core.lastError("ordinary conflict");
                        clock.addAndGet(10_500_000L);
                        return -12;
                    }
                    return 0;
                }
                public void close(){}
            },0).status(),0);
            host.start(0);
            for(int t=1;t<=8;t++){
                var deliveries=host.tick(t,t);
                for(var d:deliveries)if(d.plugin().equals("raw")){
                    statuses.add(d.status());
                    if(d.status()<0)eq(d.output().length,0);
                    else eq(Arrays.toString(d.output()),"[12]");
                    eq(d.fault(),Optional.empty());
                }
                if(t==1)eq(deliveries.stream().filter(d->d.plugin().equals("ordinary")).findFirst().orElseThrow().status(),-12);
                eq(tasks.ready(t+1),List.of()); // no proposal from any failed callback survived
            }
            eq(rawCalls[0],6);
            eq(statuses,List.of(-12,-15,-15,-12,0,-15));
        }finally{
            System.setErr(prior);
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        var lines=stderr.toString(StandardCharsets.UTF_8).lines().filter(s->s.startsWith("plugin raw callback returned")).toList();
        eq(lines,List.of(
                "plugin raw callback returned -12: backend conflict 1",
                "plugin raw callback returned -15: 10.500000 ms / 10 ms",
                "plugin raw callback returned -15: 10.500000 ms / 10 ms",
                "plugin raw callback returned -12: backend conflict 4",
                "plugin raw callback returned -15: 10.500000 ms / 10 ms"));
        eq(stderr.toString(StandardCharsets.UTF_8).lines().filter(s->s.contains("ordinary conflict")).count(),1L);
        eq(stderr.toString(StandardCharsets.UTF_8).lines().filter(s->s.equals("plugin raw disabled after repeated faults")).count(),1L);
        System.out.println("native fault precedence: 5 settled faults, exactly one diagnostic per entered callback; exact boundary, transactional rollback, actual fifth-fault retirement, ordinary host unchanged");
    }
}
