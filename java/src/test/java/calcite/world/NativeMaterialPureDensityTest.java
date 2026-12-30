package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native actual run_surface over the context-free stock density registry. */
public final class NativeMaterialPureDensityTest {
    private static final String RESOURCE="/native-stock-material-pure/";
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static String resource(String path)throws IOException{
        try(var in=Objects.requireNonNull(NativeMaterialPureDensityTest.class.getResourceAsStream(RESOURCE+path))){
            return new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    private static void cold(Map<?,?> input,SurfaceAssets assets,int[] expected)throws Exception{
        var levelRaw=ClimateRouter.list(input.get("level"));
        var level=new NoiseTerrain.Level(SurfaceAssets.i(levelRaw.get(0)),SurfaceAssets.i(levelRaw.get(1)));
        var op=ClimateRouter.list(ClimateRouter.list(input.get("ops")).getFirst());
        var pos=new ChunkPos(SurfaceAssets.i(op.get(1)),SurfaceAssets.i(op.get(2)));
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        String setting=SurfaceAssets.text(input.get("settings"));
        var source=ClimateBiomeSource.read(input.get("source"));
        var owner=new SurfaceTerrain(assets,setting,seed,source,input.get("rule"));
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var biome=SurfaceAssets.text(SurfaceAssets.map(input.get("source")).get("biome"));
        var quarts=Collections.nCopies(level.height()/16,new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,
                registry.size(),registry.decode(new StringTag(biome))));
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var q:FeatureDependencyPlan.window(pos,1)){
            var chunk=new FeatureRegion.Chunk(owner.chunk(q.x(),q.z(),level));
            var near=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            for(var at:FeatureDependencyPlan.window(q,1))near.put(at,quarts);
            var prepared=FeatureRegion.handoffPrepared(q,chunk,seed,near);
            columns.put(q,new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
        }
        var body=FreshStockLighting.finish(pos,columns,!setting.equals("minecraft:nether"),SavedChunkTicks.stockOwner(),0).document();
        Path folder=Files.createTempDirectory("material-pure-native");
        try{
            try(var mca=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){body.writeTo(mca,AnvilCompression.DEFLATE,73);}
            try(var mca=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                var saved=ChunkNbtDocument.read(mca.read(pos).orElseThrow());
                require(Arrays.equals(saved.bytes(),body.bytes())&&Arrays.equals(SavedTerrainColumns.blocks(saved,level),expected),"native material cold FULL");
            }
        }finally{try(var files=Files.walk(folder)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static void refusals(Map<?,?> input,SurfaceAssets pure)throws Exception{
        for(Object invalid:List.of("minecraft:foreign_graph","minecraft:overworld/final_density",
                "minecraft:overworld_amplified/depth",Map.of("type","minecraft:beardifier"),
                Map.of("type","minecraft:blend_alpha"),Map.of("type","minecraft:blend_offset"),
                Map.of("type","minecraft:blend_density","input",.5))){
            var c=new LinkedHashMap<Object,Object>(input);
            var rule=new LinkedHashMap<Object,Object>(SurfaceAssets.map(input.get("rule")));
            var seq=new ArrayList<Object>(ClimateRouter.list(rule.get("sequence")));
            var ore=new LinkedHashMap<Object,Object>(SurfaceAssets.map(seq.getFirst()));ore.put("density",invalid);
            seq.set(0,ore);rule.put("sequence",seq);c.put("rule",rule);
            var result=SurfaceOracle.run(c,List.of(),pure);
            require(result.blobs().isEmpty()&&"rule".equals(result.output().get("invalid")),"unowned density admitted "+invalid);
        }
    }

    public static void main(String[] args)throws Exception{
        boolean baseline=args.length==1&&args[0].equals("--baseline");
        String old=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),pure=System.getenv("CALCITE_TEST_SURFACE_PURE_DENSITY_ASSETS");
        if(old==null||!baseline&&pure==null)StandaloneSkip.missing("pinned old and pure density surface assets");
        var oldAsset=SurfaceAssets.open(Path.of(old));
        var all=baseline?null:SurfaceAssets.open(Path.of(pure));
        if(!baseline)require(oldAsset.densities.size()==7&&all.densities.size()==31,"complete pure stock registry");
        var cases=ClimateRouter.list(JsonReader.parseFrame(resource("cases.json")));
        String[] hashes=resource("hashes.tsv").lines().toArray(String[]::new);
        int frames=0,blocks=0,chunks=0,bytes=0,ores=0,refused=0,differing=0,cold=0;
        int ore=SurfaceAssets.state("minecraft:iron_ore"),raw=SurfaceAssets.state("minecraft:raw_iron_block"),filler=SurfaceAssets.state("minecraft:tuff");
        var digest=MessageDigest.getInstance("SHA-256");
        for(int i=0;i<cases.size();i++){
            var row=SurfaceAssets.map(cases.get(i));String name=SurfaceAssets.text(row.get("id"));
            boolean named=row.get("export").equals("pure");if(named&&baseline)continue;
            var input=SurfaceAssets.map(row.get("input"));var result=SurfaceOracle.run(input,List.of(),named?all:oldAsset);
            if(result.blobs().size()!=1){
                refused++;System.err.println(name+" refused: "+result.output());if(!baseline)throw new AssertionError(name);continue;
            }
            byte[] payload=result.blobs().getFirst();
            String got=HexFormat.of().formatHex(digest.digest(payload));
            String[] expected=hashes[i].split("\t");
            require(expected[0].equals(name),"fixture order");
            if(!(payload.length==Integer.parseInt(expected[1])&&got.equals(expected[2]))){
                differing++;System.err.println(name+" native payload differs: "+got);
                if(!baseline)throw new AssertionError(name);
            }
            frames++;bytes+=payload.length;
            var ops=ClimateRouter.list(input.get("ops"));int height=SurfaceAssets.i(ClimateRouter.list(input.get("level")).get(1));
            int placed=0;boolean physical=!baseline&&(name.equals("legacy-temperature-modern")||name.equals("minecraft:end/islands"));
            int[] expectedStates=physical?new int[height*256]:null;boolean first=true;
            try(var in=new DataInputStream(new ByteArrayInputStream(payload))){
                for(var ignored:ops){
                    int n=in.readInt(),count=0;
                    for(int k=0;k<n;k++){
                        int state=in.readInt(),length=in.readInt();
                        if(physical&&first)Arrays.fill(expectedStates,count,count+length,state);
                        count+=length;if(state==ore||state==raw||state==filler)placed+=length;
                    }
                    first=false;
                    require(count==height*256,name+" full state count");blocks+=count;chunks++;
                    for(int k=0;k<512;k++)in.readInt();
                    for(int s=0;s<height/16;s++){int m=in.readInt();for(int k=0;k<m;k++)in.readInt();}
                }
                require(in.read()==-1,"trailing payload");
            }
            if(physical){cold(input,named?all:oldAsset,expectedStates);cold++;}
            require(placed>0,name+" actual stock ore/filler selection");ores+=placed;
        }
        if(baseline)require(refused==3&&differing==4,"old seeded/refused witness");
        else {
            require(cases.size()==38&&frames==38&&chunks==45&&blocks==184320&&bytes==881832&&ores==81496&&cold==2&&refused==0&&differing==0,"native frame totals");
            refusals(SurfaceAssets.map(SurfaceAssets.map(cases.getFirst()).get("input")),all);
            // The optional projection cannot change the default stock owner.
            for(int index:new int[]{0,1}){
                var input=new LinkedHashMap<Object,Object>(SurfaceAssets.map(SurfaceAssets.map(cases.get(index)).get("input")));
                input.remove("rule");
                var a=SurfaceOracle.run(input,List.of(),oldAsset);var b=SurfaceOracle.run(input,List.of(),all);
                require(a.output().equals(b.output())&&a.blobs().size()==1&&b.blobs().size()==1
                        &&Arrays.equals(a.blobs().getFirst(),b.blobs().getFirst()),"unchanged stock default");
            }
            Path damaged=Files.createTempFile("surface-pure-damaged",".gz");
            try{
                byte[] data=Files.readAllBytes(Path.of(pure));data[data.length/2]^=1;Files.write(damaged,data);
                try{SurfaceAssets.open(damaged);throw new AssertionError("damaged projection admitted");}
                catch(IOException expected){}
            }finally{Files.delete(damaged);}
        }
        System.out.printf("pure stock material: %d frames, %d columns, %d states, %d ore/filler, %d bytes, %d wrong frames, %d refusals, %d cold FULL%n",
                frames,chunks,blocks,ores,bytes,differing,refused,cold);
    }
}
