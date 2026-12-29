package calcite.world;

import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;

public final class AquiferNearest12Test {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),SOLID=SurfaceAssets.state("minecraft:stone");
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static void nativeKeys()throws Exception{
        int[] nearY=new int[12],xz=new int[12],keys=new int[12];
        try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(
                Objects.requireNonNull(AquiferNearest12Test.class.getResourceAsStream("/calcite/world/aquifer-nearest-calx.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(int i=0;i<65536;i++){
                int y=i%401-80;
                for(int j=0;j<12;j++){
                    int dx=(i*17+j*7)%45-22,dz=(i*37+j*13)%45-22;
                    nearY[j]=i%4==0?y:y+(i*11+j*5)%37-18;
                    xz[j]=i%8==0?25:dx*dx+dz*dz;
                }
                long pair=TerrainAquifer.nearestKeys(nearY,xz,y,keys);
                int k1=(int)pair,k2=(int)(pair>>32);
                int k3=TerrainAquifer.nextKey(keys,k2),k4=TerrainAquifer.nextKey(keys,k3);
                check((k1+"|"+k2+"|"+k3+"|"+k4).equals(in.readLine()),"native nearest quartet "+i);
            }
            check(in.readLine()==null,"native nearest fixture length");
        }
        System.out.println("65536 native SIMD nearest quartets, 8192 complete 12-way ties, 262144 ordered keys exact");
    }
    private static TerrainAquifer aquifer(long seed,int cx,int cz){
        return new TerrainAquifer(new TerrainDensity("overworld",seed,false),seed,63,AIR,WATER,LAVA,SOLID,
                cx*16,-64,cz*16,cx*16+15,319,cz*16+15);
    }
    private static long queries(TerrainAquifer aq,int cx,int cz,int rounds){
        long checksum=0;
        for(int r=0;r<rounds;r++)for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=319;y>=-64;y--){
            int state=aq.substance(cx*16+x,y,cz*16+z,(x+z+y)%13==0?.125f:-Math.floorMod(x^z^y,11)*.03125f);
            checksum=(checksum*31)+(state<<1)+(aq.marksFluid()?1:0);
        }
        return checksum;
    }
    private static void benchmark()throws Exception{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var a=aquifer(0,-3,5);var b=aquifer(42,-3,5);var c=aquifer(7691288805808601729L,1256,1257);
        for(int i=0;i<4;i++){queries(a,-3,5,3);queries(b,-3,5,3);queries(c,1256,1257,3);}
        for(int i=0;i<3;i++){
            long before=bean.getThreadAllocatedBytes(Thread.currentThread().threadId()),start=System.nanoTime();
            long hash=queries(a,-3,5,12)^queries(b,-3,5,12)^queries(c,1256,1257,12);
            long elapsed=System.nanoTime()-start,allocated=bean.getThreadAllocatedBytes(Thread.currentThread().threadId())-before;
            System.out.printf(Locale.ROOT,"aquifer|%.3f|%d|%d%n",elapsed/1.0e6,allocated,hash);
        }
        var n=new NoiseTerrain("minecraft:overworld",42);
        var level=new NoiseTerrain.Level(-64,384);
        for(int i=0;i<12;i++)n.chunk(i%3-3,i/3+4,level);
        for(int r=0;r<3;r++){
            var list=new ArrayList<NoiseTerrain.Chunk>();
            long start=System.nanoTime();
            for(int i=0;i<12;i++)list.add(n.chunk(i%3-3,i/3+4,level));
            long elapsed=System.nanoTime()-start;
            var sha=MessageDigest.getInstance("SHA-256");
            for(var chunk:list)for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int state=chunk.state(x,y,z);sha.update((byte)(state>>8));sha.update((byte)state);
            }
            System.out.printf(Locale.ROOT,"terrain|%.3f|%s%n",elapsed/1.0e6,HexFormat.of().formatHex(sha.digest()));
        }
    }
    private static void physical()throws Exception{
        var pos=new ChunkPos(-3,5);var level=new NoiseTerrain.Level(-64,384);
        var generated=new NoiseTerrain("minecraft:overworld",42).chunk(pos.x(),pos.z(),level);
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new calcite.wire.NbtCodec.StringTag("minecraft:terrain"));
        doc=doc.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        var sha=MessageDigest.getInstance("SHA-256");
        for(int sy=-4;sy<20;sy++){
            var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
            for(int dy=0;dy<16;dy++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int state=generated.state(x,sy*16+dy,z);states.set(x,dy,z,state);
                sha.update((byte)(state>>8));sha.update((byte)state);
            }
            doc=doc.withSection(ChunkSectionNbt.create(sy).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,states));
        }
        var folder=Files.createTempDirectory("native-aquifer-nearest");
        try{
            try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,71);}
            try(var file=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
                var cold=ChunkNbtDocument.read(file.read(pos).orElseThrow());
                int[] states=SavedTerrainColumns.blocks(cold,level);
                for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(states[((y+64)<<8)|(z<<4)|x]==generated.state(x,y,z),"cold terrain body");
            }
        }finally{try(var walk=Files.walk(folder)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("98304 physical stock terrain states exact, SHA-256 "+HexFormat.of().formatHex(sha.digest()));
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("bench")){benchmark();return;}
        if(args.length>0&&args[0].equals("physical")){physical();return;}
        nativeKeys();physical();
    }
}
