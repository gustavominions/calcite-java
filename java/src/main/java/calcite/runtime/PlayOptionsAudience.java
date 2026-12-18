package calcite.runtime;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Opt-in tab-list routing for bounded Play leases on one coordinator. There is intentionally
 * no entity metadata broadcast without a separately proven entity pairing.
 */
public final class PlayOptionsAudience {
    private final LinkedHashMap<UUID,Member> active=new LinkedHashMap<>();
    private final AtomicReference<Thread> owner=new AtomicReference<>();

    private void checkOwner(){
        Thread here=Thread.currentThread();
        if(owner.get()!=here&&!owner.compareAndSet(null,here))
            throw new IllegalStateException("Play options audience is coordinator-owned");
    }

    Member join(UUID id,BooleanSupplier canReceive,Consumer<byte[]> offer){
        checkOwner();
        Objects.requireNonNull(id);Objects.requireNonNull(canReceive);Objects.requireNonNull(offer);
        if(active.containsKey(id))throw new IllegalStateException("profile already has a Play options lease");
        var member=new Member(id,canReceive,offer);
        active.put(id,member);
        return member;
    }

    final class Member implements AutoCloseable {
        private final UUID id;
        private final BooleanSupplier canReceive;
        private final Consumer<byte[]> offer;

        private Member(UUID id,BooleanSupplier canReceive,Consumer<byte[]> offer){
            this.id=id;this.canReceive=canReceive;this.offer=offer;
        }

        void hat(byte[] packet){
            checkOwner();
            if(active.get(id)!=this)return;
            for(var peer:active.values())if(peer!=this&&peer.canReceive.getAsBoolean())peer.offer.accept(packet);
        }

        @Override public void close(){
            checkOwner();
            active.remove(id,this);
        }
    }
}
