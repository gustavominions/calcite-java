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
    private final NativeResidentChunkReads.Plan trace;
    HeldCollisionReads(TicketedStockLevel level){this(level,null);}
    HeldCollisionReads(TicketedStockLevel level,NativeResidentChunkReads.Plan trace){
        this.level=Objects.requireNonNull(level);this.trace=trace;
    }

    OptionalInt state(BlockPos at){
        check();Objects.requireNonNull(at);
        if(trace!=null)trace.peek(at);
        var column=column(at.x()>>4,at.z()>>4);
        if(column==null||at.y()<column.minY()||at.y()>=column.maxYExclusive())return OptionalInt.empty();
        return OptionalInt.of(column.block(at.x()&15,at.y(),at.z()&15));
    }

    /** A complete plane must agree at every held chunk in the sweep.
     * The owner is the same four-slot load=false scope as scalar state().
     * Missing and mixed both decline to the ordinary voxel traversal. */
    int uniformPlane(int x0,int z0,int x1,int z1,int y){
        check();int state=-1;
        for(int z=z0>>4;z<=z1>>4;z++)for(int x=x0>>4;x<=x1>>4;x++){
            var column=column(x,z);
            if(column==null)return -1;
            int found=column.stockUniformRow(y);
            if(found<0||state>=0&&state!=found)return -1;
            state=found;
        }
        return state;
    }

    private WorldChunk column(int chunkX,int chunkZ){
        long key=(chunkX&0xffffffffL)|((long)chunkZ<<32);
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
        return column;
    }

    /** Native newest-first lookup receipt, no WorldChunk escapes. */
    record Slot(ChunkPos position,boolean held){}
    List<Slot> slots(){
        check();var out=new ArrayList<Slot>(size);
        for(int i=0;i<size;i++)out.add(new Slot(ChunkPos.unpack(keys[i]),columns[i]!=null));
        return List.copyOf(out);
    }
    /** Native ask_across for a complete already-proved FULL swept box. Every
     * row's cursor omits its triple-edge corners. Repeated hits never move
     * a slot; only a genuine miss reads the existing held column. If a null
     * was remembered, leave the whole cut unchanged for scalar collision. */
    boolean rememberAirSweep(int x0,int y0,int z0,int x1,int y1,int z1){
        return rememberWholeSweep(x0,y0,z0,x1,y1,z1);
    }
    boolean rememberWholeSweep(int x0,int y0,int z0,int x1,int y1,int z1){
        check();
        int cx0=x0>>4,cx1=x1>>4,cz0=z0>>4,cz1=z1>>4;
        if(cx0==cx1&&cz0==cz1){
            boolean held=column(cx0,cz0)!=null;
            if(held&&trace!=null)trace.air(x0,y0,z0,x1,y1,z1);
            return held;
        }
        boolean allHeld=true;
        for(int cz=cz0;cz<=cz1;cz++)for(int cx=cx0;cx<=cx1;cx++){
            int held=slotAt(cx,cz);
            if(held>=0&&columns[held]==null)return false;
            allHeld&=held>=0;
        }
        if(allHeld){if(trace!=null)trace.air(x0,y0,z0,x1,y1,z1);return true;}
        for(int cz=cz0;cz<=cz1;cz++){
            boolean found=false;
            for(int z=Math.max(cz<<4,z0);z<=Math.min((cz<<4)+15,z1);z++){
                for(int y=y0;y<=y1&&!found;y++){
                    boolean onEdges=(z==z0||z==z1)&&(y==y0||y==y1);
                    int inset=onEdges?1:0;
                    boolean missed=false;
                    for(int cx=(x0+inset)>>4;cx<=(x1-inset)>>4;cx++)if(slotAt(cx,cz)<0){
                        missed=true;
                        // The caller's completed swept proof established every
                        // admitted owner. No asynchronous demand is possible here.
                        if(column(cx,cz)==null)throw new IllegalStateException("held sweep lost its column");
                    }
                    found=!onEdges&&!missed;
                }
            }
        }
        if(trace!=null)trace.air(x0,y0,z0,x1,y1,z1);
        return true;
    }
    private int slotAt(int cx,int cz){
        long key=(cx&0xffffffffL)|((long)cz<<32);
        for(int i=0;i<size;i++)if(keys[i]==key)return i;
        return -1;
    }
    private void check(){
        if(closed||Thread.currentThread()!=owner)throw new IllegalStateException("held collision read scope");
    }
    @Override public void close(){
        check();Arrays.fill(columns,null);size=0;closed=true;
    }
}
