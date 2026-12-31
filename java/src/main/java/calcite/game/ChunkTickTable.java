package calcite.game;

import java.util.*;
import java.util.function.LongConsumer;

/**
 * Primitive chunk-key layout compatible with the vanilla tick table: 3/4 load, Fibonacci mixing,
 * linear probing, a separate zero key, reverse-slot iteration, and iterator-local backshifts.
 * Table iteration is observable in tie ordering and the recorded tick dump protocol.
 * This narrow, owner-thread-only map is not an iteration-safe concurrent container.
 */
final class ChunkTickTable extends AbstractMap<Long,Long> {
    private static final int INITIAL=32;
    private final int minimum;
    private int n, count;
    private long[] keys,values;
    ChunkTickTable(){this(INITIAL);}
    ChunkTickTable(int capacity){
        if(capacity<2 || (capacity & (capacity-1))!=0)throw new IllegalArgumentException("power-of-two capacity required");
        n=minimum=capacity;keys=new long[n+1];values=new long[n+1];
    }
    /** Detached copy preserves the exact table and iterator backshifts,
     * rather than reinserting keys into a different physical order. */
    ChunkTickTable(ChunkTickTable prior){
        minimum=prior.minimum;n=prior.n;count=prior.count;zero=prior.zero;
        keys=prior.keys.clone();values=prior.values.clone();
    }
    @Override public void clear(){Arrays.fill(keys,0);zero=false;count=0;}
    private boolean zero;
    private static int mix(long k){long h=k*0x9E3779B97F4A7C15L;h^=h>>>32;return (int)(h^(h>>>16));}
    private int index(long key){
        if(key==0)return zero?n:~n;
        int i=mix(key)&(n-1);
        while(keys[i]!=0 && keys[i]!=key)i=(i+1)&(n-1);
        return keys[i]==0?~i:i;
    }
    @Override public int size(){return count;}
    @Override public Long get(Object key){if(!(key instanceof Long k))return null;int i=index(k);return i<0?null:values[i];}
    @Override public Long put(Long k,Long value){
        long key=k;int i=index(key);
        if(i>=0){long old=values[i];values[i]=value;return old;}
        i=~i;if(key==0)zero=true;keys[i]=key;values[i]=value;
        if(count++>=3*n/4)resize(n*2);return null;
    }
    @Override public Long remove(Object key){
        if(!(key instanceof Long k))return null;
        int i=index(k);if(i<0)return null;
        long old=values[i];if(i==n)zero=false;else shift(i,null);
        count--;if(n>minimum && n>16 && count<3*n/16)resize(n/2);return old;
    }
    private void shift(int hole,List<Long> wrapped){shift(hole,wrapped,null);}
    private void shift(int hole,List<Long> wrapped,NavigableMap<Integer,Long> ahead){
        int mask=n-1, from=hole;
        for(;;){
            int last=hole;hole=(hole+1)&mask;
            long key;
            for(;;){
                key=keys[hole];
                if(key==0){keys[last]=0;return;}
                int home=mix(key)&mask;
                if(last<=hole?(last>=home||home>hole):(last>=home && home>hole))break;
                hole=(hole+1)&mask;
            }
            if(ahead!=null){
                if(hole<from && ahead.remove(hole)!=null){
                    if(last>hole)wrapped.add(key);else ahead.put(last,key);
                }
            }else if(wrapped!=null && hole<last)wrapped.add(key);
            keys[last]=key;values[last]=values[hole];
        }
    }
    // Remove known keys in iterator order, visiting only their slots and backshifts (#1332).
    void takeKeys(Collection<Long> chosen, LongConsumer taken){
        if(chosen.isEmpty())return;
        var ahead=new TreeMap<Integer,Long>();
        for(long k:chosen){
            int i=index(k);
            if(i>=0)ahead.put(i,k);
        }
        var wrapped=new ArrayList<Long>();
        while(!ahead.isEmpty()){
            var entry=ahead.pollLastEntry();
            int i=entry.getKey();
            if(i==n)zero=false;else shift(i,wrapped,ahead);
            count--;
            taken.accept(entry.getValue());
        }
        // Keys shifted across the iterator cursor use normal removal (which can shrink).
        for(long k:wrapped){remove(k);taken.accept(k);}
    }
    private void resize(int larger){
        long[] k2=new long[larger+1],v2=new long[larger+1];int mask=larger-1;
        for(int i=n;i-->0;){
            long k=keys[i];if(k==0)continue;
            int j=mix(k)&mask;while(k2[j]!=0)j=(j+1)&mask;
            k2[j]=k;v2[j]=values[i];
        }
        v2[larger]=values[n];keys=k2;values=v2;n=larger;
    }
    private final class TableIterator implements Iterator<Map.Entry<Long,Long>>{
        int position=n,last=-1,left=count;
        long lastKey;
        boolean first=zero;
        final List<Long> wrapped=new ArrayList<>();
        @Override public boolean hasNext(){return left!=0;}
        @Override public Map.Entry<Long,Long> next(){
            if(left==0)throw new NoSuchElementException();
            left--;int idx;
            if(first){first=false;last=idx=n;}
            else{
                for(;;){
                    if(--position<0){last=Integer.MIN_VALUE;idx=index(wrapped.get(-position-1));break;}
                    if(keys[position]!=0){last=idx=position;break;}
                }
            }
            lastKey=keys[idx];final long key=lastKey;
            return new AbstractMap.SimpleEntry<>(key,values[idx]){
                @Override public Long setValue(Long value){ChunkTickTable.this.put(key,value);return super.setValue(value);}
            };
        }
        @Override public void remove(){
            if(last==-1)throw new IllegalStateException();
            if(last==n){zero=false;count--;}
            else if(position>=0){shift(last,wrapped);count--;}
            else ChunkTickTable.this.remove(Long.valueOf(lastKey));
            last=-1;
        }
    }
    @Override public Set<Map.Entry<Long,Long>> entrySet(){
        return new AbstractSet<>(){
            public int size(){return count;}
            public Iterator<Map.Entry<Long,Long>> iterator(){return new TableIterator();}
        };
    }
}
