package calcite.runtime;

import calcite.world.ChunkPos;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Dimension-local unlinked actor homes. Bodies live in dense owner buckets.
 * The distinct insertion index is still the whole tick/save order; swapping out
 * a dense slot is never observable as a new actor turn or section arrival. */
final class ResidentOwnerStore<K,V> {
    static final long UNPARTITIONED=-1; // no root/link authority; never a RegionLayout actor
    private static final class Bucket<V> {
        final long owner;
        final ArrayList<V> bodies=new ArrayList<>();
        Bucket(long owner){this.owner=owner;}
    }
    private static final class Slot<V> {
        Bucket<V> bucket; int at;
        V body(){return bucket.bodies.get(at);}
    }
    // Hosts that never publish the parallel stock layout keep their original
    // single ordered map; they do not pay a per-row home index or barrier scan.
    private Map<K,V> plain=new LinkedHashMap<>();
    private final LinkedHashMap<K,Slot<V>> keys=new LinkedHashMap<>();
    private final Map<Long,Bucket<V>> stores=new HashMap<>();
    private final Set<K> moved=new HashSet<>();
    private final Function<V,K> key;
    private final Function<V,ChunkPos> position;
    private final Predicate<V> root;
    private RegionLayout.Snapshot layout;
    private List<V> plannedSource;
    private ResidentOwnerTurns<V> plannedTurns;
    private void invalidatePlan(){plannedSource=null;plannedTurns=null;}
    /** The turn list, not dense bucket order, determines every owner's next
     * scheduled body. Re-use stationary plans until this actual placement
     * changes or ResidentTurns publishes a new order/relisting capture. */
    Iterable<V> phaseTurns(List<V> captured){
        if(plain!=null||stores.size()<2||captured.size()<2)return captured;
        if(plannedSource!=captured){
            plannedTurns=new ResidentOwnerTurns<>(captured,v->owner(key.apply(v)));
            plannedSource=captured;
        }
        return plannedTurns.queues()<2?captured:plannedTurns;
    }
    private int dimension;

    ResidentOwnerStore(Function<V,K> key,Function<V,ChunkPos> position,Predicate<V> root){
        this.key=key;this.position=position;this.root=root;
    }
    int size(){return plain!=null?plain.size():keys.size();}
    boolean isEmpty(){return plain!=null?plain.isEmpty():keys.isEmpty();}
    boolean containsKey(K k){return plain!=null?plain.containsKey(k):keys.containsKey(k);}
    V get(K k){if(plain!=null)return plain.get(k);var s=keys.get(k);return s==null?null:s.body();}
    long owner(K k){var s=keys.get(k);return s==null?UNPARTITIONED:s.bucket.owner;}
    private final Collection<V> inOrder=new AbstractCollection<>(){
        public int size(){return keys.size();}
        public Iterator<V> iterator(){
            var it=keys.values().iterator();
            return new Iterator<>(){
                public boolean hasNext(){return it.hasNext();}
                public V next(){return it.next().body();}
            };
        }
    };
    Collection<V> values(){return plain!=null?plain.values():inOrder;}
    // ResidentTurns reads only size/get and, on admission, insertion order.
    private final Map<K,V> tickView=Collections.unmodifiableMap(new AbstractMap<>(){
        @Override public int size(){return keys.size();}
        @Override public V get(Object k){var s=keys.get(k);return s==null?null:s.body();}
        @Override public Set<Map.Entry<K,V>> entrySet(){
            return new AbstractSet<>(){
                public int size(){return keys.size();}
                public Iterator<Map.Entry<K,V>> iterator(){
                    var it=keys.entrySet().iterator();
                    return new Iterator<>(){
                        public boolean hasNext(){return it.hasNext();}
                        public Map.Entry<K,V> next(){var e=it.next();return Map.entry(e.getKey(),e.getValue().body());}
                    };
                }
            };
        }
    });
    Map<K,V> tickView(){return plain!=null?plain:tickView;}
    private long home(V v){
        if(layout==null||!root.test(v))return UNPARTITIONED;
        var p=position.apply(v);return layout.owner(dimension,p.x(),p.z());
    }
    private void append(Slot<V> s,V v,long owner){
        var b=stores.computeIfAbsent(owner,Bucket::new);
        s.bucket=b;s.at=b.bodies.size();b.bodies.add(v);invalidatePlan();
    }
    private void take(Slot<V> s){
        var b=s.bucket;int last=b.bodies.size()-1;
        var tail=b.bodies.removeLast();
        if(last!=s.at){
            b.bodies.set(s.at,tail);keys.get(key.apply(tail)).at=s.at;
        }
        if(b.bodies.isEmpty())stores.remove(b.owner);
        invalidatePlan();
    }
    V put(K k,V v){
        if(plain!=null)return plain.put(k,v);
        var s=keys.get(k);
        if(s==null){s=new Slot<>();keys.put(k,s);append(s,v,home(v));return null;}
        var old=s.body();s.bucket.bodies.set(s.at,v);invalidatePlan();
        // Replacing a saved projection does not change the established turn/home.
        moved(k);return old;
    }
    boolean remove(K k,V v){
        if(plain!=null)return plain.remove(k,v);
        var s=keys.get(k);if(s==null||s.body()!=v)return false;
        take(s);keys.remove(k);moved.remove(k);return true;
    }
    void moved(K k){if(layout!=null)moved.add(k);}
    private void rehome(Slot<V> s){
        var v=s.body();long next=home(v);
        if(next!=s.bucket.owner){take(s);append(s,v,next);}
    }
    /** Native barrier: existing roots retain their previous home until the
     * turn ends. Even with unchanged owner IDs, a new claim may cover a
     * stationary body. With identical topology only actual movers need work. */
    void barrier(RegionLayout.Snapshot next,int dim){
        if(next!=layout||dim!=dimension){
            layout=Objects.requireNonNull(next);dimension=dim;
            if(plain!=null){
                var before=plain;plain=null;
                before.forEach(this::put);
            }else for(var s:keys.values())rehome(s);
        }else for(var k:moved){var s=keys.get(k);if(s!=null)rehome(s);}
        moved.clear();
    }
}
