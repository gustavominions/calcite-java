package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;

/** Current-version player inventory and equipment persistence. */
public final class StockPlayerSlots {
    private static final ScalarItemStacks REGISTRY = ScalarItemStacks.builtin();
    private StockPlayerSlots() {}
    private static final PlayerSlotPersistence.Codec<Stack> CODEC=new PlayerSlotPersistence.Codec<>(){
        @Override public Stack read(CompoundTag saved,String unsupported)throws ProtocolException {
            var decoded=StockItemData.fromOwnedStockPlay(saved);
            if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null)
                throw new ProtocolException(unsupported);
            ordinary(decoded.stack());return decoded.stack();
        }
        @Override public CompoundTag write(Stack stack)throws ProtocolException {
            ordinary(stack);return StockItemData.toSavedPlay(stack);
        }
    };

    public static PlayerInventory<Stack> restore(CompoundTag player)throws ProtocolException {
        return PlayerSlotPersistence.restore(player,CODEC);
    }

    public static CompoundTag write(CompoundTag prior,PlayerInventory<Stack> inventory,int selected)throws ProtocolException {
        return PlayerSlotPersistence.write(prior,inventory,selected,CODEC);
    }

    public static void ordinary(Stack stack) throws ProtocolException {
        // The stock codec validates nested containers and supported display profiles as well.
        if (StockItemData.toSavedPlay(stack) == null) throw new ProtocolException("empty saved ordinary stock");
        var maximum = REGISTRY.effective(stack, Component.MAX_STACK_SIZE);
        int allowed = maximum instanceof NumberValue n ? n.value() : 1;
        if (stack.count() > allowed || allowed > 1 && REGISTRY.effective(stack, Component.MAX_DAMAGE) != null) {
            throw new ProtocolException("saved ordinary stock stack outside authoritative item bounds");
        }
    }
}
