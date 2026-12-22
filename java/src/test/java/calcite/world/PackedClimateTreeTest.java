package calcite.world;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class PackedClimateTreeTest {
    public static void main(String[] args) throws Exception {
        var hash=MessageDigest.getInstance("SHA-256");
        var climate=new ClimateRouter("minecraft:overworld",0);
        var packed=new ArrayList<Map<String,Object>>();
        var fallback=new ArrayList<Map<String,Object>>();
        for(int i=0;i<40;i++) {
            float n=(13000-i*25)/10000f;
            for(var out:List.of(packed,fallback)) {
                float x=out==fallback && i==0 ? 1.5f : n;
                out.add(Map.of("biome",(i&1)==0?"minecraft:plains":"minecraft:forest","parameters",
                        Map.of("temperature",x,"humidity",n,"continentalness",n,"erosion",n,
                                "depth",n,"weirdness",n,"offset",1.0f)));
            }
        }
        var sources=List.of(
                ClimateBiomeSource.read(Map.of("type","multi_noise","preset","overworld")),
                ClimateBiomeSource.read(Map.of("type","multi_noise","preset","nether")),
                ClimateBiomeSource.read(Map.of("type","multi_noise","biomes",packed)),
                ClimateBiomeSource.read(Map.of("type","multi_noise","biomes",fallback)));
        var leaf=ClimateBiomeSource.Resolver.class.getDeclaredField("last");
        leaf.setAccessible(true);
        var lo=leaf.getType().getDeclaredField("lo");
        lo.setAccessible(true);
        for(var source:sources) {
            var ids=new IdentityHashMap<long[],Integer>();
            for(var p:source.points()) ids.put(p.lo(),ids.size());
            var rnd=new Random(12039343);
            var find=source.resolver(climate);
            long[] t=new long[6];
            for(int i=0;i<12288;i++) {
                switch(i%8) {
                    case 0 -> java.util.Arrays.fill(t,-13000);
                    case 1 -> java.util.Arrays.fill(t,13000);
                    case 2 -> {
                        var p=source.points().get(rnd.nextInt(source.points().size()));
                        for(int d=0;d<6;d++) t[d]=p.hi()[d]-rnd.nextInt(2);
                    }
                    case 3 -> java.util.Arrays.fill(t,0);
                    case 4 -> { /* repeat with the same tie history */ }
                    case 5 -> { for(int d=0;d<6;d++) t[d]=rnd.nextInt(52005)-26002; }
                    default -> { for(int d=0;d<6;d++) t[d]=rnd.nextInt(26001)-13000; }
                }
                find.find(new ClimateRouter.Target(t[0],t[1],t[2],t[3],t[4],t[5]));
                int id=ids.get((long[])lo.get(leaf.get(find)));
                hash.update((byte)(id>>>8));
                hash.update((byte)id);
            }
        }
        String result=HexFormat.of().formatHex(hash.digest());
        if(!result.equals("0b50880aff822a0280c4344dd6bde1a46b383c9d1347d350cfe0291b884b12e2")) throw new AssertionError(result);
        System.out.println("49,152 climate leaf choices match the scalar tree");
    }
}
