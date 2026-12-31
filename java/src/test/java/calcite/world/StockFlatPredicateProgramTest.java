package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

/** Exact native FlatPred table and tri-state result for official authored
 * predicate holders and explicit edge controls. */
public final class StockFlatPredicateProgramTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-16,64);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(-16,64,0);
    private static final int BEDROCK=SurfaceAssets.state("minecraft:bedrock"),STONE=SurfaceAssets.state("minecraft:stone"),
            GRASS=SurfaceAssets.state("minecraft:grass_block"),LEAVES=SurfaceAssets.state("minecraft:oak_leaves"),
            WATER=SurfaceAssets.state("minecraft:water"),FLOW=FeatureFacts.property(WATER,"level","3"),
            LAVA=SurfaceAssets.state("minecraft:lava"),SLAB=SurfaceAssets.state("minecraft:oak_slab"),
            WET=FeatureFacts.property(FeatureFacts.property(SLAB,"type","bottom"),"waterlogged","true"),
            CAVE=SurfaceAssets.state("minecraft:cave_air");
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static int state(int relative,int x,int z){
        if(relative==0)return BEDROCK;
        if(relative<=4)return STONE;
        int pattern=(x*3+z*5)&7;
        if(relative==5)return switch(pattern){
            case 0 -> WATER;case 1 -> FLOW;case 2 -> LAVA;case 3 -> WET;case 4 -> GRASS;case 5 -> SLAB;
            case 6 -> LEAVES;default -> FeatureRegion.AIR;
        };
        if(relative==6&&pattern==1||relative==21&&pattern==0)return CAVE;
        if(relative==22&&pattern==1)return FeatureRegion.VOID;
        if(relative==40&&pattern==2)return STONE;
        return FeatureRegion.AIR;
    }
    private static FeatureRegion region(FeatureFacts facts,boolean explicit){
        var states=new int[64*256];var floors=new int[256];var surfaces=new int[256];
        Arrays.fill(floors,-16);Arrays.fill(surfaces,-16);
        for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int value=state(y,x,z),column=(z<<4)|x;
            states[(y<<8)|column]=value;
            if(PROPERTIES.height(value,WorldChunk.Heightmap.OCEAN_FLOOR_WG.mask()))floors[column]=y-15;
            if(PROPERTIES.height(value,WorldChunk.Heightmap.WORLD_SURFACE_WG.mask()))surfaces[column]=y-15;
        }
        var body=new NoiseTerrain.Chunk(LEVEL,states,floors,surfaces,Collections.nCopies(4,List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        var w=new FeatureRegion(0,0,facts,chunks,1L,null,null,0,64).withBlockBiomes((x,y,z)->"minecraft:plains");
        return explicit?w.withNativePlacementPlan():w;
    }
    private static Object lookup(Object raw,String path){
        for(String part:path.split("/")){
            if(part.isEmpty())continue;
            raw=raw instanceof Map<?,?> m?m.get(part):((List<?>)raw).get(Integer.parseInt(part));
        }
        return Objects.requireNonNull(raw);
    }
    private static String next(BufferedReader in)throws IOException{return Objects.requireNonNull(in.readLine(),"native trace ended");}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static int[] ints(String[] row,int start){var out=new int[row.length-start];for(int i=0;i<out.length;i++)out[i]=Integer.parseInt(row[start+i]);return out;}
    private static byte[] resource(String name)throws IOException{
        try(var in=StockFlatPredicateProgramTest.class.getResourceAsStream(name)){
            return Objects.requireNonNull(in,name).readAllBytes();
        }
    }
    private static void verify(FeatureFacts facts,Path factsPath)throws Exception{
        var reader=new FeaturePredicates(facts,BOUNDS);var world=region(facts,true);
        int sources=0,controls=0,compiled=0,refused=0,nodes=0,words=0,cells=0,fallbacks=0,seen=0;
        try(var input=new BufferedReader(new InputStreamReader(new ByteArrayInputStream(resource(
                "/calcite/world/native-stock-flat-predicate-program.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){
                String[] source=line.split("\\|",-1);Object raw;
                if(source[0].equals("source")){raw=lookup(facts.definition(source[1],source[2]),source[3]);sources++;}
                else if(source[0].equals("control")){raw=JsonReader.parseFrame(source[1]);controls++;}
                else throw new AssertionError("unexpected native row "+line);
                var scalar=reader.read(raw);
                var flat=StockPredicateProgram.compile(facts,BOUNDS,raw);
                String head=next(input);String[] row=head.split("\\|");
                if(head.equals("none")){
                    check(flat==null,"native unsupported predicate compiled "+line);
                    check(next(input).equals("end"),"native missing end");
                    refused++;continue;
                }
                check(row[0].equals("ir")&&flat!=null,"native predicate not compiled "+line);
                int root=Integer.parseInt(row[1]),count=Integer.parseInt(row[2]),kids=Integer.parseInt(row[3]),sets=Integer.parseInt(row[4]);
                check(flat.root()==root&&flat.size()==count&&flat.children().length==kids&&flat.setCount()==sets,"native IR shape "+line);
                for(int i=0;i<count;i++){
                    String[] node=next(input).split("\\|");
                    check(node[0].equals("node")&&Arrays.equals(flat.node(i),ints(node,1)),
                            "native IR node "+line+" "+Arrays.toString(node)+" Java "+Arrays.toString(flat.node(i)));
                    seen|=1<<Integer.parseInt(node[1]);nodes++;
                }
                var child=next(input).split("\\|");
                check(child[0].equals("kids")&&Arrays.equals(flat.children(),ints(child[1].split(","),0)),"native child indices "+line);
                for(int i=0;i<sets;i++){
                    String[] set=next(input).split("\\|");
                    check(set[0].equals("set"),"native set expected");
                    String[] rawWords=set[1].split(",");long[] expected=new long[rawWords.length];
                    for(int j=0;j<expected.length;j++)expected[j]=Long.parseUnsignedLong(rawWords[j]);
                    check(Arrays.equals(flat.words(i),expected),"native block words "+line);words+=expected.length;
                }
                for(String test;(test=next(input)).equals("end")==false;){
                    String[] v=test.split("\\|");
                    check(v[0].equals("test"),"native test expected");
                    var p=new Pos(Integer.parseInt(v[1]),Integer.parseInt(v[2]),Integer.parseInt(v[3]));
                    int nativeFlat=Integer.parseInt(v[4]),nativeScalar=Integer.parseInt(v[5]);
                    int actual=flat.test(world,p.x(),p.y(),p.z());
                    check(actual==nativeFlat,"native tri-state "+line+" "+test+" Java "+actual);
                    boolean javaScalar=scalar.at(world,p);
                    check(javaScalar==(nativeScalar==1),"native scalar "+line+" "+test+" Java "+javaScalar);
                    check((actual<0?javaScalar:actual==1)==(nativeScalar==1),"flat/scalar result "+line+" "+test);
                    cells++;if(actual<0)fallbacks++;
                }
                compiled++;
            }
        }
        check(sources==71&&controls==31&&seen==0xfff&&compiled>60&&refused>0&&fallbacks>0,"native corpus coverage");
        Object always=Map.of("type","minecraft:true");
        var p=StockPredicateProgram.compile(facts,BOUNDS,always);
        check(p.test(region(facts,false),0,0,0)==-1,"default lane admitted raw predicate");
        check(p.test(region(FeatureFacts.open(factsPath),true),0,0,0)==-1,"foreign facts admitted raw predicate");
        check(p.test(region(facts,true).withSharedReadOnly(),0,0,0)==-1,"shared read only raw predicate");
        check(p.test(region(facts,true).withBelowZeroWrites(),0,0,0)==-1,"retained below-zero raw predicate");
        var imposter=region(facts,true);imposter.chunk(0,0).imposter=true;
        check(p.test(imposter,0,0,0)==-1,"imposter admitted raw predicate");
        System.out.printf(Locale.ROOT,"%d distinct official predicate roots, %d explicit controls, %d compiled/%d scalar-only, %d exact native IR nodes, %d block-set words, %d tri-state+scalar decisions (%d native fallbacks), 12 opcode kinds and five owner refusals%n",
                sources,controls,compiled,refused,nodes,words,cells,fallbacks);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        Path f=Path.of(path);verify(FeatureFacts.open(f),f);
    }
}
