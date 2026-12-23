package calcite.world;

import calcite.plugin.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.test.StandaloneSkip;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Player-owned preprocess events are run once before dispatch, never as a new command source. */
public final class StockCommandPreprocessTcpTest {
    private static final Map<String,String> EDITS=Map.of(
            "/edit set original","/edit undo rewritten",
            "/edit set foreign","/say foreign",
            "/edit set empty"," ",
            "/edit set illegal","\n",
            "/edit set rollback","/edit undo rolledback",
            "/edit set private","/staff",
            "/edit set stock","fixture stock");

    public static void main(String[] args)throws Exception{run(Editor::new);}

    public static void run(CalciteV1PluginRuntime.Factory editor)throws Exception {
        if(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var observed=new AtomicInteger();var cancelled=new AtomicInteger();
        StockSlashCommandsTcpTest.runPreprocess(List.of(new CalciteV1CohortRuntime.Module("editor",1,1,editor),
                new CalciteV1CohortRuntime.Module("observer",1,1,()->new Observer(observed,cancelled))));
        eq(observed.get(),22);eq(cancelled.get(),1);
        System.out.println("CAL-1635 preprocess: edited slash root, unknown/empty/illegal/cancelled silence, negative return rollback, permission check, downstream stock dispatch and observe denial");
    }
    private static final class Editor implements CalciteV1PluginRuntime.Module{
        public int abiVersion(){return 0x10001;}public void close(){}
        public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){return api.dispatch(74,t,new byte[8],11,1,0);}
        public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception {
            eq(kind,0);eq((int)target,11);eq(t.scope(),CalciteV1.Scope.REGION.code());
            var fields=input(t,length,api);String command=((StringTag)fields.get("command")).value();
            check(new CalciteV1.Handle(((LongTag)fields.get("player")).value()).isKind(1),"player owner handle");
            eq(set(t,api,"player",new LongTag(0)),-10);
            eq(set(t,api,"command",new IntTag(1)),-1);
            if(command.equals("/edit set cancelled"))return api.dispatch(75,t,new byte[0],1);
            String edited=EDITS.get(command);
            if(edited!=null)eq(set(t,api,"command",str(edited)),0);
            return command.equals("/edit set rollback")?-1:0;
        }
    }
    private record Observer(AtomicInteger observed,AtomicInteger cancelled) implements CalciteV1PluginRuntime.Module{
        public int abiVersion(){return 0x10001;}public void close(){}
        public int onLoad(CalciteV1.ContextToken t,CalciteV1Core api){return api.dispatch(74,t,new byte[8],11,3,0);}
        public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core api)throws Exception{
            eq(kind,0);eq((int)target,11);
            var fields=input(t,length,api);
            String command=((StringTag)fields.get("command")).value();
            check(!command.equals("/edit set original")&&!command.equals("/edit undo rolledback"),"observer saw uncommitted edit");
            eq(set(t,api,"command",str("/staff")),-10);
            eq(api.dispatch(75,t,new byte[0],0),-10);
            if(api.dispatch(76,t,new byte[0])==1)cancelled.incrementAndGet();
            observed.incrementAndGet();return 0;
        }
    }
    private static Map<String,Tag> input(CalciteV1.ContextToken t,int n,CalciteV1Core api)throws Exception{
        byte[] m=new byte[n];eq(api.dispatch(6,t,m,0,n),n);return ((CompoundTag)NbtCodec.readNetwork(m)).children();
    }
    private static int set(CalciteV1.ContextToken t,CalciteV1Core api,String key,Tag value)throws Exception{
        byte[] k=key.getBytes(java.nio.charset.StandardCharsets.UTF_8),v=NbtCodec.writeNetwork(value),m=Arrays.copyOf(k,k.length+v.length);
        System.arraycopy(v,0,m,k.length,v.length);return api.dispatch(77,t,m,0,k.length,k.length,v.length);
    }
    private static StringTag str(String s){return new StringTag(s);}
    private static void eq(Object a,Object b){SavedWorldTcpAdmissionTest.equal(a,b);}
    private static void check(boolean c,String m){SavedWorldTcpAdmissionTest.require(c,m);}
}
