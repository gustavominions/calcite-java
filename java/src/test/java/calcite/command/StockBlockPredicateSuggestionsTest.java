package calcite.command;

import calcite.wire.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Native #1808 block predicate hint states against real pinned block properties
 * and a verified protocol registry tag snapshot (not block evaluation). */
public final class StockBlockPredicateSuggestionsTest{
    private static Map<String,List<String>> tags;
    private static int checks;
    private static PlayCommandSuggestions.Response answer(String input,int permission,AtomicInteger reads){
        return StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(13,input),permission,List::of,
                Set::of,Set::of,n->false,n->Set.of(),()->{reads.incrementAndGet();return tags;}).orElseThrow();
    }
    private static void row(String input,int start,int lookup,String... values)throws Exception{
        for(int permission:new int[]{2,3,4}){
            var calls=new AtomicInteger();var r=answer(input,permission,calls);
            if(r.start()!=start||r.length()!=(values.length==0?0:input.length()-start)
                    ||!r.suggestions().equals(List.of(values))||calls.get()!=lookup)throw new AssertionError(input+": "+r+" reads="+calls);
            var in=new PacketReader(r.encode());
            if(in.varInt()!=PlayCommandSuggestions.RESPONSE||in.varInt()!=13||in.varInt()!=r.start()||
                    in.varInt()!=r.length()||in.varInt()!=values.length)throw new AssertionError("header");
            for(String value:values)if(!in.string(32767).equals(value)||in.bool())throw new AssertionError(input);
            in.finish();checks++;
        }
    }
    public static void main(String[] args)throws Exception{
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(registry==null){calcite.test.StandaloneSkip.missing("verified registry snapshot");return;}
        tags=StockScalarSuggestions.completionBlockTags(PinnedVanillaRegistrySnapshot.load(Path.of(registry)));
        if(tags.size()!=318||!tags.get("minecraft:logs").contains("minecraft:oak_log"))throw new AssertionError("pinned tags "+tags.size());
        row("/execute if block 1 2 3 oak_stairs",34,0,"[");
        row("/execute if block 1 2 3 oak_stairs[",35,0,"]","facing=","half=","shape=","waterlogged=");
        row("/execute if block 1 2 3 oak_stairs[f",35,0,"facing=");
        row("/execute if block 1 2 3 wheat[age=",34,0,"0","1","2","3","4","5","6","7");
        row("/execute unless block 1 2 3 chest",33,0,"[","{");
        row("/execute unless block 1 2 3 chest[",34,0,"]","facing=","type=","waterlogged=");
        row("/execute unless block 1 2 3 chest[facing=",41,0,"east","north","south","west");
        row("/execute unless block 1 2 3 chest[facing=north]",47,0,"{");
        row("/execute unless block 1 2 3 chest{",0,0);
        row("/execute if block 1 2 3 #logs",29,1,"[");
        row("/execute if block 1 2 3 #logs[",30,1,"]","axis=");
        row("/execute if block 1 2 3 #logs[axis",30,1,"axis=");
        row("/execute if block 1 2 3 #logs[axis=",35,1,"]","x","y","z");
        row("/execute if block 1 2 3 #logs[axis=x",35,1,"]","y","z");
        row("/execute if block 1 2 3 #logs[axis=x]",0,1);
        row("/execute if block 1 2 3 #logs[axis=x,axis",0,1);
        row("/fill 1 2 3 4 5 6 stone replace #logs",37,1,"[");
        row("/clone 1 2 3 4 5 6 7 8 9 filtered #logs",39,1,"[");
        row("/execute as \"あ\" run execute if block 1 2 3 #logs",48,1,"[");
        var calls=new AtomicInteger();
        var req="/execute if block 1 2 3 ";
        var all=answer(req,2,calls);
        var expected=new ArrayList<String>();tags.keySet().forEach(name->expected.add("#"+name));expected.addAll(calcite.world.CommandBlockProperties.names());expected.sort(Comparator.naturalOrder());
        if(calls.get()!=1||!all.suggestions().equals(expected.subList(0,1000)))throw new AssertionError("global block/tag cap");
        for(int level:new int[]{0,1,5})if(StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(1,req),level,List::of,Set::of,Set::of,n->false,n->Set.of(),()->{throw new AssertionError("unauthorized lookup");}).isPresent())throw new AssertionError("permission");
        // Exact original #1808 src/test/commands.calx with_tests(doors) fixture.
        tags=Map.of("minecraft:test_doors",List.of("minecraft:oak_door","minecraft:iron_door","minecraft:chest"));
        row("/execute if block 0 0 0 #test_doors",35,1,"[","{");
        row("/execute if block 0 0 0 #test_doors[",36,1,"]","facing=","half=","hinge=","open=","powered=","type=","waterlogged=");
        row("/execute if block 0 0 0 #test_doors[h",36,1,"half=","hinge=");
        row("/execute if block 0 0 0 #test_doors[half=",41,1,",","]","lower","upper");
        row("/execute if block 0 0 0 #test_doors[half=upper,",47,1,"facing=","hinge=","open=","powered=","type=","waterlogged=");
        row("/execute if block 0 0 0 #test_doors[half=upper,half",0,1);
        row("/execute if block 0 0 0 #test_doors[half=upper]",47,1,"{");
        row("/execute if block 0 0 0 #test_doors{",0,1);
        System.out.println("native block predicate state fixture: "+checks+" exact response packets, 318 real block tags and pre-cap registry union");
    }
}
