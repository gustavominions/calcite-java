package calcite.game;

// Port of upstream world/levels.calx::NearLevels (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.HashSet;

/** Bounded owner-thread read-through index beside the authoritative ordered level table.
 * The first chunk in a slot remains there until removed. Colliding and oversized levels
 * fall back to the owner table; they cannot look absent merely because the slot is empty. */
final class NearChunkLevels {
    static final int NONE=-1, UNKNOWN=-2;
    private static final int SLOTS=128*128, MAX=8190;
    private static final long TAG_MASK=(1L<<50)-1;
    private long[] slots;
    private HashSet<Long> displaced;

    int get(long chunk) {
        if(slots==null)return NONE;
        long entry=slots[slot(chunk)];
        if(entry!=0&&(entry&TAG_MASK)==tag(chunk))return (int)(entry>>>50)-1;
        return displaced==null||displaced.isEmpty()?NONE:UNKNOWN;
    }

    void set(long chunk,int level) {
        if(slots==null)slots=new long[SLOTS];
        int index=slot(chunk);
        long tag=tag(chunk),entry=slots[index];
        if(entry==0||(entry&TAG_MASK)==tag) {
            if(level>=0&&level<=MAX) {
                slots[index]=tag|((long)(level+1)<<50);
                if(displaced!=null&&!displaced.isEmpty())displaced.remove(chunk);
                return;
            }
            slots[index]=0;
        }
        if(displaced==null)displaced=new HashSet<>();
        displaced.add(chunk);
    }

    void remove(long chunk) {
        if(slots==null)return;
        int i=slot(chunk);
        long entry=slots[i];
        if(entry!=0&&(entry&TAG_MASK)==tag(chunk))slots[i]=0;
        if(displaced!=null&&!displaced.isEmpty())displaced.remove(chunk);
    }

    /** Only after authoritative ownership is empty. No queued graph work is discarded. */
    void releaseEmpty() {
        slots=null;
        displaced=null;
    }

    private static int slot(long chunk) {
        int x=(int)chunk,z=(int)(chunk>>32);
        return ((z&127)<<7)|(x&127);
    }

    private static long tag(long chunk) {
        long x=((int)chunk>>7)&0x1ffffffL,z=((int)(chunk>>32)>>7)&0x1ffffffL;
        return x|(z<<25);
    }
}
