package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Complete native authenticated stock structure-holder source, not a locate request. */
public final class NativeStockStructureHoldersTest {
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void row(Map<String,List<Object>> map,String name,String value){
        map.computeIfAbsent("minecraft:"+name,k->new ArrayList<>()).add(JsonReader.parseTreeFirstRootMembers(value));
    }
    private static StockStructureHolders controls(Set<String> registry){
        // Tiny detached parser fixtures use the SAME actual stock registry.
        // The production asset loader cannot receive this map or a custom pack.
        var map=new HashMap<String,List<Object>>();
        row(map,"holder_inner","{\"values\":[\"shipwreck\",\"minecraft:shipwreck\",\"mineshaft\"]}");
        row(map,"holder_outer","{\"values\":[\"#holder_inner\",{\"id\":\"missing\",\"required\":false},{\"id\":\"#missing\",\"required\":false},\"village_plains\"]}");
        row(map,"holder_layer","{\"values\":[\"mineshaft\"]}");
        row(map,"holder_layer","{\"replace\":true,\"values\":[\"shipwreck_beached\",\"#holder_inner\"]}");
        row(map,"holder_layer","{\"values\":[\"village_plains\",\"shipwreck\"]}");
        row(map,"holder_missing","{\"values\":[\"missing\"]}");
        row(map,"holder_nested_missing","{\"values\":[\"#missing\"]}");
        row(map,"holder_bad_id","{\"values\":[{\"id\":\"Minecraft:shipwreck\",\"required\":false}]}");
        row(map,"holder_cycle_a","{\"values\":[\"#holder_cycle_b\"]}");
        row(map,"holder_cycle_b","{\"values\":[\"#holder_cycle_a\"]}");
        row(map,"holder_partial","{\"values\":[\"shipwreck\",\"missing\"]}");
        row(map,"holder_optional_partial","{\"values\":[{\"id\":\"#holder_partial\",\"required\":false},\"mineshaft\"]}");
        row(map,"holder_repeat_partial","{\"values\":[{\"id\":\"#holder_partial\",\"required\":false},\"#holder_partial\"]}");
        row(map,"holder_bad_values","{\"values\":9}");
        row(map,"holder_no_values","{}");
        row(map,"holder_bad_entry","{\"values\":[false]}");
        row(map,"holder_bad_root","[]");
        row(map,"holder_nonbool_required","{\"values\":[{\"id\":\"missing\",\"required\":0}]}");
        row(map,"holder_empty","{\"values\":[]}");
        return new StockStructureHolders(registry,map);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var dir=Path.of(path);var bundle=VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar"));
        var tables=dir.resolve("structures.json.gz");
        var assets=StructureAssets.open(tables,bundle);
        check(StructureAssets.open(tables).stockHolders().isEmpty(),"asset-only loader remains unowned");
        var owner=assets.stockHolders().orElseThrow();
        var registry=Set.copyOf(assets.registryOrder());
        var direct=controls(registry);
        var settings=StockWorldInitializer.settings(42,false,false,false,null);
        var surfaces=SurfaceAssets.open(dir.resolve("surface.json.gz"));
        var carvers=CarverAssets.open(dir.resolve("carvers.json.gz"));
        var gen=StockWorldGeneration.open(settings,"minecraft:overworld",surfaces,carvers,dir.resolve("features.gz"),
                new StockWorldGeneration.Structures(assets,JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle)));
        var unowned=StockWorldGeneration.open(settings,"minecraft:overworld",surfaces,carvers,dir.resolve("features.gz"),null);
        check(unowned.resolveStockStructureHolders(new StockStructureHolders.One("shipwreck")).isEmpty(),"no invented generator asset owner");
        var actualTags=new HashSet<String>();var actualStructures=new HashSet<String>();
        int rows=0,ok=0,absent=0,failures=0,controlRows=0,expanded=0;
        try(var reader=new BufferedReader(new InputStreamReader(args.length==1?Files.newInputStream(Path.of(args[0])):
                new GZIPInputStream(Objects.requireNonNull(NativeStockStructureHoldersTest.class.getResourceAsStream("native-stock-structure-holders.tsv.gz"))),StandardCharsets.UTF_8))){
            check(reader.readLine().equals("kind\tquery\tstatus\tnames\tproblem"),"native receipt header");
            for(String line;(line=reader.readLine())!=null;){
                var p=line.split("\t",-1);String kind=p[0],query=p[1],status=p[2],label=kind+"/"+query;
                StockStructureHolders.Wanted wanted=switch(kind){
                    case "tag","control"->new StockStructureHolders.Tag(query);
                    case "one"->new StockStructureHolders.One(query);
                    case "many"->new StockStructureHolders.Many(query.isEmpty()?List.of():List.of(query.split("\\|",-1)));
                    default->throw new AssertionError(label);
                };
                var answer=kind.equals("control")?direct.resolve(wanted):gen.resolveStockStructureHolders(wanted).orElseThrow();
                var expected=status.equals("ok")?Optional.of(p[3].isEmpty()?List.<String>of():List.of(p[3].split(","))):Optional.<List<String>>empty();
                var problem=status.equals("error")?Optional.of(p[4]):Optional.<String>empty();
                check(answer.names().equals(expected),label+" native names "+answer.names()+" expected "+expected);
                check(answer.problem().equals(problem),label+" native diagnostic "+answer.problem()+" expected "+problem);
                if(kind.equals("control"))controlRows++;
                if(kind.equals("tag")&&query.startsWith("minecraft:")&&expected.isPresent()){
                    actualTags.add(query);expanded+=expected.orElseThrow().size();
                }
                if(kind.equals("one")&&query.startsWith("minecraft:")&&expected.isPresent())actualStructures.add(query);
                if(status.equals("ok"))ok++;else if(status.equals("absent"))absent++;else failures++;
                rows++;
            }
        }
        check(actualTags.equals(owner.tagNames())&&actualTags.size()==33,"every actual stock tagged identity");
        check(actualStructures.equals(registry)&&registry.size()==52,"every actual stock registry holder");
        check(controlRows==15&&failures>0&&absent>0,"full detached parser controls");
        System.out.printf("%d exact native holder rows (%d ok, %d absent, %d errors); %d stock tags, %d registry identities, %d ordered tag entries, %d detached controls%n",
                rows,ok,absent,failures,actualTags.size(),registry.size(),expanded,controlRows);
    }
}
