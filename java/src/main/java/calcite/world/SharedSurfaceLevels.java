package calcite.world;

import java.util.concurrent.atomic.AtomicLongArray;

/** Quart tiles from worldgen/terrain.calx; each slot owns both its coordinate tag and level. */
final class SharedSurfaceLevels {
    static final int MISS=Integer.MIN_VALUE;
    private static final int BIAS=1<<30;
    private final AtomicLongArray slots=new AtomicLongArray(65536);

    private static int slot(int x,int z) {
        return (x&3) | ((z&3)<<2) | (((x>>2)&63)<<4) | (((z>>2)&63)<<10);
    }

    private static long tag(int hx,int hz) {
        return ((long)hx<<48) | ((long)(hz&0xffff)<<32);
    }

    int get(int x,int z) {
        int hx=x>>8, hz=z>>8;
        if(hx!=(short)hx || hz!=(short)hz) return MISS;
        long raw=slots.getOpaque(slot(x,z));
        if((raw&1)==0 || (raw&0xffffffff00000000L)!=tag(hx,hz)) return MISS;
        return (int)((raw>>>1)&0x7fffffff)-BIAS;
    }

    void put(int x,int z,int level) {
        int hx=x>>8, hz=z>>8;
        if(hx!=(short)hx || hz!=(short)hz || level< -1_000_000_000 || level>1_000_000_000) return;
        long entry=tag(hx,hz) | (((long)level+BIAS)<<1) | 1L;
        int place=slot(x,z);
        if(slots.getOpaque(place)!=entry) slots.setOpaque(place,entry);
    }
}
