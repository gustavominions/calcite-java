import calcite.world.*;
import java.util.*;
import java.security.*;
public final class HandoffBench {
    static volatile TerrainHandoff.Unlit[] sink;
    public static void main(String[] args) throws Exception {
        var mode=args[0];
        var pos=new ChunkPos(-9, 6);
        var level=new NoiseTerrain.Level(-64, 384);
        long seed=42L;
        var ground=new NoiseTerrain("minecraft:overworld",seed).chunk(pos.x(),pos.z(),level);
        int count=ChunkProperties.vanilla26_4_1().biomeCount();
        var map=new HashMap<ChunkPos,List<RuntimePalette>>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++) {
            var quarts=new ArrayList<RuntimePalette>();
            for(int i=0;i<24;i++) {
                var p=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,count,2);
                if (mode.equals("mixed"))
                    for(int offset=0;offset<64;offset++) p.set(offset,Math.floorMod(offset*13+i*9+dx*3+dz*7,13+Math.floorMod(i,9)));
                quarts.add(p);
            }
            map.put(new ChunkPos(pos.x()+dx,pos.z()+dz),quarts);
        }
        if (mode.equals("stock")) {
            var resolver=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"))
                .resolver(new ClimateRouter("minecraft:overworld", seed));
            for(var at: map.keySet())map.put(at,resolver.quartPalettes(at,level.minY(),level.height()));
        }
        var digest=MessageDigest.getInstance("SHA-256");
        for(int r=0;r<16;r++) {
            var result=new TerrainHandoff.Unlit[12];
            long a=System.nanoTime();
            for(int i=0;i<result.length;i++)result[i]=TerrainHandoff.assemble(pos,ground,seed,map);
            long dt=System.nanoTime()-a;
            sink=result;
            if(r>=6)System.out.println(dt/(result.length*1000.0));
            digest.update(result[r%result.length].column().writePacketSections());
            var heights=result[r%result.length].column().heightWords(WorldChunk.Heightmap.WORLD_SURFACE);
            for(long h:heights) for(int shift=0;shift<64;shift+=8)digest.update((byte)(h>>>shift));
        }
        System.out.println(java.util.HexFormat.of().formatHex(digest.digest()));
    }
}
