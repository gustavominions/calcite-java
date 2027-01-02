package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** Device-independent host geometry of gpu/helper.calx. Allocates no
 * simulated device scratch, does no I/O and cannot supply a terrain cut.
 * The sole production caller receives a locally translated stock plan. */
final class NativeWorldgenBatch {
    static final int LANES=64;
    enum Kind { SPOTS, CONSTANT, ONCE, EACH, SUMS }
    record Buffer(int slot,Kind kind,int unitBytes,long bytes) {}
    record Dispatch(String kernel,int items,int first,int chunks,List<Integer> arguments) {
        Dispatch { arguments=List.copyOf(arguments); }
    }
    record Schedule(List<Dispatch> reverse,Dispatch sum,List<Dispatch> forward) {
        Schedule { reverse=List.copyOf(reverse);forward=List.copyOf(forward); }
    }
    static final class Check {
        final Schedule schedule;
        final boolean same;
        final int wordsPerChunk,chunks;
        private final int[] before;
        Check(Schedule schedule,boolean same,int wordsPerChunk,int chunks,int[] before){
            this.schedule=schedule;this.same=same;this.wordsPerChunk=wordsPerChunk;this.chunks=chunks;this.before=before;
        }
        int[] firstSums(int requestIndex){
            if(requestIndex<0||requestIndex>=chunks)throw new IndexOutOfBoundsException(requestIndex);
            int at=before.length-(requestIndex+1)*LANES;
            return Arrays.copyOfRange(before,at,at+LANES);
        }
    }
    final int most,output,wordsPerChunk;
    final List<Buffer> buffers;
    final List<Integer> reloadConstants;
    final List<Dispatch> once;
    private final List<NativeWorldgenPlan.Pass> passes;
    private final int sums;
    NativeWorldgenBatch(List<Integer> constants,List<Integer> shared,List<Integer> each,
                        List<NativeWorldgenPlan.Pass> passes,int output,int most){
        if(most<=0||most>256)throw invalid("invalid capacity");
        this.most=most;this.output=output;this.passes=List.copyOf(passes);
        var b=new ArrayList<Buffer>();var restore=new ArrayList<Integer>();
        add(b,Kind.SPOTS,8,most);
        for(int size:constants){
            if(size!=0)restore.add(b.size());
            add(b,Kind.CONSTANT,size,1);
        }
        for(int size:shared)add(b,Kind.ONCE,size,1);
        int first=b.size();
        for(int size:each)add(b,Kind.EACH,size,most);
        if(output<first||output>=b.size()||b.get(output).unitBytes()==0||
                (b.get(output).unitBytes()&3)!=0)throw invalid("invalid result stride");
        wordsPerChunk=b.get(output).unitBytes()/4;
        sums=b.size();add(b,Kind.SUMS,LANES*4,most);
        var init=new ArrayList<Dispatch>();boolean work=false;
        for(var p:passes){
            if(p.items()<1||p.once()<0)throw invalid("invalid work extent");
            for(int slot:p.args())if(slot<0||slot>=sums)throw invalid("invalid work slot");
            if(p.once()!=0)init.add(dispatch(p,0,p.once()));else work=true;
        }
        if(!work)throw invalid("no per-chunk pass");
        buffers=List.copyOf(b);reloadConstants=List.copyOf(restore);once=List.copyOf(init);
    }
    private static IllegalArgumentException invalid(String message){
        return new IllegalArgumentException("stock host batch: "+message);
    }
    private static void add(ArrayList<Buffer> b,Kind kind,int unit,int count){
        if(unit<0)throw invalid("negative buffer size");
        long bytes=Math.multiplyExact((long)unit,count);
        // Card.buffer's nonempty constant copies exactly its bytes. Empty
        // constants, or zero-sized scratch, instead get a four-byte dummy.
        b.add(new Buffer(b.size(),kind,unit,kind==Kind.CONSTANT&&unit!=0?bytes:Math.max(4,bytes)));
    }
    private static Dispatch dispatch(NativeWorldgenPlan.Pass pass,int from,int chunks){
        return new Dispatch(pass.kernel(),pass.items(),from,chunks,pass.args());
    }
    private void validateCount(int n){if(n<1||n>most)throw invalid("outside stock batch capacity");}
    Schedule schedule(int n,int requestedSlice){
        validateCount(n);
        if(requestedSlice<0)throw invalid("negative slice");
        int slice=Math.max(1,requestedSlice);
        return new Schedule(work(most-n,most,slice),new Dispatch("sums",LANES,most-n,n,List.of(output,sums)),work(0,n,slice));
    }
    private List<Dispatch> work(int begin,int end,int slice){
        var out=new ArrayList<Dispatch>();
        for(int from=begin;from<end;){
            int count=Math.min(slice,end-from);
            for(var p:passes)if(p.once()==0)out.add(dispatch(p,from,count));
            from+=count;
        }
        return out;
    }
    /** Signed little-endian x,z, not packed block positions. */
    byte[] staged(List<ChunkPos> positions,boolean reverse){
        int n=positions.size();validateCount(n);
        var bytes=ByteBuffer.allocate(Math.multiplyExact(reverse?most:n,8)).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<n;i++){
            int at=(reverse?most-i-1:i)*8;
            var pos=positions.get(i);bytes.putInt(at,pos.x());bytes.putInt(at+4,pos.z());
        }
        return bytes.array();
    }
    /** Native per-output 64 interleaved rolling sums, using unsigned
     * word bits modulo 2^32. This is a consistency check, not a substitute
     * for bitwise comparison with an independent native oracle. */
    static int[] sumsOf(int[] words){
        int[] sums=new int[LANES];
        for(int lane=0;lane<LANES;lane++)sums[lane]=0x811c9dc5^lane;
        for(int i=0;i<words.length;i++){
            int lane=i&(LANES-1);sums[lane]=(sums[lane]^words[i])*0x01000193;
        }
        return sums;
    }
    private int[] sumsOfRow(int[] words){
        if(words.length!=wordsPerChunk)throw invalid("result row differs from stock output stride");
        return sumsOf(words);
    }
    /** Performs the helper's two slot orders on actual CPU values. No
     * raw result publication. firstRow was generated for the last request
     * position while building its plan; never reuse it in the second run. */
    Check check(List<ChunkPos> positions,int requestedSlice,int[] firstRow,Function<ChunkPos,int[]> generate){
        int n=positions.size();var jobs=schedule(n,requestedSlice);
        var high=ByteBuffer.wrap(staged(positions,true)).order(ByteOrder.LITTLE_ENDIAN);
        var low=ByteBuffer.wrap(staged(positions,false)).order(ByteOrder.LITTLE_ENDIAN);
        var previous=new int[Math.multiplyExact(most,LANES)];
        for(int slot=most-n;slot<most;slot++){
            int[] words=slot==most-n?firstRow:generate.apply(position(high,slot));
            System.arraycopy(sumsOfRow(words),0,previous,slot*LANES,LANES);
        }
        boolean same=true;
        for(int slot=0;slot<n;slot++){
            int[] now=sumsOfRow(generate.apply(position(low,slot)));
            int before=(most-1-slot)*LANES;
            if(!Arrays.equals(now,0,LANES,previous,before,before+LANES))same=false;
        }
        return new Check(jobs,same,wordsPerChunk,n,previous);
    }
    private static ChunkPos position(ByteBuffer b,int slot){
        return new ChunkPos(b.getInt(slot*8),b.getInt(slot*8+4));
    }
}
