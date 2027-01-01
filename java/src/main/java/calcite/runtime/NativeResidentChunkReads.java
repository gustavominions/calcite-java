package calcite.runtime;

import calcite.game.BlockPos;
import java.util.*;
import java.util.function.LongUnaryOperator;

/** Native FULL/BIOMES/STRUCTURES/STARTS shared four-slot cache for accepted stock level reads.
 * Worker/witness reads are not requests. Actual accepted ordinary local block reads
 * may ask for absent FULL; all other receipts retain their published generation. */
final class NativeResidentChunkReads {
    static final int MAX_PENDING=8192;
    private static final int MAX_PLAN=8192;
    private static final int SLOTS=4;
    private static final long LOADING=-1; // native HELD_LOADING, distinct from remembered NONE
    private static long pack(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
    private final long[] keys=new long[SLOTS],stamps=new long[SLOTS];
    static final byte FULL=0, BIOMES=1, STRUCTURES=2, STARTS=3;
    private final byte[] statuses=new byte[SLOTS];
    private int size;
    private record Ticket(long key,int level){}
    private final LinkedHashMap<Ticket,Long> pending=new LinkedHashMap<>();

    private sealed interface Step permits Read,Air,Inside,DryFluid,Now {}
    private record Read(long key,boolean load,boolean biome) implements Step {}
    private record Now(long key,long stamp) implements Step {}
    private record Air(int x0,int y0,int z0,int x1,int y1,int z1) implements Step {}
    private record DryFluid(int x0,int z0,int x1,int z1) implements Step {}
    private record Inside(long x0,long z0,long x1,long z1,Plan fallback) implements Step {}
    /** Detached private geometry trace. Adjacent repeated reads have exactly
     * the same source cache effect as one; raw per-block work is not retained. */
    static final class Plan {
        private final ArrayList<Step> steps=new ArrayList<>();
        private final HashMap<Long,Long> expected=new HashMap<>();
        private final LongUnaryOperator issue;
        private boolean refused,hasNow;
        private final boolean missingBlocks;
        Plan(LongUnaryOperator issue){this(issue,false);}
        /** Actual already-admitted ordinary moving item, not a synthetic holder receipt. */
        Plan(LongUnaryOperator issue,boolean missingBlocks){
            this.issue=Objects.requireNonNull(issue);this.missingBlocks=missingBlocks;
        }
        private boolean qualify(long key){
            if(refused)return false;
            if(expected.containsKey(key))return true;
            if(expected.size()==MAX_PLAN){refused=true;return false;}
            long stamp=issue.applyAsLong(key);
            if(stamp==0&&!missingBlocks){refused=true;return false;}
            expected.put(key,stamp);return true;
        }
        private void add(Step step){
            if(refused)return;
            if(!steps.isEmpty()&&steps.getLast().equals(step))return;
            if(steps.size()==MAX_PLAN){refused=true;steps.clear();return;}
            steps.add(step);
        }
        void peek(BlockPos pos){read(pos,false,false); }
        void load(BlockPos pos){read(pos,true,false); }
        void biome(BlockPos pos){read(pos,false,true); }
        private void read(BlockPos pos,boolean load,boolean biome){
            if(pos.x()<-30_000_000||pos.x()>=30_000_000||pos.z()<-30_000_000||pos.z()>=30_000_000){refused=true;return;}
            long key=pack(pos.x()>>4,pos.z()>>4);
            if(!steps.isEmpty()&&steps.getLast() instanceof Read r&&r.key()==key&&r.load()==load&&r.biome()==biome)return;
            if(qualify(key))add(new Read(key,load,biome));
        }
        void now(int cx,int cz){
            long bx=16L*cx,bz=16L*cz;
            if(refused||bx< -30_000_000L||bx>=30_000_000L||bz< -30_000_000L||bz>=30_000_000L){refused=true;return;}
            long key=pack(cx,cz),stamp=issue.applyAsLong(key);
            // A now step has its own observed holder stamp, including
            // absence. It cannot make an ordinary missing load acceptable.
            hasNow=true;add(new Now(key,stamp));
        }
        void air(int x0,int y0,int z0,int x1,int y1,int z1){
            for(int z=z0>>4;z<=z1>>4;z++)for(int x=x0>>4;x<=x1>>4;x++)
                if(!qualify(pack(x,z)))return;
            add(new Air(x0,y0,z0,x1,y1,z1));
        }
        /** Native dry fluids stop at the first not-loaded peek. The cache
         * may remember NONE even when the same holder has since become full. */
        void dryFluid(int x0,int z0,int x1,int z1){
            for(int z=z0;z<=z1;z++)for(int x=x0;x<=x1;x++)
                if(!qualify(pack(x,z)))return;
            add(new DryFluid(x0,z0,x1,z1));
        }
        void insideAir(int x0,int z0,int x1,int z1,Plan fallback){
            if(fallback.refused){refused=true;return;}
            for(var row:fallback.expected.entrySet()){
                var previous=expected.putIfAbsent(row.getKey(),row.getValue());
                if(previous!=null&&previous.longValue()!=row.getValue()||expected.size()>MAX_PLAN){refused=true;return;}
            }
            for(int z=z0>>4;z<=z1>>4;z++)for(int x=x0>>4;x<=x1>>4;x++)
                if(!qualify(pack(x,z)))return;
            hasNow|=fallback.hasNow;
            add(new Inside(x0>>4,z0>>4,x1>>4,z1>>4,fallback));
        }
        /** Merge a private candidate's exact captured generations and source
         * read sequence into the already-proved earlier body phase. */
        void append(Plan later){
            if(refused)return;
            if(later.refused){refused=true;return;}
            for(var row:later.expected.entrySet()){
                var previous=expected.putIfAbsent(row.getKey(),row.getValue());
                if(previous!=null&&previous.longValue()!=row.getValue()||expected.size()>MAX_PLAN){refused=true;return;}
            }
            hasNow|=later.hasNow;
            for(var step:later.steps)add(step);
        }
        boolean empty(){return !refused&&steps.isEmpty();}
        private boolean currentNow(LongUnaryOperator current){
            if(!hasNow)return true;
            for(var step:steps){
                if(step instanceof Now n&&current.applyAsLong(n.key())!=n.stamp())return false;
                if(step instanceof Inside in&&!in.fallback().currentNow(current))return false;
            }
            return true;
        }
        private Map<Long,Long> qualify(LongUnaryOperator current){
            if(refused)return null;
            for(var row:expected.entrySet())if(!missingBlocks&&row.getValue()==0||current.applyAsLong(row.getKey())!=row.getValue())return null;
            return currentNow(current)?expected:null;
        }

    }
    /** Read-only projection of the current actual cache and the accepted
     * prefix. The unknown retained native path-type entries may suppress
     * some block probes; certify that every possible probe is already a
     * positive FULL hit, so neither ordering nor requests can differ. */
    private NativeResidentChunkReads projection(Plan prefix,LongUnaryOperator current){
        var projected=new NativeResidentChunkReads();
        projected.size=size;
        System.arraycopy(keys,0,projected.keys,0,size);
        System.arraycopy(stamps,0,projected.stamps,0,size);
        System.arraycopy(statuses,0,projected.statuses,0,size);
        return projected.accept(prefix,current)?projected:null;
    }
    boolean canNowAfter(Plan prefix,LongUnaryOperator current,long wanted){
        var projected=projection(prefix,current);
        return projected!=null&&current.applyAsLong(wanted)>0&&projected.chunkNow(wanted,current);
    }
    boolean allFullAfter(Plan prefix,LongUnaryOperator current,long[] wanted){
        var projected=projection(prefix,current);
        if(projected==null)return false;
        for(long key:wanted)if(current.applyAsLong(key)==0||!projected.heldFull(key))return false;
        return true;
    }
    /** Native peek_chunk FULL(false), including a remembered absent result.
     * Zero is a no-load miss, never a holder receipt or a queued request. */
    void peekFull(long key,LongUnaryOperator current){
        clean(current);
        read(key,current.applyAsLong(key),false);
    }
    /** Native getChunkNow is neither a loading read nor a FULL(false)
     * miss: an absent chunk inserts nothing, a remembered-none remains
     * none, and a newly held body is remembered without UNKNOWN. */
    boolean chunkNow(long key,LongUnaryOperator current){
        clean(current);
        int slot=slot(key);
        if(slot>=0)return stamps[slot]==LOADING?current.applyAsLong(key)!=0:stamps[slot]!=0;
        long stamp=current.applyAsLong(key);
        if(stamp==0)return false;
        read(key,stamp,false);
        return true;
    }
    boolean accept(Plan plan,LongUnaryOperator current){
        var byKey=plan.qualify(current);
        if(byKey==null)return false;
        clean(current);
        apply(plan,byKey);
        return true;
    }
    /** Positive existing FULL hit only; do not clean, insert, or queue
     * anything on a speculative body fast-path qualification. */
    boolean currentFullHit(long key,long current){
        if(current<=0)return false;
        for(int i=0;i<size;i++)if(keys[i]==key&&statuses[i]==FULL){
            if(stamps[i]==0||stamps[i]==LOADING)return false;
            if(stamps[i]==current)return true;
            // A stale positive slot would be retired before look_about.
        }
        return false;
    }
    /** Native look_about's one FULL column: the exact effect of accepting
     * a single positive peek step. A missing holder is refused before
     * cleaning or touching the four-slot cache, as with a refused Plan. */
    boolean acceptSingleFullPeek(long key,LongUnaryOperator current){
        long stamp=current.applyAsLong(key);
        if(stamp==0)return false;
        clean(current);read(key,stamp,false);return heldFull(key);
    }
    boolean acceptFlatSlime(Plan about,Plan replay,LongUnaryOperator current){
        var near=about.qualify(current);
        if(near==null)return false;
        clean(current);
        if(near.size()==1&&near.keySet().stream().allMatch(k->slot(k)<0||heldFull(k))
                ||near.keySet().stream().allMatch(this::heldFull)){
            apply(about,near);
        }else {
            // The native top/rise guard constrains only the new cold
            // multi-column shortcut. A pre-existing cache hit never needs it.
            // flat_to_ask refuses where the real cache remembers NONE.
            if(near.keySet().stream().anyMatch(k->slot(k)>=0&&!heldFull(k)))return false;
            var exact=replay==null?null:replay.qualify(current);
            if(exact==null)return false;
            apply(replay,exact);
        }
        return true;
    }
    /** Native ask_rain at the body's accepted endpoint. A BIOMES read
     * shares the same four entries as FULL and never loads a chunk. */
    boolean acceptRain(long key,boolean fast,java.util.function.Supplier<Plan> source,LongUnaryOperator current){
        if(current.applyAsLong(key)==0)return false;
        clean(current);
        if(fast&&slot(key,true)>=0&&heldFull(key))return true;
        var plan=source.get();
        return plan!=null&&accept(plan,current);
    }
    private void clean(LongUnaryOperator current){
        // No slot from a retired holder generation survives a next receipt.
        for(int i=size-1;i>=0;i--)if(stamps[i]>0&&current.applyAsLong(keys[i])!=stamps[i])erase(i);
    }
    private void apply(Plan plan,Map<Long,Long> byKey){
        for(var s:plan.steps){
            if(s instanceof Read r)read(r.key(),byKey.get(r.key()),r.load(),r.biome());
            else if(s instanceof Now n){
                if(n.stamp()!=0&&slot(n.key())<0)read(n.key(),n.stamp(),false);
            }
            else if(s instanceof Air a)air(a,byKey);
            else if(s instanceof DryFluid fluid)dryFluid(fluid,byKey);
            else {
                var in=(Inside)s;boolean all=true;
                for(long z=in.z0;z<=in.z1;z++)for(long x=in.x0;x<=in.x1;x++)all&=heldFull(pack((int)x,(int)z));
                if(in.x0==in.x1&&in.z0==in.z1){long k=pack((int)in.x0,(int)in.z0);read(k,byKey.get(k),true);}
                else if(!all)apply(in.fallback,byKey);
            }
        }
    }
    private void dryFluid(DryFluid fluid,Map<Long,Long> byKey){
        for(int z=fluid.z0;z<=fluid.z1;z++)for(int x=fluid.x0;x<=fluid.x1;x++){
            long key=pack(x,z),stamp=byKey.get(key);
            read(key,stamp,false);
            if(stamp==0||!heldFull(key))return;
        }
    }
    private void erase(int i){
        int n=size-i-1;
        if(n>0){System.arraycopy(keys,i+1,keys,i,n);System.arraycopy(stamps,i+1,stamps,i,n);System.arraycopy(statuses,i+1,statuses,i,n);}
        size--;
    }
    private int slot(long key){return slot(key,false);}
    private boolean heldFull(long key){int i=slot(key);return i>=0&&stamps[i]!=0;}
    private int slot(long key,boolean biome){return slot(key,biome?BIOMES:FULL);}
    private int slot(long key,byte status){for(int i=0;i<size;i++)if(keys[i]==key&&statuses[i]==status)return i;return -1;}
    /** Native misses insert newest; hits never promote. Pending UNKNOWN rows
     * deduplicate by (key, rank) and preserve first occurrence until the owner drains. */
    private boolean read(long key,long stamp,boolean load){return read(key,stamp,load,false);}
    private boolean read(long key,long stamp,boolean load,boolean biome){
        return read(key,stamp,load,biome?BIOMES:FULL);
    }
    /** LOCATION only records a status for a current, already-published FULL holder. */
    void location(long key,boolean structure,LongUnaryOperator current){
        long stamp=current.applyAsLong(key);
        if(stamp==0)return;
        clean(current);
        read(key,stamp,structure,structure?STRUCTURES:BIOMES);
    }
    /** CAL-828 ordered reads before the first matching piece. Only a complete
     * already-published FULL start set can enter this ordinary stock owner.
     * The unsupported proto/disk read path must not synthesize its holders. */
    boolean starts(List<Long> ordered,LongUnaryOperator current){
        for(long key:ordered)if(current.applyAsLong(key)==0)return false;
        clean(current);
        for(long key:ordered)read(key,current.applyAsLong(key),true,STARTS);
        return true;
    }
    private boolean read(long key,long stamp,boolean load,byte status){
        // Native hit scans all four entries. NONE is a no-load hit only;
        // LOADING suppresses another request even before its holder is FULL.
        for(int i=0;i<size;i++)if(keys[i]==key&&statuses[i]==status&&(stamps[i]!=0||!load))return false;
        // A remembered-none FULL(false) is still a native load=true miss.
        // storeInCache inserts a newer slot, without removing the older none.
        if(load){
            var ticket=new Ticket(key,status==STARTS?44:status==STRUCTURES?36:33);
            Long previous=pending.get(ticket);
            if(previous!=null&&previous!=0&&previous!=stamp)pending.remove(ticket);
            if(pending.size()<MAX_PENDING)pending.putIfAbsent(ticket,stamp);
        }
        int n=Math.min(size,SLOTS-1);
        System.arraycopy(keys,0,keys,1,n);System.arraycopy(stamps,0,stamps,1,n);System.arraycopy(statuses,0,statuses,1,n);
        keys[0]=key;stamps[0]=load&&stamp==0?LOADING:stamp;statuses[0]=status;size=Math.min(size+1,SLOTS);return true;
    }
    private void air(Air a,Map<Long,Long> byKey){
        int cx0=a.x0>>4,cx1=a.x1>>4,cz0=a.z0>>4,cz1=a.z1>>4;
        if(cx0==cx1&&cz0==cz1){long key=pack(cx0,cz0);read(key,byKey.get(key),false);return;}
        boolean allHeld=true;
        for(int z=cz0;z<=cz1;z++)for(int x=cx0;x<=cx1;x++)allHeld&=heldFull(pack(x,z));
        if(allHeld)return;
        for(int cz=cz0;cz<=cz1;cz++){
            boolean found=false;
            for(int z=Math.max(cz<<4,a.z0);z<=Math.min((cz<<4)+15,a.z1);z++)for(int y=a.y0;y<=a.y1&&!found;y++){
                boolean edges=(z==a.z0||z==a.z1)&&(y==a.y0||y==a.y1);
                int inset=edges?1:0;boolean missed=false;
                for(int cx=(a.x0+inset)>>4;cx<=(a.x1-inset)>>4;cx++){
                    long key=pack(cx,cz);missed|=read(key,byKey.get(key),false);
                }
                found=!edges&&!missed;
            }
        }
    }
    /** A generation changed after capture is dropped, never revived by a read. */
    void drain(LongUnaryOperator current,java.util.function.LongConsumer accept){
        drainLevels(current,(key,level)->accept.accept(key));
    }
    @FunctionalInterface interface TicketSink {void accept(long key,int level);}
    void drainLevels(LongUnaryOperator current,TicketSink accept){
        try{pending.forEach((ticket,stamp)->{if(stamp==0||current.applyAsLong(ticket.key)==stamp)accept.accept(ticket.key,ticket.level);});}
        finally{pending.clear();}
    }
    List<Long> readSlots(){var out=new ArrayList<Long>(size);for(int i=0;i<size;i++)out.add(keys[i]);return List.copyOf(out);}
    record Slot(long key,byte status){boolean biome(){return status==BIOMES;}}
    List<Slot> statusSlots(){var out=new ArrayList<Slot>(size);for(int i=0;i<size;i++)out.add(new Slot(keys[i],statuses[i]));return List.copyOf(out);}
    record HeldSlot(long key,byte status,int held){}
    List<HeldSlot> heldSlots(){
        var out=new ArrayList<HeldSlot>(size);
        for(int i=0;i<size;i++)out.add(new HeldSlot(keys[i],statuses[i],stamps[i]==LOADING?2:stamps[i]==0?0:1));
        return List.copyOf(out);
    }
    record PendingRead(long key,int level){}
    List<PendingRead> pendingRows(){return pending.keySet().stream().map(t->new PendingRead(t.key,t.level)).toList();}
    void clearSlots(){size=0;}
    void discard(){clearSlots();pending.clear();}
}
