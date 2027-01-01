package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.util.*;

/** Explicit read-only slice of native Entities.begin_tick/read_cut/found_in_cut.
 * Only existing static, physically admitted passive/loose-item rows are supplied
 * by the owner. This value never holds an entity, actor, world or chunk handle. */
final class ResidentForeignSpatialCut {
    static final int ITEMS=1, MOBS=8;
    private static final long MAX_COLUMNS=2048;
    record Value(int id,UUID uuid,String type,int kind,Vec3 feet,Aabb box,long arrival){
        Value{
            Objects.requireNonNull(uuid);Objects.requireNonNull(type);Objects.requireNonNull(feet);Objects.requireNonNull(box);
            if(id<0||arrival<=0||(kind!=ITEMS&&kind!=MOBS)||!finite(box)||!Double.isFinite(feet.x())||!Double.isFinite(feet.y())||!Double.isFinite(feet.z()))
                throw new IllegalArgumentException("invalid ordinary resident row");
        }
        ChunkPos column(){return ChunkPos.containing(feet.x(),feet.z());}
        int section(){return floorSection(feet.y());}
    }
    record Row(long owner,Value value){}
    /** Native found_in expands x/z by 2; the lower y section by 4.
     * Capturing a bounded envelope avoids pretending unknown neighboring
     * accessible columns have no rows or permitting a later load. */
    record Columns(int x0,int z0,int x1,int z1){
        static Columns of(Aabb area){
            if(!finite(area)||area.minX()<-30_000_000||area.maxX()>30_000_000||area.minZ()<-30_000_000||area.maxZ()>30_000_000
                    ||area.minY()<-20_000_000||area.maxY()>20_000_000)return null;
            var c=new Columns(floorSection(area.minX()-2),floorSection(area.minZ()-2),floorSection(area.maxX()+2),floorSection(area.maxZ()+2));
            return ((long)c.x1-c.x0+1)*((long)c.z1-c.z0+1)<=MAX_COLUMNS?c:null;
        }
        boolean covers(Columns c){return c!=null&&x0<=c.x0&&z0<=c.z0&&x1>=c.x1&&z1>=c.z1;}
        boolean contains(ChunkPos c){return x0<=c.x()&&c.x()<=x1&&z0<=c.z()&&c.z()<=z1;}
    }
    private final RegionLayout.Snapshot layout;
    private final int dimension;
    private final Columns scope;
    private final List<Row> rows;
    private static final Comparator<Row> ORDER=Comparator.comparingInt((Row r)->r.value.column().x())
            // Native packed section order: X signed, Z's nonnegative part
            // first, Y stored in the low unsigned twenty bits, then arrival.
            .thenComparing(r->r.value.column().z()<0).thenComparingInt(r->r.value.column().z())
            .thenComparingInt(r->ResidentTurns.section(r.value.feet().y())).thenComparingLong(r->r.value.arrival());
    private static int floorSection(double n){return ((int)Math.floor(n))>>4;}
    private static boolean finite(Aabb a){return Double.isFinite(a.minX())&&Double.isFinite(a.maxX())&&Double.isFinite(a.minY())&&Double.isFinite(a.maxY())&&Double.isFinite(a.minZ())&&Double.isFinite(a.maxZ());}
    ResidentForeignSpatialCut(RegionLayout.Snapshot layout,int dimension,Columns scope,Set<ChunkPos> visible,List<Value> values,java.util.function.ToLongFunction<Value> home){
        this.layout=Objects.requireNonNull(layout);this.dimension=dimension;this.scope=Objects.requireNonNull(scope);
        var ids=new HashSet<Integer>();var uuids=new HashSet<UUID>();var arrivals=new HashSet<Long>();var ordered=new ArrayList<Row>();
        for(var row:values){var col=row.column();
            if(!scope.contains(col)||!visible.contains(col)||!ids.add(row.id())||!uuids.add(row.uuid())||!arrivals.add(row.arrival()))
                throw new IllegalArgumentException("unowned or duplicate resident spatial row");
            long owner=home.applyAsLong(row);
            if(!layout.regionsIn(dimension).contains(owner))throw new IllegalArgumentException("resident outside fixed regional owners");
            ordered.add(new Row(owner,row));
        }
        ordered.sort(ORDER);rows=List.copyOf(ordered);
    }
    Optional<List<Row>> foreignIn(long reader,Aabb area,int except,int kinds){
        var columns=Columns.of(area);
        if(!layout.regionsIn(dimension).contains(reader)||!scope.covers(columns)||kinds==0||(kinds&~(ITEMS|MOBS))!=0)return Optional.empty();
        int low=floorSection(area.minY()-4),high=floorSection(area.maxY());
        var found=new ArrayList<Row>();for(var row:rows){var v=row.value;
            // scan_found_entry: nonlocal == remote. The corresponding
            // live-local query remains owned by the existing live world.
            if(row.owner!=reader&&v.id!=except&&(v.kind&kinds)!=0&&columns.contains(v.column())&&v.section()>=low&&v.section()<=high&&v.box.intersects(area))found.add(row);
        }
        return Optional.of(List.copyOf(found));
    }
}
