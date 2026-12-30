package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Native pre_sky_top and full CPU fill, plus raw retained source corners. */
public final class NativeStockSkyTopTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"), WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"), STONE=SurfaceAssets.state("minecraft:stone");

    private static List<?> rows(String path)throws IOException{
        try(var in=Objects.requireNonNull(NativeStockSkyTopTest.class.getResourceAsStream(path))){
            return ClimateRouter.list(JsonReader.parseFrame(new String(in.readAllBytes(),StandardCharsets.UTF_8)));
        }
    }
    private static void require(boolean value,String why){if(!value)throw new AssertionError(why);}
    private static String sha(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static boolean fiveGrid(String name){return name.equals("overworld")||name.equals("amplified")||name.equals("large_biomes");}
    private static int proof(TerrainDensity d,ClimateRouter.Context context,long seed,int x,int z,int lo,int hi){
        var aq=new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,x,lo,z,x+15,hi-1,z+15);
        int top=d.stockSkyTop(context,x,z,lo,hi,aq.skyAbove());
        require(top==hi||(top>=aq.skyAbove()&&(top&15)==0),"unsafe retained sky cut");
        return top;
    }

    public static void main(String[] args)throws Exception{
        int count=0,pruned=0,nativePruned=0,wrong=0,words=0,retained=0,marks=0,bytes=0,states=0;
        for(var raw:rows("/native-stock-sky-top/cases.json")){
            var row=SurfaceAssets.map(raw);String setting=SurfaceAssets.text(row.get("setting"));
            long seed=Long.parseLong(SurfaceAssets.text(row.get("seed")));
            int cx=SurfaceAssets.i(row.get("cx")),cz=SurfaceAssets.i(row.get("cz")),
                levelMin=SurfaceAssets.i(row.get("min")),height=SurfaceAssets.i(row.get("height"));
            int low=SurfaceAssets.i(row.get("low")),high=SurfaceAssets.i(row.get("high")),
                nativeTop=SurfaceAssets.i(row.get("native_top"));
            var level=new NoiseTerrain.Level(levelMin,height);
            var made=new NoiseTerrain(setting,seed).stoneChunk(cx,cz,level,null);
            var wire=new ByteArrayOutputStream();
            try(var out=new DataOutputStream(wire)){TerrainOracle.writeChunk(made,out);}
            byte[] payload=wire.toByteArray();
            boolean exact=payload.length==SurfaceAssets.i(row.get("bytes"))&&sha(payload).equals(row.get("sha256"));
            require(exact,"native full terrain changed "+row.get("id")+" "+sha(payload));
            if(nativeTop<high)nativePruned++;
            states+=height*256;bytes+=payload.length;
            for(int y=levelMin>>4;y<(levelMin+height)>>4;y++)marks+=made.fluidUpdates(y).size();
            if(fiveGrid(setting)){
                var d=new TerrainDensity(setting,seed);var c=d.context();
                var aq=new TerrainAquifer(d,seed,63,AIR,WATER,LAVA,STONE,cx<<4,low,cz<<4,(cx<<4)+15,high-1,(cz<<4)+15);
                require(aq.skyAbove()==Math.max(63,SurfaceAssets.i(row.get("skip"))+1),"native aquifer sky threshold mismatch");
                int top=d.stockSkyTop(c,cx<<4,cz<<4,low,high,aq.skyAbove());
                if(top<high){
                    require(top>=aq.skyAbove()&&(top&15)==0,"out of proven stock suffix");
                    pruned++;
                    for(int y=top;y<high;y+=192){
                        var v=new TerrainNoise.Volume(16,Math.min(192,high-y),16,cx<<4,y,cz<<4,1,1,1);
                        var original=d.densityForBaseTerrain(d.context(),v);
                        var after=d.densityForBaseTerrain(c,v);
                        for(int i=0;i<original.length;i++){
                            if(Float.floatToRawIntBits(original[i])!=Float.floatToRawIntBits(after[i]))wrong++;
                            require(original[i]<0f,"non-negative source density in eliminated suffix");
                        }
                        words+=original.length;
                    }
                    for(int y=top;y<high;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                        require(made.state(x,y,z)==AIR,"eliminated suffix did not remain native air");
                    for(int y=top>>4;y<high>>4;y++)require(made.fluidUpdates(y).isEmpty(),"eliminated suffix scheduled a fluid");
                }
            }else{
                var d=new TerrainDensity(setting,seed);
                require(d.stockSkyTop(d.context(),cx<<4,cz<<4,low,high,63)==high,"foreign preset sky proof");
            }
            count++;
        }
        // Independently pinned native raw density bytes: actual retained
        // source fields may not change a value even if that value is not
        // queried by the pruned terrain fill. Both regular/singleton axes.
        for(var raw:rows("/native-stock-five-grid/cases.json")){
            var row=SurfaceAssets.map(raw);var box=ClimateRouter.list(row.get("box"));
            int[] b=box.stream().mapToInt(SurfaceAssets::i).toArray();
            String setting=SurfaceAssets.text(row.get("setting"));long seed=Long.parseLong(SurfaceAssets.text(row.get("seed")));
            var d=new TerrainDensity(setting,seed);var c=d.context();
            proof(d,c,seed,b[3]&~15,b[5]&~15,-64,320);
            var v=new TerrainNoise.Volume(b[0],b[1],b[2],b[3],b[4],b[5],b[6],b[7],b[8]);
            float[] values=d.densityVolume(c,v);var payload=ByteBuffer.allocate(values.length*4);
            for(float value:values)payload.putInt(Float.floatToRawIntBits(value));
            require(payload.capacity()==SurfaceAssets.i(row.get("bytes"))&&sha(payload.array()).equals(row.get("sha256")),
                    "retained source changed native raw frame "+row.get("id"));
            retained+=values.length;
        }
        require(count==84&&states==7741440&&marks==2656&&bytes==690944&&nativePruned==24
                &&pruned==32&&words==1425408&&retained==891648&&wrong==0,"incomplete sky source witness");
        System.out.printf("native sky: %d full frames, %d states, %d marks, %d exact bytes; %d native cuts, %d admitted Java cuts, %d raw negative/retained exact, %d wrong, %d independent raw words%n",
                count,states,marks,bytes,nativePruned,pruned,words,wrong,retained);
    }
}
