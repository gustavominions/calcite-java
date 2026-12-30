package calcite.world;

import calcite.data.JsonReader;
import calcite.test.StandaloneSkip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native density buffers and complete stock surface frames from the pinned source. */
public final class NativeStockMaterialOresTest {
    static final String ROOT="/native-stock-material-ores/";
    static InputStream resource(String file){return Objects.requireNonNull(NativeStockMaterialOresTest.class.getResourceAsStream(ROOT+file));}
    static void require(boolean b,String message){if(!b)throw new AssertionError(message);}
    static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    static TerrainNoise noise(SurfaceAssets assets,String id,long seed,boolean legacy){
        WorldgenRandomBits r=legacy?new WorldgenRandom.Legacy(seed).forkPositional().fromHashOf(id)
                :new WorldgenRandom.Xoroshiro(seed).forkPositional().fromHashOf(id);
        return TerrainNoise.normal(r,assets.noiseParameters(id),false);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(path==null)StandaloneSkip.missing("pinned stock surface");
        var assets=SurfaceAssets.open(Path.of(path));
        var rows=ClimateRouter.list(JsonReader.parseFrame(new String(resource("cases.json").readAllBytes(),StandardCharsets.UTF_8)));
        byte[] bits;
        try(var gz=new GZIPInputStream(resource("raw-masks.bin.gz"))){bits=gz.readAllBytes();}
        int raw=0,positive=0,bad=0,frames=0,blocks=0,bytes=0,surfaceBad=0,cold=0,oreStates=0;
        for(var value:rows){
            var row=SurfaceAssets.map(value);
            int id=SurfaceAssets.i(row.get("id")),cx=SurfaceAssets.i(row.get("cx")),cz=SurfaceAssets.i(row.get("cz"));
            int lo=SurfaceAssets.i(row.get("lo")),h=SurfaceAssets.i(row.get("height"));
            String setting=SurfaceAssets.text(row.get("settings"));
            long seed=Long.parseLong(SurfaceAssets.text(row.get("seed")));
            var settings=assets.readSettings(setting);
            if(row.get("probe").equals("density")){
                var owner=StockOreVeins.stock(assets,settings,n->noise(assets,n,seed,settings.legacy()));
                var cut=owner.fill(cx*16,cz*16,lo,lo+h);
                var buffer=new ByteArrayOutputStream();
                int differences=0,n=0,p=0;
                try(var out=new DataOutputStream(buffer)){
                    for(int kind=0;kind<2;kind++)for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=lo;y<lo+h;y++){
                        boolean expected=(bits[(raw+n)>>>3]&(1<<((raw+n)&7)))!=0;
                        if(expected)p++;
                        float have=cut.density(kind,cx*16+x,y,cz*16+z);
                        if(Float.floatToRawIntBits(have)!=Float.floatToRawIntBits(expected?.7f:-1f))differences++;
                        out.writeFloat(have);n++;
                    }
                }
                require(n==h*512,"native volume shape");
                String sha=hash(buffer.toByteArray());
                raw+=n;positive+=p;bad+=differences;
                require(differences==0&&sha.equals(row.get("sha256")),"native raw density case "+id+": "+differences+" differences "+sha);
                System.out.printf("density %d: %d decisions, %d positive, %d wrong%n",id,n,p,differences);
            }else{
                var input=SurfaceAssets.map(row.get("input"));
                var result=SurfaceOracle.run(input,List.of(),assets);
                require(result.blobs().size()==1,"surface did not complete "+id+" "+result.output());
                byte[] payload=result.blobs().getFirst();
                String sha=hash(payload);
                boolean matches=payload.length==SurfaceAssets.i(row.get("bytes"))&&sha.equals(row.get("sha256"));
                if(!matches)surfaceBad++;
                require(matches,"native surface case "+id+": "+sha);
                int[] states=new int[h*256];int offset=0,count=0;
                try(var in=new DataInputStream(new ByteArrayInputStream(payload))){
                    int runs=in.readInt();
                    int copper=SurfaceAssets.state("minecraft:copper_ore"),rawCopper=SurfaceAssets.state("minecraft:raw_copper_block"),
                        iron=SurfaceAssets.state("minecraft:deepslate_iron_ore"),rawIron=SurfaceAssets.state("minecraft:raw_iron_block");
                    for(int k=0;k<runs;k++){
                        int state=in.readInt(),n=in.readInt();Arrays.fill(states,offset,offset+n,state);offset+=n;
                        if(state==copper||state==rawCopper||state==iron||state==rawIron)count+=n;
                    }
                }
                oreStates+=count;require(offset==states.length,"surface run completeness");
                if(id==24||id==43){
                    require(count>0,"positive ores absent from the actual column");
                    cold(assets,setting,seed,lo,h,new ChunkPos(cx,cz),ClimateBiomeSource.read(input.get("source")),states);cold++;
                }
                frames++;blocks+=h*256;bytes+=payload.length;
                System.out.printf("surface %d: %d states, %d actual ore states, exact %s%n",id,h*256,count,matches);
            }
        }
        System.out.printf("native ore density: %d raw decisions, %d positive, %d differing; %d surface frames, %d states, %d ore, %d bytes, %d wrong, %d cold MCA%n",
                raw,positive,bad,frames,blocks,oreStates,bytes,surfaceBad,cold);
        require(positive==3181&&raw==26*65536&&frames==20&&blocks==1720320
                &&oreStates==299&&cold==2&&raw==bits.length*8,"stock ore witness did not exercise positive material");
    }

    private static void cold(SurfaceAssets assets,String setting,long seed,int lo,int h,ChunkPos center,
                             ClimateBiomeSource source,int[] expected)throws Exception{
        var level=new NoiseTerrain.Level(lo,h);
        var noise=new SurfaceTerrain(assets,setting,seed,source,null);
        var resolver=source.resolver(new ClimateRouter(setting,seed));
        var quarts=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
        for(var p:FeatureDependencyPlan.window(center,2))quarts.put(p,resolver.quartPalettes(p,lo,h));
        var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var p:FeatureDependencyPlan.window(center,1)){
            var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
            for(var q:FeatureDependencyPlan.window(p,1))neighbors.put(q,quarts.get(q));
            var prepared=FeatureRegion.handoffPrepared(p,new FeatureRegion.Chunk(noise.chunk(p.x(),p.z(),level)),seed,neighbors);
            columns.put(p,new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
        }
        var full=FreshStockLighting.finish(center,columns,true,SavedChunkTicks.stockOwner(),0).document();
        Path folder=Files.createTempDirectory("stock-material-ores");
        try{
            try(var mca=AnvilRegionFile.open(folder,center.regionX(),center.regionZ(),true)){full.writeTo(mca,AnvilCompression.DEFLATE,73);}
            try(var mca=AnvilRegionFile.openReadOnly(folder,center.regionX(),center.regionZ())){
                var saved=ChunkNbtDocument.read(mca.read(center).orElseThrow());
                require(Arrays.equals(saved.bytes(),full.bytes()),"cold exact NBT");
                require(Arrays.equals(SavedTerrainColumns.blocks(saved,level),expected),"cold native stock ore column");
            }
        }finally{try(var files=Files.walk(folder)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
