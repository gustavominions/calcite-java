package calcite.runtime;

import calcite.game.CombatRules;
import calcite.game.PlayerHurt;
import calcite.game.PlayerStatus;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.ProtocolException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Ordinary survival vitals owned by a ticketed player. Death is held until a drop and respawn owner is available. */
public final class StockPlayVitals {
    private static final Set<String> FIELDS=Set.of("Health","AbsorptionAmount","HurtTime","foodExhaustionLevel");
    private final Thread owner=Thread.currentThread();
    private final PlayerStatus status;
    private final PlayerHurt hurt;

    public StockPlayVitals(CompoundTag saved)throws ProtocolException {
        status=PlayerStatus.read(saved,20);
        if(!Float.isFinite(status.health())||status.health()<=0||status.health()>20||
                !Float.isFinite(status.absorption())||status.absorption()<0)
            throw new ProtocolException("unsupported saved survival health");
        hurt=PlayerHurt.read(saved,status);
    }
    public void tick(){check();hurt.tick();}
    public float health(){check();return status.health();}
    /** Apply a plain survival hit only when this owner can retain the result safely. */
    public PlayerHurt.Result hit(float damage, StockPlayInventoryOwner inventory){
        check();
        if(!Float.isFinite(damage)||damage<=0||!inventory.plainArmor()
                ||inventory.armorDamage(damage,false)>=status.health()+status.absorption())
            return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return hurt.apply(damage,false,Float.MAX_VALUE,0.1F,amount->inventory.armorDamage(amount,true));
    }
    public byte[] healthPacket(){check();return PlayRespawnPackets.writeHealth(new PlayRespawnPackets.Health(
            status.health(),status.food(),status.saturation()));}
    /** Detach only the fields owned here. Other player state stays with the save owner. */
    public CompoundTag snapshot(){check();return hurt.write(status.write(new CompoundTag(Map.of())));}
    public static CompoundTag merge(CompoundTag prior,CompoundTag snapshot){
        var fields=new LinkedHashMap<>(prior.children());
        for(String key:FIELDS)if(snapshot.children().containsKey(key))fields.put(key,snapshot.children().get(key));
        return new CompoundTag(fields);
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("vitals belong to the player owner");}
}
