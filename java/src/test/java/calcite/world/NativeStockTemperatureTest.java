package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.StringTag;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Exact native temperature, freeze predicate and column scratch at actual stock biome IDs. */
public final class NativeStockTemperatureTest {
    private static final int[] DY={-1024,-64,-17,-1,0,1,2,18,19,20,21,22,23,24,25,30,40,60,100,112,120,121,122,124,125,126,127,144,160,300,400,1024};
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(asset==null)StandaloneSkip.missing("verified stock material assets");
        var surfaces=SurfaceAssets.open(Path.of(asset));
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        var column=new SurfaceTemperatures.Column(surfaces);
        ByteBuffer rows=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        if(args.length>1)throw new IllegalArgumentException("optional native stock temperature rows");
        var digest=MessageDigest.getInstance("SHA-256");var raw=ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN);
        int count=0,cold=0,wet=0;
        for(int b=0;b<registry.size();b++){
            String biome=((StringTag)registry.encode(b)).value();
            List<?> data=(List<?>)surfaces.biomes.get(biome);
            float base=(float)SurfaceAssets.number(data.getFirst());boolean frozen="frozen".equals(data.get(1));
            boolean precip=false;
            if(rows!=null){check(rows.getInt()==Float.floatToRawIntBits(base)&&(rows.get()!=0)==frozen,"native stock climate metadata: "+biome);precip=rows.get()!=0;}
            for(int sea:new int[]{-64,0,32,63})for(int i=0;i<24;i++){
                int x=i*7919%4096-2048,z=i*3571%8192-4096;
                switch(i){case 0->{x=-64;z=-64;}case 1->{x=-64;z=-58;}case 2->{x=29999999;z=-100;}case 3->{x=29999999;z=-80;}case 4->{x=-29999999;z=29999999;}case 5->{x=29999999;z=-29999999;}}
                column.reset(x,z);
                for(int dy:DY){
                    int y=sea+17+dy;
                    float t=SurfaceTemperatures.at(surfaces,biome,x,y,z,sea),ct=column.at(biome,y,sea);
                    boolean warm=t>=.15f;
                    int bits=Float.floatToRawIntBits(t);String label=biome+"/"+x+","+y+","+z+"/"+sea;
                    check(bits==Float.floatToRawIntBits(ct),"column actual temperature "+label);
                    check(warm==StockClimateNoise.warmEnoughToRain(base,frozen,x,y,z,sea)&&!warm==column.cold(biome,y,sea)
                            &&!warm==SurfaceTemperatures.cold(surfaces,biome,x,y,z,sea),"bounded predicate "+label);
                    if(rows!=null){check(bits==rows.getInt()&&warm==(rows.get()!=0)&&(precip&&warm)==(rows.get()!=0),"native actual climate "+label);}
                    digest.update(raw.putInt(0,bits).put(4,(byte)(warm?1:0)).array(),0,5);
                    count++;if(!warm)cold++;if(warm&&precip)wet++;
                }
            }
        }
        // Per-column metadata can switch biome at a different Y without changing the shared fields.
        for(int i=0;i<128;i++){
            int x=i-65,z=3*i-391;column.reset(x,z);
            for(int j=0;j<registry.size();j++){
                String b=((StringTag)registry.encode((j*17+i)%registry.size())).value();
                int y=70+j;
                float t=SurfaceTemperatures.at(surfaces,b,x,y,z,63);
                check(Float.floatToRawIntBits(column.at(b,y,63))==Float.floatToRawIntBits(t)&&column.cold(b,y,63)==(t<.15f),"biome change inside column");
            }
        }
        for(int y:new int[]{Integer.MIN_VALUE,Integer.MAX_VALUE,-32768,32767})for(int sea:new int[]{Integer.MIN_VALUE,Integer.MAX_VALUE,63})
            check(StockClimateNoise.warmEnoughToRain(.2f,true,-64,y,-64,sea)==(StockClimateNoise.temperatureAt(.2f,true,-64,y,-64,sea)>=.15f),"scalar fallback");
        if(rows!=null)check(!rows.hasRemaining(),"trailing native climate");
        String sha=HexFormat.of().formatHex(digest.digest());
        check(registry.size()==68&&count==208896&&cold==50636&&(rows==null||wet==104692)
                &&sha.equals("ddf7ac278bd7d90ca916381ba5e92ab944a2e2f7f426af1268723eac3a16d714"),"pinned stock climate receipt");
        System.out.printf("%d stock biome IDs, %d exact temperatures, %d cold/%d native raining, sha256 %s%n",registry.size(),count,cold,wet,sha);
    }
}
