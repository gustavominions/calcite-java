package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.FeatureRegion.Pos;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.IntStream;

/** Actual native flat compiler and native place_placed output. */
public final class StockFlatPlacementPlanTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-16,64);
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(-16,64,0);
    private static final String BIOME="minecraft:plains";
    private static final int BEDROCK=SurfaceAssets.state("minecraft:bedrock"),
            STONE=SurfaceAssets.state("minecraft:stone"),GRASS=SurfaceAssets.state("minecraft:grass_block"),
            WATER=SurfaceAssets.state("minecraft:water");
    private static int terrain(int rel,int x,int z){
        if(rel==0)return BEDROCK;
        if(rel<=15)return STONE;
        if(rel==16)return GRASS;
        if((rel==17||rel==18)&&((x+z)&3)==0)return WATER;
        if(rel==30&&((x*3+z*5)&7)==1)return STONE;
        return FeatureRegion.AIR;
    }
    private static FeatureRegion region(FeatureFacts facts){
        var states=new int[64*256];var floor=new int[256];var surface=new int[256];
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            boolean ceiling=((x*3+z*5)&7)==1;
            floor[z*16+x]=ceiling?15:1;
            surface[z*16+x]=ceiling?15:((x+z)&3)==0?3:1;
            for(int y=0;y<64;y++)states[(y<<8)|(z<<4)|x]=terrain(y,x,z);
        }
        var body=new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(4,List.of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        return new FeatureRegion(0,0,facts,chunks,1L,null,null,0,64)
                .withBlockBiomes((x,y,z)->BIOME).withSkyLight(false).withNativePlacementPlan();
    }
    private static String ops(PlacedBlockFeature feature){
        byte[] ops=feature.placementOpcodes();
        if(ops.length==0)return "-";
        var joined=new StringJoiner(",");
        for(byte op:ops)joined.add(Byte.toString(op));
        return joined.toString();
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void cold(FeatureRegion w,Path dir)throws IOException{
        var reg=VanillaWorldRegistries.v26_4_1().biomes();
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.size(),reg.decode(new StringTag(BIOME)));
        var quarts=Collections.nCopies(4,quart);var center=new ChunkPos(0,0);
        var columns=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var p:FeatureDependencyPlan.window(center,1)){
            var near=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var k:FeatureDependencyPlan.window(p,1))near.put(k,quarts);
            var c=w.chunk(p.x()<<4,p.z()<<4);
            var prep=FeatureRegion.handoffPrepared(p,c,1L,near);
            columns.put(p,new FreshStockDecoration.Column(prep.terrain(),prep.ticks()));
        }
        var full=FreshStockLighting.finish(center,columns,false,SavedChunkTicks.stockOwner(),0).document();
        try(var saved=AnvilRegionFile.open(dir,0,0,true)){full.writeTo(saved,AnvilCompression.DEFLATE,17);saved.force();}
        try(var saved=AnvilRegionFile.openReadOnly(dir,0,0)){
            byte[] bytes=saved.read(center).orElseThrow();
            check(Arrays.equals(bytes,full.bytes()),"cold raw FULL");
            check(Arrays.equals(SavedTerrainColumns.blocks(ChunkNbtDocument.read(bytes),LEVEL),w.chunk(0,0).blocks),"cold FULL blocks");
        }
    }
    private static final FeatureSchedule SCHEDULE=new FeatureSchedule(Map.of(BIOME,List.of(List.of("fixture"))));
    private static void verify(FeatureFacts facts)throws Exception{
        var catalog=new StockFeatureCatalog(facts,BOUNDS);
        int named=0,caseCount=0,edits=0,positive=0,seen=0,cold=0,mixed=0;
        Object first=null;
        var temp=Files.createTempDirectory("stock-flat-placement-native");
        try(var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockFlatPlacementPlanTest.class.getResourceAsStream("/calcite/world/native-stock-flat-placement-plan.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=input.readLine())!=null;){
                var row=line.split("\\|");
                if(row[0].equals("plan")){
                    var p=PlacedBlockFeature.withStockCatalog(row[1],catalog);
                    check(ops(p).equals(row[2]),"stock opcode "+row[1]+" native "+row[2]+" Java "+ops(p));
                    named++;continue;
                }
                check(row[0].equals("case"),"unexpected native row "+line);
                int index=Integer.parseInt(row[1]);long seed=Long.parseLong(row[2]);
                Object raw=JsonReader.parseFrame(row[7]);
                if(first==null)first=raw;
                var p=PlacedBlockFeature.withStockCatalog(raw,catalog);
                check(ops(p).equals(row[6]),"native case opcode "+index+" expected "+row[6]+" got "+ops(p));
                boolean fallback=false;
                for(byte op:p.placementOpcodes()){seen|=1<<op;if(op==0)fallback=true;}
                if(fallback)mixed++;
                var w=region(facts);
                var random=WorldgenRandom.xoroshiro(seed);
                boolean accepted=p.registered(w,random,new Pos(Integer.parseInt(row[3]),Integer.parseInt(row[4]),Integer.parseInt(row[5])),SCHEDULE,"fixture");
                String[] result=Objects.requireNonNull(input.readLine()).split("\\|");
                check(result[0].equals("result")&&accepted==(Integer.parseInt(result[1])==1)
                        &&random.nextLong()==Long.parseLong(result[2]),"native result/RNG "+index+" seed "+seed);
                if(accepted)positive++;
                int[][] expected=new int[9][64*256];
                int[] base=expected[0];
                for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)base[(y<<8)|(z<<4)|x]=terrain(y,x,z);
                for(int k=1;k<9;k++)System.arraycopy(base,0,expected[k],0,base.length);
                while(!(line=Objects.requireNonNull(input.readLine())).equals("end")){
                    var edit=line.split("\\|");check(edit[0].equals("edit"),"native edit expected");
                    int x=Integer.parseInt(edit[1]),y=Integer.parseInt(edit[2]),z=Integer.parseInt(edit[3]);
                    int k=((z>>4)+1)*3+(x>>4)+1;
                    expected[k][((y+16)<<8)|((z&15)<<4)|(x&15)]=Integer.parseInt(edit[4]);edits++;
                }
                // Compare every state, including all untouched neighboring
                // columns: branch order matters because providers and predicates
                // read and write the same mutable region during traversal.
                for(int cz=-1;cz<=1;cz++)for(int cx=-1;cx<=1;cx++){
                    int[] blocks=w.chunk(cx*16,cz*16).blocks;int k=(cz+1)*3+(cx+1);
                    int mismatch=Arrays.mismatch(blocks,expected[k]);
                    if(mismatch>=0)throw new AssertionError("native cell case "+index+" seed "+seed+" at "+(cx*16+(mismatch&15))+","+((mismatch>>8)-16)+","+(cz*16+((mismatch>>4)&15)));
                }
                if(seed==17&&accepted){cold(w,Files.createDirectory(temp.resolve("case"+index)));cold++;}
                caseCount++;
            }
        }finally{try(var paths=Files.walk(temp)){for(var file:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        check(named==299&&caseCount==30&&seen==0xffff&&positive>=18&&cold>=6&&mixed>=6,"native opcode/execution coverage "+named+"/"+caseCount+"/"+seen+"/"+positive+"/"+cold+"/"+mixed);
        // The new interpreter must not turn an unregistered biome-filter
        // use into a top-level feature or bypass the existing Java budget.
        try{
            PlacedBlockFeature.withStockCatalog(first,catalog).place(region(facts),WorldgenRandom.xoroshiro(17),new Pos(0,20,0));
            throw new AssertionError("unregistered biome feature accepted");
        }catch(IllegalStateException expected){check(expected.getMessage().contains("unregistered feature"),"wrong biome refusal");}
        var count=Map.of("type","minecraft:count","count",4096);
        var huge=Map.of("feature",Map.of("type","minecraft:no_op"),"placement",List.of(count,count));
        try{
            PlacedBlockFeature.withStockCatalog(huge,catalog).place(region(facts),WorldgenRandom.xoroshiro(1),new Pos(0,1,0));
            throw new AssertionError("placement budget bypassed");
        }catch(IllegalArgumentException expected){check(expected.getMessage().contains("expansion budget exhausted"),"wrong budget refusal");}
        System.out.printf(Locale.ROOT,"%d authored root opcode arrays; %d native flat/mixed placements (%d positive), %d exact edits, %,d state comparisons, %d cold FULL columns; all 15 opcodes plus fallback, unchanged biome/budget refusals%n",
                named,caseCount,positive,edits,caseCount*9L*64*256,cold);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        verify(FeatureFacts.open(Path.of(path)));
    }
}
