package calcite.runtime;

import calcite.game.MobEffects.Kind;
import calcite.game.PlayHeldInputBinding;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput.Amplifiers;
import calcite.game.PlayerHeldInput.Animation;
import calcite.game.PlayerHeldInput.SwingState;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.function.Consumer;

/** Shared swing gate for ordinary punch and stock entity interactions. */
final class LivePlayerPunch {
    private final int entity;
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final LivePlayerCombat combat;
    private final Consumer<byte[]> peers;
    private SwingState swing=SwingState.IDLE;

    LivePlayerPunch(int entity,StockPlayInventoryOwner inventory,StockPlayVitals vitals,
                    LivePlayerCombat combat,Consumer<byte[]> peers){
        this.entity=entity;this.inventory=inventory;this.vitals=vitals;this.combat=combat;this.peers=peers;
    }

    void receive(byte[] packet,boolean alive)throws ProtocolException {
        if(!(PlayHeldInputPackets.read(packet) instanceof PlayHeldInputPackets.Punch))
            throw new ProtocolException("expected punch");
        combat.reset();
        var animation=animation(inventory.held());
        if(start(animation)&&alive&&vitals.health()>0)
            peers.accept(PlayHeldInputBinding.swing(entity,Hand.MAIN,animation));
    }

    void feed(Hand hand,boolean selfAlso,boolean alive,Consumer<byte[]> self) {
        var animation=Animation.DEFAULT;
        if(!start(animation))return;
        combat.reset();
        if(alive&&vitals.health()>0){
            byte[] packet=PlayHeldInputBinding.swing(entity,hand,animation);
            if(selfAlso)self.accept(packet);
            peers.accept(packet);
        }
    }

    private boolean start(Animation animation) {
        if(!swing.allowsStart())return false;
        var effects=vitals.effects().chain();
        swing=swing.start(animation.duration(),new Amplifiers(effects.amplifier(Kind.HASTE),
                effects.amplifier(Kind.CONDUIT_POWER),effects.amplifier(Kind.MINING_FATIGUE)));
        return true;
    }

    void tick(){swing=swing.tick();}

    void reset(){swing=SwingState.IDLE;}

    private static Animation animation(Stack held){
        if(held==null)return Animation.DEFAULT;
        int duration=switch(ScalarItemStacks.builtin().item(held.item()).key()){
            case "minecraft:wooden_spear" -> 13;
            case "minecraft:stone_spear" -> 15;
            case "minecraft:copper_spear" -> 17;
            case "minecraft:iron_spear", "minecraft:golden_spear" -> 19;
            case "minecraft:diamond_spear" -> 21;
            case "minecraft:netherite_spear" -> 23;
            default -> 0;
        };
        return duration==0?Animation.DEFAULT:new Animation(calcite.game.PlayerHeldInput.Kind.STAB,duration);
    }
}
