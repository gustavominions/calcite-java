package calcite.world;

// Calcite region.calx real_order/saved_block_entities/set_order (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.FeatureRegion.Pos;
import java.util.*;

/** Native ProtoChunk real-position open map and LevelChunk save-position set.
 * The live tags remain owned by FeatureRegion; this stores position order only. */
final class GeneratedBlockEntityOrder {
    private GeneratedBlockEntityOrder(){}

    /** Native OpenHashMap<BlockPos,bool> default map: 16 expected (32 slots),
     * load factor .75, mixed Java hash, linear probe, descending iteration.
     * Position zero is an ordinary object key, not a long/int null sentinel. */
    static final class RealPositions {
        private static final int MIN=32;
        private Pos[] keys=new Pos[MIN];
        private int size;
        private static int mixed(Pos key){int h=key.hashCode()*-1640531527;return h^(h>>>16);}
        private static int fill(int n){return Math.min(n-1,n/4*3);}
        private static int fit(int expected){
            long needed=((long)expected*4+2)/3;
            if(needed>1L<<30)throw new IllegalStateException("generated real entity map too large");
            return Math.max(2,1<< (32-Integer.numberOfLeadingZeros((int)needed-1)));
        }
        private int find(Pos p){
            int mask=keys.length-1,i=mixed(p)&mask;
            while(keys[i]!=null&&!keys[i].equals(p))i=(i+1)&mask;
            return i;
        }
        void put(Pos p){
            int i=find(p);
            if(keys[i]!=null)return;
            keys[i]=p;
            if(size++>=fill(keys.length))rehash(fit(size+1));
        }
        void remove(Pos p){
            int at=find(p);if(keys[at]==null)return;
            int mask=keys.length-1;
            // Back-shift the rest of the occupied probe run. A deletion
            // changes the table's subsequent iterator order, unlike a set of
            // only the surviving insertion keys.
            while(true){
                int hole=at;Pos value;
                while(true){
                    at=(at+1)&mask;value=keys[at];
                    if(value==null){keys[hole]=null;break;}
                    int home=mixed(value)&mask;
                    if(hole<=at?hole>=home||home>at:hole>=home&&home>at)break;
                }
                if(value==null)break;
                keys[hole]=value;
            }
            int n=keys.length;
            if(--size<fill(n)/4&&n>MIN&&n>16)rehash(n/2);
        }
        private void rehash(int n){
            var old=keys;keys=new Pos[n];
            for(int i=old.length-1;i>=0;i--)if(old[i]!=null)keys[find(old[i])]=old[i];
        }
        boolean contains(Pos p){return keys[find(p)]!=null;}
        int size(){return size;}
        List<Pos> order(){
            var out=new ArrayList<Pos>(size);
            for(int i=keys.length-1;i>=0;i--)if(keys[i]!=null)out.add(keys[i]);
            return List.copyOf(out);
        }
    }

    /** The native position map/set's structural tie order for hash collisions
     * is independent of object identity. Keep this comparator local to saved
     * block-entity ordering; ordinary feature positions/sets are unchanged. */
    private record Key(Pos pos) implements Comparable<Key> {
        @Override public int hashCode(){return pos.hashCode();}
        @Override public int compareTo(Key other){
            Pos p=other.pos;int c=Integer.compare(pos.x(),p.x());if(c!=0)return c;
            c=Integer.compare(pos.y(),p.y());return c!=0?c:Integer.compare(pos.z(),p.z());
        }
    }
    static final class PendingPositions {
        private final Map<Key,Boolean> keys=new HashMap<>();
        void put(Pos p){keys.put(new Key(p),true);}
        void remove(Pos p){keys.remove(new Key(p));}
        boolean contains(Pos p){return keys.containsKey(new Key(p));}
        int size(){return keys.size();}
        List<Pos> order(){return keys.keySet().stream().map(Key::pos).toList();}
    }

    /** Native part_way_block_entities: original ProtoChunk pending/real maps,
     * not the new LevelChunk maps constructed for a FULL save. */
    static List<Pos> partWay(RealPositions proto,PendingPositions pending){
        var waits=pending==null?List.<Pos>of():pending.order();
        var set=HashSet.<Key>newHashSet(Math.max(12,waits.size()));
        for(var pos:waits)set.add(new Key(pos));
        if(proto!=null)for(var pos:proto.order())set.add(new Key(pos));
        return set.stream().map(Key::pos).toList();
    }

    /** Native saved_block_entities: insert kept real keys into a new open map
     * in ProtoChunk map order, copy pending map into LevelChunk's reserved map,
     * then a HashSet of pending keys followed by the real map's keys.
     * Saved tags are deliberately not sorted by coordinates. */
    static List<Pos> save(RealPositions proto,PendingPositions pending,Set<Pos> kept){
        var real=new RealPositions();
        if(proto!=null)for(var p:proto.order())if(kept.contains(p))real.put(p);
        var waiting=HashMap.<Key,Boolean>newHashMap(pending==null?0:pending.size());
        if(pending!=null)for(var p:pending.order())waiting.put(new Key(p),true);
        var set=HashSet.<Key>newHashSet(Math.max(12,waiting.size()));
        set.addAll(waiting.keySet());for(var p:real.order())set.add(new Key(p));
        return set.stream().map(Key::pos).toList();
    }
}
