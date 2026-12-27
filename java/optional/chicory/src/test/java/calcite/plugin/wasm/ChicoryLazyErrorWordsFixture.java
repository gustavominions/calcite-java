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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Actual trusted Wasm imports: native generic refusal words and retained old bytes. */
public final class ChicoryLazyErrorWordsFixture {
    private static final String MODE="player_set_game_mode: missing_capability";
    private static final String FLOOD="log: budget_exceeded";
    private static void check(boolean value,String detail){if(!value)throw new AssertionError(detail);}
    public static void main(String[] args)throws Exception{run();}
    @SuppressWarnings("try")
    public static void run()throws Exception{
        byte[] wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/lazy-error-words.hex")).replaceAll("\\s",""));
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(wasm))
                .equals("7faa93b4b5856004cc598e051e816992995d4b4215250ba5d492c55fa109fa2f"),"pinned trusted error words fixture");
        var root=Files.createTempDirectory("calcite-error-words-wasm");var returned=new ArrayList<String>();var diagnostics=new ArrayList<String>();
        var factory=ChicoryEndpoint.module("words",wasm);
        CalciteV1PluginRuntime.Factory observe=()->{
            var backend=factory.open();
            return new CalciteV1PluginRuntime.Module(){
                @Override public int abiVersion()throws Exception{return backend.abiVersion();}
                @Override public boolean bind()throws Exception{return backend.bind();}
                @Override public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return backend.onLoad(t,core);}
                @Override public int onCall(CalciteV1.ContextToken t,int kind,long target,int len,CalciteV1Core core)throws Exception{
                    int status=backend.onCall(t,kind,target,len,core);
                    returned.add(new String(core.output(),StandardCharsets.UTF_8));return status;
                }
                @Override public int onUnload(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return backend.onUnload(t,core);}
                @Override public void close()throws Exception{backend.close();}
            };
        };
        try(var host=new CalciteV1PluginRuntime(root,new CalciteV1DataService.Owners(){
                @Override public UUID player(long h){return null;}
                @Override public String world(long h){return null;}
            },h->null,null,new CalciteV1LoaderPreview.Target(1,779,1),
                new CalciteV1LoaderPreview.OperatorPolicy(Set.of("words"),Map.of(),CalciteV1LoaderPreview.Budgets.defaults()),
                1,4,Duration.ofSeconds(30),diagnostics::add)){
            var candidate=new CalciteV1PluginRuntime.Candidate(new CalciteV1LoaderPreview.Descriptor("words",1,1,List.of(779L),List.of()),
                    new CalciteV1ManifestOrder.Manifest("words",new CalciteV1ManifestDigest.Version(1,0,0,""),List.of()),observe);
            check(host.load(candidate).enabled(),"trusted fixture load");
            check(host.call("words",CalciteV1.Scope.GLOBAL,0,1,new byte[0])==0,"wrong scope turn");
            String[] expected={"",MODE,FLOOD,MODE,MODE,"last_error: bad_argument",""};
            int[] targets={0,1,2,3,4,5,0};
            for(int i=0;i<targets.length;i++){
                check(host.call("words",CalciteV1.Scope.REGION,0,targets[i],new byte[0])==0,"ordinary regional fixture call "+i);
                check(returned.get(i+1).equals(expected[i]),"scenario "+targets[i]+" got "+returned.get(i+1));
            }
            check(returned.getFirst().equals("player_set_game_mode: wrong_scope"),"scope gate unchanged");
            check(host.plugins().getFirst().enabled()&&diagnostics.stream().noneMatch(s->s.contains("callback failed")),"all words calls returned normally");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory lazy error words: 8 actual trusted replies, scope, missing grant, log budget, success, stale context, kept bytes, failed read and reset exact");
    }
}
