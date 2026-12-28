package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import static calcite.wire.NbtCodec.*;

/** Native event16 offer, on an explicitly admitted stock virtual-menu owner only. The
 * withdrawn stack and a handler's canonical stock replacement are separate receipts. */
final class CalciteV1ItemDrop {
    static final int EVENT=16;
    record Decision(Stack stack,boolean cancelled) {Decision{Objects.requireNonNull(stack);}}
    static final class State implements CalciteV1Core.EventState {
        private final long player;private final boolean writable;private Stack stack;private boolean cancelled;
        State(long player,Decision prior,boolean writable){this.player=player;this.stack=prior.stack();this.cancelled=prior.cancelled();this.writable=writable;}
        @Override public int eventId(){return EVENT;}
        @Override public boolean canCancel(){return writable;}
        @Override public boolean hasMutableField(){return writable;}
        @Override public int cancel(boolean requested){if(!writable)return -10;cancelled=requested;return 0;}
        @Override public int cancelled(){return cancelled?1:0;}
        Decision result(){return new Decision(stack,cancelled);}
        @Override public byte[] input(){
            try{var fields=new HashMap<String,Tag>();fields.put("item",StockItemData.toSavedPlay(stack));fields.put("player",new LongTag(player));return writeNetwork(new CompoundTag(fields));}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        @Override public int set(String name,byte[] memory,long ptr,long length){
            if(name.equals("player"))return -10;if(!name.equals("item"))return -9;if(!writable)return -10;
            if(ptr<0||length<=0||length>65536||ptr>memory.length||length>memory.length-ptr)return -1;
            try{
                var parsed=readNetwork(Arrays.copyOfRange(memory,(int)ptr,(int)(ptr+length)));
                if(!(parsed instanceof CompoundTag tag))return -1;
                var read=StockItemData.fromSavedPlay(tag);var changed=read.stack();
                if(read.partial()||changed==null||StockItemData.encodingError(changed)!=null
                        ||calcite.wire.ScalarItemStacks.builtin().scalarLimitError(changed)!=null)return -1;
                if(!StockItemData.toSavedPlay(changed).equals(tag))return CalciteV1.UNSUPPORTED;
                stack=changed;return 0;
            }catch(IOException|IllegalArgumentException invalid){return -14;}
        }
    }
}
