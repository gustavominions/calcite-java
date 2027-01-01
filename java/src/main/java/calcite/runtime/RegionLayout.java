package calcite.runtime;

import java.util.*;
import java.util.concurrent.locks.StampedLock;

/**
 * Barrier-published region topology. Mirrors server/layout.calx plus point-ownership from
 * server/regions.calx. Chunk positions are signed; distances/temporary bounds use long.
 * A snapshot is immutable and safe for all workers in one phase.
 */
public final class RegionLayout {
    public static final int MERGE_DISTANCE = 9;
    public static final long GLOBAL = 0;
    public static final long WHOLE = 1;
    public record Player(int id, int dim, int x, int z, int simulation, int slot) {}
    public record Ticket(int dim, int x, int z, int radius) {}
    public record Region(long id, Long parent, int dim, List<Integer> players, List<Integer> slots, List<Ticket> tickets) {
        public Region { players=List.copyOf(players); slots=List.copyOf(slots); tickets=List.copyOf(tickets); }
    }
    private record Site(int dim, int x, int z) {}
    private record Anchor(int dim, int x, int z, int radius) {}
    private record Cell(int dim, long x, long z) implements Comparable<Cell> {
        public int compareTo(Cell b) {
            int c=Integer.compare(dim,b.dim);
            if(c==0)c=Long.compare(x,b.x);
            return c==0?Long.compare(z,b.z):c;
        }
    }
    private record Rect(long x0,long z0,long x1,long z1) {
        // Half-open intervals in chunk coordinates.
        static Rect of(Anchor a){
            return new Rect((long)a.x-a.radius,(long)a.z-a.radius,(long)a.x+a.radius+1,(long)a.z+a.radius+1);
        }
        boolean covers(long x,long z){return x>=x0 && x<x1 && z>=z0 && z<z1;}
        boolean covers(Rect q){return x0<=q.x0&&z0<=q.z0&&x1>=q.x1&&z1>=q.z1;}
        boolean meets(Rect q){return x0<q.x1 && x1>q.x0 && z0<q.z1 && z1>q.z0;}
        double distance(double x,double z){
            double dx=Math.max(0,Math.max(x0*16.0-x,x-x1*16.0));
            double dz=Math.max(0,Math.max(z0*16.0-z,z-z1*16.0));
            return dx*dx+dz*dz;
        }
    }
    private record Claim(long id,Rect bounds) {}
    private record ActorRects(int dim,List<Rect> rects) {}

    // Native Owners indexes sixteen-by-sixteen chunk cells. Large artificial
    // claims fall back to the full list rather than expanding billions of cells.
    private static final class ClaimGrid {
        private static final long MAX_MEMBERSHIPS=1L<<18;
        private record Bucket(long key,List<Claim> claims) {}
        private Bucket[] slots;
        private int size;

        private ClaimGrid(int expected){
            int capacity=16;
            while(expected*3>=capacity*2)capacity*=2;
            slots=new Bucket[capacity];
        }

        static ClaimGrid build(List<Claim> claims) {
            if(claims.size()<8)return null;
            long memberships=0;
            for(var claim:claims){
                var r=claim.bounds;
                long cells=((long)last(r.x1)-first(r.x0)+1)*((long)last(r.z1)-first(r.z0)+1);
                if(cells>MAX_MEMBERSHIPS-memberships)return null;
                memberships+=cells;
            }
            var grid=new ClaimGrid((int)Math.min(memberships,(long)claims.size()*4));
            for(var claim:claims){
                var r=claim.bounds;
                int x0=first(r.x0),x1=last(r.x1),z0=first(r.z0),z1=last(r.z1);
                for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)grid.add(x,z,claim);
            }
            return grid;
        }
        private static int first(long x){return (int)(Math.max((long)Integer.MIN_VALUE,x)>>4);}
        private static int last(long x){return (int)(Math.min((long)Integer.MAX_VALUE,x-1)>>4);}
        private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
        private int slot(long key){
            long h=key;
            h=(h^(h>>>30))*0xbf58476d1ce4e5b9L;
            h=(h^(h>>>27))*0x94d049bb133111ebL;
            int mask=slots.length-1,i=(int)(h^(h>>>31))&mask;
            while(slots[i]!=null&&slots[i].key!=key)i=(i+1)&mask;
            return i;
        }
        private void add(int x,int z,Claim claim){
            long key=key(x,z);
            int i=slot(key);
            var bucket=slots[i];
            if(bucket==null){
                if(size*3>=slots.length*2){grow();i=slot(key);}
                bucket=new Bucket(key,new ArrayList<>(2));
                slots[i]=bucket;size++;
            }
            bucket.claims.add(claim);
        }
        private void grow(){
            var old=slots;slots=new Bucket[old.length*2];
            for(var bucket:old)if(bucket!=null)slots[slot(bucket.key)]=bucket;
        }
        List<Claim> at(int cellX,int cellZ){
            var bucket=slots[slot(key(cellX,cellZ))];
            return bucket==null?List.of():bucket.claims;
        }
    }
    public interface Ownership {
        long owner(int dim,int chunkX,int chunkZ);
        List<Long> regionsIn(int dim);
        OptionalLong sole(int dim);
        OptionalLong soleRegion();
        boolean hasOtherDimRegions(int dim);
        boolean ownsChunkBox(int dim,long actor,int x0,int z0,int x1,int z1);
        OptionalDouble distanceToOtherRegionSquared(int dim,long actor,double x,double z);
        OptionalDouble distanceToOutsideSquared(int dim,long actor,double x,double z);
    }

    static final Ownership ALL = new Snapshot(List.of(), Map.of(), true);

    interface WeatherOwnership {
        long owner(int dim,int x,int z);
        List<Long> splitWorkRegions(int dim);
        boolean ownsChunkBox(int dim,long actor,int x0,int z0,int x1,int z1);
    }

    public static final class Snapshot implements Ownership,WeatherOwnership {
        private final boolean whole;
        private final List<Region> regions;
        private final Map<Integer,List<Long>> byDim;
        private final Set<Integer> apartDimensions;
        private final Map<Integer,List<Claim>> claims;
        private final Map<Integer,ClaimGrid> grids;
        private final Map<Long,ActorRects> actors;
        private final Map<Integer,Long> byPlayer;
        private final Map<Site,Long> byTicket;
        private Snapshot(List<Region> regions, Map<Integer,Player> placed, boolean whole) {
            this.whole=whole;
            this.regions=List.copyOf(regions);
            byDim=new HashMap<>(); claims=new HashMap<>(); byPlayer=new HashMap<>(); byTicket=new HashMap<>();
            grids=new HashMap<>();actors=new HashMap<>();
            var playerDimensions=new HashSet<Integer>();
            var apart=new HashSet<Integer>();
            for (Region r:regions) {
                if(!r.players.isEmpty()&&!playerDimensions.add(r.dim))apart.add(r.dim);
                byDim.computeIfAbsent(r.dim,k->new ArrayList<>()).add(r.id);
                var cs=claims.computeIfAbsent(r.dim,k->new ArrayList<>());
                var owned=new ArrayList<Rect>();
                for (int id:r.players) {
                    byPlayer.put(id,r.id); Player p=placed.get(id);
                    var bound=Rect.of(new Anchor(p.dim,p.x,p.z,Math.max(0,p.simulation)));
                    cs.add(new Claim(r.id,bound));owned.add(bound);
                }
                for(Ticket t:r.tickets) {
                    byTicket.put(new Site(t.dim,t.x,t.z),r.id);
                    var bound=Rect.of(new Anchor(t.dim,t.x,t.z,t.radius));
                    cs.add(new Claim(r.id,bound));owned.add(bound);
                }
                actors.put(r.id,new ActorRects(r.dim,List.copyOf(owned)));
            }
            apartDimensions=Set.copyOf(apart);
            byDim.replaceAll((k,v)->List.copyOf(v));
            for(var dimension:claims.entrySet()){
                if(byDim.get(dimension.getKey()).size()<2)continue;
                var grid=ClaimGrid.build(dimension.getValue());
                if(grid!=null)grids.put(dimension.getKey(),grid);
            }
        }
        public List<Region> regions() {return regions;}
        List<WeatherWorkCuts.Rect> weatherFootprints(long region){
            var actor=actors.get(region);if(actor==null)return List.of();
            return actor.rects.stream().map(r->new WeatherWorkCuts.Rect(Math.toIntExact(r.x0),Math.toIntExact(r.z0),
                    Math.toIntExact(r.x1-1),Math.toIntExact(r.z1-1))).toList();
        }
        /** D2616: ticket-only regions do not qualify a dimension for regional chunk work. */
        public boolean playersApart(int dim){return apartDimensions.contains(dim);}
        /** Number of dimensions with players in at least two of their regions in this layout. */
        public int splitEligibleDimensions(){return apartDimensions.size();}
        /** Once eligible, all its regions participate, including ticket-only regions (D2616).
         * This is a topology decision, not a statement that work was dispatched. */
        public List<Long> splitWorkRegions(int dim){return playersApart(dim)?regionsIn(dim):List.of();}
        public List<Long> regionsIn(int dim) {return whole?List.of(WHOLE):byDim.getOrDefault(dim,List.of());}
        public long regionOfPlayer(int player) {return byPlayer.getOrDefault(player,GLOBAL);}
        public long regionOfTicket(int dim,int x,int z) {return byTicket.getOrDefault(new Site(dim,x,z),GLOBAL);}
        public long owner(int dim,int chunkX,int chunkZ) {
            List<Long> ids=regionsIn(dim);
            if(ids.isEmpty())return GLOBAL;
            if(ids.size()==1)return ids.getFirst();
            var grid=grids.get(dim);
            var near=grid==null?claims.get(dim):grid.at(chunkX>>4,chunkZ>>4);
            for(int i=0,n=near.size();i<n;i++){var c=near.get(i);if(c.bounds.covers(chunkX,chunkZ))return c.id;}
            return GLOBAL;
        }
        public OptionalLong sole(int dim){
            var ids=regionsIn(dim);return ids.size()==1?OptionalLong.of(ids.getFirst()):OptionalLong.empty();
        }
        public OptionalLong soleRegion(){
            return whole?OptionalLong.of(WHOLE):regions.size()==1?OptionalLong.of(regions.getFirst().id):OptionalLong.empty();
        }
        public boolean hasOtherDimRegions(int dim){return !whole&&byDim.size()>(byDim.containsKey(dim)?1:0);}

        private List<Rect> mine(int dim,long actor){
            var own=actors.get(actor);
            return own!=null&&own.dim==dim?own.rects:List.of();
        }
        private List<Claim> meeting(int dim,Rect q){
            var all=claims.get(dim);
            var grid=grids.get(dim);
            if(grid==null)return all;
            int x0=(int)(q.x0>>4),z0=(int)(q.z0>>4),x1=(int)((q.x1-1)>>4),z1=(int)((q.z1-1)>>4);
            long cells=((long)x1-x0+1)*((long)z1-z0+1);
            if(cells>=all.size())return all;
            if(cells==1)return grid.at(x0,z0);
            var nearby=new ArrayList<Claim>();
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)nearby.addAll(grid.at(x,z));
            return nearby;
        }
        /** True iff every integer chunk in the inclusive rectangle has this owner. */
        public boolean ownsChunkBox(int dim,long actor,int x0,int z0,int x1,int z1){
            if(x1<x0||z1<z0)return true;
            var ids=regionsIn(dim);
            if(ids.size()<2)return actor==(ids.isEmpty()?GLOBAL:ids.getFirst());
            var q=new Rect(x0,z0,(long)x1+1,(long)z1+1);
            var near=meeting(dim,q);
            if(actor==GLOBAL){
                for(int i=0,n=near.size();i<n;i++)if(near.get(i).bounds.meets(q))return false;
                return true;
            }
            var rs=new ArrayList<Rect>();
            for(int i=0,n=near.size();i<n;i++){
                var c=near.get(i);
                if(c.id!=actor||!c.bounds.meets(q))continue;
                if(c.bounds.covers(q))return true;
                rs.add(c.bounds);
            }
            if(rs.isEmpty())return false;
            var cuts=new TreeSet<Long>();cuts.add(q.x0);cuts.add(q.x1);
            for(var r:rs){cuts.add(Math.max(r.x0,q.x0));cuts.add(Math.min(r.x1,q.x1));}
            for(long x:cuts){
                if(x==q.x1)break;
                var stripe=new ArrayList<Rect>();
                for(var r:rs)if(r.x0<=x && x<r.x1)stripe.add(r);
                stripe.sort(Comparator.comparingLong(Rect::z0));
                long end=q.z0;
                for(var r:stripe){
                    if(r.z0>end)break;
                    end=Math.max(end,r.z1);if(end>=q.z1)break;
                }
                if(end<q.z1)return false;
            }
            return true;
        }
        /** Squared distance in block units, ignoring chunks owned by the unclaimed/global actor. */
        public OptionalDouble distanceToOtherRegionSquared(int dim,long actor,double x,double z){
            var ids=regionsIn(dim);
            if(ids.isEmpty())return OptionalDouble.empty();
            if(ids.size()==1)return ids.getFirst()==actor?OptionalDouble.empty():OptionalDouble.of(0);
            double best=Double.POSITIVE_INFINITY;
            for(var c:claims.get(dim))if(c.id!=actor)best=Math.min(best,c.bounds.distance(x,z));
            return OptionalDouble.of(best);
        }
        /** As above, but counts unclaimed chunks as outside. Empty denotes entire dimension owned. */
        public OptionalDouble distanceToOutsideSquared(int dim,long actor,double x,double z){
            var ids=regionsIn(dim);
            if(ids.size()<2)return (ids.isEmpty()?GLOBAL:ids.getFirst())==actor?OptionalDouble.empty():OptionalDouble.of(0);
            if(actor==GLOBAL)return distanceToOtherRegionSquared(dim,actor,x,z);
            var rs=mine(dim,actor);
            if(rs.isEmpty())return OptionalDouble.of(0);
            var xCuts=new TreeSet<Long>();var zCuts=new TreeSet<Long>();
            for(var r:rs){xCuts.add(r.x0);xCuts.add(r.x1);zCuts.add(r.z0);zCuts.add(r.z1);}
            double min=Math.min(Math.min(x-xCuts.first()*16.0,xCuts.last()*16.0-x),Math.min(z-zCuts.first()*16.0,zCuts.last()*16.0-z));
            if(min<=0)return OptionalDouble.of(0);
            double best=min*min;
            var xs=new ArrayList<>(xCuts);var zs=new ArrayList<>(zCuts);
            for(int i=0;i+1<xs.size();i++)for(int j=0;j+1<zs.size();j++){
                long cx=xs.get(i),cz=zs.get(j);boolean covered=false;
                for(var r:rs)if(r.covers(cx,cz)){covered=true;break;}
                if(!covered)best=Math.min(best,new Rect(cx,cz,xs.get(i+1),zs.get(j+1)).distance(x,z));
            }
            return OptionalDouble.of(best);
        }
    }

    private final StampedLock lock=new StampedLock();
    private Snapshot snapshot=new Snapshot(List.of(),Map.of(),false);
    private long next=1;
    private List<Player> prevPlayers=List.of();
    private List<Ticket> prevTickets=List.of();

    public Snapshot snapshot() {
        long stamp=lock.tryOptimisticRead();
        Snapshot s=snapshot;
        if(!lock.validate(stamp)) {
            stamp=lock.readLock();
            try{s=snapshot;}finally{lock.unlockRead(stamp);}
        }
        return s;
    }
    /** Returns membership change, not position/slot change; both still update the published snapshot. */
    public boolean update(Collection<Player> players,Collection<Ticket> tickets) {
        var sorted=new ArrayList<>(players); sorted.sort(Comparator.comparingInt(Player::id));
        List<Ticket> normalized=normalize(tickets);
        long stamp=lock.writeLock();
        try {
            if(prevPlayers.equals(sorted) && prevTickets.equals(normalized))return false;
            var anchors=new ArrayList<Anchor>();
            var placed=new HashMap<Integer,Player>();
            for(Player p:sorted) {
                if(placed.put(p.id,p)!=null)throw new IllegalArgumentException("duplicate player "+p.id);
                anchors.add(new Anchor(p.dim,p.x,p.z,Math.max(0,p.simulation)));
            }
            for(Ticket t:normalized)anchors.add(new Anchor(t.dim,t.x,t.z,t.radius));
            var used=new HashSet<Long>();
            var regions=new ArrayList<Region>();
            for(List<Integer> part:connected(anchors)) {
                var ids=new ArrayList<Integer>(); var slots=new ArrayList<Integer>(); var ts=new ArrayList<Ticket>();
                Long parent=null,keep=null;
                for(int i:part){
                    long old;
                    if(i<sorted.size()) {
                        Player p=sorted.get(i);ids.add(p.id);slots.add(p.slot);
                        old=snapshot.regionOfPlayer(p.id);
                    }else{
                        Ticket t=normalized.get(i-sorted.size());ts.add(t);
                        old=snapshot.regionOfTicket(t.dim,t.x,t.z);
                    }
                    if(old!=GLOBAL) {
                        if(parent==null || old<parent)parent=old;
                        if(!used.contains(old) && (keep==null || old<keep))keep=old;
                    }
                }
                long id=keep==null?next++:keep;
                used.add(id);
                regions.add(new Region(id,keep==null?parent:null,anchors.get(part.getFirst()).dim,ids,slots,ts));
            }
            regions.sort(Comparator.comparingLong(Region::id));
            boolean changed=regions.size()!=snapshot.regions.size();
            if(!changed)for(int i=0;i<regions.size();i++) {
                var a=regions.get(i);var b=snapshot.regions.get(i);
                if(a.id!=b.id || a.dim!=b.dim || !a.players.equals(b.players) || !a.tickets.equals(b.tickets)) {changed=true;break;}
            }
            snapshot=new Snapshot(regions,placed,false);
            prevPlayers=List.copyOf(sorted);prevTickets=normalized;
            return changed;
        }finally{lock.unlockWrite(stamp);}
    }
    public static List<Ticket> normalize(Collection<Ticket> tickets){
        var all=new ArrayList<Ticket>(); var out=new ArrayList<Ticket>();
        for(Ticket t:tickets)all.add(new Ticket(t.dim,t.x,t.z,Math.max(0,t.radius)));
        all.sort(Comparator.comparingInt(Ticket::dim).thenComparingInt(Ticket::x).thenComparingInt(Ticket::z).thenComparingInt(Ticket::radius));
        for(Ticket t:all){
            if(!out.isEmpty()) { Ticket p=out.getLast(); if(p.dim==t.dim && p.x==t.x && p.z==t.z) out.removeLast(); }
            out.add(t);
        }
        return List.copyOf(out);
    }
    public static boolean near(int dimA,int xa,int za,int radiusA,int dimB,int xb,int zb,int radiusB) {
        long reach=(long)Math.max(0,radiusA)+Math.max(0,radiusB)+MERGE_DISTANCE;
        return dimA==dimB && Math.abs((long)xa-xb)<=reach && Math.abs((long)za-zb)<=reach;
    }
    private static List<List<Integer>> connected(List<Anchor> anchors) {
        int n=anchors.size();
        if(n==0)return List.of();
        int[] roots=new int[n];
        int min=Integer.MAX_VALUE,max=0;
        for(int i=0;i<n;i++){roots[i]=i;int r=anchors.get(i).radius;min=Math.min(min,r);max=Math.max(max,r);}
        long side=2L*min+MERGE_DISTANCE, reach=(2L*max+MERGE_DISTANCE+side-1)/side;
        var grid=new TreeMap<Cell,List<Integer>>();
        for(int i=0;i<n;i++){
            Anchor a=anchors.get(i);
            var me=grid.computeIfAbsent(new Cell(a.dim,Math.floorDiv((long)a.x,side),Math.floorDiv((long)a.z,side)),k->new ArrayList<>());
            if(!me.isEmpty())join(roots,i,me.getFirst());
            me.add(i);
        }
        var cells=new ArrayList<>(grid.entrySet());
        for (int i=0;i<cells.size();i++){
            var first=cells.get(i);var a=first.getKey();
            for(int j=i+1;j<cells.size();j++){
                var second=cells.get(j);var b=second.getKey();
                if(b.dim!=a.dim || b.x-a.x>reach)break;
                if(Math.abs(a.z-b.z)>reach || find(roots,first.getValue().getFirst())==find(roots,second.getValue().getFirst()))continue;
                pairs:for(int p:first.getValue())for(int q:second.getValue()){
                    Anchor u=anchors.get(p),v=anchors.get(q);
                    if(near(u.dim,u.x,u.z,u.radius,v.dim,v.x,v.z,v.radius)){join(roots,p,q);break pairs;}
                }
            }
        }
        var parts=new LinkedHashMap<Integer,List<Integer>>();
        for(int i=0;i<n;i++)parts.computeIfAbsent(find(roots,i),k->new ArrayList<>()).add(i);
        return new ArrayList<>(parts.values());
    }
    private static int find(int[] p,int i){while(i!=p[i]){p[i]=p[p[i]];i=p[i];}return i;}
    private static void join(int[] p,int i,int j){i=find(p,i);j=find(p,j);if(i<j)p[j]=i;else p[i]=j;}
}
