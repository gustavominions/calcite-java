package calcite.runtime;

import calcite.game.PlayerDigging;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayBlockUseBinding;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerInventory;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.SavedLightingWorld;
import calcite.world.SavedWorldStart.EditableCohort;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Optional owner-side digging and adjacent placement route for one connection, sharing prediction ACKs. */
public final class PlayDigIngress {
    private static final int OUTPUT_LIMIT=64;
    public interface Effects {
        void acknowledge(int sequence);
        void correct(BlockPos pos,int visibleState);
        default void correctStock(PlayContainerPackets.ContentUpdate<Stack> content){
            throw new IllegalStateException("stock correction outside prepared owner");
        }
        /** Send the committed block and light only to the initiating player's already-sent chunks. */
        void edited(SavedLightingWorld.Edit edit);
    }

    private final Thread owner=Thread.currentThread();
    private final PlayDiggingBinding binding;
    private final PlayBlockUseBinding<?,?> use;
    private final EditableCohort editable;
    private int pendingSequence=-1;
    private boolean attached;
    private Consumer<byte[]> output;
    private Predicate<ChunkPos> sent;
    private int emitted;

    public PlayDigIngress(Function<Effects,PlayerDigging> install){
        this(install,null);
    }

    /** Either binding may be absent, but a single route owns their common prediction accumulator. */
    public <S,P> PlayDigIngress(Function<Effects,PlayerDigging> install,
                              Function<Effects,PlayerBlockUse<S,P>> place){
        this(install,place,null);
    }

    /** An ordinary placement-only route carrying this exact checked editable owner. */
    public static <S,P> PlayDigIngress savedPlacement(EditableCohort editable,Function<Effects,PlayerBlockUse<S,P>> place){
        return new PlayDigIngress(null,Objects.requireNonNull(place),Objects.requireNonNull(editable));
    }

    private <S,P> PlayDigIngress(Function<Effects,PlayerDigging> install,
                                 Function<Effects,PlayerBlockUse<S,P>> place,EditableCohort editable){
        this.editable=editable;
        if(install==null&&place==null)throw new IllegalArgumentException("no block ingress binding");
        var effects=new Effects(){
            public void acknowledge(int sequence){
                requireOutput();
                if(sequence<0)throw new IllegalStateException("negative block sequence from owner");
                pendingSequence=Math.max(pendingSequence,sequence);
            }
            public void correct(BlockPos pos,int visibleState){
                requireOutput();
                if(sent.test(pos.chunk()))emit(PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(pos.pack(),visibleState)));
            }
            public void correctStock(PlayContainerPackets.ContentUpdate<Stack> content){
                requireOutput();
                if(editable==null||content.container()!=0||content.slots().size()!=PlayerInventory.MENU_SLOTS||content.cursor()!=null)
                    throw new IllegalStateException("stock correction outside prepared owner");
                try{emit(PlayContainerPackets.writeContent(content,ScalarItemStacks.builtin().stockLiteralCodec()));}
                catch(ProtocolException invalid){throw new UncheckedIOException(invalid);}
            }
            public void edited(SavedLightingWorld.Edit edit){
                requireOutput();Objects.requireNonNull(edit);
                if(editable!=null)editable.publish(edit);
                if(sent.test(BlockPos.unpack(edit.block().packedPosition()).chunk()))
                    emit(PlayBlockActionPackets.writeResponse(edit.block()));
                for(var update:edit.light())if(sent.test(update.position())){
                    try{emit(update.encode());}catch(ProtocolException invalid){throw new UncheckedIOException(invalid);}
                }
            }
        };
        binding=install==null?null:new PlayDiggingBinding(install.apply(effects));
        use=place==null?null:new PlayBlockUseBinding<>(place.apply(effects));
    }

    boolean boundSavedEdit(PlaySavedRealmTransfer.Anchor anchor){
        if(editable==null)return false;
        if(binding!=null||!editable.matches(anchor))throw new IllegalArgumentException("saved edit does not own this admitted realm");
        return true;
    }
    void bindSavedProjection(SavedChunkViewSource source){source.projectWith(editable::project);}

    boolean supports(int id){
        return binding!=null&&PlayDiggingBinding.supports(id)||use!=null&&id==PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID;
    }

    void attach(){
        if(Thread.currentThread()!=owner||attached)throw new IllegalStateException("digging route already attached or wrong owner");
        attached=true;
    }
    void beginNetworkTick(Consumer<byte[]> out,Predicate<ChunkPos> known){
        enter(out,known);
        try {
            if(binding!=null)binding.beginNetworkTick();
            if(pendingSequence>=0){
                emit(PlayDiggingBinding.ack(pendingSequence));
                pendingSequence=-1;
            }
        } finally{exit();}
    }
    /** Share the connection's prediction accumulator with use-item input. */
    void acknowledgeUse(int sequence) {
        if (Thread.currentThread()!=owner || !attached || sequence<0) throw new IllegalStateException("invalid use acknowledgement");
        pendingSequence=Math.max(pendingSequence,sequence);
    }
    void receive(int id,byte[] p,Consumer<byte[]> out,Predicate<ChunkPos> known)throws ProtocolException{
        enter(out,known);
        try {
            if(use!=null&&id==PlayBlockUsePackets.USE_ITEM_ON_PACKET_ID){use.receive(p);return;}
            if(binding==null||!PlayDiggingBinding.supports(id))throw new ProtocolException("unsupported block action on the bounded route");
            var request=PlayBlockActionPackets.readAction(p);
            if(request.action()<0||request.action()>PlayerDigging.Action.STOP_DESTROY_BLOCK.ordinal())
                throw new ProtocolException("unsupported non-digging player action on the bounded route");
            binding.receive(request);
        }finally{exit();}
    }
    void tickGameMode(Consumer<byte[]> out,Predicate<ChunkPos> known){
        if(binding==null)return;
        enter(out,known);try{binding.tickGameMode();}finally{exit();}
    }

    private void enter(Consumer<byte[]> out,Predicate<ChunkPos> known){
        if(Thread.currentThread()!=owner||!attached||output!=null)throw new IllegalStateException("digging owner scope");
        sent=Objects.requireNonNull(known);
        output=Objects.requireNonNull(out);
        emitted=0;
    }
    private void exit(){output=null;sent=null;}
    private void requireOutput(){
        if(Thread.currentThread()!=owner||output==null)throw new IllegalStateException("digging owner output scope");
    }
    private void emit(byte[] p){
        requireOutput();
        if(++emitted>OUTPUT_LIMIT)throw new IllegalStateException("digging output limit exceeded");
        output.accept(p);
    }
}
