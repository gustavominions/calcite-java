package calcite.runtime;

import java.util.*;
import java.util.function.ToLongFunction;

/**
 * Native begin_tick appends each global tick-list place to its assigned owner's
 * turn queue. Here queues are immutable integer next-links over the existing
 * captured body list. Until full native cut/worker/post ownership exists all
 * heads are coordinator-only: select the earliest global place among heads.
 * A held owner which has a later head cannot run it before an earlier one.
 */
final class ResidentOwnerTurns<T> implements Iterable<T> {
    private final List<T> source;
    private final int[] next;
    private final int[] heads;

    ResidentOwnerTurns(List<T> source,ToLongFunction<T> home){
        this.source=source;
        next=new int[source.size()];
        Arrays.fill(next,-1);
        var tails=new HashMap<Long,Integer>();
        var first=new int[Math.min(source.size(),8)];
        int count=0;
        for(int i=0;i<source.size();i++){
            Integer previous=tails.put(home.applyAsLong(source.get(i)),i);
            if(previous==null){
                if(count==first.length)first=Arrays.copyOf(first,Math.min(source.size(),Math.max(1,count*2)));
                first[count++]=i;
            }else next[previous]=i;
        }
        // First positions are already strictly increasing; they form a valid
        // min-heap. Each head advances strictly forward within its queue.
        heads=Arrays.copyOf(first,count);
    }
    int queues(){return heads.length;}
    @Override public Iterator<T> iterator(){
        if(heads.length<2)return source.iterator();
        return new Iterator<>(){
            private final int[] heap=heads.clone();
            private int count=heap.length;
            @Override public boolean hasNext(){return count!=0;}
            @Override public T next(){
                if(!hasNext())throw new NoSuchElementException();
                int place=heap[0],successor=next[place];
                // Adjacent original positions belong to this same queue:
                // no other owner can have an earlier head, so no sift.
                if(successor==place+1){heap[0]=successor;return source.get(place);}
                if(successor<0)successor=heap[--count];
                if(count!=0){
                    int slot=0,half=count>>>1;
                    while(slot<half){
                        int child=(slot<<1)+1;
                        if(child+1<count&&heap[child+1]<heap[child])child++;
                        if(successor<=heap[child])break;
                        heap[slot]=heap[child];slot=child;
                    }
                    heap[slot]=successor;
                }
                return source.get(place);
            }
        };
    }
}
