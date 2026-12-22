package calcite.plugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class CalciteV1ProviderLossTest {
    private static final long PLAYER = CalciteV1.Handle.make(1, 0, 1).raw();
    private static final long GRANTS = (1L << 10) | 1, FEATURES = (1L << 4) | 1;

    private static void require(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }

    private static CalciteV1PluginRuntime.Module plugin(boolean policy) {
        return new CalciteV1PluginRuntime.Module() {
            public int abiVersion() { return 0x10001; }
            public int onLoad(CalciteV1.ContextToken t, CalciteV1Core host) {
                var mem = new byte[32];
                int claim = host.dispatch(99,t,mem,12,0,0,1,policy ? 10 : 1,16);
                if (claim != 0) return claim;
                if (policy) return host.dispatch(74,t,mem,39,1,0);
                for (int i=0; i<3; i++) {
                    String name = switch (i) { case 0 -> "ranks.open"; case 1 -> "ranks.secret"; default -> "ranks.public"; };
                    byte[] node = name.getBytes(StandardCharsets.UTF_8);
                    int status = host.dispatch(i==2 ? 171 : 83,t,node,0,node.length,i==1 ? 5 : 0);
                    if (status!=0) return status;
                }
                return 0;
            }
            public int onCall(CalciteV1.ContextToken t, int kind, long target, int length, CalciteV1Core host) {
                return policy ? -1 : 0;
            }
            public void close() {}
        };
    }

    // Command projection and permission_check must reach the same policy.
    private static void check(CalciteV1PermissionService permissions,String node,boolean expected) {
        require(permissions.allows(PLAYER,node)==expected,"command: "+node);
        var token = CalciteV1.ContextToken.make(CalciteV1.Scope.GLOBAL,false,1,0);
        var invocation = new CalciteV1.Invocation(token,GRANTS,FEATURES);
        byte[] bytes=node.getBytes(StandardCharsets.UTF_8);
        try (var loan=permissions.begin(invocation,"caller")) {
            require(loan.dispatch(84,token,bytes,PLAYER,0,bytes.length)==(expected?1:0),"permission_check: "+node);
        }
    }

    private static void run(boolean fallback) throws Exception {
        var providers=fallback ? new CalciteV1Providers(true) : new CalciteV1Providers();
        var level=new AtomicInteger();
        var vote=new AtomicInteger(0);
        var permissions=new CalciteV1PermissionService(h -> h==PLAYER
                ? new CalciteV1PermissionService.Subject(new UUID(1,2),level.get()) : null,
                providers.permissions(null,(owner,input) -> new CalciteV1Providers.Reply(
                        vote.get()<0 ? -1 : 0,new byte[]{(byte)vote.get()})));
        var root=Files.createTempDirectory("calcite-vote");
        try (var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners() {
            public UUID player(long h) { return null; }
            public String world(long h) { return null; }
        }); var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(permissions,data,
                new CalciteV1GlobalTaskService(1),null,null,null,null,providers,null))) {
            require(host.loadTrusted("ranks",GRANTS,FEATURES,() -> plugin(false),0).status()==0,"ranks load");
            require(host.loadTrusted("policy",GRANTS,FEATURES,() -> plugin(true),0).status()==0,"policy load");
            providers.freeze();
            host.start(0);
            require(providers.select(null).plugin().equals("policy"),"elected owner");
            check(permissions,"ranks.open",false);
            vote.set(-1); check(permissions,"ranks.open",false);
            vote.set(1); check(permissions,"ranks.secret",true);
            vote.set(2); check(permissions,"ranks.open",true); check(permissions,"ranks.secret",false);
            long before=permissions.version();
            for (int tick=1;tick<=5;tick++) host.tick(tick,tick);
            require(providers.select(null)==null,"standby was silently promoted");
            require(permissions.version()>before,"command tree permission version");
            for (int n=0;n<=4;n++) {
                level.set(n);
                check(permissions,"ranks.open",fallback||n==4);
                check(permissions,"ranks.public.home",fallback||n==4);
                check(permissions,"ranks.secret",false);
                check(permissions,"never.registered",n==4);
            }
            level.set(0);
            providers.reselect();
            require(providers.select(null).plugin().equals("ranks"),"did not elect healthy replacement");
            check(permissions,"ranks.public.home",true);
            check(permissions,"ranks.secret",false);
        } finally {
            try (var files=Files.walk(root)) {
                for (var p : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }
    private static void claim(CalciteV1Providers providers,String plugin,int priority) {
        try (var stage=providers.begin(plugin)) {
            require(stage.claim(12,"*",1,priority).status()==0,"claim");
            stage.finish(true);
        }
    }
    private static void lifecycle() {
        var providers=new CalciteV1Providers();
        var votes=providers.permissions("primary",(c,in) -> new CalciteV1Providers.Reply(0,new byte[]{2}));
        claim(providers,"standby",100);
        claim(providers,"primary",1);
        require(providers.select("primary").plugin().equals("primary"),"override");
        long before=votes.version();
        require(!providers.disable("standby") && !votes.restrictDefaults(),"standby loss");
        require(providers.select("primary").plugin().equals("primary") && votes.version()>before,"winner changed");
        providers.forget("primary");
        require(!votes.restrictDefaults(),"graceful unload");
        claim(providers,"primary",1);
        require(providers.disable("primary") && votes.restrictDefaults(),"selected provider fault");
        providers.reselect();
        require(votes.restrictDefaults(),"empty reselect cleared loss");
        try (var failed=providers.begin("newpolicy")) { failed.claim(12,"*",1,0); failed.finish(false); }
        require(votes.restrictDefaults(),"failed registration cleared loss");
        claim(providers,"newpolicy",1);
        require(!votes.restrictDefaults() && providers.select("primary").plugin().equals("newpolicy"),"replacement");
    }
    public static void main(String[] args) throws Exception { lifecycle(); run(false); run(true); }
}
