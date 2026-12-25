package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.plugin.TypedItemEntityRegistry;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.world.DeclaredItemSave;
import java.io.IOException;
import java.util.*;

/** Inventory persistence held by one PlayerSaveFiles instance. The default is
 * stock; the explicit typed variant retains one immutable registry. Callers on
 * the serialized storage lane still own UUID reservation and publication.
 * Capturing/preparing does not admit a player, create a file or grant a lease. */
public final class PlayerInventoryStorage<T> {
    private interface Layout<T> {
        PlayerInventory<T> restore(CompoundTag saved)throws ProtocolException;
        CompoundTag write(CompoundTag prior,PlayerInventory<T> inventory,int selected)throws ProtocolException;
    }

    private final PlayerSaveFiles files;
    private final Layout<T> layout;
    private final ScalarItemStacks stockCodec;
    private PlayerInventoryStorage(PlayerSaveFiles files,Layout<T> layout,ScalarItemStacks stockCodec){
        this.files=Objects.requireNonNull(files);this.layout=Objects.requireNonNull(layout);this.stockCodec=stockCodec;
    }

    static PlayerInventoryStorage<ScalarItemStacks.Stack> stock(PlayerSaveFiles files){
        return new PlayerInventoryStorage<>(files,new Layout<>(){
            @Override public PlayerInventory<ScalarItemStacks.Stack> restore(CompoundTag saved)throws ProtocolException{
                return StockPlayerSlots.restore(saved);
            }
            @Override public CompoundTag write(CompoundTag prior,PlayerInventory<ScalarItemStacks.Stack> inventory,int selected)
                    throws ProtocolException {
                return StockPlayerSlots.write(prior,inventory,selected);
            }
        },ScalarItemStacks.builtin());
    }
    static PlayerInventoryStorage<DeclaredItemSave.NamedStack> declared(PlayerSaveFiles files,TypedItemEntityRegistry registry){
        var slots=new DeclaredPlayerSlots(Objects.requireNonNull(registry));
        return new PlayerInventoryStorage<>(files,new Layout<>(){
            @Override public PlayerInventory<DeclaredItemSave.NamedStack> restore(CompoundTag saved)throws ProtocolException{
                return slots.restore(saved);
            }
            @Override public CompoundTag write(CompoundTag prior,PlayerInventory<DeclaredItemSave.NamedStack> inventory,int selected)
                    throws ProtocolException {
                return slots.write(prior,inventory,selected);
            }
        },null);
    }

    /** The actual current source and its inventory, tied to the storage holder
     * that interpreted its names. The inventory is editable only by its caller. */
    public static final class Captured<T> {
        private final PlayerInventoryStorage<T> owner;
        private final PlayerSaveFiles.CheckpointSource source;
        private final CompoundTag prior;
        private final PlayerInventory<T> inventory;
        private Captured(PlayerInventoryStorage<T> owner,PlayerSaveFiles.CheckpointSource source,
                CompoundTag prior,PlayerInventory<T> inventory) {
            this.owner=owner;this.source=source;this.prior=prior;this.inventory=inventory;
        }
        public PlayerInventory<T> inventory(){return inventory;}
    }

    /** Current primary only, using its exact checkpoint fingerprint. Absence
     * is not a fabricated player; recovered-only or unsupported files refuse. */
    public Optional<Captured<T>> captureExisting(UUID player)throws IOException {
        var capture=files.captureCheckpoint(player);
        if(capture.current().isEmpty())return Optional.empty();
        var prior=capture.current().orElseThrow();
        return Optional.of(new Captured<>(this,capture.source(),prior,restore(prior)));
    }

    /** Decode an admitted owner's already supplied saved data. No file read or
     * player admission is performed here. */
    public PlayerInventory<T> restore(CompoundTag saved)throws ProtocolException {
        return layout.restore(saved);
    }

    /** The same immutable stock codec used by the ordinary live inventory.
     * The typed named-only holder has no stock wire/creative representation. */
    public ScalarItemStacks stockCodec(){
        if(stockCodec==null)throw new IllegalStateException("declared named persistence has no stock wire codec");
        return stockCodec;
    }

    /** Pure ordinary snapshot replacement shared with the live stock world owner. */
    public CompoundTag write(CompoundTag prior,PlayerInventory<T> inventory,int selected)throws ProtocolException {
        return layout.write(prior,inventory,selected);
    }

    /** Prepare replacement bytes against the captured source. Publication still
     * goes through PlayerSaveFiles.publishCheckpoint on its caller's owned lane. */
    public PlayerSaveFiles.PreparedCheckpoint prepare(Captured<T> capture,int selected)throws IOException {
        if(capture.owner!=this)throw new ProtocolException("inventory belongs to another storage holder");
        return PlayerSaveFiles.prepareCheckpoint(capture.source,write(capture.prior,capture.inventory,selected));
    }
}
