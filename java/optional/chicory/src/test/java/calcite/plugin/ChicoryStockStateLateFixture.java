package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Actual Chicory ABI1.23 and cohort host, existing controlled raw wall clock. */
public final class ChicoryStockStateLateFixture {
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static final long NORMAL=2L<<32|80,OBSERVE=4L<<32|80;
    private record Heard(long tick,long target,long cause,Object before,Object after){}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static Object scalar(Tag value){return value instanceof LongTag l?l.value():((StringTag)value).value();}
    static CalciteV1CohortHost.StockNotice state(int cause,long before,long after){
        return new CalciteV1CohortHost.StockNotice(80,Map.of("world",new LongTag(WORLD),"what",new IntTag(2),
                "cause",new IntTag(cause),"before",new LongTag(before),"after",new LongTag(after)));
    }
    static CalciteV1CohortHost.StockNotice rule(String rule,String before,String after){
        return new CalciteV1CohortHost.StockNotice(81,Map.of("rule",new StringTag("minecraft:"+rule),
                "cause",new IntTag(0),"before",new StringTag(before),"after",new StringTag(after)));
    }
    static CalciteV1PluginRuntime.Factory controlled(String id,byte[] wasm,AtomicLong clock,List<Heard> heard,boolean timed){
        var manifest=new CalciteV1LoaderPreview.Descriptor(id,1,23,List.of(779L),List.of("events"));
        var factory=timed?ChicoryEndpoint.stockWorldStateRawTimedModule(manifest,wasm):ChicoryEndpoint.stockWorldStateModule(manifest,wasm);
        return ()->{
            var backend=factory.open();
            return new CalciteV1PluginRuntime.Module(){
                long tick;
                public int abiVersion()throws Exception{return backend.abiVersion();}
                public boolean bind()throws Exception{return backend.bind();}
                public int requiredImportMinor(){return backend.requiredImportMinor();}
                public boolean stockWorldStateProfile(){return backend.stockWorldStateProfile();}
                public String stockWorldStateOwnerId(){return backend.stockWorldStateOwnerId();}
                public long stockWorldStateRequestedGrants(){return backend.stockWorldStateRequestedGrants();}
                public boolean rawTickBudget(){return backend.rawTickBudget();}
                public boolean measureCallThreadCpu(){return backend.measureCallThreadCpu();}
                public int onLoad(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{return backend.onLoad(token,core);}
                public int onCall(CalciteV1.ContextToken token,int kind,long target,int len,CalciteV1Core core)throws Exception{
                    int status=backend.onCall(token,kind,target,len,core);
                    check(status==0,"real guest status "+status);
                    var f=((CompoundTag)NbtCodec.readNetwork(core.output())).children();
                    if(target==39){
                        tick=((LongTag)f.get("tick")).value();
                        if(timed&&(tick==1||tick==2||tick==6))clock.addAndGet(10_000_000);
                    }else{
                        heard.add(new Heard(tick,target,((IntTag)f.get("cause")).value(),scalar(f.get("before")),scalar(f.get("after"))));
                        // This route actually ran; crossing the budget faults it, and only the
                        // later priority must be retained, never the failed normal callback.
                        if(timed&&tick==4&&target==NORMAL)clock.addAndGet(11_000_000);
                    }
                    return status;
                }
                public int onUnload(CalciteV1.ContextToken token,CalciteV1Core core)throws Exception{return backend.onUnload(token,core);}
                public void close()throws Exception{backend.close();}
            };
        };
    }
    static void barrier(CalciteV1CohortHost host,long tick,CalciteV1CohortHost.StockNotice... notices){
        host.beginTick(tick,tick);host.stockStateNotices(List.of(notices),tick);host.endTick(tick,tick);
    }
    static CalciteV1CohortHost host(Path root,AtomicLong clock,CalciteV1DataService data){
        return new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)),null,clock::get);
    }
    public static void main(String[] args)throws Exception{
        byte[] wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/stock-state-late.hex")).trim());
        Path root=Files.createTempDirectory("stock-state-late");
        var clock=new AtomicLong();var delayed=new ArrayList<Heard>();var immediate=new ArrayList<Heard>();
        var owners=new CalciteV1DataService.Owners(){public UUID player(long h){return null;} public String world(long h){return null;}};
        try(var data=new CalciteV1DataService(root,owners);var host=host(root,clock,data)){
            check(host.loadTrusted("delayed",1,1,controlled("delayed",wasm,clock,delayed,true),0).status()==0,"explicit timed admission");
            check(host.loadTrusted("immediate",1,1,controlled("immediate",wasm,clock,immediate,false),0).status()==0,"ordinary state admission");
            host.start(0);
            barrier(host,1,state(0,0,3),rule("drowning_damage","true","false"));
            barrier(host,2,state(3,3,1),rule("drowning_damage","false","true"),rule("mob_griefing","true","false"));
            check(delayed.isEmpty()&&immediate.size()==7,"skip only exhausted owner "+delayed+" "+immediate);
            barrier(host,3);
            check(delayed.equals(List.of(new Heard(3,NORMAL,3,0L,1L),new Heard(3,OBSERVE,3,0L,1L),
                    new Heard(3,81,0,"true","false"))),"coalesced first-before, last-cause and reverted-rule removal "+delayed);
            barrier(host,4,state(4,1,2));
            check(delayed.getLast().equals(new Heard(4,NORMAL,4,1L,2L)),"actual faulted route entered guest");
            barrier(host,5);
            check(delayed.getLast().equals(new Heard(5,OBSERVE,4,1L,2L))&&delayed.size()==5,
                    "only skipped priority retried, not faulted callback "+delayed);
            barrier(host,6,state(3,2,0));
            check(delayed.size()==5,"late event pending at retirement");
        }
        // Host replacement is the existing guest lifecycle boundary. Same textual ID
        // must not inherit a state notice held by the retired concrete backend.
        try(var data=new CalciteV1DataService(root,owners);var host=host(root,clock,data)){
            check(host.loadTrusted("delayed",1,1,controlled("delayed",wasm,clock,delayed,true),6).status()==0,"replacement owner");
            host.start(6);barrier(host,7);
            check(delayed.size()==5,"old owner epoch not delivered to replacement");
            barrier(host,8,state(0,0,1));
            check(delayed.size()==7,"new epoch receives fresh event only");
        }finally{try(var all=Files.walk(root)){for(var path:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("actual Chicory state notices: hard skip/coalesce, last cause, return-to-original, priority-only retry, fault not retried, host epoch isolation");
    }
}
