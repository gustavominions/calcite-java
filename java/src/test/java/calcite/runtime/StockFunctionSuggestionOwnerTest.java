package calcite.runtime;

import calcite.command.StockFunctionSuggestions;
import calcite.pack.ServerFunctions;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayCommandSuggestions;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class StockFunctionSuggestionOwnerTest {
    private static void equal(Object got,Object expected){
        if(!java.util.Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);
    }
    private static void put(Path pack,String name,String contents)throws Exception{
        Path file=pack.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,contents);
    }
    private static List<String> choices(String command,ServerFunctions catalog,SavedWorldStart.StockFunctionSchedule schedule)throws Exception{
        return StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(33,command),2,
                catalog::completionNames,schedule.events()::ids).orElseThrow().suggestions();
    }
    private static String choose(String command,ServerFunctions catalog,SavedWorldStart.StockFunctionSchedule schedule)throws Exception{
        var r=StockFunctionSuggestions.suggestions(new PlayCommandSuggestions.Request(33,command),2,
                catalog::completionNames,schedule.events()::ids).orElseThrow();
        equal(r.suggestions().size(),1);
        return command.substring(1,r.start())+r.suggestions().getFirst()+command.substring(r.start()+r.length());
    }
    private static Optional<List<byte[]>> run(StockDataCommands data,String line,int permission)throws java.io.IOException{
        return data.execute(line,permission,false);
    }
    private static final List<String> INITIAL=List.of("#fixture:empty","#fixture:group",
            "fixture:alpha","fixture:beta_data","fixture:macro","other:branch/path");
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("stock-function-suggest-owner");
        try{
            SavedWorldStartTest.setUp(root);
            Path pack=root.resolve("datapacks/selected-functions");
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"fixture\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/fixture/function/alpha.mcfunction","data modify storage fixture:result a set value 3\n");
            put(pack,"data/fixture/function/beta_data.mcfunction","data modify storage fixture:result b set value 8\n");
            put(pack,"data/fixture/function/macro.mcfunction","$data modify storage fixture:result macro set value $(amount)\n");
            put(pack,"data/other/function/branch/path.mcfunction","data modify storage fixture:result due set value 11\n");
            put(pack,"data/fixture/function/bad.mcfunction","/data modify storage fixture:result invalid set value 1\n");
            put(pack,"data/fixture/tags/function/empty.json","{\"values\":[]}");
            put(pack,"data/fixture/tags/function/group.json","{\"values\":[\"fixture:alpha\",\"fixture:beta_data\",{\"id\":\"fixture:missing\",\"required\":false}]}");
            put(pack,"data/fixture/tags/function/bad.json","{\"values\":[\"fixture:missing\"]}");
            var functions=new StockFunctionCommands();
            try(var save=SavedWorldStart.open(root)){
                var catalog=ServerFunctions.load(save.dataPacks());
                var schedule=save.prepareStockFunctionSchedule();
                var storage=save.stockCommandStorage(root);var data=new StockDataCommands(root);data.bind(save);
                equal(catalog.completionNames(),INITIAL);
                for(int i=0;i<32;i++)if(catalog.completionNames()!=catalog.completionNames())
                    throw new AssertionError("immutable catalog not reused");
                equal(choices("/function ",catalog,schedule),INITIAL);
                equal(choices("/schedule clear ",catalog,schedule),List.of());
                // The current actual catalog is the only source: a later file
                // edit is not read or advertised until the next cold catalog.
                put(pack,"data/fixture/function/new.mcfunction","data modify storage fixture:result new set value 99\n");
                equal(choices("/function new",catalog,schedule),List.of());
                // Selecting the offered tag invokes both real storage mutations.
                functions.execute(choose("/function #gr",catalog,schedule),2,false,Optional.of(catalog),
                        (line,level)->run(data,line,level)).orElseThrow();
                equal(storage.read("fixture","result"),new CompoundTag(Map.of("a",new IntTag(3),"b",new IntTag(8))));
                data.execute("data merge storage fixture:args {amount:7}",2,false).orElseThrow();
                functions.execute(choose("/function macro",catalog,schedule)+" with storage fixture:args",2,false,Optional.of(catalog),
                        (line,level)->run(data,line,level),(target,path)->data.functionArguments(target,path,null,List.of())).orElseThrow();
                equal(storage.read("fixture","result").children().get("macro"),new IntTag(7));
                // Native owner has plain and tag callback names. Clear
                // suggestions only parse plain identifiers, not # keys.
                functions.schedule(choose("/schedule function al",catalog,schedule)+" 3t",2,false,Optional.of(catalog),Optional.of(schedule.events()),100).orElseThrow();
                functions.schedule(choose("/schedule function path",catalog,schedule)+" 6t",2,false,Optional.of(catalog),Optional.of(schedule.events()),100).orElseThrow();
                functions.schedule(choose("/schedule function #gr",catalog,schedule)+" 8t",2,false,Optional.of(catalog),Optional.of(schedule.events()),100).orElseThrow();
                equal(choices("/schedule clear ",catalog,schedule),List.of("fixture:alpha","other:branch/path"));
                functions.schedule(choose("/schedule clear al",catalog,schedule),2,false,Optional.of(catalog),Optional.of(schedule.events()),100).orElseThrow();
                equal(choices("/schedule clear ",catalog,schedule),List.of("other:branch/path"));
                schedule.checkpoint();
            }
            try(var cold=SavedWorldStart.open(root)){
                var catalog=ServerFunctions.load(cold.dataPacks());var schedule=cold.prepareStockFunctionSchedule();
                var storage=cold.stockCommandStorage(root);var data=new StockDataCommands(root);data.bind(cold);
                equal(choices("/function new",catalog,schedule),List.of("fixture:new"));
                equal(choices("/schedule clear ",catalog,schedule),List.of("other:branch/path"));
                equal(storage.read("fixture","result"),new CompoundTag(Map.of("a",new IntTag(3),"b",new IntTag(8),"macro",new IntTag(7))));
                var due=new java.util.ArrayList<calcite.world.SavedScheduledFunctions.Callback>();
                schedule.events().runDue(106,due::add);
                equal(due.size(),1);
                functions.scheduled(due.getFirst(),catalog,(line,level)->run(data,line,level));
                equal(choices("/schedule clear ",catalog,schedule),List.of());
                equal(storage.read("fixture","result").children().get("due"),new IntTag(11));
                due.clear();schedule.events().runDue(108,due::add);equal(due.size(),1);
                functions.scheduled(due.getFirst(),catalog,(line,level)->run(data,line,level));
                equal(schedule.events().ids(),java.util.Set.of());
                schedule.checkpoint();
            }
            try(var cold=SavedWorldStart.open(root)){
                var catalog=ServerFunctions.load(cold.dataPacks());var schedule=cold.prepareStockFunctionSchedule();
                equal(choices("/schedule clear ",catalog,schedule),List.of());
                equal(cold.stockCommandStorage(root).read("fixture","result"),
                        new CompoundTag(Map.of("a",new IntTag(3),"b",new IntTag(8),"macro",new IntTag(7),"due",new IntTag(11))));
            }
            System.out.println("actual selected function/tag/macro dispatch, saved queue schedule/clear/due, immutable catalog refresh on cold, two physical reopens");
        }finally{try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
