package calcite.world;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec.StringTag;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** The stock material owner and native run_surface, including shifted normal noise and density graphs. */
public final class NativeMaterialDensityTest {
    private static final String ROOT="/native-stock-material/";
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static InputStream resource(String name){return Objects.requireNonNull(NativeMaterialDensityTest.class.getResourceAsStream(ROOT+name));}
    private static Map<?,?> json(byte[] raw){return SurfaceAssets.map(JsonReader.parseFrame(new String(raw,StandardCharsets.UTF_8)));}
    private static int[] readStates(DataInputStream in,NoiseTerrain.Level level)throws IOException{
        int[] states=new int[level.height()*256];
        int at=0,runs=in.readInt();
        for(int r=0;r<runs;r++){
            int state=in.readInt(),count=in.readInt();
            Arrays.fill(states,at,at+count,state);at+=count;
        }
        check(at==states.length,"native state runs length");
        for(int k=0;k<512;k++)in.readInt();
        for(int s=0;s<level.height()/16;s++){
            int marks=in.readInt();
            for(int k=0;k<marks;k++)in.readInt();
        }
        return states;
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(path==null){System.out.println("needs pinned surface assets");System.exit(77);}
        var assets=SurfaceAssets.open(Path.of(path));
        List<?> cases=ClimateRouter.list(JsonReader.parseFrame(new String(resource("cases.json").readAllBytes(),StandardCharsets.UTF_8)));
        var directory=Files.createTempDirectory("native-material-density");
        boolean baseline=Arrays.asList(args).contains("--baseline");
        int chunks=0,states=0,made=0,oldErrors=0,refused=0,cold=0;
        try(var input=new DataInputStream(new GZIPInputStream(resource("calx.frames.gz")))){
            for(int ci=0;ci<cases.size();ci++){
                var c=SurfaceAssets.map(cases.get(ci));
                var header=json(input.readNBytes(input.readInt()));
                var lengths=ClimateRouter.list(header.get("blobs"));
                check(lengths.size()==1,"stock native fixture did not complete");
                byte[] nativeBytes=input.readNBytes(SurfaceAssets.i(lengths.getFirst()));
                var got=SurfaceOracle.run(c,List.of(),assets);
                if(got.blobs().isEmpty()){
                    refused++;
                    System.out.println("case "+ci+" refused: "+got.output());
                    check(baseline,"valid native material rule rejected");
                    continue;
                }
                byte[] javaBytes=got.blobs().getFirst();
                boolean exact=Arrays.equals(nativeBytes,javaBytes);
                System.out.println("case "+ci+" native bytes "+nativeBytes.length+", java "+javaBytes.length+", exact "+exact);
                var lv=ClimateRouter.list(c.get("level"));
                var level=new NoiseTerrain.Level(SurfaceAssets.i(lv.get(0)),SurfaceAssets.i(lv.get(1)));
                var ops=ClimateRouter.list(c.get("ops"));
                var src=ClimateBiomeSource.read(c.get("source"));
                long seed=Long.parseLong(SurfaceAssets.text(c.get("seed")));
                var terrain=new SurfaceTerrain(assets,SurfaceAssets.text(c.get("settings")),seed,src,c.get("rule"));
                int ore=SurfaceAssets.state("minecraft:iron_ore"),raw=SurfaceAssets.state("minecraft:raw_iron_block"),filler=SurfaceAssets.state("minecraft:tuff");
                try(var expected=new DataInputStream(new ByteArrayInputStream(nativeBytes));
                    var actual=new DataInputStream(new ByteArrayInputStream(javaBytes))){
                    for(Object item:ops){
                        var op=ClimateRouter.list(item);
                        int[] want=readStates(expected,level),have=readStates(actual,level);
                        int differing=0;
                        for(int j=0;j<want.length;j++){
                            if(want[j]!=have[j])differing++;
                            if(want[j]==ore||want[j]==raw||want[j]==filler)made++;
                        }
                        oldErrors+=differing;states+=want.length;chunks++;
                        if(!baseline){
                            var pos=new ChunkPos(SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2)));
                            var palette=VanillaWorldRegistries.v26_4_1().biomes();
                            var biome=SurfaceAssets.text(SurfaceAssets.map(c.get("source")).get("biome"));
                            var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,palette.size(),palette.decode(new StringTag(biome)));
                            var sections=Collections.nCopies(level.height()/16,quart);
                            var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                            for(var p:FeatureDependencyPlan.window(pos,1)){
                                var body=new FeatureRegion.Chunk(terrain.chunk(p.x(),p.z(),level));
                                var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                                for(var q:FeatureDependencyPlan.window(p,1))neighbors.put(q,sections);
                                var prepared=FeatureRegion.handoffPrepared(p,body,seed,neighbors);
                                columns.put(p,new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
                            }
                            var built=FreshStockLighting.finish(pos,columns,true,SavedChunkTicks.stockOwner(),0);
                            try(var file=AnvilRegionFile.open(directory,pos.x()>>5,pos.z()>>5,true)){
                                built.document().writeTo(file,AnvilCompression.DEFLATE,73);
                            }
                            try(var file=AnvilRegionFile.openReadOnly(directory,pos.x()>>5,pos.z()>>5)){
                                var saved=ChunkNbtDocument.read(file.read(pos).orElseThrow());
                                check(Arrays.equals(saved.bytes(),built.document().bytes()),"cold physical document");
                                check(Arrays.equals(SavedTerrainColumns.blocks(saved,level),want),"cold physical native material states");
                                cold++;
                            }
                        }
                    }
                    check(expected.read()==-1&&actual.read()==-1,"complete material frames");
                }
                if(!baseline)check(exact,"material native bytes differ in case "+ci+" ("+oldErrors+" state mismatches)");
            }
            check(input.read()==-1,"no trailing native frames");
        }finally{try(var entries=Files.walk(directory)){for(var p:entries.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        check(made>0&&(!baseline||refused>0||oldErrors>0),"actual material branches not exercised");
        if(!baseline)check(chunks==11&&cold==11&&states==360448&&oldErrors==0&&refused==0,"complete native material witness");
        System.out.printf("native materials: %d chunks, %d states, %d ore/filler states, %d differing, %d refused cases, %d cold FULL%n",
                chunks,states,made,oldErrors,refused,cold);
    }
}
