package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

import static calcite.world.WorldChunk.Heightmap.*;

/** Native stock feature anchors in clipped noise worlds and the existing explicit cohort. */
public final class NativeStockFeatureAnchorsTest {
    static final String ROOT="/native-stock-feature-anchors/";
    static InputStream resource(String name){return Objects.requireNonNull(NativeStockFeatureAnchorsTest.class.getResourceAsStream(ROOT+name));}
    static void check(boolean ok,String note){if(!ok)throw new AssertionError(note);}
    static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    public static void main(String[] args)throws Exception{
        String s=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),c=System.getenv("CALCITE_TEST_CARVER_ASSETS"),f=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(s==null||c==null||f==null)StandaloneSkip.missing("verified surface/carver/feature facts");
        var surfaces=SurfaceAssets.open(Path.of(s));var carvers=CarverAssets.open(Path.of(c));var facts=FeatureFacts.open(Path.of(f));
        var rows=ClimateRouter.list(JsonReader.parseFrame(new String(resource("cases.json").readAllBytes(),StandardCharsets.UTF_8)));
        boolean baseline=Arrays.asList(args).contains("--baseline");
        int wrong=0,frames=0,bytes=0,physical=0,cohortDifferences=0;
        for(Object row:rows){
            var m=SurfaceAssets.map(row);String name=SurfaceAssets.text(m.get("id"));var input=SurfaceAssets.map(m.get("input"));
            String stock=switch(name){
                case "stock-tuff" -> "ore_tuff";
                case "stock-diamond" -> "ore_diamond";
                case "stock-gravel" -> "ore_gravel";
                case "stock-quartz" -> "ore_quartz_nether";
                case "absolute-iron-control" -> "ore_iron_middle";
                default -> null;
            };
            if(stock!=null){
                var actual=SurfaceAssets.map(facts.definition("placed_feature","minecraft:"+stock));
                var modifiers=ClimateRouter.list(actual.get("placement"));
                check("minecraft:biome".equals(SurfaceAssets.map(modifiers.getLast()).get("type")),"stock registry filter");
                var fixture=SurfaceAssets.map(input.get("feature"));
                check(actual.get("feature").equals(fixture.get("feature"))
                        &&modifiers.subList(0,modifiers.size()-1).equals(fixture.get("placement")),"authentic stock feature projection");
            }
            var result=PlacedFeatureOracle.run(input,surfaces,carvers,facts);
            boolean exact=result.blobs().size()==1&&result.blobs().getFirst().length==SurfaceAssets.i(m.get("bytes"))
                    &&sha(result.blobs().getFirst()).equals(m.get("sha256"));
            if(!exact)wrong++;
            if(!baseline)check(exact,"native stock feature "+name+": "+result.output());
            System.out.printf("%s complete native frame exact %s%n",name,exact);
            frames++;bytes+=SurfaceAssets.i(m.get("bytes"));
            if(name.equals("cohort-noise-anchors")){
                cohortDifferences=cohort(input,surfaces,carvers,facts,baseline);
                if(!baseline)physical=1;
            }
        }
        check(frames==11&&bytes==1210940&&(baseline?wrong==9&&cohortDifferences==36:wrong==0&&cohortDifferences==0&&physical==1),"feature anchor witness");
        System.out.printf("%d feature frames, %d native bytes, %d wrong frames, %d physical cohort state mismatches, %d cold FULL%n",
                frames,bytes,wrong,cohortDifferences,physical);
    }

    private static int cohort(Map<?,?> input,SurfaceAssets surface,CarverAssets carvers,FeatureFacts facts,boolean baseline)throws Exception{
        var lv=ClimateRouter.list(input.get("level"));var level=new NoiseTerrain.Level(SurfaceAssets.i(lv.get(0)),SurfaceAssets.i(lv.get(1)));
        String setting=SurfaceAssets.text(input.get("settings"));long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        var source=ClimateBiomeSource.read(input.get("source"));var center=new ChunkPos(0,0);
        var generator=new CarverTerrain(surface,carvers,setting,seed,source,null,null);
        var fresh=new HashMap<ChunkPos,NoiseTerrain.Chunk>();
        for(var p:FeatureDependencyPlan.window(center,2))fresh.put(p,generator.chunk(p.x(),p.z(),level));
        var plan=new ArrayList<ExplicitFeatureCohort.Pass>();
        for(var raw:ClimateRouter.list(input.get("ops"))){
            var op=ClimateRouter.list(raw);var p=new ChunkPos(SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2)));
            var at=new FeatureRegion.Pos(SurfaceAssets.i(op.get(3)),SurfaceAssets.i(op.get(4)),SurfaceAssets.i(op.get(5)));
            plan.add(new ExplicitFeatureCohort.Pass(p,at,Long.parseLong(SurfaceAssets.text(op.get(6)))));
        }
        var cohort=new ExplicitFeatureCohort(center,plan,fresh,facts,surface,setting,source,seed,input.get("feature"));
        check(cohort.take().isEmpty(),"premature explicit receipt");
        for(var p:plan)check(cohort.advance(),"one native pass");
        var receipt=cohort.take().orElseThrow();
        check(receipt.order().equals(plan)&&receipt.columns().size()==9&&!cohort.advance()&&cohort.take().isEmpty(),"sealed explicit receipt");
        int compared=0,bad=0;int[] expectedCenter=null;
        int diamond=SurfaceAssets.state("minecraft:diamond_block"),gold=SurfaceAssets.state("minecraft:gold_block");
        try(var in=new DataInputStream(new GZIPInputStream(resource("cohort.bin.gz")))){
            int total=in.readInt();check(total==25,"native retained neighborhood");
            for(int j=0;j<total;j++){
                var p=new ChunkPos(in.readInt(),in.readInt());var got=receipt.columns().get(p);
                int[] expected=new int[level.height()*256];int runs=in.readInt(),at=0;
                for(int i=0;i<runs;i++){
                    int state=in.readInt(),count=in.readInt();Arrays.fill(expected,at,at+count,state);at+=count;
                }
                check(at==expected.length,"native complete raw column");
                WorldChunk body=got==null?null:got.terrain().column();
                if(body!=null){
                    int n=0;
                    for(int y=level.minY();y<level.topExclusive();y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        if(body.block(x,y,z)!=expected[n])bad++;n++;
                    }
                    compared+=n;
                    check(expected[((40-level.minY())<<8)|(8<<4)|8]==diamond
                            &&expected[((87-level.minY())<<8)|(8<<4)|8]==gold,"native feature anchors absent");
                }
                for(var kind:List.of(OCEAN_FLOOR_WG,WORLD_SURFACE_WG)){
                    for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int value=in.readInt();
                        if(!baseline&&body!=null)check(body.height(kind,x,z)==value,"native generation heights");
                    }
                }
                for(int sy=0;sy<level.height()/16;sy++){
                    int count=in.readInt();var marks=new ArrayList<Integer>();
                    for(int k=0;k<count;k++)marks.add(in.readInt());
                    if(!baseline&&got!=null)check(got.terrain().postProcessing().get(sy).equals(marks),"native fluid mark ordering");
                }
                for(var kind:List.of(WORLD_SURFACE,OCEAN_FLOOR,MOTION_BLOCKING,MOTION_BLOCKING_NO_LEAVES)){
                    for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int value=in.readInt();
                        if(!baseline&&body!=null)check(body.height(kind,x,z)==value,"native final heights");
                    }
                }
                for(int i=0;i<4;i++)check(in.readInt()==0,"marker-only cohort has no BE/tick/entity");
                if(p.equals(center))expectedCenter=expected;
            }
            check(in.readInt()==0&&in.read()==-1,"native no POI/trailing bytes");
        }
        check(compared==9*level.height()*256,"nine actual cohort bodies");
        if(!baseline){
            check(bad==0,"explicit cohort raw body mismatch "+bad);
            var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
            receipt.columns().forEach((p,g)->columns.put(p,new FreshStockDecoration.Column(g.terrain(),g.ticks())));
            var doc=FreshStockLighting.finish(center,columns,false,SavedChunkTicks.stockOwner(),0).document();
            var folder=Files.createTempDirectory("stock-feature-anchor");
            try{
                try(var f=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,57);}
                try(var f=AnvilRegionFile.openReadOnly(folder,center.regionX(),center.regionZ())){
                    var cold=ChunkNbtDocument.read(f.read(center).orElseThrow());
                    check(Arrays.equals(cold.bytes(),doc.bytes())&&Arrays.equals(SavedTerrainColumns.blocks(cold,level),expectedCenter),"native feature anchor cold FULL");
                }
            }finally{try(var files=Files.walk(folder)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        }
        System.out.printf("cohort: %d native state decisions, %d wrong; exact typed receipt and 18 actual source anchor markers%n",compared,bad);
        return bad;
    }
}
