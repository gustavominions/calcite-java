package calcite.plugin;

import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Native controlled wall times, through actual opt-in Chicory backend and existing tick/fault owner. */
public final class RawGuestMailboxFixture {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void run(CalciteV1PluginRuntime.Factory sender,CalciteV1PluginRuntime.Factory rawReceiver)throws Exception{
        var root=Files.createTempDirectory("calcite-raw-mail");var clock=new AtomicLong();
        var observed=new ArrayList<Long>();
        CalciteV1PluginRuntime.Factory controlled=()->{
            var guest=rawReceiver.open();
            return new CalciteV1PluginRuntime.Module(){
                int ticks;
                public int abiVersion()throws Exception{return guest.abiVersion();}
                public boolean bind()throws Exception{return guest.bind();}
                public boolean rawTickBudget(){return guest.rawTickBudget();}
                public boolean measureCallThreadCpu(){return guest.measureCallThreadCpu();}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onLoad(t,core);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core core)throws Exception{
                    check(core.rawTickBackstopNanos()>0&&System.nanoTime()-core.managedCallStartNanos()>=0,"actual live raw anchor");
                    check(core.rawTickTiming()==null,"set clock cannot supply measured diagnostic receipt");
                    int status=guest.onCall(t,kind,target,length,core);
                    check(status==0,"guest callback actually ran");
                    if(kind==3){observed.add(target);clock.addAndGet(130_000);}
                    else if(++ticks==2)clock.addAndGet(2_000_000); // shared with earlier mail; proposal must fail
                    return status;
                }
                public int onUnload(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onUnload(t,core);}
                public void close()throws Exception{guest.close();}
            };
        };
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)),null,clock::get)){
            check(host.loadTrusted("sender",33,1,sender,0).status()==0,"explicit sender grant");
            check(host.loadTrusted("receiver",1,1,controlled,0).status()==0,"raw receiver admitted");
            host.start(0);
            int total=0,ordinaryBudgetFault=0;
            var lost=new ArrayList<Long>();
            int[] expected={0,70,77,77,70,70,70,70,70,70,56};
            for(int t=1;t<=expected.length;t++){
                int calls=0;
                for(var d:host.tick(t,t)){
                    check(d.fault().isEmpty(),"unexpected poisoned backend "+d);
                    if(!d.plugin().equals("receiver"))continue;
                    if(d.kind()==0){if(t==2&&d.status()==-15)ordinaryBudgetFault++;continue;}
                    check(d.kind()==3&&d.target()==total++,"native retained FIFO");
                    if(d.status()==-15){
                        lost.add(d.target());check(d.output().length==0,"faulted call output leaked");
                    }else{
                        var b=ByteBuffer.wrap(d.output()).order(ByteOrder.LITTLE_ENDIAN);
                        check(d.status()==0&&b.getLong()==d.target()&&b.getInt()==d.target()&&!b.hasRemaining(),"actual reply");
                    }
                    calls++;
                }
                check(calls==expected[t-1],"raw mail split tick "+t+" got "+calls);
            }
            check(total==700&&observed.size()==700&&lost.equals(List.of(146L,223L))&&ordinaryBudgetFault==1,"actual shared overrun accounting "+lost);
            check(host.tick(12,12).stream().allMatch(d->d.kind()==0&&d.status()==0),"all pending retired; next tick freshly runs");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual opt-in raw Chicory SharedCalls wall fallback; 700 FIFO, 2 crowded hard overruns + 1 ordinary shared rollback, raw anchors and fuel intact");
    }
}
