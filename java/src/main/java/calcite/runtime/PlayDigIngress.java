package calcite.runtime;

import calcite.game.PlayerDigging;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.ProtocolException;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.SavedLightingWorld;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Optional owner-side digging route for one connection; no saves or public listener are implied. */
public final class PlayDigIngress {
    private static final int OUTPUT_LIMIT=64;
    public interface Effects {
        void acknowledge(int sequence);
        void correct(BlockPos pos,int visibleState);
        /** Send the committed block and light only to the initiating player's already-sent chunks. */
        void edited(SavedLightingWorld.Edit edit);
    }

    private final Thread owner=Thread.currentThread();
    private final PlayDiggingBinding binding;
    private boolean attached;
    private Consumer<byte[]> output;
    private Predicate<ChunkPos> sent;
    private int emitted;

    public PlayDigIngress(Function<Effects,PlayerDigging> install){
        var effects=new Effects(){
            public void acknowledge(int sequence){
                if(sequence<0)throw new IllegalStateException("negative block sequence from owner");
                emit(PlayDiggingBinding.ack(sequence));
            }
            public void correct(BlockPos pos,int visibleState){
                requireOutput();
                if(sent.test(pos.chunk()))emit(PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(pos.pack(),visibleState)));
            }
            public void edited(SavedLightingWorld.Edit edit){
                requireOutput();Objects.requireNonNull(edit);
                if(sent.test(BlockPos.unpack(edit.block().packedPosition()).chunk()))
                    emit(PlayBlockActionPackets.writeResponse(edit.block()));
                for(var update:edit.light())if(sent.test(update.position())){
                    try{emit(update.encode());}catch(ProtocolException invalid){throw new UncheckedIOException(invalid);}
                }
            }
        };
        binding=new PlayDiggingBinding(Objects.requireNonNull(install).apply(effects));
    }

    void attach(){
        if(Thread.currentThread()!=owner||attached)throw new IllegalStateException("digging route already attached or wrong owner");
        attached=true;
    }
    void beginNetworkTick(Consumer<byte[]> out,Predicate<ChunkPos> known){
        enter(out,known);try{binding.beginNetworkTick();}finally{exit();}
    }
    void receive(byte[] p,Consumer<byte[]> out,Predicate<ChunkPos> known)throws ProtocolException{
        var request=PlayBlockActionPackets.readAction(p);
        if(request.action()<0||request.action()>PlayerDigging.Action.STOP_DESTROY_BLOCK.ordinal())
            throw new ProtocolException("unsupported non-digging player action on the bounded route");
        enter(out,known);try{binding.receive(request);}finally{exit();}
    }
    void tickGameMode(Consumer<byte[]> out,Predicate<ChunkPos> known){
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
