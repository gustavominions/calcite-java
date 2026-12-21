package calcite.runtime;

import calcite.wire.PlayWorldPackets;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.*;

/**
 * Owner-thread chunk tracking and batch selection for pinned Calcite's vanilla-width views.
 * Loading/encoding must come from authoritative chunks; this class does not create air chunks.
 */
public final class PlayerChunkView {
    public static final int VANILLA_MAX_VIEW=32, MAX_CHUNKS_PER_TICK=256, DEFAULT_BYTES_PER_TICK=16<<20;
    private static final Comparator<Ranked> BY_DISTANCE=Comparator.comparingInt(Ranked::distance);
    public record Rate(int cap,float multiplier,float boost,int maxBatches) {
        public Rate {
            if(cap<0||!Float.isFinite(multiplier)||multiplier<=0||!Float.isFinite(boost)||boost<1||maxBatches<1||maxBatches>10)
                throw new IllegalArgumentException("invalid chunk rate policy");
        }
        public static Rate vanilla(){return new Rate(64,1f,1f,1);}
        public static Rate calcite(){return new Rate(0,1f,1f,8);}
        float scaled(float asked,boolean initial){
            float r=asked*multiplier;
            if(!initial&&boost>1&&r<64)r=Math.min(r*boost,64);
            return cap>0&&r>cap?cap:r;
        }
    }
    public record View(ChunkPos center,int radius) {
        public View{
            Objects.requireNonNull(center);
            if(radius<1||radius>VANILLA_MAX_VIEW)throw new IllegalArgumentException("view radius must be 1..32");
            if(Math.abs((long)center.x())>2_000_000||Math.abs((long)center.z())>2_000_000)
                throw new IllegalArgumentException("view center outside supported Minecraft border");
        }
        public boolean sees(ChunkPos pos){
            long x=Math.max(0,Math.abs((long)pos.x()-center.x())-2);
            long z=Math.max(0,Math.abs((long)pos.z()-center.z())-2);
            return x<radius&&z<radius&&x*x+z*z<(long)radius*radius;
        }
        private int left() { return center.x()-radius-1; }
        private int right() { return center.x()+radius+1; }
        private int zReach(int x) {
            int a=Math.max(0,Math.abs(x-center.x())-2);
            return 2+(int)Math.sqrt(radius*radius-a*a-1);
        }
        public List<ChunkPos> chunks(){
            var c=new ArrayList<ChunkPos>();
            for(int x=left();x<=right();x++){
                int reach=zReach(x);
                for(int z=center.z()-reach;z<=center.z()+reach;z++)c.add(new ChunkPos(x,z));
            }
            return List.copyOf(c);
        }
    }
    @FunctionalInterface public interface Chunks {
        /** Nonblocking lookup of the authoritative snapshot known to be sendable now. */
        Optional<ChunkPacket> ready(ChunkPos chunk);
        default boolean isReady(ChunkPos chunk) { return ready(chunk).isPresent(); }
    }
    public record Delta(Optional<ChunkPos> newCenter,List<ChunkPos> forgotten) {
        public Delta {forgotten=List.copyOf(forgotten);}
        public List<byte[]> packets(){
            var out=new ArrayList<byte[]>();
            newCenter.ifPresent(c->out.add(PlayWorldPackets.writeChunkCenter(new PlayWorldPackets.ChunkCenter(c.x(),c.z()))));
            for(var c:forgotten)out.add(PlayWorldPackets.writeForgetChunk(c));
            return List.copyOf(out);
        }
    }
    public record Batch(List<ChunkPos> chunks,List<byte[]> packets) {
        public Batch {chunks=List.copyOf(chunks);packets=List.copyOf(packets);}
    }
    private record Ranked(int distance,long key){}
    private final Thread owner=Thread.currentThread();
    private final Chunks source;
    private final Pending pending=new Pending();
    private final Set<ChunkPos> seen=new HashSet<>();
    private final Rate rate;
    private final int byteBudget;
    private View view;
    private List<ChunkPos> tracked=List.of();
    private float desired,quota;
    private int unacknowledged,window=1;

    public PlayerChunkView(Chunks source,Rate rate,int byteBudget){
        this.source=Objects.requireNonNull(source);this.rate=Objects.requireNonNull(rate);
        if(byteBudget<1024||byteBudget>64<<20)throw new IllegalArgumentException("invalid per-tick chunk byte budget");
        this.byteBudget=byteBudget;desired=rate.scaled(9f,true);
    }
    private void owner(){if(Thread.currentThread()!=owner)throw new IllegalStateException("view is coordinator-owned");}
    boolean uses(Chunks chunks){owner();return source==chunks;}
    /** A same-connection handoff copies sender flow, never the retired viewport. */
    PlayerChunkView rebuildCarryingFlow(Chunks replacement,int bytes){
        owner();var next=new PlayerChunkView(replacement,rate,bytes);
        next.desired=desired;next.quota=quota;next.unacknowledged=unacknowledged;next.window=window;
        return next;
    }
    public float desiredPerTick(){owner();return desired;}
    public int unacknowledged(){owner();return unacknowledged;}
    public boolean sent(ChunkPos c){owner();return seen.contains(c);}
    /** Light deltas go to the sent edge; a not-yet-ready column inside the near view is tracked. */
    boolean onTrackedBorder(ChunkPos column){
        owner();
        if(view==null||!seen.contains(column))return false;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(dx==0&&dz==0)continue;
            var neighbor=new ChunkPos(column.x()+dx,column.z()+dz);
            if(!view.sees(neighbor)||(!seen.contains(neighbor)&&source.isReady(neighbor)))return true;
        }
        return false;
    }

    public boolean pending(ChunkPos c){owner();return pending.has(c.pack());}
    public List<ChunkPos> tracked(){owner();return tracked;}
    public Optional<View> layout(){owner();return Optional.ofNullable(view);}

    /** Already committed snapshots from this view's level, in the producer's update order. */
    public Optional<byte[]> biomeUpdate(List<PlayWorldPackets.BiomeData> changed)throws IOException{
        owner();
        var received=new ArrayList<PlayWorldPackets.BiomeData>();
        for(var chunk:changed)if(seen.contains(chunk.position()))received.add(chunk);
        return received.isEmpty()?Optional.empty():Optional.of(PlayWorldPackets.writeBiomes(received));
    }

    public static int negotiatedRadius(int requested,int serverView,int forced){
        int chosen=forced>0?forced:Math.clamp(requested,2,serverView);
        if(chosen>VANILLA_MAX_VIEW)throw new IllegalArgumentException("wide Calcite views need the far-chunk sender");
        return chosen;
    }

    /**
     * Center packet first; forgotten old chunks column by column. Where views overlap, old
     * pending removal and new ready insertion are interleaved in x/z order, as vanilla's set sees.
     * Feed previous ready notifications before calling this, as upstream take_ready does.
     */
    public Delta track(View next, boolean alive){
        owner();Objects.requireNonNull(next);
        View old=view;if(next.equals(old))return new Delta(Optional.empty(),List.of());
        var before=tracked;var after=next.chunks();var lost=new ArrayList<ChunkPos>();
        for(var c:before)if(!next.sees(c)){
            boolean sent=seen.remove(c);
            if(alive&&(sent||!pending.has(c.pack())))lost.add(c);
        }
        view=next;tracked=after;
        boolean overlap=old!=null&&Math.abs(old.center.x()-next.center.x())<=old.radius+next.radius+2
                &&Math.abs(old.center.z()-next.center.z())<=old.radius+next.radius+2;
        if(!overlap){
            // Upstream removes the old entries first when the optimized overlap test fails.
            for(var at:before) if(!next.sees(at)) pending.remove(at.pack());
            for(var at:after) if((old==null||!old.sees(at))&&source.isReady(at)) pending.add(at.pack());
        } else {
            // Merge only the nonoverlapping z intervals in each x column. Keep x/z
            // order: Pending's insertion/backshift order breaks distance ties.
            for(int x=Math.min(old.left(),next.left());x<=Math.max(old.right(),next.right());x++){
                if(x<old.left()||x>old.right()){
                    int reach=next.zReach(x);
                    addRange(x,next.center.z()-reach,next.center.z()+reach);
                }else if(x<next.left()||x>next.right()){
                    int reach=old.zReach(x);
                    removeRange(x,old.center.z()-reach,old.center.z()+reach);
                }else{
                    int a=old.zReach(x),b=next.zReach(x);
                    int loA=old.center.z()-a,hiA=old.center.z()+a,loB=next.center.z()-b,hiB=next.center.z()+b;
                    if(loA<loB)removeRange(x,loA,Math.min(hiA,loB-1));
                    else addRange(x,loB,Math.min(hiB,loA-1));
                    if(hiA>hiB)removeRange(x,Math.max(loA,hiB+1),hiA);
                    else addRange(x,Math.max(loB,hiA+1),hiB);
                }
            }
        }
        boolean moved=old==null||!old.center.equals(next.center);
        return new Delta(moved?Optional.of(next.center):Optional.empty(),lost);
    }
    private void addRange(int x,int minZ,int maxZ){
        for(int z=minZ;z<=maxZ;z++){
            var at=new ChunkPos(x,z);
            if(source.isReady(at))pending.add(at.pack());
        }
    }
    private void removeRange(int x,int minZ,int maxZ){
        for(int z=minZ;z<=maxZ;z++)pending.remove(new ChunkPos(x,z).pack());
    }
    /** Death clears the view without Forget packets; the connection still owns batch flow. */
    void retire(){
        owner();
        for(var at:tracked)pending.remove(at.pack());
        seen.clear();tracked=List.of();view=null;
    }

    public void readyAgain(ChunkPos chunk){
        owner();if(view!=null&&view.sees(chunk)){seen.remove(chunk);pending.add(chunk.pack());}
    }
    public void batchReceived(float asked){
        owner();unacknowledged=Math.max(0,unacknowledged-1);
        desired=rate.scaled(Float.isNaN(asked)?0.01f:Math.max(.01f,asked),false);
        if(unacknowledged==0)quota=1;
        window=10;
    }
    public void batchReceived(byte[] packet)throws IOException{batchReceived(PlayWorldPackets.readBatchAcknowledged(packet));}
    @FunctionalInterface interface BatchSink {void accept(Batch batch)throws IOException;}

    /** The player location may have moved since the tracked view center. */
    public List<Batch> next(ChunkPos playerChunk,boolean stableTies)throws IOException{
        var ordered=new ArrayList<Batch>();
        sendNext(playerChunk,stableTies,ordered::add);
        return List.copyOf(ordered);
    }

    /** A batch owns send credit and sent-column state only after the transport accepts it. */
    void sendNext(ChunkPos playerChunk,boolean stableTies,BatchSink sink)throws IOException {
        owner();
        if(unacknowledged>=window)return;
        quota=Math.min(Math.max(desired,1),quota+desired);
        if(view==null||quota<1||pending.size==0)return;
        int limit=Math.min(MAX_CHUNKS_PER_TICK,(int)Math.floor(quota));
        var ranked=new ArrayList<Ranked>(pending.size);
        for(long k:pending.stream())ranked.add(new Ranked(ChunkPos.unpack(k).distanceSquared(playerChunk),k));
        List<Ranked> picked;
        if(stableTies){
            ranked.sort(BY_DISTANCE.thenComparingInt(r->(int)r.key).thenComparingInt(r->(int)(r.key>>>32)));
            picked=ranked.subList(0,Math.min(limit,ranked.size()));
        }else if(ranked.size()<=limit){ranked.sort(BY_DISTANCE);picked=ranked;}
        else picked=least(ranked,limit);
        var positions=new ArrayList<ChunkPos>();var bodies=new ArrayList<byte[]>();
        int total=0;
        for(var r:picked){
            var c=ChunkPos.unpack(r.key);var data=source.ready(c);
            if(data.isEmpty())continue;
            if(!data.get().position().equals(c))throw new IOException("ready chunk position does not match request");
            byte[] body=data.get().encode();
            if(body.length>byteBudget)throw new IOException("chunk exceeds per-tick payload limit");
            if(total>byteBudget-body.length)break; // preserve ordering and leave the remainder pending
            total+=body.length;positions.add(c);bodies.add(body);
        }
        if(positions.isEmpty())return;
        int n=positions.size();
        int parts=Math.min(n,Math.min(rate.maxBatches,window-unacknowledged));
        int at=0;
        for(int i=0;i<parts;i++){
            int size=n/parts+(i<n%parts?1:0),end=at+size;
            var packets=new ArrayList<byte[]>(size+2);
            packets.add(PlayWorldPackets.writeBatchStart());packets.addAll(bodies.subList(at,end));
            packets.add(PlayWorldPackets.writeBatchFinish(size));
            var batch=new Batch(positions.subList(at,end),packets);
            sink.accept(batch);
            for(var c:batch.chunks()){seen.add(c);pending.remove(c.pack());}
            quota=Float.isInfinite(quota)?quota:quota-size;
            unacknowledged++;
            at=end;
        }
    }

    // Upstream java.top_k.least: stable Arrays.sort after Guava-compatible partition decisions.
    private static List<Ranked> least(List<Ranked> items,int k){
        Ranked[] a=new Ranked[2*k];int size=0,threshold=0;
        for(var r:items){
            if(size==0){a[size++]=r;threshold=r.distance;}
            else if(size<k){a[size++]=r;threshold=Math.max(threshold,r.distance);}
            else if(r.distance<threshold){
                a[size++]=r;if(size!=a.length)continue;
                int left=0,right=a.length-1, min=0,iterations=0,max=3*(32-Integer.numberOfLeadingZeros(right-1));
                while(left<right){
                    int mid=(left+right+1)>>>1,at=left;var pivot=a[mid];a[mid]=a[right];
                    for(int i=left;i<right;i++)if(a[i].distance<pivot.distance){
                        var t=a[at];a[at++]=a[i];a[i]=t;
                    }
                    a[right]=a[at];a[at]=pivot;
                    if(at>k)right=at-1;
                    else{if(at>=k)break;left=Math.max(at,left+1);min=at;}
                    if(++iterations>=max){Arrays.sort(a,left,right+1,BY_DISTANCE);break;}
                }
                size=k;threshold=a[min].distance;
                for(int i=min+1;i<k;i++)threshold=Math.max(threshold,a[i].distance);
            }
        }
        Arrays.sort(a,0,size,BY_DISTANCE);
        return Arrays.asList(a).subList(0,Math.min(k,size));
    }
    // Fastutil's set, its resize/backshift order and its ascending-slot spliterator (not iterator).
    private static final class Pending {
        private long[] keys=new long[32];private int size;private boolean zero;
        private int slot(long k){long h=k*0x9e3779b97f4a7c15L;h^=h>>>32;return (int)(h^(h>>>16))&(keys.length-1);}
        private int lookup(long k){int m=keys.length-1,i=slot(k);while(keys[i]!=0&&keys[i]!=k)i=(i+1)&m;return i;}
        boolean has(long k){return k==0?zero:keys[lookup(k)]!=0;}
        void add(long k){
            if(k==0){if(zero)return;zero=true;}else{int i=lookup(k);if(keys[i]!=0)return;keys[i]=k;}
            if(size++>=3*keys.length/4)resize(keys.length*2);
        }
        void remove(long k){
            if(k==0){if(!zero)return;zero=false;}else{
                int i=lookup(k),mask=keys.length-1;if(keys[i]==0)return;
                int hole=i,next;
                for(;;){
                    next=(hole+1)&mask;
                    while(keys[next]!=0){
                        int home=slot(keys[next]);
                        if(hole<=next?(hole>=home||home>next):(hole>=home&&home>next))break;
                        next=(next+1)&mask;
                    }
                    if(keys[next]==0){keys[hole]=0;break;}
                    keys[hole]=keys[next];hole=next;
                }
            }
            if(--size<3*keys.length/16&&keys.length>32)resize(keys.length/2);
        }
        private void resize(int n){
            var old=keys;keys=new long[n];for(int i=old.length-1;i>=0;i--)if(old[i]!=0)keys[lookup(old[i])]=old[i];
        }
        long[] stream(){var out=new long[size];int i=zero?1:0;for(long k:keys)if(k!=0)out[i++]=k;return out;}
    }
}
