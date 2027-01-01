package calcite.world;

/** Native PairRingQueue for (packed block node, light entry) FIFO pairs.
 * It belongs to a single held engine. Neither enqueued coordinates nor
 * flags are converted to section slots, and no pair object is allocated. */
final class LightPairQueue {
    static final int EMPTY_SHAPE=1024, EMISSION=2048;
    private static final long[] EMPTY=new long[0];
    private long[] nodes=EMPTY,entries=EMPTY;
    private long head,tail;
    private int mask;
    private long poppedNode,poppedEntry;

    boolean isEmpty(){return head==tail;}
    int capacity(){return nodes.length;}
    long node(){return poppedNode;}
    long entry(){return poppedEntry;}

    static long entry(int level,int ways,int flags){return level|((long)ways<<4)|flags;}
    static int level(long entry){return (int)entry&15;}
    static int ways(long entry){return ((int)entry>>>4)&63;}
    static boolean has(long entry,int flag){return (entry&flag)!=0;}

    void push(long node,long entry){
        if(tail-head==nodes.length)grow();
        int at=(int)tail&mask;
        nodes[at]=node;
        entries[at]=entry;
        tail++;
    }

    /** The drained tuple is read immediately before any further pop. */
    void pop(){
        if(isEmpty())throw new java.util.NoSuchElementException();
        int at=(int)head&mask;
        poppedNode=nodes[at];
        poppedEntry=entries[at];
        head++;
    }

    /** Native per-drain release of exceptionally large empty queues. */
    void shrinkIfLarge(){
        if(!isEmpty())return;
        head=tail=0;
        if(nodes.length>4096){nodes=entries=EMPTY;mask=0;}
    }

    private void grow(){
        int old=nodes.length,next=old==0?512:Math.multiplyExact(old,2);
        var nextNodes=new long[next];
        var nextEntries=new long[next];
        int length=(int)(tail-head);
        if(length>0){
            int from=(int)head&mask,first=Math.min(length,old-from);
            System.arraycopy(nodes,from,nextNodes,0,first);
            System.arraycopy(entries,from,nextEntries,0,first);
            if(first<length){
                System.arraycopy(nodes,0,nextNodes,first,length-first);
                System.arraycopy(entries,0,nextEntries,first,length-first);
            }
        }
        nodes=nextNodes;entries=nextEntries;
        head=0;tail=length;mask=next-1;
    }
}
