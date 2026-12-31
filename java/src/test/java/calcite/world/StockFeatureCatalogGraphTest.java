package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Full native Catalog holder graph: named IDs, direct objects and postorder
 * child insertion. The source fixture uses the actual 26.4.1 jar. */
public final class StockFeatureCatalogGraphTest {
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(-64,384,63);
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static int num(String[] row,int i){return Integer.parseInt(row[i]);}
    private static Object direct(Object feature){return Map.of("feature",feature,"placement",List.of());}
    private static PlacedBlockFeature read(StockFeatureCatalog catalog,Object raw){
        return PlacedBlockFeature.withStockCatalog(raw,catalog);
    }
    private static String counts(StockFeatureCatalog catalog){return catalog.placedCount()+"/"+catalog.featureCount();}
    private static void counts(StockFeatureCatalog catalog,String[] row,int pi,int fi){
        check(catalog.placedCount()==num(row,pi)&&catalog.featureCount()==num(row,fi),
                "native insertion count "+Arrays.toString(row)+" Java "+counts(catalog));
    }
    private static void graph(FeatureFacts facts)throws IOException{
        var catalog=new StockFeatureCatalog(facts,BOUNDS);
        int placed=0,configured=0,literals=0;
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockFeatureCatalogGraphTest.class.getResourceAsStream("/calcite/world/native-stock-feature-catalog-graph.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                String[] row=line.split("\\|");
                switch(row[0]){
                    case "placed" -> {
                        var a=read(catalog,"minecraft:"+row[1]);var b=read(catalog,row[1]);
                        check(a==b,"named placed identity "+row[1]);
                        check(a.catalogId()==num(row,2)&&a.configuredId()==num(row,3),
                                "native named placed/configured index "+line+" Java "+a.catalogId()+"/"+a.configuredId());
                        counts(catalog,row,4,5);placed++;
                    }
                    case "configured" -> {
                        var a=read(catalog,direct("minecraft:"+row[1]));var b=read(catalog,direct(row[1]));
                        check(a!=b&&a.catalogId()==num(row,2)&&b.catalogId()==num(row,3)
                                        &&a.configuredId()==b.configuredId()&&a.configuredId()==num(row,4),
                                "native direct placed/named configured index "+line+" Java "+a.catalogId()+"/"+b.catalogId()+"/"+a.configuredId()+"/"+b.configuredId());
                        counts(catalog,row,5,6);configured++;
                    }
                    case "literal" -> {
                        var raw=direct(Map.of("type","minecraft:no_op"));
                        var a=read(catalog,raw);var b=read(catalog,raw);
                        check(a!=b&&a.catalogId()==num(row,1)&&b.catalogId()==num(row,2)
                                &&a.configuredId()==num(row,3)&&b.configuredId()==num(row,4)
                                &&a.configuredId()!=b.configuredId(),"direct values must not be interned");
                        counts(catalog,row,5,6);literals++;
                    }
                    default -> throw new AssertionError("unexpected native row "+line);
                }
            }
        }
        check(placed==299&&configured==261&&literals==1,"native authored table incomplete");
        check(catalog.namedPlacedCount()==299&&catalog.namedFeatureCount()==261,"named table differs from official registries");
        var other=new StockFeatureCatalog(facts,BOUNDS);
        check(read(catalog,"trees_plains")!=read(other,"trees_plains"),"foreign catalog reused named plan");
        var alt=new StockFeatureCatalog(facts,new CarverProviders.Bounds(0,256,0));
        check(read(catalog,"trees_plains")!=read(alt,"trees_plains"),"foreign bounds reused named plan");
        var lazy=StockFeatureCatalog.lazy(facts,BOUNDS,()->{throw new AssertionError("eager template source");});
        var concrete=lazy.forTemplates(null);
        check(concrete!=lazy&&lazy.forTemplates(null)==concrete&&concrete.providers()==lazy.providers()
                &&read(lazy,"trees_plains")!=read(concrete,"trees_plains"),"foreign template source reused plan");
        check(catalog.forTemplates(null)==catalog,"same verified template source not shared");
        int p=catalog.placedCount(),f=catalog.featureCount(),np=catalog.namedPlacedCount(),nf=catalog.namedFeatureCount();
        check(!permits(catalog,"missing_placed_feature")&&!permits(catalog,direct("missing_configured_feature")),"unknown named holder accepted");
        check(p==catalog.placedCount()&&f==catalog.featureCount()&&np==catalog.namedPlacedCount()&&nf==catalog.namedFeatureCount(),"failed holder entered named table");
        Object chain="minecraft:trees_plains";
        int accepted=0;
        for(int i=0;i<=50;i++){
            boolean cached=permits(catalog,chain),fresh=permits(new StockFeatureCatalog(facts,BOUNDS),chain);
            check(cached==fresh,"cached plan bypassed nesting depth at "+i);
            if(cached)accepted++;
            chain=direct(Map.of("type","minecraft:sequence","features",List.of(chain)));
        }
        check(accepted>0&&accepted<51,"depth fences not exercised");
        System.out.printf(Locale.ROOT,"%d stock named placed, %d stock named configured, %d inline control; all native insertion identities exact; 51 depth/cache checks (%d accepted)%n",
                placed,configured,literals,accepted);
    }
    private static boolean permits(StockFeatureCatalog c,Object raw){
        try{read(c,raw);return true;}catch(IllegalArgumentException rejected){return false;}
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        graph(FeatureFacts.open(Path.of(path)));
    }
}
