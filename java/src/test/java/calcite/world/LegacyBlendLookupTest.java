package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;

/** Maximum old neighborhood, zero key, signed chunks and all four exact-edge owners. */
public final class LegacyBlendLookupTest {
    private static final int[][] CORNERS={{0,0},{-2,-2},{-1,2},{2,-1}};
    private static final int[][] OWNERS={{0,0,3},{-1,-1,11},{-1,0,15},{0,-1,7}};
    private static final NoiseTerrain.Level WORLD=new NoiseTerrain.Level(0,16);
    private static float height(int x,int z,int i){
        for(int c=0;c<CORNERS.length;c++)for(int k=0;k<OWNERS.length;k++){
            var a=CORNERS[c];var o=OWNERS[k];
            if(a[0]+o[0]==x&&a[1]+o[1]==z&&o[2]==i)return k<c?Float.MAX_VALUE:3+k*3;
        }
        return 1+Math.floorMod(3*x+7*z+5*i,15);
    }
    private static void check(boolean v,String s){if(!v)throw new AssertionError(s);}
    private static ChunkNbtDocument source(int x,int z){
        var doc=ChunkNbtDocument.createFull(new ChunkPos(x,z),0);var fields=new LinkedHashMap<>(doc.tag().children());
        var h=new ArrayList<Tag>();for(int i=0;i<16;i++)h.add(new FloatTag(height(x,z,i)));
        fields.put("blending_data",new CompoundTag(Map.of("min_section",new IntTag(0),"max_section",new IntTag(1),"heights",new ListTag(5,h))));
        return doc.withTag(new CompoundTag(fields));
    }
    private static LegacyTerrainBlender.Region cold(Path dir)throws Exception{
        var old=new ArrayList<ChunkNbtDocument>();
        for(int rz=-1;rz<=0;rz++)for(int rx=-1;rx<=0;rx++){
            var rows=new ArrayList<ChunkNbtDocument>();
            try(var f=AnvilRegionFile.open(dir,rx,rz,true)){
                for(int x=-7;x<=7;x++)for(int z=-7;z<=7;z++)if(x*x+z*z<=64&&(x>>5)==rx&&(z>>5)==rz){
                    var doc=source(x,z);doc.writeTo(f,AnvilCompression.DEFLATE,71);rows.add(doc);
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(dir,rx,rz)){
                for(var doc:rows){
                    var raw=f.read(doc.position()).orElseThrow();check(Arrays.equals(raw,doc.bytes()),"cold field changed");
                    old.add(ChunkNbtDocument.read(raw));
                }
            }
        }
        check(old.size()==193,"missing old source");return new LegacyTerrainBlender.Region(old,WORLD);
    }
    private static int bits(float f){return Float.floatToRawIntBits(f);}
    private static float offset(int h){
        double t=h+0.5,m=t%8;
        return (float)((32*(t-128)-3*(t-120)*m+3*m*m)/(128*(32-3*m)));
    }
    private static void trace(LegacyTerrainBlender.Region r,Path path)throws Exception{
        try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))){
            for(var target:List.of(new ChunkPos(0,0),new ChunkPos(-2,-2),new ChunkPos(-1,2),new ChunkPos(2,-1),new ChunkPos(7,0))){
                var b=r.at(target);
                for(int c=0;c<CORNERS.length;c++){
                    int x=CORNERS[c][0]*16,z=CORNERS[c][1]*16;
                    if(Math.abs(target.x()-CORNERS[c][0])<=4)
                        check(bits(b.alpha(x,z))==0&&bits(b.offset(x,z))==bits(offset(3+3*c)),"wrong corner owner "+c+" at "+target);
                }
                // Include the east and south interpolation boundary, signed and unaligned blocks,
                // outside-grid fallback, and cells outside the old-source radius.
                for(int dz=-35;dz<=35;dz++)for(int dx=-35;dx<=35;dx++){
                    int x=16*target.x()+4*dx+(dz&3),z=16*target.z()+4*dz+(dx&3);
                    out.writeInt(bits(b.alpha(x,z)));out.writeInt(bits(b.offset(x,z)));
                    for(int y=-8;y<=24;y+=8)out.writeInt(bits(b.density(x,y,z,-.2f)));
                }
            }
        }
    }
    private static long work(LegacyTerrainBlender b,int rounds){
        long f=0;
        for(int n=0;n<rounds;n++)for(int y=-8;y<=24;y++)for(int z=0;z<5;z++)for(int x=0;x<5;x++){
            int bx=x*4+(n&3),bz=z*4+(y&3);
            f+=bits(b.alpha(bx,bz));f+=bits(b.offset(bx,bz));f+=bits(b.density(bx,y,bz,-.2f));
        }
        return f;
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("legacy-blend-index");
        try{
            var none=new LegacyTerrainBlender.Region(List.of(),WORLD).at(new ChunkPos(-1,1));
            check(none.empty()&&bits(none.alpha(-15,17))==bits(1f)&&bits(none.offset(-15,17))==0
                    &&bits(none.density(-15,0,17,-0f))==bits(-0f),"empty source changed");
            var r=cold(dir);
            if(args.length==1&&args[0].equals("bench")){
                var b=r.at(new ChunkPos(0,0));var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
                long warm=work(b,384),alloc=bean.getCurrentThreadAllocatedBytes(),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
                long f=work(b,1536),elapsed=System.nanoTime()-start;cpu=bean.getCurrentThreadCpuTime()-cpu;alloc=bean.getCurrentThreadAllocatedBytes()-alloc;
                check(f==4*warm,"unstable trace");System.out.println("elapsed_ns="+elapsed+" cpu_ns="+cpu+" allocated_bytes="+alloc+" sum="+f);
            }else{
                var path=args.length==1?Path.of(args[0]):dir.resolve("trace.bin");trace(r,path);
                var bytes=Files.readAllBytes(path);var hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
                // Frozen from the original linear near lookup on 213a506; not a native-server hash.
                check(bytes.length==705740&&hash.equals("4adb5ac22e659151c53ff6ebc9d6137c947fe69c3022f29f9251b9654ad4adc8"),"213a506 trace differed: "+hash);
                System.out.println(bytes.length+" bytes "+hash+"; 193 old columns, four cold regions, five signed targets");
            }
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
