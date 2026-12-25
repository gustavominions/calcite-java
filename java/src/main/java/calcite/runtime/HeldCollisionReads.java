package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.WorldChunk;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Native ChunkReads READ_FULL, load=false lookup slots, confined to one
 * synchronous, callback-free stock collider traversal. No body promotion,
 * tickets, waits or pending queue. The encompassing owner may edit, advance
 * and retire columns only outside this private read scope.
 */
final class HeldCollisionReads implements AutoCloseable {
    private static final int SLOTS=4;
    private final TicketedStockLevel level;
    private final Thread owner=Thread.currentThread();
    private final long[] keys=new long[SLOTS];
    private final WorldChunk[] columns=new WorldChunk[SLOTS];
    private int size;
    private boolean closed;
    HeldCollisionReads(TicketedStockLevel level){this.level=Objects.requireNonNull(level);}

    OptionalInt state(BlockPos at){
        check();Objects.requireNonNull(at);
        long key=((at.x()>>4)&0xffffffffL)|((long)(at.z()>>4)<<32);
        WorldChunk column=null;
        boolean found=false;
        for(int i=0;i<size;i++)if(keys[i]==key){
            // Native hit does not move the slot. A remembered null also hits
            // for load=false, avoiding another holder lookup.
            column=columns[i];found=true;break;
        }
        if(!found){
            try{column=level.editable(ChunkPos.unpack(key)).map(c->c.world()).orElse(null);}
            catch(IOException invalid){throw new IllegalStateException("could not decode held stock chunk",invalid);}
            int shifted=Math.min(size,SLOTS-1);
            System.arraycopy(keys,0,keys,1,shifted);
            System.arraycopy(columns,0,columns,1,shifted);
            keys[0]=key;columns[0]=column;
            size=Math.min(size+1,SLOTS);
        }
        if(column==null||at.y()<column.minY()||at.y()>=column.maxYExclusive())return OptionalInt.empty();
        return OptionalInt.of(column.block(at.x()&15,at.y(),at.z()&15));
    }

    /** Native newest-first lookup receipt, no WorldChunk escapes. */
    record Slot(ChunkPos position,boolean held){}
    List<Slot> slots(){
        check();var out=new ArrayList<Slot>(size);
        for(int i=0;i<size;i++)out.add(new Slot(ChunkPos.unpack(keys[i]),columns[i]!=null));
        return List.copyOf(out);
    }
    private void check(){
        if(closed||Thread.currentThread()!=owner)throw new IllegalStateException("held collision read scope");
    }
    @Override public void close(){
        check();Arrays.fill(columns,null);size=0;closed=true;
    }
}
