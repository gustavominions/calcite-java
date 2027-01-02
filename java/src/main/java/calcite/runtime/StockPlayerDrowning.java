package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerHurt;
import calcite.wire.PlayCombatPackets;
import calcite.wire.PlayJoinBootstrap;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;

/** Native ordinary base air boundary, committed only by a successful
 * current held water body. No bonus RNG, external damage callback,
 * custom registry or lethal continuation is invented here. */
final class StockPlayerDrowning {
    private final StockPlayerTravel.Source source;
    private final int entity;
    private final AuthoritativeMovement.Snapshot before;
    private final StockPlayVitals vitals;
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals.DrownOffer offer;
    private final Consumer<byte[]> tracked;
    private final List<byte[]> packets;
    private PlayerHurt.Result hit;
    private boolean applied;
    private StockPlayerDrowning(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot before,StockPlayVitals vitals,
            StockPlayInventoryOwner inventory,StockPlayVitals.DrownOffer offer,Consumer<byte[]> tracked,List<byte[]> packets){
        this.source=source;this.entity=entity;this.before=before;this.vitals=vitals;this.inventory=inventory;this.offer=offer;this.tracked=tracked;this.packets=packets;
    }
    static StockPlayerDrowning prepare(StockPlayerTravel.Source source,int entity,AuthoritativeMovement.Snapshot before,
            StockPlayVitals vitals,StockPlayInventoryOwner inventory,LivePlayerEnvironment.Rules rules,Consumer<byte[]> tracked,List<byte[]> packets,StockPlayerRespiration.Cut respirationGear){
        if(source.drowningType()<0||source.items().listensForPlayerDamage()||respirationGear==null&&!StockPlayerTravel.empty(inventory))return null;
        var offer=vitals.stockDrownOffer(rules.drowning());if(offer==null)return null;
        return new StockPlayerDrowning(source,entity,before,vitals,inventory,offer,tracked,packets);
    }
    boolean ready(){return (!offer.postsDamage()||source.items().stockPlayerStepEmpty(before.position()))&&(!offer.full()||source.step()!=null);}
    boolean postsDamage(){return offer.postsDamage();}
    private void visible(byte[] packet){tracked.accept(packet);packets.add(packet);}
    void apply()throws IOException{
        if(applied||vitals.status().air()!=-19||!source.motion().snapshot().equals(before))throw new IllegalStateException("stale drowning base cut");
        // Air's dirty reset and event 67 precede hurt_player, even when
        // the gamerule or current cooldown prevents damage.
        vitals.status().setAir(0);applied=true;
        visible(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(entity,(byte)67)));
        hit=vitals.commitStockDrowning(offer,inventory);
        if(hit.full()){
            // Stock drown bypasses armor, has no impact/knockback, and
            // consumes no private player random. Unlike an attacker hit
            // it has neither a HurtAnimation nor an extra velocity post.
            visible(new PlayCombatPackets.Damage(entity,source.drowningType(),OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode());
            source.step().accept(new StockPlayerTravel.Step(before.position(),entity,"minecraft:entity.player.hurt_drown",1F,1F));
        }
        vitals.finishStockBaseDrowning(hit);
    }
    boolean healthDirty(){return applied&&(hit.healthDamage()>0||vitals.health()!=offer.health());}
    boolean absorptionDirty(){return applied&&vitals.status().absorption()!=offer.absorption();}
}
