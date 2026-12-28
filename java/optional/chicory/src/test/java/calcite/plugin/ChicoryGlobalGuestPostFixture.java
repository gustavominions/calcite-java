package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** Actual trusted Chicory ABI1.1 messages through committed calls and the real cohort barrier. */
public final class ChicoryGlobalGuestPostFixture {
    static byte[] fixture(String id)throws Exception{return HexFormat.of().parseHex(Files.readString(Path.of("fixtures",id+".hex")).replaceAll("\\s",""));}
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("chicory-global-post");var clock=new AtomicLong();
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;} public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)),
                null,()->clock.getAndAdd(130_000))){
            var sender=fixture("global-post");var receiver=fixture("global-post-receiver");
            check(host.loadTrusted("sender",1|1<<5,1,ChicoryEndpoint.module("sender",sender),0).status()==0,"explicit grant");
            check(host.loadTrusted("denied",1,1,ChicoryEndpoint.module("denied",sender),0).status()==0,"no cross-plugin grant");
            check(host.loadTrusted("receiver",0,1,ChicoryEndpoint.module("receiver",receiver),0).status()==0,"receiver");
            check(host.start(0).isEmpty(),"no start callbacks");
            var sent=host.tick(1,1);check(sent.size()==2&&sent.stream().allMatch(d->d.status()==0&&d.kind()==0),"first tick queues only");
            int next=0,self=0;int[] expected={70,70,70,70,20};
            for(int t=2;t<=6;t++){
                int got=0;
                for(var d:host.tick(t,t)){
                    check(d.fault().isEmpty(),"unexpected stopped guest "+d);
                    if(d.kind()==0){if(t==2)check(d.status()==-1,"negative callback rolled back");else check(d.status()==0,"ordinary tick");continue;}
                    check(d.kind()==3&&d.status()==0,"actual message kind");
                    var b=ByteBuffer.wrap(d.output()).order(ByteOrder.LITTLE_ENDIAN);
                    if(d.plugin().equals("receiver")){
                        check(d.target()==next&&b.getLong()==next&&b.getInt()==next&&!b.hasRemaining(),"ordered immutable payload "+next);next++;got++;
                    }else{
                        check((d.plugin().equals("sender")||d.plugin().equals("denied"))&&d.target()==0xffff_ffffL
                                &&b.getLong()==0xffff_ffffL&&!b.hasRemaining(),"self global empty payload");
                        self++;
                    }
                }
                check(got==expected[t-2],"native scoped split "+t+" "+got);
            }
            check(next==300&&self==2,"all retained mail and no failed/unauthorized sends");
            check(host.tick(7,7).stream().allMatch(d->d.kind()==0),"no replay or duplicate");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual ABI1.1 Chicory global messages, grant/rollback/FIFO, native 70/70/70/70/20 controlled mail timing");
    }
}
