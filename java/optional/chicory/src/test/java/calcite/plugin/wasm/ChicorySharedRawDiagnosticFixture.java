package calcite.plugin.wasm;

import calcite.plugin.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Pattern;

/** Real already-pinned harmless echo interpreter, existing opt-in hard wall guard.
 * A held host fixture intentionally delays before the second store; it never runs guest
 * instructions past a deadline. Diagnose from the actual settled tick receipt. */
public final class ChicorySharedRawDiagnosticFixture {
    private record Stop(CalciteV1Core.RawTickTiming prior,long remaining,long elapsed,
                        long cpuBefore,String words,CalciteV1Core retired){}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void waitFrom(long anchor,long nanos){
        for(long left;(left=nanos-(System.nanoTime()-anchor))>0;)LockSupport.parkNanos(left);
    }
    public static void main(String[] args)throws Exception{
        run(HexFormat.of().parseHex(Files.readString(Path.of("fixtures/echo.hex")).replaceAll("\\s","")));
    }
    public static void run(byte[] bytes)throws Exception{
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                .equals("9d5344fd6ac9436267ad209a3047139baec0372c72d14df665e7ef5b1b8fc5b4"),"pinned ordinary echo fixture");
        var root=Files.createTempDirectory("chicory-shared-raw-diagnostic");
        var stopped=new Stop[1];boolean[] armed={false};int[] starts={0},ends={0};
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}
            public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)))){
            var factory=ChicoryEndpoint.rawTimedModule("receiver",bytes);
            var loaded=host.loadTrusted("receiver",1,1,()->{
                var actual=factory.open();
                return new CalciteV1PluginRuntime.Module(){
                    public int abiVersion()throws Exception{return actual.abiVersion();}
                    public boolean bind()throws Exception{return actual.bind();}
                    public boolean measureCallThreadCpu(){return actual.measureCallThreadCpu();}
                    public boolean rawTickBudget(){return actual.rawTickBudget();}
                    public int onLoad(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{
                        int status=actual.onLoad(token,core);
                        if(status<0)return status;
                        var mem=new byte[16];
                        check(core.dispatch(74,token,mem,39,1,0)==0,"trusted tick-start route");
                        return core.dispatch(74,token,mem,40,1,8);
                    }
                    public int onCall(CalciteV1.ContextToken token,int kind,long target,int len,CalciteV1Core core)throws Exception{
                        var prior=core.rawTickTiming();
                        check(prior!=null&&prior.budgetNanos()==10_000_000L&&prior.backstopNanos()==50_000_000L,
                                "actual shared clock receipt");
                        if((int)target==39){
                            starts[0]++;
                            check(prior.wallNanos()==0,"new raw tick has no prior calls");
                            int status=actual.onCall(token,kind,target,len,core);
                            if(armed[0])waitFrom(System.nanoTime(),2_000_000L);
                            return status;
                        }
                        check((int)target==40,"only two ordinary routes");
                        ends[0]++;
                        if(!armed[0])return actual.onCall(token,kind,target,len,core);
                        long remaining=core.rawTickBackstopNanos(),anchor=core.managedCallStartNanos(),cpuStart=core.managedCallCpuStartNanos();
                        check(prior.wallNanos()>=2_000_000L&&prior.wallNanos()<10_000_000L,
                                "actual earlier echo consumed "+prior.wallNanos());
                        check(remaining==50_000_000L-prior.wallNanos(),"unchanged hard wall deadline");
                        waitFrom(anchor,60_000_000L);
                        long before=System.nanoTime(),cpu=cpuStart<0?-1:CalciteV1Core.currentThreadCpuNanos();
                        try{
                            actual.onCall(token,kind,target,len,core);
                            throw new AssertionError("aged raw guard entered");
                        }catch(RuntimeException stoppedCall){
                            check(core.output().length==0&&core.logs().isEmpty(),"aged store did not enter guest");
                            stopped[0]=new Stop(prior,remaining,before-anchor,cpuStart<0||cpu<cpuStart?-1:cpu-cpuStart,
                                    stoppedCall.getMessage(),core);
                            throw stoppedCall;
                        }
                    }
                    public int onUnload(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{return actual.onUnload(token,core);}
                    public void close()throws Exception{actual.close();}
                };
            },0);
            check(loaded.status()==0,"actual trusted interpreter admitted");
            host.start(0);
            for(int t=1;t<=8;t++)host.tick(t,t); // warm the real echo JIT/service path
            armed[0]=true;
            for(int t=9;t<=12&&stopped[0]==null;t++)host.tick(t,t); // bounded noise tolerance
            check(stopped[0]!=null&&starts[0]>=9&&ends[0]>=8,"actual second raw store was held and refused");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        var stop=stopped[0];
        if(stop.prior.cpuNanos()<0||stop.cpuBefore<0){
            check(stop.words.equals("plugin call wall budget exceeded"),"no invented CPU diagnostics");
        }else{
            var wall=Pattern.compile("([0-9]+\\.[0-9]{6}) ms on the wall clock / 50 ms, ([0-9]+\\.[0-9]{6}) ms on the CPU").matcher(stop.words);
            var cpu=Pattern.compile("ran past its 10 ms budget: ([0-9]+\\.[0-9]{6}) ms on the CPU, ([0-9]+\\.[0-9]{6}) ms on the wall clock").matcher(stop.words);
            double wallMs,cpuMs;
            if(wall.matches()){wallMs=Double.parseDouble(wall.group(1));cpuMs=Double.parseDouble(wall.group(2));}
            else if(cpu.matches()){cpuMs=Double.parseDouble(cpu.group(1));wallMs=Double.parseDouble(cpu.group(2));}
            else throw new AssertionError("shared hard wall diagnostic: "+stop.words);
            check(Math.round(wallMs*1e6)>=stop.prior.wallNanos()+stop.elapsed-1,"cumulative real wall from one origin");
            check(Math.round(cpuMs*1e6)>=stop.prior.cpuNanos()+stop.cpuBefore-1,"cumulative real CPU");
        }
        try{stop.retired.rawTickTiming();throw new AssertionError("expired diagnostic leaked");}
        catch(IllegalStateException expected){check(expected.getMessage().contains("not live"),"stale loan refused");}
        System.out.println("native shared raw clock: actual echo entered first store, second refused before guest; cumulative wall/CPU, unchanged residual hard deadline: "+stop.words);
    }
}
