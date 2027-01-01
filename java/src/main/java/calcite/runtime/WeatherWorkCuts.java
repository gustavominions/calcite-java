package calcite.runtime;

import java.util.*;

/** CAL-2454 HotCuts: work ownership for the ordinary weather proposal only.
 * The region layout continues to own all entities, tickets, callbacks and writes. */
final class WeatherWorkCuts {
    static final int PERIOD=20, CELL=16;
    static final long FIRST_CELL_ID=0x80000000L;
    record Rect(int x0,int z0,int x1,int z1) {}
    record Grid(int x,int z) implements Comparable<Grid> {
        public int compareTo(Grid other){int c=Integer.compare(x,other.x);return c!=0?c:Integer.compare(z,other.z);}
    }
    record Cell(long id,Grid grid,List<Rect> rects){Cell{rects=List.copyOf(rects);}}
    record Cut(long region,int dim,List<Cell> cells){Cut{cells=List.copyOf(cells);}}
    record Mark(long region,int dim){}
    private final long split,keep;
    private long next=FIRST_CELL_ID;
    private Set<Mark> hot=Set.of(),uncertain=Set.of();
    private List<Cut> cuts=List.of();
    private RegionLayout.Snapshot previous;
    private Set<Mark> builtHot=Set.of();
    private RegionLayout.WeatherOwnership owners;

    WeatherWorkCuts(){this(2048,1536);}
    WeatherWorkCuts(long split,long keep){
        if(keep<0||split<keep)throw new IllegalArgumentException("hot cut limits");
        this.split=split;this.keep=keep;
    }
    List<Cut> cuts(){return cuts;}

    /** Only a completed census can establish a new cut. An incomplete census
     * retires that region's proposal cells; an uncertain hysteresis band stays
     * uncut until a subsequent count resolves it. No guess at unknown roots. */
    void weigh(RegionLayout.Snapshot layout,Map<Long,Long> loads){
        var nextHot=new HashSet<Mark>();var nextUnknown=new HashSet<Mark>();
        for(var r:layout.regions()){
            var m=new Mark(r.id(),r.dim());var load=loads.get(r.id());
            if(load==null){nextUnknown.add(m);continue;}
            if(load>split||hot.contains(m)&&load>=keep)nextHot.add(m);
            else if(uncertain.contains(m)&&load>=keep)nextUnknown.add(m);
        }
        hot=Set.copyOf(nextHot);uncertain=Set.copyOf(nextUnknown);
    }

    RegionLayout.WeatherOwnership barrier(RegionLayout.Snapshot layout,long tick,
            java.util.function.Supplier<Map<Long,Long>> census){
        // Native Regions.hold_all_with first cuts the newly placed layout
        // with the previous heat marks, before Network.weigh_hot_regions.
        // Even a cell born then cooled at this barrier consumes its ID.
        var beforeWeigh=cut(layout);
        if(tick%PERIOD!=0)return beforeWeigh;
        weigh(layout,census.get());
        return cut(layout);
    }

    RegionLayout.WeatherOwnership cut(RegionLayout.Snapshot layout){
        if(previous==layout&&builtHot.equals(hot))return owners;
        var oldByRegion=new HashMap<Long,Cut>();
        for(var old:cuts)oldByRegion.put(old.region,old);
        var updated=new ArrayList<Cut>();
        for(var r:layout.regions()){
            if(!hot.contains(new Mark(r.id(),r.dim()))||!layout.playersApart(r.dim()))continue;
            var grids=cells(layout.weatherFootprints(r.id()));
            if(grids.size()<2)continue;
            var old=oldByRegion.get(r.id());
            var oldIds=new HashMap<Grid,Long>();
            if(old!=null&&old.dim==r.dim())for(var c:old.cells)oldIds.put(c.grid,c.id);
            var cells=new ArrayList<Cell>();
            for(var e:grids.entrySet()){
                var id=oldIds.get(e.getKey());
                if(id==null){
                    if(next>0xffffffffL)throw new IllegalStateException("weather grid identity exhausted");
                    id=next++;
                }
                cells.add(new Cell(id,e.getKey(),e.getValue()));
            }
            updated.add(new Cut(r.id(),r.dim(),cells));
        }
        builtHot=hot;cuts=List.copyOf(updated);previous=layout;
        return owners=cuts.isEmpty()?layout:new Owners(layout,cuts);
    }

    /** Read-only census at the existing completed ordinary owner barrier.
     * Missing physical sidecars or uncertain player location keep this
     * dimension's marks unproved; neither lookup requests a body. */
    static void collectLoads(RegionLayout.Snapshot layout,int dimension,TicketedStockLevel level,
            TicketedStockSimulation simulation,LiveItemEntities items,Map<Long,Long> loads){
        var ticking=simulation.lastWeatherColumns();
        var centers=new HashSet<calcite.world.ChunkPos>();
        for(var c:ticking)centers.add(new calcite.world.ChunkPos(c.x(),c.z()));
        Map<calcite.world.ChunkPos,Long> residents=Map.of(),players=Map.of();
        if(!centers.isEmpty()){
            if(items==null)return;
            var counted=items.weatherResidentCounts(centers);var people=level.weatherPlayerCounts();
            if(counted.isEmpty()||people.isEmpty())return;
            residents=counted.orElseThrow();players=people.orElseThrow();
        }
        for(var r:layout.regions())if(r.dim()==dimension)loads.put(r.id(),0L);
        for(var c:ticking){
            long id=layout.owner(dimension,c.x(),c.z());
            if(id==RegionLayout.GLOBAL)continue;
            var at=new calcite.world.ChunkPos(c.x(),c.z());
            loads.merge(id,1L+residents.getOrDefault(at,0L)+players.getOrDefault(at,0L),Long::sum);
        }
    }

    // Union row bits in each 16×16 square. A rectangle extends only when the
    // entire row run vector is unchanged (native cover, same z/x order).
    private static NavigableMap<Grid,List<Rect>> cells(List<Rect> feet){
        var masks=new TreeMap<Grid,int[]>();
        for(var f:feet){
            for(int gx=f.x0>>4;gx<=f.x1>>4;gx++)for(int gz=f.z0>>4;gz<=f.z1>>4;gz++){
                int bx=gx*CELL,bz=gz*CELL;
                int lo=Math.max(f.x0,bx)-bx,hi=Math.min(f.x1,bx+15)-bx;
                int bits=((1<<(hi-lo+1))-1)<<lo;
                var rows=masks.computeIfAbsent(new Grid(gx,gz),g->new int[CELL]);
                for(int z=Math.max(f.z0,bz)-bz;z<=Math.min(f.z1,bz+15)-bz;z++)rows[z]|=bits;
            }
        }
        var out=new TreeMap<Grid,List<Rect>>();
        for(var e:masks.entrySet()){
            var g=e.getKey();int bx=g.x*CELL,bz=g.z*CELL;
            var rectangles=new ArrayList<Rect>();var rows=e.getValue();
            for(int z=0;z<CELL;){
                int end=z+1;while(end<CELL&&rows[end]==rows[z])end++;
                int bits=rows[z];
                while(bits!=0){
                    int start=Integer.numberOfTrailingZeros(bits);
                    int count=Integer.numberOfTrailingZeros(~(bits>>>start));
                    rectangles.add(new Rect(bx+start,bz+z,bx+start+count-1,bz+end-1));
                    bits&=~(((1<<count)-1)<<start);
                }
                z=end;
            }
            out.put(g,List.copyOf(rectangles));
        }
        return out;
    }

    private static final class Owners implements RegionLayout.WeatherOwnership {
        private final RegionLayout.Snapshot layout;
        private final Map<Long,Map<Grid,Long>> cells;
        private final Map<Integer,List<Long>> byDim;
        Owners(RegionLayout.Snapshot layout,List<Cut> cuts){
            this.layout=layout;
            var gridIds=new HashMap<Long,Map<Grid,Long>>();
            var dims=new HashMap<Integer,List<Long>>();
            for(var cut:cuts){
                var ids=new HashMap<Grid,Long>();for(var c:cut.cells)ids.put(c.grid,c.id);
                gridIds.put(cut.region,Map.copyOf(ids));
            }
            for(var r:layout.regions())if(layout.playersApart(r.dim())&&!gridIds.containsKey(r.id()))
                dims.computeIfAbsent(r.dim(),k->new ArrayList<>()).add(r.id());
            for(var cut:cuts)for(var c:cut.cells)dims.computeIfAbsent(cut.dim,k->new ArrayList<>()).add(c.id);
            dims.replaceAll((k,v)->v.stream().sorted().toList());
            cells=Map.copyOf(gridIds);byDim=Map.copyOf(dims);
        }
        public List<Long> splitWorkRegions(int dim){return byDim.getOrDefault(dim,List.of());}
        public long owner(int dim,int x,int z){
            long original=layout.owner(dim,x,z);var grid=cells.get(original);
            return grid==null?original:grid.getOrDefault(new Grid(x>>4,z>>4),RegionLayout.GLOBAL);
        }
        // This private interface is only for the 3x3 weather halo.
        public boolean ownsChunkBox(int dim,long actor,int x0,int z0,int x1,int z1){
            for(long x=x0;x<=x1;x++)for(long z=z0;z<=z1;z++)if(owner(dim,(int)x,(int)z)!=actor)return false;
            return true;
        }
    }
}
