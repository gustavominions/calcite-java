package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Interleaved independent workers, seeded with invalid scratch data, against native whole and raw frames. */
public final class NativeOwnedDensityScratchTest {
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static final int WORDS=16*192*16;
    private record Graph(String setting,long seed) {}
    private record Owner(NoiseTerrain terrain,NoiseTerrain.FillScratch work) {}
    private record Raw(TerrainDensity density,NoiseTerrain.FillScratch work) {}
    private static List<?> rows(String name)throws IOException{
        try(var in=Objects.requireNonNull(NativeOwnedDensityScratchTest.class.getResourceAsStream("/native-stock-"+name+"/cases.json"))){
            return ClimateRouter.list(JsonReader.parseFrame(new String(in.readAllBytes(),StandardCharsets.UTF_8)));
        }
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static Graph key(Map<?,?> r){return new Graph(SurfaceAssets.text(r.get("setting")),Long.parseLong(SurfaceAssets.text(r.get("seed"))));}
    private static void poison(float[] f){Arrays.fill(f,POISON);}
    private static void rejected(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid scratch admitted");}

    public static void main(String[] args)throws Exception{
        List<?> full=rows("sky-top"),raw=rows("five-grid");
        var owners=new HashMap<Graph,Owner>();int states=0,bytes=0,words=0;
        // Cases are stored by preset/seed; alternate owners every column and then return to each owner.
        for(int local=0;local<6;local++)for(int i=local;i<full.size();i+=6){
            var r=SurfaceAssets.map(full.get(i));var k=key(r);
            var o=owners.computeIfAbsent(k,g->{var s=new NoiseTerrain.FillScratch();return new Owner(new NoiseTerrain(g.setting,g.seed,null,s),s);});
            var a=o.work.buffer(0,WORDS);var b=o.work.buffer(1,WORDS);check(a!=b,"aliased segments");poison(a);poison(b);
            var level=new NoiseTerrain.Level(SurfaceAssets.i(r.get("min")),SurfaceAssets.i(r.get("height")));
            var chunk=o.terrain.stoneChunk(SurfaceAssets.i(r.get("cx")),SurfaceAssets.i(r.get("cz")),level,null);
            var buf=new ByteArrayOutputStream();try(var out=new DataOutputStream(buf)){TerrainOracle.writeChunk(chunk,out);}
            check(buf.size()==SurfaceAssets.i(r.get("bytes"))&&sha(buf.toByteArray()).equals(r.get("sha256")),"whole fill "+r.get("id"));
            check(a==o.work.buffer(0,1)&&b==o.work.buffer(1,1),"smaller cut reallocated retained storage");
            states+=level.height()*256;bytes+=buf.size();
        }
        var raws=new HashMap<Graph,Raw>();
        for(int local=0;local<4;local++)for(int i=local;i<raw.size();i+=4){
            var r=SurfaceAssets.map(raw.get(i));var k=key(r);
            var o=raws.computeIfAbsent(k,g->new Raw(new TerrainDensity(g.setting,g.seed),new NoiseTerrain.FillScratch()));
            var context=o.work.begin(o.density);var buffer=o.work.buffer(0,WORDS);poison(buffer);
            var d=ClimateRouter.list(r.get("box")).stream().mapToInt(SurfaceAssets::i).toArray();
            var v=new TerrainNoise.Volume(d[0],d[1],d[2],d[3],d[4],d[5],d[6],d[7],d[8]);
            o.density.writeBaseTerrain(context,v,buffer);
            var payload=ByteBuffer.allocate(v.size()*4);
            for(int n=0;n<v.size();n++)payload.putInt(Float.floatToRawIntBits(buffer[n]));
            for(int n=v.size();n<buffer.length;n++)check(Float.floatToRawIntBits(buffer[n])==Float.floatToRawIntBits(POISON),"tail overwritten");
            check(payload.capacity()==SurfaceAssets.i(r.get("bytes"))&&sha(payload.array()).equals(r.get("sha256")),"raw prefix "+r.get("id"));
            words+=v.size();
        }
        var selected=raws.values().iterator().next();
        rejected(()->selected.work.begin(new TerrainDensity("end",0)));
        rejected(()->selected.work.buffer(2,1));rejected(()->selected.work.buffer(0,WORDS+1));
        check(full.size()==84&&owners.size()==14&&states==7741440&&bytes==690944&&raw.size()==36&&raws.size()==9&&words==891648,"incomplete pinned witness");
        System.out.printf("owned density: %d whole native frames, %d states, %d exact bytes; %d raw frames, %d exact f32; %d floats max per owner%n",
                full.size(),states,bytes,raw.size(),words,2*WORDS);
    }
}
