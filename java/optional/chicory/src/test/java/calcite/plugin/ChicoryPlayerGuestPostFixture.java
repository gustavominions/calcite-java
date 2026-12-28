package calcite.plugin;

import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.world.StockSlashCommandsTcpTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual encrypted peer owner and committed guest routing. No new capability or external network. */
public final class ChicoryPlayerGuestPostFixture {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        byte[] bytes=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-post.hex")).replaceAll("\\s",""));
        var result=new java.util.concurrent.ConcurrentHashMap<Long,String>();
        var underlying=ChicoryEndpoint.module("posts",bytes);
        CalciteV1PluginRuntime.Factory recording=()->{
            var guest=underlying.open();
            return new CalciteV1PluginRuntime.Module(){
                public int abiVersion()throws Exception{return guest.abiVersion();}
                public boolean bind()throws Exception{return guest.bind();}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onLoad(t,core);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core core)throws Exception{
                    int status=guest.onCall(t,kind,target,length,core);
                    if(kind==3){
                        check(status==0&&t.scope()==CalciteV1.Scope.REGION.code(),"not an actual regional callback");
                        check(result.putIfAbsent(target,new String(core.output(),StandardCharsets.UTF_8))==null,"duplicate recipient");
                    }
                    return status;
                }
                public int onUnload(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onUnload(t,core);}
                public void close()throws Exception{guest.close();}
            };
        };
        if(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")==null){calcite.test.StandaloneSkip.missing("registry");return;}
        StockSlashCommandsTcpTest.runWithExtras(List.of(new CalciteV1CohortRuntime.Module("posts",1,1,recording)));
        check(result.equals(Map.of(11L,"Alex",12L,"Steve")),"actual current peer names "+result);
        var root=Files.createTempDirectory("chicory-net-post");
        try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
            public UUID player(long h){return null;}public String world(long h){return null;}
        });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(
                new CalciteV1PermissionService(h->null,null),data,new CalciteV1GlobalTaskService(1)))){
            check(host.loadTrusted("posts",1|1<<17,257,ChicoryEndpoint.module("posts",bytes),0).status()==0,"explicit channel fixture owner");
            host.start(0);
            long raw=CalciteV1.Handle.make(9,1,1).raw();
            var state=new CalciteV1AdmissionView.ConnectionState(raw);
            var peer=new CalciteV1AdmissionView.Net(raw,3).withState(state);
            check(host.customPayload(peer,"mod:mail",new byte[]{7,0,-1},0),"local committed channel");
            check(host.customPayload(peer,"mod:mail",new byte[]{-1,9},0),"local rejected channel");
            var posts=host.tick(1,1);
            check(posts.size()==1&&posts.getFirst().kind()==3&&posts.getFirst().status()==0
                    &&posts.getFirst().target()==0xffff_fffeL&&Arrays.equals(posts.getFirst().output(),new byte[]{7,0,-1}),"only successful NET callback posted immutable bytes");
            check(host.tick(2,2).isEmpty(),"no replay");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("ok: actual verified TCP peer regional callback identity and current location; successful-only local NET→global posts");
    }
}
