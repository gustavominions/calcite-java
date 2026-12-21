package calcite.world;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.HashMap;
import java.util.Locale;

/** Compares the former quart-map cursor with the production primitive-index cursor. */
public final class SurfaceBiomeBench {
    private static volatile int sink;

    private static int lookup(int x,int y,int z) { return (x*31+y)*31+z; }

    private static int old(int origin) {
        var zoom=BiomeZoom.forObfuscatedSeed(42);
        var corners=zoom.new ColumnCorners(origin,-64,origin,320);
        var cache=new HashMap<BiomeZoom.Quart,Integer>();
        int hash=0;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=319;y>=-64;y--) {
            var q=corners.corner(origin+x,y,origin+z);
            var key=new BiomeZoom.Quart(q.x(),Math.clamp(q.y(),-16,79),q.z());
            int value=cache.computeIfAbsent(key,k->lookup(k.x(),k.y(),k.z()));
            hash=31*hash+value;
        }
        return hash;
    }

    private static int indexed(int origin) {
        var zoom=BiomeZoom.forObfuscatedSeed(42);
        var corners=zoom.new ColumnCorners(origin,-64,origin,320);
        int[] cache=new int[36*96];
        boolean[] present=new boolean[cache.length];
        int hash=0;
        for(int x=0;x<16;x++) for(int z=0;z<16;z++) for(int y=319;y>=-64;y--) {
            int q=corners.cornerIndex(origin+x,y,origin+z);
            if(q<0) throw new AssertionError("unexpected wrapped coordinate");
            int qy=Math.clamp(corners.quartY(q),-16,79);
            int at=corners.cacheIndex(q,qy,-16);
            if(!present[at]) {
                cache[at]=lookup(corners.quartX(q),qy,corners.quartZ(q));
                present[at]=true;
            }
            hash=31*hash+cache[at];
        }
        return hash;
    }

    public static void main(String[] args) {
        var bean=(ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int origin:new int[]{-32,0,48}) if(old(origin)!=indexed(origin))
            throw new AssertionError("different biome results");
        for(int r=0;r<12;r++) for(int k=0;k<2;k++) {
            boolean fast=((r+k)&1)!=0;
            long bytes=bean.getCurrentThreadAllocatedBytes(), start=System.nanoTime();
            int hash=fast?indexed(16*r):old(16*r);
            long elapsed=System.nanoTime()-start;
            bytes=bean.getCurrentThreadAllocatedBytes()-bytes;
            sink=hash;
            if(r>=4) System.out.printf(Locale.ROOT,"%s round=%d ms=%.3f allocated_bytes=%d hash=%d%n",
                    fast?"indexed":"old",r,elapsed/1e6,bytes,hash);
        }
    }
}
