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
    private static final Set<String> FIELDS=Set.of("Health","AbsorptionAmount","HurtTime","Air","Fire","TicksFrozen","fall_distance","foodExhaustionLevel",
            "foodLevel","foodSaturationLevel","foodTickTimer","XpP","XpLevel","XpTotal","XpSeed","Score","LastDeathLocation");
    private final Thread owner=Thread.currentThread();
    private PlayerStatus status;
    private PlayerHurt hurt;
    private int ticks;
    private CompoundTag lastDeath;
    private final LiveConsumableEffects effects;
    private final LivePlayerEnvironment environment;
    private final LivePlayerEnvironment.Rules environmentRules;
    private int effectEntity;
    private java.util.function.Consumer<byte[]> effectOutput;
    private java.util.function.Supplier<Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack>> effectEquipment=Map::of;
    void died(String dimension,calcite.game.Vec3 p,boolean keepExperience){
        check();lastDeath=new CompoundTag(Map.of("dimension",new StringTag(dimension),"pos",new IntArrayTag(new int[]{
                (int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z())})));
        // A disconnect before respawn must not save XP that has already been dropped.
        if(!keepExperience)status.setExperience(0,0,0,status.xpSeed());
    }

    public StockPlayVitals(CompoundTag saved)throws ProtocolException {
        this(saved,new LivePlayerEnvironment.Rules(true,true,true));
    }
    StockPlayVitals(CompoundTag saved,LivePlayerEnvironment.Rules rules)throws ProtocolException {
        status=PlayerStatus.read(saved,20);
        if(!Float.isFinite(status.health())||status.health()<0||status.health()>20||
                !Float.isFinite(status.absorption())||status.absorption()<0)
            throw new ProtocolException("unsupported saved survival health");
        hurt=PlayerHurt.read(saved,status);
        effects=new LiveConsumableEffects(this,saved);
        environment=new LivePlayerEnvironment(saved);environmentRules=java.util.Objects.requireNonNull(rules);
    }
    public java.util.Optional<byte[]> tick(int difficulty,boolean regenerates){
        check();if(status.health()<=0)return java.util.Optional.empty();hurt.tick();
        effects.tick();
        flushEffects();
        status.tickRegeneration(++ticks,difficulty==0,regenerates,20);
        if(status.tickFood(difficulty,regenerates,20)&&status.health()>1)
            hurt.apply(1,false,Float.MAX_VALUE,0,amount->amount);
        return status.pollHealth(false).map(PlayRespawnPackets::writeHealth);
    }
    PlayerStatus status(){check();return status;}
    LiveConsumableEffects effects(){check();return effects;}
    LiveConsumableEffects.Presentation presentation(calcite.game.AuthoritativeMovement.Snapshot motion){
        check();var base=effects.presentation(status.health(),effectEquipment.get());
        var fields=new java.util.ArrayList<>(environment.metadata(status.air(),motion));fields.addAll(base.metadata());
        return new LiveConsumableEffects.Presentation(base.health(),base.effects(),fields,base.attributes());
    }
    java.util.List<byte[]> environmentTick(int entity,calcite.game.AuthoritativeMovement.Snapshot motion,
            TicketedStockLevel level,StockPlayInventoryOwner inventory,java.util.function.Consumer<byte[]> tracked){
        check();try{return environment.tick(entity,motion,level,environmentRules,this,inventory,tracked);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    PlayerHurt.Result environmentHit(float amount,StockPlayInventoryOwner inventory,boolean armor,boolean fire){
        check();
        if(!Float.isFinite(amount)||amount<=0||fire&&effects.chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE)
                ||armor&&!inventory.plainArmor())return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return hurt.apply(amount,false,Float.MAX_VALUE,0,value->resisted(armor?inventory.armorDamage(value,true):value));
    }
    void bindEffects(int entity,java.util.function.Consumer<byte[]> output,
            java.util.function.Supplier<Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack>> equipment){
        check();if(effectOutput!=null)throw new IllegalStateException("effects already bound");
        effectEntity=entity;effectOutput=java.util.Objects.requireNonNull(output);
        effectEquipment=java.util.Objects.requireNonNull(equipment);
    }
    void flushEffects(){
        check();if(effectOutput==null)return;
        try{effects.flush(effectEntity,effectOutput,effectEquipment.get());}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    /** Poison is magical damage, ignores armor and cannot lower health below one. */
    void effectHit(float amount,boolean poison){
        check();if(!poison||!Float.isFinite(amount)||amount<=0)return;
        float damage=Math.min(amount,Math.max(0,status.health()-1));
        if(damage>0)hurt.apply(damage,false,Float.MAX_VALUE,0,this::resisted);
    }
    private float resisted(float damage){
        int amplifier=effects.chain().amplifier(calcite.game.MobEffects.Kind.RESISTANCE);
        return amplifier<0?damage:Math.max(0,damage*(25-(amplifier+1)*5)/25F);
    }
    public float health(){check();return status.health();}
    byte[] glideMetadata(int entity,calcite.game.AuthoritativeMovement.Snapshot motion)throws java.io.IOException {
        check();return environment.glideMetadata(entity,motion);
    }
    /** Apply a plain survival hit only when this owner can retain the result safely. */
    public PlayerHurt.Result hit(float damage, StockPlayInventoryOwner inventory){return hit(damage,inventory,false);}
    public PlayerHurt.Result hit(float damage, StockPlayInventoryOwner inventory,boolean allowDeath){
        check();
        if(!Float.isFinite(damage)||damage<=0||!inventory.plainArmor()
                ||(!allowDeath&&resisted(inventory.armorDamage(damage,false))>=status.health()+status.absorption()))
            return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return hurt.apply(damage,false,Float.MAX_VALUE,0.1F,amount->resisted(inventory.armorDamage(amount,true)));
    }
    int deathExperience(boolean keep){
        check();return keep?0:(int)Math.min(100,Math.max(0,7L*status.experience().level()));
    }
    byte[] giveExperience(int amount){
        check();status.giveExperiencePoints(amount);return experiencePacket();
    }
    void revive(boolean keep){
        check();var prior=status;effects.clear();environment.reset();status=new PlayerStatus(20);
        status.setScore(prior.score());
        if(keep){var xp=prior.experience();status.setExperience(xp.progress(),xp.level(),xp.total(),prior.xpSeed());}
        hurt=PlayerHurt.read(null,status);ticks=0;
    }
    byte[] experiencePacket(){check();return PlayRespawnPackets.writeExperience(status.experience());}
    public byte[] healthPacket(){check();return PlayRespawnPackets.writeHealth(new PlayRespawnPackets.Health(
            status.health(),status.food(),status.saturation()));}
    /** Detach only the fields owned here. Other player state stays with the save owner. */
    public CompoundTag snapshot(){check();return environment.write(effects.write(hurt.write(status.write(
            new CompoundTag(lastDeath==null?Map.of():Map.of("LastDeathLocation",lastDeath))))));}
    public static CompoundTag merge(CompoundTag prior,CompoundTag snapshot){
        var fields=new LinkedHashMap<>(prior.children());
        fields.remove("active_effects");
        fields.remove("TicksFrozen");
        for(String key:FIELDS)if(snapshot.children().containsKey(key))fields.put(key,snapshot.children().get(key));
        if(snapshot.children().containsKey("active_effects"))fields.put("active_effects",snapshot.children().get("active_effects"));
        return new CompoundTag(fields);
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("vitals belong to the player owner");}
}
