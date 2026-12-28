package calcite.plugin;

import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.io.IOException;

/** Active, admitted plugin owner registry transaction. No guest typed ABI or live registry publication. */
public final class TrustedBlockDescriptorStageTest {
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    interface Checked {void run()throws Exception;}
    static void refuses(Checked run,String why)throws Exception{
        try{run.run();throw new AssertionError("accepted "+why);}catch(IOException|IllegalArgumentException|IllegalStateException expected){}
    }
    static NbtCodec.CompoundTag compound(Map<String,NbtCodec.Tag> children){return new CompoundTag(children);}
    static ListTag values(String... values){return new ListTag(8,Arrays.stream(values).map(StringTag::new).map(t->(Tag)t).toList());}
    static byte[] bytes(NbtCodec.CompoundTag tag)throws IOException{return NbtCodec.writeNetwork(tag);}
    static CalciteV1PluginRuntime.TrustedBlockRequest req(String name,NbtCodec.CompoundTag definition,NbtCodec.CompoundTag states)throws IOException{
        return new CalciteV1PluginRuntime.TrustedBlockRequest(name,bytes(definition),states==null?Optional.empty():Optional.of(bytes(states)));
    }
    static CalciteV1LoaderPreview.Descriptor descriptor(String id,String... grants){
        return new CalciteV1LoaderPreview.Descriptor(id,1,1,List.of(779L),List.of(grants));
    }
    static CalciteV1ManifestOrder.Manifest manifest(String id){return new CalciteV1ManifestOrder.Manifest(id,CalciteV1ManifestDigest.Version.parse("1.0.0"),List.of());}
    static CalciteV1LoaderPreview.Rule rule(String... grants){return new CalciteV1LoaderPreview.Rule(Set.of(grants),Set.of(),CalciteV1LoaderPreview.BudgetPatch.inherit());}
    static CalciteV1PluginRuntime.Candidate candidate(String id,String... grants){
        return new CalciteV1PluginRuntime.Candidate(descriptor(id,grants),manifest(id),()->new CalciteV1PluginRuntime.Module(){
            public int abiVersion(){return 0x00010001;}
            public int onLoad(CalciteV1.ContextToken token,CalciteV1Core core){
                var memory=new byte[128];var word="block".getBytes(java.nio.charset.StandardCharsets.UTF_8);System.arraycopy(word,0,memory,0,word.length);
                // Even an admitted trusted registries owner never acquires the typed guest calls.
                check(core.dispatch(97,token,memory,0,0,word.length,32,0,64)!=CalciteV1.OK,"typed guest registry ABI became available");
                long block=CalciteV1.Handle.make(6,VanillaWorldRegistries.v26_4_1().blockTypeCount(),1).raw();
                check(core.dispatch(98,token,memory,block,32,0,64)!=CalciteV1.OK,"typed guest states ABI became available");
                return 0;
            }
            public int onCall(CalciteV1.ContextToken token,int kind,long target,int inputLength,CalciteV1Core core){return 0;}
            public void close(){}
        });
    }
    static String hash(String input)throws Exception{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
    public static void main(String[] args)throws Exception{
        int base=VanillaWorldRegistries.v26_4_1().blockStates().size(),types=VanillaWorldRegistries.v26_4_1().blockTypeCount();
        var empty=compound(Map.of());long registry=1L<<CalciteV1Catalog.CAPABILITIES.get("registries");
        var target=new CalciteV1LoaderPreview.Target(1,779,1); // no typed registry feature remains advertised
        var policy=new CalciteV1LoaderPreview.OperatorPolicy(Set.of("alpha","beta"),
                Map.of("alpha",rule("registries"),"beta",rule("registries","modded_clients"),"outsider",rule("registries")),CalciteV1LoaderPreview.Budgets.defaults());
        var ordinary=CalciteV1Registry.builtinData();
        try(var stage=ordinary.begin("alpha")){
            eq(stage.register(0,"block",bytes(empty)).status(),CalciteV1.UNSUPPORTED);
            eq(stage.blockStates(CalciteV1.Handle.make(6,types,1).raw(),bytes(empty)),CalciteV1.UNSUPPORTED);
        }
        refuses(()->ordinary.beginTrustedBlocks(descriptor("alpha","registries"),manifest("beta"),target,policy,registry,false,false),"foreign manifest");
        refuses(()->ordinary.beginTrustedBlocks(descriptor("alpha","registries"),manifest("alpha"),target,policy,0,false,false),"no actual grant");
        var properties=compound(Map.of("phase",values("0","1","2"),"mode",values("cold","hot")));
        var defaults=compound(Map.of("phase",new IntTag(1),"mode",new StringTag("hot")));
        var states=compound(Map.of("properties",properties,"default",defaults));
        var second=compound(Map.of("properties",compound(Map.of("facing",values("left","right"))),"default",compound(Map.of("facing",new StringTag("right")))));
        var firstReq=req("first",empty,states);var secondReq=req("second",second,null);
        var glow=req("glow",compound(Map.of("light",new IntTag(7))),null);
        Path data=Files.createTempDirectory("registry-block-stage-owner");
        try(var host=new CalciteV1PluginRuntime(data,new CalciteV1DataService.Owners(){
            public UUID player(long handle){return null;}public String world(long handle){return null;}
        },handle->null,null,target,policy,16,5,Duration.ofSeconds(10),s->{})){
            host.load(candidate("alpha","registries"));host.load(candidate("beta","registries","modded_clients"));host.load(candidate("outsider","registries"));
            refuses(()->host.stageTrustedBlockDescriptors("outsider",List.of(firstReq),false,false),"explicit grant without local trust");
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(glow),false,false),"unproven client facts without modded_clients");
            var emptySnapshot=host.trustedBlockSnapshot();eq(emptySnapshot.entries().size(),0);
            // Budget-product refusal occurs before compiling the enormous cartesian state space.
            String[] big=new String[256];for(int i=0;i<big.length;i++)big[i]=Integer.toString(i);
            var tooMany=compound(Map.of("properties",compound(Map.of("a",values(big),"b",values(big)))));
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(req("budget",empty,tooMany)),false,false),"oversized retained stage");
            check(host.trustedBlockSnapshot()==emptySnapshot,"failed stage leaked rows");
            var alpha=host.stageTrustedBlockDescriptors("alpha",List.of(firstReq,secondReq),false,false);
            eq(alpha.entries().size(),2);eq(alpha.entries().get(0).firstState(),base);eq(alpha.entries().get(0).stateCount(),6);
            eq(alpha.entries().get(1).firstState(),base+6);eq(alpha.entries().get(1).stateCount(),2);
            eq(alpha.entries().get(0).handle(),CalciteV1.Handle.make(6,types,1).raw());
            var codec=alpha.facts().registry().stateCodec();eq(codec.defaultState(types),base+4);eq(codec.defaultState(types+1),base+7);
            for(int i=base;i<codec.size();i++)eq(codec.decode(codec.encode(i)),i);
            check(alpha.numberingSha256().equals(hash("states "+(base+8)+"\nalpha:first [mode=cold,hot;phase=0,1,2] 4\nalpha:second [facing=left,right] 1")),"native numbering digest");
            // Whole-stage atomicity, even after one successful new descriptor.
            refuses(()->host.stageTrustedBlockDescriptors("beta",List.of(req("aborted",empty,null),req("broken",compound(Map.of("not_supported",new IntTag(1))),null)),false,false),"half-valid stage");
            check(host.trustedBlockSnapshot()==alpha,"partial block load published");
            var both=host.stageTrustedBlockDescriptors("beta",List.of(glow),false,false);
            eq(both.entries().getLast().firstState(),base+8);eq(both.entries().getLast().handle(),CalciteV1.Handle.make(6,types+2,1).raw());
            eq(both.entries().getLast().definition().children().get("light"),new IntTag(7));
            eq(both.entries().subList(0,2),alpha.entries());
            host.freezeTrustedBlockDescriptors();
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(firstReq),false,false),"post-freeze ordinary stage");
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(firstReq),true,false),"incomplete native owner redeclare");
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(req("first",compound(Map.of("template",new StringTag("stone"))),states),secondReq),true,false),"changed retained base definition");
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(req("first",empty,tooMany),secondReq),true,false),"changed retained state declaration");
            check(host.trustedBlockSnapshot()==both,"failed reload changed generation");
            // Redeclaration order and map order do not renegotiate IDs.
            var equivalent=compound(new LinkedHashMap<>(Map.of("default",defaults,"properties",properties)));
            var exact=host.stageTrustedBlockDescriptors("alpha",List.of(secondReq,req("first",empty,equivalent)),true,false);
            check(exact==both,"exact semantic redeclare rebuilt frozen identities");
            var third=req("third",empty,null);
            refuses(()->host.stageTrustedBlockDescriptors("alpha",List.of(firstReq,secondReq,third),true,false),"no append opt-in");
            var appended=host.stageTrustedBlockDescriptors("alpha",List.of(firstReq,secondReq,third),true,true);
            eq(appended.entries().subList(0,3),both.entries());eq(appended.entries().getLast().firstState(),base+9);
            eq(appended.entries().getLast().handle(),CalciteV1.Handle.make(6,types+3,1).raw());
            eq(appended.numberingSha256(),hash("states "+(base+10)+"\nalpha:first [mode=cold,hot;phase=0,1,2] 4\nalpha:second [facing=left,right] 1\nbeta:glow [] 0\nalpha:third [] 0"));
            host.revoke("beta",CalciteV1Catalog.CAPABILITIES.get("modded_clients"));
            refuses(()->host.stageTrustedBlockDescriptors("beta",List.of(glow,req("new_glow",compound(Map.of("light",new IntTag(8))),null)),true,true),"revoked modded_clients");
            host.revoke("beta",CalciteV1Catalog.CAPABILITIES.get("registries"));
            refuses(()->host.stageTrustedBlockDescriptors("beta",List.of(glow),true,false),"revoked registries");
            check(host.trustedBlockSnapshot()==appended,"revocation mutated frozen descriptors");
        }finally{try(var paths=Files.walk(data)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("actual admitted local registry Stage: 4 block descriptors, 10 appended states, stable native IDs and numbering SHA; rollback, exact reload and append, foreign/denied/revoked/budget/incomplete/changed refusals; typed guest ABI remains unavailable");
    }
}
