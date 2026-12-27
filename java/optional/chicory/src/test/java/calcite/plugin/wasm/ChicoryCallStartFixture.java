package calcite.plugin.wasm;

import calcite.plugin.CalciteV1;
import calcite.plugin.CalciteV1Core;
import calcite.plugin.CalciteV1DataService;
import calcite.plugin.CalciteV1LoaderPreview;
import calcite.plugin.CalciteV1ManifestDigest;
import calcite.plugin.CalciteV1ManifestOrder;
import calcite.plugin.CalciteV1PluginRuntime;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

/** CAL-3233 raw-clock subset, actual existing trusted echo guest and actual host guard. */
public final class ChicoryCallStartFixture {
    private static final String ID="call-start";
    private static final long DELAY=100_000_000L;
    private record Seen(long began,long entry,long beforeGuest,long cpuStart,long cpuBefore,byte[] output,int logs,String failure){}
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}

    public static void main(String[] args)throws Exception {
        run(HexFormat.of().parseHex(Files.readString(Path.of("fixtures/echo.hex")).replaceAll("\\s","")));
    }
    public static void run(byte[] module)throws Exception {
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(module))
                .equals("9d5344fd6ac9436267ad209a3047139baec0372c72d14df665e7ef5b1b8fc5b4"),"trusted fixture bytes");
        var baseline=exercise(module,false,false);
        var candidate=exercise(module,true,true);
        var unmeasured=exercise(module,true,false);
        check(baseline.size()==3&&candidate.size()==3&&unmeasured.size()==3,"three ordinary turns per backend");
        for(int i:new int[]{0,2}){
            check(Arrays.equals(candidate.get(i).output,baseline.get(i).output)&&candidate.get(i).logs==baseline.get(i).logs
                    &&candidate.get(i).failure==null,"fresh real return");
            check(Arrays.equals(unmeasured.get(i).output,baseline.get(i).output)&&unmeasured.get(i).logs==baseline.get(i).logs
                    &&unmeasured.get(i).failure==null,"fresh unmeasured return");
        }
        var old=baseline.get(1);var timed=candidate.get(1);
        check(old.beforeGuest-old.began>=DELAY&&timed.beforeGuest-timed.began>=DELAY,"same pre-store delay");
        check(old.output.length>0&&old.logs==1&&old.failure==null,"fuel-only default unchanged");
        check(timed.output.length==0&&timed.logs==0&&timed.failure!=null,"aged guard fault before guest");
        check(old.cpuStart==-1&&old.cpuBefore==-1,"default did not request CPU sampling");
        checkDiagnostic(timed);
        var unavailable=unmeasured.get(1);
        check(unavailable.cpuStart==-1&&unavailable.cpuBefore==-1&&unavailable.output.length==0&&unavailable.logs==0
                &&"plugin call wall budget exceeded".equals(unavailable.failure),"unavailable CPU fallback, same wall gate");
        check(ChicoryEndpoint.rawStoppedWords(11_500_000,10_000_000,11_500_000,50_000_000)
                .equals("ran past its 10 ms budget: 11.500000 ms on the CPU, 11.500000 ms on the wall clock"),"source CPU words");
        check(ChicoryEndpoint.rawStoppedWords(100_000,10_000_000,62_000_000,50_000_000)
                .equals("62.000000 ms on the wall clock / 50 ms, 0.100000 ms on the CPU"),"source wall words");
        check(ChicoryEndpoint.rawStoppedWords(7_000_000,10_000_000,50_000_000,50_000_000)
                .equals("ran past its 10 ms budget: 7.000000 ms on the CPU, 50.000000 ms on the wall clock"),"source boundary words");
        check(candidate.get(2).began>timed.beforeGuest,"new invocation start after fault");
        System.out.println("CAL-3233 raw clock: 2/2 fresh candidate echo results exact, delayed default returned, "
                +"aged candidate stopped before guest, anchor retired and next call fresh; unmeasured CPU uses generic wall reason; ordinary fuel unchanged. Actual diagnostic: "+timed.failure);
    }

    private static void checkDiagnostic(Seen row){
        if(row.cpuStart<0||row.cpuBefore<0){
            check(row.failure.equals("plugin call wall budget exceeded"),"unavailable CPU must not invent times");
            return;
        }
        var wall=java.util.regex.Pattern.compile("([0-9]+\\.[0-9]{6}) ms on the wall clock / 50 ms, ([0-9]+\\.[0-9]{6}) ms on the CPU").matcher(row.failure);
        var cpu=java.util.regex.Pattern.compile("ran past its 10 ms budget: ([0-9]+\\.[0-9]{6}) ms on the CPU, ([0-9]+\\.[0-9]{6}) ms on the wall clock").matcher(row.failure);
        double wallMs,cpuMs;
        if(wall.matches()){wallMs=Double.parseDouble(wall.group(1));cpuMs=Double.parseDouble(wall.group(2));check(cpuMs<=10,"wall branch spent CPU");}
        else if(cpu.matches()){cpuMs=Double.parseDouble(cpu.group(1));wallMs=Double.parseDouble(cpu.group(2));check(cpuMs>10||wallMs<=50,"CPU words branch");}
        else throw new AssertionError("measured diagnostic missing: "+row.failure);
        check(wallMs>=100&&(long)Math.rint(wallMs*1e6)>=row.beforeGuest-row.began-1,"actual wall clock, same guard start");
        check(cpuMs>=0&&(long)Math.rint(cpuMs*1e6)>=row.cpuBefore-row.cpuStart-1,"actual CPU clock, same guard start");
    }

    @SuppressWarnings("try")
    private static List<Seen> exercise(byte[] wasm,boolean timed,boolean measureCpu)throws Exception {
        var data=Files.createTempDirectory("calcite-call-start");
        var seen=new ArrayList<Seen>();var errors=new ArrayList<String>();
        var retained=new ArrayList<CalciteV1Core>();
        var factory=timed?ChicoryEndpoint.rawTimedModule(ID,wasm):ChicoryEndpoint.module(ID,wasm);
        var delayed=(CalciteV1PluginRuntime.Factory)()->{
            var backend=factory.open();
            return new CalciteV1PluginRuntime.Module(){
                @Override public int abiVersion()throws Exception{return backend.abiVersion();}
                @Override public boolean bind()throws Exception{return backend.bind();}
                @Override public boolean measureCallThreadCpu(){return measureCpu&&backend.measureCallThreadCpu();}
                @Override public int onLoad(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{
                    check(System.nanoTime()-core.managedCallStartNanos()>=0,"real load anchor");
                    return backend.onLoad(token,core);
                }
                @Override public int onCall(CalciteV1.ContextToken token,int kind,long target,int count,CalciteV1Core core)throws Exception{
                    long began=core.managedCallStartNanos(),cpuStart=core.managedCallCpuStartNanos(),entry=System.nanoTime();
                    check(entry-began>=0,"guard starts before store");
                    if(target==2)while(System.nanoTime()-entry<DELAY){
                        LockSupport.parkNanos(DELAY-(System.nanoTime()-entry));
                    }
                    long before=System.nanoTime(),cpuBefore=cpuStart<0?-1:CalciteV1Core.currentThreadCpuNanos();String failure=null;
                    try{return backend.onCall(token,kind,target,count,core);}
                    catch(RuntimeException e){failure=e.getMessage();throw e;}
                    finally{
                        if(target!=0)seen.add(new Seen(began,entry,before,cpuStart,cpuBefore,core.output(),core.logs().size(),failure));
                        retained.add(core);
                    }
                }
                @Override public int onUnload(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{
                    check(System.nanoTime()-core.managedCallStartNanos()>=0,"real unload anchor");
                    return backend.onUnload(token,core);
                }
                @Override public void close()throws Exception{backend.close();}
            };
        };
        try(var host=new CalciteV1PluginRuntime(data,new CalciteV1DataService.Owners(){
                @Override public UUID player(long h){return null;}
                @Override public String world(long h){return null;}
            },h->null,null,new CalciteV1LoaderPreview.Target(1,779,1),
                new CalciteV1LoaderPreview.OperatorPolicy(Set.of(ID),Map.of(),CalciteV1LoaderPreview.Budgets.defaults()),
                1,4,Duration.ofSeconds(30),errors::add)){
            var candidate=new CalciteV1PluginRuntime.Candidate(new CalciteV1LoaderPreview.Descriptor(ID,1,1,List.of(779L),List.of()),
                    new CalciteV1ManifestOrder.Manifest(ID,new CalciteV1ManifestDigest.Version(1,0,0,""),List.of()),delayed);
            check(host.load(candidate).enabled(),"same trusted host admission");
            byte[] input="call start proof".getBytes(StandardCharsets.UTF_8);
            // One baseline process executes warm ordinary calls before the candidate comparison.
            if(!timed)for(int i=0;i<8;i++)check(host.call(ID,CalciteV1.Scope.GLOBAL,0,0,input)==0,"warm echo");
            check(host.call(ID,CalciteV1.Scope.GLOBAL,0,1,input)==0,"first fresh echo");
            check(host.call(ID,CalciteV1.Scope.GLOBAL,0,2,input)==(timed?-19:0),"aged call guard result");
            check(host.call(ID,CalciteV1.Scope.GLOBAL,0,3,input)==0,"fresh next echo");
            for(var core:retained){
                try{core.managedCallStartNanos();throw new AssertionError("retired clock anchor exposed");}
                catch(IllegalStateException expected){check(expected.getMessage().contains("not live"),"retired anchor");}
                try{core.managedCallCpuStartNanos();throw new AssertionError("retired CPU anchor exposed");}
                catch(IllegalStateException expected){check(expected.getMessage().contains("not live"),"retired CPU anchor");}
            }
            check(host.plugins().getFirst().enabled(),"one candidate fault follows same fault policy");
            check(errors.stream().anyMatch(s->s.contains("callback failed"))==timed,"same owner fault report");
            if(timed)check(errors.stream().anyMatch(s->s.endsWith(seen.get(1).failure)),"actual diagnostic reaches owner fault log");
        }finally{try(var paths=Files.walk(data)){for(var path:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(path);}}
        return seen;
    }
}
