package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/** Native detached Grow's insertion-order trunk log. The first 16 entries
 * use exact linear membership; a separate set is allocated only at the next
 * distinct position. Foliage has no membership lookup on this path and is
 * recorded by the caller in its actual write order, including duplicates. */
final class TreeGrowPositions {
    private TreeGrowPositions(){}
    static final class Trunks extends AbstractCollection<Pos> {
        private final ArrayList<Pos> rows=new ArrayList<>();
        private HashSet<Pos> membership;
        @Override public boolean add(Pos pos){
            if(membership!=null){if(!membership.add(pos))return false;}
            else{
                if(rows.contains(pos))return false;
                if(rows.size()==16){membership=new HashSet<>(32);membership.addAll(rows);membership.add(pos);}
            }
            rows.add(pos);return true;
        }
        @Override public int size(){return rows.size();}
        @Override public boolean contains(Object pos){return membership==null?rows.contains(pos):membership.contains(pos);}
        @Override public Iterator<Pos> iterator(){return java.util.Collections.unmodifiableList(rows).iterator();}
    }
    /** Oversized/unsupported bounded shape still uses precisely the old
     * default HashSet insertion owner and its original iteration order. */
    @SuppressWarnings("unchecked")
    static Set<Pos> legacySet(Collection<Pos> rows){
        if(rows instanceof Set<?>)return (Set<Pos>)rows;
        var result=new HashSet<Pos>();for(var pos:rows)result.add(pos);return result;
    }
}
