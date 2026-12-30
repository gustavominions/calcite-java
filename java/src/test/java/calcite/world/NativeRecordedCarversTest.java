package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Real stock biome owners, direct masks, native persistent Corners masks. */
public final class NativeRecordedCarversTest {
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final class Near implements CarvingGeometry.Nearby{
        final ClimateBiomeSource.Resolver climate;
        final CarverAssets assets;
        final Map<String,CarvingGeometry.Carver> refs=new HashMap<>();
        final Map<String,List<CarvingGeometry.Carver>> byBiome=new HashMap<>();
        int calls;
        Near(CarverAssets assets,ClimateBiomeSource src,String preset,long seed){
            this.assets=assets;climate=src.resolver(new ClimateRouter(preset,seed));
        }
        public List<CarvingGeometry.Carver> at(int x,int z){
            calls++;String biome=climate.biomeAtQuart((x<<4)>>2,0,(z<<4)>>2);
            return byBiome.computeIfAbsent(biome,b->assets.forBiome(b,refs));
        }
    }
    public static void main(String[] args)throws Exception{
        String assets=System.getenv("CALCITE_TEST_CARVER_ASSETS");
        if(assets==null)StandaloneSkip.missing("verified stock carver assets");
        var data=CarverAssets.open(Path.of(assets));
        var digest=MessageDigest.getInstance("SHA-256");
        ByteBuffer nativeRows=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        if(args.length>1)throw new IllegalArgumentException("optional native carving rows");
        var word=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        int queries=0,cachedCalls=0,scalarCalls=0,peakElls=0,peakBytes=0;
        long states=0,carved=0;
        for(int profile=0;profile<3;profile++){
            String preset=profile==2?"nether":"overworld";long seed=profile==0?42:profile==1?-47:3070;
            int min=profile==2?0:-64,full=profile==2?256:384,noise=profile==2?128:384,sea=profile==2?32:63;
            var gen=new CarverProviders.Bounds(min,noise,sea);
            var source=ClimateBiomeSource.read(profile==1?Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"):
                    Map.of("type","minecraft:fixed","biome",profile==2?"minecraft:nether_wastes":"minecraft:plains"));
            var a=new Near(data,source,preset,seed);var b=new Near(data,source,preset,seed);
            var recorded=new CarvingGeometry.RecordedPaths(seed,gen,a);
            for(int i=0;i<24;i++){
                int x=-3+i%4,z=5+i/4,lo=min,h=full;
                boolean upgrading=false;
                switch(i){
                    case 16->{x=29;z=-27;}case 17->{x=-3;z=5;}
                    case 18->{x=-35;z=-27;}case 19->{x=-2;z=6;lo=min+16;h=32;}
                    case 20->{x=-3;z=5;h=64;upgrading=true;}case 21->{x=-1874998;z=1874997;}
                    case 22->{x=-3;z=5;}case 23->{x=-2;z=6;h=64;upgrading=true;}
                }
                var level=new NoiseTerrain.Level(lo,h);
                var ordinary=CarvingGeometry.generate(seed,x,z,level,gen,upgrading,b);
                var kept=recorded.generate(x,z,level,upgrading);
                String label=profile+"/"+i;require(Arrays.equals(ordinary.words(),kept.words()),"scalar mask "+label);
                long count=0;
                for(int y=lo;y<lo+h;y++)for(int lz=0;lz<16;lz++){
                    int bits=0;
                    for(int lx=0;lx<16;lx++)if(kept.carved(lx,y,lz))bits|=1<<lx;
                    count+=Integer.bitCount(bits);
                    if(nativeRows!=null){int expected=nativeRows.getInt();if(bits!=expected)throw new AssertionError(label+" native row at "+y+","+lz+": "+bits+" != "+expected);}
                    digest.update(word.putInt(0,bits).array());states+=16;
                }
                require(count==kept.size(),label+" exact mask count");carved+=count;queries++;
                require(recorded.retainedEllipsoids()<=32768&&recorded.retainedBytes()<=4<<20,"retained path budget");
                peakElls=Math.max(peakElls,recorded.retainedEllipsoids());peakBytes=Math.max(peakBytes,recorded.retainedBytes());
            }
            cachedCalls+=a.calls;scalarCalls+=b.calls;
        }
        if(nativeRows!=null)require(!nativeRows.hasRemaining(),"trailing native masks");
        String sha=HexFormat.of().formatHex(digest.digest());
        require(queries==72&&states==5627904&&carved==83162&&cachedCalls<scalarCalls/2&&scalarCalls==20808&&
                sha.equals("90a2320d61ce8d39962772d459dbab44494e3b8d45f3227b04e28c876850eb0a"),"native masks and actual neighbor replay: "+sha);
        System.out.printf("%d masks, %d blocks, %d carved; %d/%d source lookups; peak %d ellipsoids, %d retained bytes; sha256 %s%n",
                queries,states,carved,cachedCalls,scalarCalls,peakElls,peakBytes,sha);
    }
}
