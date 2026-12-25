package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.plugin.TypedItemEntityRegistry;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.ProtocolException;
import calcite.world.DeclaredItemSave;

/** Detached player save owner for explicitly selected typed item definitions.
 * The same strict ordinary slot/equipment layout as live stock is used without
 * converting custom names to stock items or offering a network admission. */
public final class DeclaredPlayerSlots {
    private final DeclaredItemSave items;
    private final PlayerSlotPersistence.Codec<DeclaredItemSave.NamedStack> codec=new PlayerSlotPersistence.Codec<>(){
        @Override public DeclaredItemSave.NamedStack read(CompoundTag saved,String unsupported)throws ProtocolException{
            return items.read(saved);
        }
        @Override public CompoundTag write(DeclaredItemSave.NamedStack stack)throws ProtocolException{
            return items.write(stack);
        }
    };
    public DeclaredPlayerSlots(TypedItemEntityRegistry registry){items=new DeclaredItemSave(registry);}
    public PlayerInventory<DeclaredItemSave.NamedStack> restore(CompoundTag player)throws ProtocolException {
        return PlayerSlotPersistence.restore(player,codec);
    }
    public CompoundTag write(CompoundTag prior,PlayerInventory<DeclaredItemSave.NamedStack> inventory,int selected)throws ProtocolException {
        return PlayerSlotPersistence.write(prior,inventory,selected,codec);
    }
}
