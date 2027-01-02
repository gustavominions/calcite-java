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
    private static final Set<String> FIELDS=Set.of("Health","AbsorptionAmount","HurtTime","DeathTime","Air","Fire","TicksFrozen","fall_distance","foodExhaustionLevel",
            "foodLevel","foodSaturationLevel","foodTickTimer","XpP","XpLevel","XpTotal","XpSeed","Score","LastDeathLocation","respawn");
    private final Thread owner=Thread.currentThread();
    private final java.util.function.Supplier<calcite.game.AuthoritativeMovement.Mode> mode;
    private PlayerStatus status;
    private final float pluginHealthBase;
    private final boolean passiveArmorBase;
    /** Stock player saves only support live health up to 20. Never guess a modified maximum. */
    private static float healthBase(CompoundTag saved){
        float value=20;
        if(saved!=null&&saved.children().get("attributes") instanceof ListTag attrs)for(var tag:attrs.elements()){
            if(!(tag instanceof CompoundTag attr)||!(attr.children().get("id") instanceof StringTag name))continue;
            if(!switch(name.value()){case "minecraft:max_health",":max_health","max_health"->true;default->false;})continue;
            if(attr.children().get("modifiers") instanceof ListTag mods&&!mods.elements().isEmpty())return Float.NaN;
            if(!attr.children().containsKey("base"))continue;
            double base=switch(attr.children().get("base")){
                case DoubleTag n->n.value();case FloatTag n->n.value();case LongTag n->n.value();
                case IntTag n->n.value();case ShortTag n->n.value();case ByteTag n->n.value();default->Double.NaN;
            };
            if(!Double.isFinite(base)||base<1||base>20)return Float.NaN;
            value=(float)base;
        }
        return value;
    }
    boolean hasPluginHealthCap(){
        check();
        return Float.isFinite(pluginHealthBase)&&StockEquipmentSlots.packetModifiers(effectEquipment.get(),"minecraft:max_health").isEmpty();
    }
    void pluginHeal(float amount){
        check();
        if(!(amount>=0)||!Float.isFinite(amount))throw new IllegalArgumentException("invalid heal amount");
        if(hasPluginHealthCap())status.heal(amount,pluginHealthBase);
    }
    private PlayerHurt hurt;
    private StockTotemOwner totem;
    void bindStockTotem(StockTotemOwner owner){
        check();if(totem!=null)throw new IllegalStateException("stock totem owner already bound");
        totem=java.util.Objects.requireNonNull(owner);
    }
    /** Invoked only after the existing source/permission/cooldown owner accepted
     * an actual lethal hit. A refused death offer never spends a totem. */
    private Runnable otherStockDamage=()->{};
    void bindOtherStockDamage(Runnable observer){check();otherStockDamage=java.util.Objects.requireNonNull(observer);}
    private PlayerHurt.Result deathProtection(PlayerHurt.Result result){
        if(result.accepted()&&result.healthDamage()>0)otherStockDamage.run();
        if(!result.lethal()||totem==null||!totem.recover(this))return result;
        return new PlayerHurt.Result(result.hit(),result.absorbed(),result.healthDamage(),false);
    }
    private int ticks;
    private boolean pendingPluginXp, includeScore;
    private calcite.wire.PlayEntityMetadata.Field scoreField(){
        return new calcite.wire.PlayEntityMetadata.Field(18,new calcite.wire.PlayEntityMetadata.IntegerField(1,status.score()));
    }
    private CompoundTag lastDeath;
    private int deathTime;
    private PlayerBedSpawn respawn;
    public java.util.Optional<PlayerBedSpawn> respawn() { check(); return java.util.Optional.ofNullable(respawn); }
    public boolean setRespawn(PlayerBedSpawn point) {
        check(); if (java.util.Objects.equals(respawn, point)) return false;
        respawn = point; return true;
    }
    private final LiveConsumableEffects effects;
    private final LivePlayerEnvironment environment;
    private final LivePlayerEnvironment.Rules environmentRules;
    private java.util.function.IntUnaryOperator environmentRuleOwner;
    void bindEnvironmentRules(java.util.function.IntUnaryOperator current){
        check();if(environmentRuleOwner!=null)throw new IllegalStateException("environmental damage rule owner already bound");
        environmentRuleOwner=java.util.Objects.requireNonNull(current);
    }
    private LivePlayerEnvironment.Rules currentEnvironmentRules(){
        if(environmentRuleOwner==null)return environmentRules;
        int saved=environmentRules.mask(),current=environmentRuleOwner.applyAsInt(saved);
        return current==saved?environmentRules:LivePlayerEnvironment.Rules.mask(current);
    }
    private int effectEntity;
    private java.util.function.Consumer<byte[]> effectOutput;
    private java.util.function.Supplier<Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack>> effectEquipment=Map::of;
    int deathTime(){check();return deathTime;}
    int tickDeath(){
        check();if(status.health()>0)throw new IllegalStateException("living player cannot tick death");
        return ++deathTime;
    }
    java.util.Optional<calcite.wire.PlayJoinPackets.GlobalPos> lastDeathLocation(){
        check();
        if(lastDeath==null||!(lastDeath.children().get("dimension") instanceof StringTag dimension)
                ||!(lastDeath.children().get("pos") instanceof IntArrayTag coordinates)||coordinates.value().length!=3)
            return java.util.Optional.empty();
        int[] at=coordinates.value();
        try{return java.util.Optional.of(new calcite.wire.PlayJoinPackets.GlobalPos(
                SavedPlayerPosition.dimensionId(dimension.value()),new calcite.world.BlockPos(at[0],at[1],at[2])));}
        catch(IllegalArgumentException invalid){return java.util.Optional.empty();}
    }
    void died(String dimension,calcite.game.Vec3 p,boolean keepExperience){
        check();deathTime=0;lastDeath=new CompoundTag(Map.of("dimension",new StringTag(dimension),"pos",new IntArrayTag(new int[]{
                (int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z())})));
        // A disconnect before respawn must not save XP that has already been dropped.
        if(!keepExperience)status.setExperience(0,0,0,status.xpSeed());
    }

    public StockPlayVitals(CompoundTag saved)throws ProtocolException {
        this(saved,new LivePlayerEnvironment.Rules(true,true,true));
    }
    StockPlayVitals(CompoundTag saved,LivePlayerEnvironment.Rules rules)throws ProtocolException {
        this(saved,rules,()->calcite.game.AuthoritativeMovement.Mode.SURVIVAL);
    }
    StockPlayVitals(CompoundTag saved,LivePlayerEnvironment.Rules rules,
            java.util.function.Supplier<calcite.game.AuthoritativeMovement.Mode> mode)throws ProtocolException {
        this.mode=java.util.Objects.requireNonNull(mode);
        if(saved!=null){
            respawn=PlayerBedSpawn.read(saved.children().get("respawn")).orElse(null);
            var time=SavedPlayerPosition.number(saved.children().get("DeathTime"));
            deathTime=time==null?0:(short)time.intValue();
            if(saved.children().get("LastDeathLocation") instanceof CompoundTag location)lastDeath=location;
        }
        pluginHealthBase=healthBase(saved);
        passiveArmorBase=StockPassiveArmor.defaultBase(saved);
        status=PlayerStatus.read(saved,20);
        if(!Float.isFinite(status.health())||status.health()<0||status.health()>20||
                !Float.isFinite(status.absorption())||status.absorption()<0)
            throw new ProtocolException("unsupported saved survival health");
        hurt=PlayerHurt.read(saved,status);
        effects=new LiveConsumableEffects(this,saved);
        environment=new LivePlayerEnvironment(saved);environmentRules=java.util.Objects.requireNonNull(rules);
    }
    @FunctionalInterface interface GameHeal {
        LiveItemEntities.HealDecision offer(float amount,String reason);
    }
    private java.util.function.BooleanSupplier listensForHeal;
    private GameHeal healListener;
    void bindGameHeal(java.util.function.BooleanSupplier listens,GameHeal listener){
        check();
        if(healListener!=null)throw new IllegalStateException("player heal listener already bound");
        listensForHeal=java.util.Objects.requireNonNull(listens);healListener=java.util.Objects.requireNonNull(listener);
    }
    void gameHeal(float amount,float most,String reason){
        check();float cap=Math.min(20F,most);
        if(status.health()<=0)return;
        if(amount>0&&status.health()<cap&&healListener!=null&&listensForHeal.getAsBoolean()){
            var edit=healListener.offer(amount,reason);
            if(edit.cancelled())return;
            amount=edit.amount();
        }
        status.heal(amount,cap);
    }

    void bindStockRespiration(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws java.io.IOException{
        check();environment.bindStockRespiration(registry);
    }
    private record DeferredBaseFood(int difficulty,boolean regenerates){}
    private DeferredBaseFood deferredBaseFood;
    private boolean deferredBreathing,deferredLava,breathingPresentation;
    private StockPlayerFireDamage.Facts stockFireDamage;
    void bindStockFireDamage(StockPlayerFireDamage.Facts facts){
        check();if(stockFireDamage!=null)throw new IllegalStateException("stock fire damage owner already bound");
        stockFireDamage=java.util.Objects.requireNonNull(facts);
    }
    record FireOffer(StockPlayerFireDamage.Type type,boolean immune,PlayerHurt.Offer hit,float health){}
    FireOffer stockFireOffer(StockPlayerFireDamage.Kind kind,boolean immune){
        check();if(stockFireDamage==null||deferredBaseFood==null||!currentEnvironmentRules().fire()||status.air()!=300
                ||status.absorption()!=0||invulnerable()||!effects.stockFireEffects())return null;
        var type=stockFireDamage.type(kind);var hit=immune?null:hurt.offer(type.amount());
        if(hit!=null&&hit.portion()>=status.health())return null;
        return new FireOffer(type,immune,hit,status.health());
    }
    PlayerHurt.Result commitStockFire(FireOffer offer,StockPlayInventoryOwner inventory){
        check();if(stockFireDamage==null||deferredBaseFood==null||!currentEnvironmentRules().fire()
                ||offer.health()!=status.health()||status.absorption()!=0||!StockPlayerTravel.empty(inventory)
                ||offer.immune()!=effects.chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE)
                ||!offer.immune()&&!java.util.Objects.equals(offer.hit(),hurt.offer(offer.type().amount())))
            throw new IllegalStateException("stale stock fire offer");
        if(offer.hit()==null)return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        var hit=hurt.applyStockDirect(offer.type().amount(),0F,offer.type().exhaustion(),value->value);
        if(!hit.accepted()||hit.lethal())throw new IllegalStateException("unproved stock fire hit");
        inventory.countDirectVictimDamage("damage_absorbed",hit.absorbed());
        if(hit.healthDamage()>0){otherStockDamage.run();inventory.countDirectVictimDamage("damage_taken",hit.healthDamage());}
        return hit;
    }
    void finishStockBaseFire(PlayerHurt.Result hit){check();hurt.finishStockBaseHit(hit);}
    boolean canDeferStockLava(int difficulty,boolean regenerates,StockPlayInventoryOwner inventory,
            calcite.game.AuthoritativeMovement.Snapshot motion,TicketedStockLevel level,boolean quietEntries){
        check();return quietEntries&&(!currentEnvironmentRules().fire()||stockFireDamage!=null&&status.absorption()==0&&environment.ordinaryLavaDamage())&&status.air()==300&&status.health()>0
                &&status.food()>=2&&status.food()<=20&&(difficulty!=0||!regenerates)&&!invulnerable()&&status.frozen()==0
                &&effects.stockFireEffects()
                &&(listensForHeal==null||!listensForHeal.getAsBoolean())&&StockPlayerTravel.empty(inventory)
                &&environment.stockLavaCandidate(motion)&&(StockPlayerLavaTravel.lavaAtFeet(level,motion)||environment.stockFireDryCandidate(motion));
    }
    boolean stockLavaPending(){check();return deferredLava;}
    /** Deferred passive aquatic or clear-air motion effect, before
     * its native base air cut. */
    boolean canDeferStockBreathing(int difficulty,boolean regenerates,StockPlayInventoryOwner inventory,
            calcite.game.AuthoritativeMovement.Snapshot motion){
        check();return status.air()>=-19&&status.air()<=300&&status.health()>0&&status.food()>=2&&status.food()<=20
                &&(difficulty!=0||!regenerates)&&!invulnerable()&&status.frozen()==0
                &&(environment.stockDrownCandidate(motion)&&effects.stockPassiveAquaticOnly()
                ||status.air()==300&&environment.stockSlowFallCandidate(motion)&&StockPlayerTravel.empty(inventory)&&effects.stockSlowFallOnly())
                &&(listensForHeal==null||!listensForHeal.getAsBoolean())&&environment.stockRespirationEligible(inventory);
    }
    boolean stockBreathingPending(){check();return deferredBreathing;}
    /** Called at the actual base-air cut, before borrowing the body. */
    void finishStockBreathingBase(){
        check();if(!deferredBreathing&&!deferredLava)return;
        deferredBreathing=deferredLava=false;effects.tick();
        if(effectOutput!=null)try{effects.flushNotices(effectEntity,effectOutput);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
        breathingPresentation=true;
    }
    boolean stockSurfaceBreathingReady(){
        check();return effectOutput!=null&&effects.stockPassiveAquaticOnly();
    }
    /** Native updateDirtyEffects joins the tracker's same settled air,
     * shared flags and pose data, after immediate effect notices and
     * the surface's actual heard sequence. No other body is changed. */
    java.util.List<calcite.wire.PlayEntityMetadata.Field> takeSurfaceBreathingPresentation(){
        check();if(!breathingPresentation)return java.util.List.of();
        if(effectOutput==null)throw new IllegalStateException("missing native passive effect notice owner");
        breathingPresentation=false;return effects.takeSurfacePresentation();
    }
    private void finishStockBreathingPresentation(){
        check();if(!breathingPresentation)return;
        breathingPresentation=false;
        if(effectOutput!=null)try{effects.flushPresentation(effectEntity,effectOutput,effectEquipment.get());}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    boolean canDeferStockDrownFood(int difficulty,boolean regenerates,StockPlayInventoryOwner inventory,
            calcite.game.AuthoritativeMovement.Snapshot motion){
        check();return status.air()==-19&&status.health()>0&&status.food()>=2&&status.food()<=20
                &&(difficulty!=0||!regenerates)&&!invulnerable()&&effects.chain().effects().isEmpty()
                &&(listensForHeal==null||!listensForHeal.getAsBoolean())&&environment.stockRespirationEligible(inventory)
                &&environment.stockDrownCandidate(motion);
    }
    public java.util.Optional<byte[]> tick(int difficulty,boolean regenerates){return tick(difficulty,regenerates,false);}
    java.util.Optional<byte[]> tick(int difficulty,boolean regenerates,boolean deferDrowning){
        return tick(difficulty,regenerates,deferDrowning,false);
    }
    java.util.Optional<byte[]> tick(int difficulty,boolean regenerates,boolean deferDrowning,boolean deferBreathing){
        return tick(difficulty,regenerates,deferDrowning,deferBreathing,false);
    }
    java.util.Optional<byte[]> tick(int difficulty,boolean regenerates,boolean deferDrowning,boolean deferBreathing,boolean deferLava){
        check();if(deferredBaseFood!=null||deferredBreathing||deferredLava||breathingPresentation)throw new IllegalStateException("unsettled stock base tick");
        if(status.health()<=0)return java.util.Optional.empty();hurt.tick();
        if(deferLava){
            if(deferDrowning||deferBreathing||currentEnvironmentRules().fire()&&(stockFireDamage==null||status.absorption()!=0)||status.air()!=300
                    ||(difficulty==0&&regenerates)||!effects.stockFireEffects())
                throw new IllegalStateException("unproved stock lava base order");
            deferredLava=true;ticks++;deferredBaseFood=new DeferredBaseFood(difficulty,regenerates);
            return java.util.Optional.empty();
        }
        if(deferBreathing){
            if(deferDrowning||(difficulty==0&&regenerates)||!(effects.stockPassiveAquaticOnly()||status.air()==300&&effects.stockSlowFallOnly()))throw new IllegalStateException("unproved passive effect base order");
            deferredBreathing=true;ticks++;
            deferredBaseFood=new DeferredBaseFood(difficulty,regenerates);
            return java.util.Optional.empty();
        }
        effects.tick();flushEffects();ticks++;
        if(deferDrowning){
            if(status.air()!=-19||(difficulty==0&&regenerates)||!effects.chain().effects().isEmpty())throw new IllegalStateException("unproved drowning food order");
            deferredBaseFood=new DeferredBaseFood(difficulty,regenerates);
            return java.util.Optional.empty();
        }
        if(status.regenerationStep(ticks,difficulty==0,regenerates,20))gameHeal(1F,20F,"peaceful");
        return foodAndHealth(difficulty,regenerates);
    }
    private java.util.Optional<byte[]> foodAndHealth(int difficulty,boolean regenerates){
        if(!invulnerable()){
            float fed=status.foodStep(difficulty,regenerates,20F);
            if(fed>0)gameHeal(fed,20F,"eating");
            else if(fed<0&&status.health()>1){
                var injured=hurt.apply(1,false,Float.MAX_VALUE,0,amount->amount);
                if(injured.accepted()&&injured.healthDamage()>0)otherStockDamage.run();
            }
        }
        return status.pollHealth(false).map(PlayRespawnPackets::writeHealth);
    }
    java.util.Optional<byte[]> finishDeferredBaseFood(){
        check();var pending=deferredBaseFood;if(pending==null)return java.util.Optional.empty();
        // Unsupported held body falls back to the existing effect/food
        // owner once, without consuming a claimed respiratory base.
        finishStockBreathingBase();finishStockBreathingPresentation();
        deferredBaseFood=null;return foodAndHealth(pending.difficulty(),pending.regenerates());
    }
    record DrownOffer(boolean enabled,PlayerHurt.Offer hit,float health,float absorption){
        boolean postsDamage(){return hit!=null&&Math.max(hit.portion()-absorption,0F)>0;}
        boolean full(){return hit!=null&&hit.timing().hit()==CombatRules.Hit.FULL;}
    }
    DrownOffer stockDrownOffer(boolean enabled){
        check();if(deferredBaseFood==null||status.air()!=-19||invulnerable()||!effects.chain().effects().isEmpty())return null;
        var hit=enabled?hurt.offer(2F):null;
        // Exact ordinary damage only while the already admitted living
        // player remains alive. Death/totem/other effect owners are not
        // a successful continuation of this body loan.
        if(hit!=null&&Math.max(hit.portion()-status.absorption(),0F)>=status.health())return null;
        return new DrownOffer(enabled,hit,status.health(),status.absorption());
    }
    PlayerHurt.Result commitStockDrowning(DrownOffer offer,StockPlayInventoryOwner inventory){
        check();if(deferredBaseFood==null||status.air()!=0||offer==null||offer.health()!=status.health()||offer.absorption()!=status.absorption()
                ||offer.enabled()&&!java.util.Objects.equals(offer.hit(),hurt.offer(2F)))throw new IllegalStateException("stale stock drowning base");
        if(!offer.enabled()||offer.hit()==null)return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        var hit=hurt.applyStockBaseDrowning();
        if(!hit.accepted()||hit.lethal())throw new IllegalStateException("stock drowning offer changed");
        inventory.countDirectVictimDamage("damage_absorbed",hit.absorbed());
        if(hit.healthDamage()>0){otherStockDamage.run();inventory.countDirectVictimDamage("damage_taken",hit.healthDamage());}
        return hit;
    }
    void finishStockBaseDrowning(PlayerHurt.Result hit){check();hurt.finishStockBaseDrowning(hit);}
    PlayerStatus status(){check();return status;}
    boolean passiveArmorBase(){check();return passiveArmorBase;}
    LiveConsumableEffects effects(){check();return effects;}
    LiveConsumableEffects.Presentation presentation(calcite.game.AuthoritativeMovement.Snapshot motion){
        check();var base=effects.presentation(status.health(),effectEquipment.get());
        var fields=new java.util.ArrayList<>(environment.metadata(status.air(),status.frozen(),motion));fields.addAll(base.metadata());
        if(includeScore||status.score()!=0)fields.add(scoreField());
        var attributes=new java.util.ArrayList<>(base.attributes());
        if(environment.hasFrostSpeed())attributes.add(environment.frostAttribute(effectEquipment.get()));
        return new LiveConsumableEffects.Presentation(base.health(),base.effects(),fields,attributes,environment.frostSpeedRevision());
    }
    java.util.List<byte[]> environmentTick(int entity,calcite.game.AuthoritativeMovement.Snapshot motion,
            TicketedStockLevel level,StockPlayInventoryOwner inventory,java.util.function.Consumer<byte[]> tracked){
        check();try{return environment.tick(entity,motion,level,currentEnvironmentRules(),this,inventory,tracked);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    java.util.List<byte[]> environmentTick(int entity,calcite.game.AuthoritativeMovement.Snapshot motion,
            TicketedStockLevel level,StockPlayInventoryOwner inventory,java.util.function.Consumer<byte[]> tracked,
            StockPlayerTravel.Source travel){
        check();try{
            var packets=environment.tick(entity,motion,level,currentEnvironmentRules(),this,inventory,tracked,travel);
            var late=finishDeferredBaseFood();
            if(late.isEmpty())return packets;
            var completed=new java.util.ArrayList<>(packets);completed.add(late.orElseThrow());return completed;
        }catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    void completedFall(java.util.function.BiConsumer<calcite.game.Vec3,calcite.game.Vec3> observer){
        check();environment.completedFall(observer);
    }
    void bindEnteredWater(java.util.function.BooleanSupplier active,Runnable entered){
        check();environment.bindEnteredWater(active,entered);
    }
    void environmentTeleport(){check();environment.forgetMovement();}
    java.util.List<byte[]> environmentMove(int entity,calcite.game.AuthoritativeMovement.Snapshot motion,
            calcite.game.Vec3 previous,TicketedStockLevel level,calcite.game.FluidCurrents.Blocks cells,
            StockPlayInventoryOwner inventory){
        check();try{return environment.acceptedMove(entity,motion,previous,level,cells,currentEnvironmentRules(),this,inventory);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    PlayerHurt.Result environmentHit(float amount,StockPlayInventoryOwner inventory,boolean armor,boolean fire){
        return environmentHit(amount,inventory,fire?LiveCombatEnchantments.Source.FIRE:
                armor?LiveCombatEnchantments.Source.CACTUS:LiveCombatEnchantments.Source.MAGIC,armor);
    }
    PlayerHurt.Result environmentHit(float amount,StockPlayInventoryOwner inventory,
                                     LiveCombatEnchantments.Source source,boolean armor){
        check();
        if(invulnerable()||!Float.isFinite(amount)||amount<=0||fireImmune(source))
            return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return deathProtection(hurt.apply(amount,false,Float.MAX_VALUE,0,value->reduce(value,inventory,source,armor,true)));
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
    int ignite(int ticks){check();status.setFrozen(0);return environment.ignite(ticks);}
    void restoreFire(int previous){check();environment.restoreFire(previous);}
    double fallDistance(){check();return environment.fallDistance();}
    void resetFall(){check();environment.resetFall();}
    void clampGlidingFall(double vy){check();environment.clampGlidingFall(vy);}
    boolean inWater(){check();return environment.inWater();}
    double movementSpeed(Map<calcite.game.PlayerInventory.Equipment,calcite.wire.ScalarItemStacks.Stack> equipment){
        check();return environment.movementSpeed(equipment);
    }
    boolean climbing(){check();return environment.climbing();}
    /** Poison is magical damage, ignores armor and cannot lower health below one. */
    void effectHit(float amount,boolean poison){
        check();if(invulnerable()||!Float.isFinite(amount)||amount<=0)return;
        float damage=poison?Math.min(amount,Math.max(0,status.health()-1)):amount;
        if(damage>0)deathProtection(hurt.apply(damage,false,Float.MAX_VALUE,0,value->
                CombatRules.afterProtection(resisted(value),
                        LiveCombatEnchantments.protection(effectEquipment.get(),LiveCombatEnchantments.Source.MAGIC))));
    }
    private float resisted(float damage){
        int amplifier=effects.chain().amplifier(calcite.game.MobEffects.Kind.RESISTANCE);
        return amplifier<0?damage:Math.max(0,damage*(25-(amplifier+1)*5)/25F);
    }
    private static boolean isFire(LiveCombatEnchantments.Source source) {
        return source==LiveCombatEnchantments.Source.FIREBALL||source==LiveCombatEnchantments.Source.FIRE
                ||source==LiveCombatEnchantments.Source.ON_FIRE;
    }
    private float reduce(float amount,StockPlayInventoryOwner inventory,LiveCombatEnchantments.Source source,
                         boolean armor,boolean commit) {
        float armored=armor?inventory.armorDamage(amount,commit,source):amount;
        float resisted=resisted(armored);
        return CombatRules.afterProtection(resisted,LiveCombatEnchantments.protection(inventory.equipment(),source));
    }
    public float health(){check();return status.health();}
    byte[] glideMetadata(int entity,calcite.game.AuthoritativeMovement.Snapshot motion)throws java.io.IOException {
        check();return environment.glideMetadata(entity,motion);
    }
    /** Apply a plain survival hit only when this owner can retain the result safely. */
    public PlayerHurt.Result hit(float damage, StockPlayInventoryOwner inventory){return hit(damage,inventory,false);}
    public PlayerHurt.Result hit(float damage, StockPlayInventoryOwner inventory,boolean allowDeath){
        return hit(damage,inventory,allowDeath,LiveCombatEnchantments.Source.MELEE);
    }
    PlayerHurt.Result hit(float damage,StockPlayInventoryOwner inventory,boolean allowDeath,
                          LiveCombatEnchantments.Source source){
        check();
        if(invulnerable()||!Float.isFinite(damage)||damage<=0||fireImmune(source)
                ||(!allowDeath&&reduce(damage,inventory,source,true,false)>=status.health()+status.absorption()))
            return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return deathProtection(hurt.apply(damage,false,Float.MAX_VALUE,0.1F,amount->reduce(amount,inventory,source,true,true)));
    }
    /** Exact ordinary direct source: current armor, resistance, absorption
     * and stat order, with its existing death eligibility. Totems are kept
     * on their existing selected owner and never passed into this lane. */
    PlayerHurt.Result stockDirectHit(float damage,StockPlayInventoryOwner inventory,boolean allowDeath,
            java.util.function.Consumer<calcite.game.PlayerInventory.Equipment> broken,Runnable healthLoss,Runnable damagePost){
        check();
        if(invulnerable()||!Float.isFinite(damage)||damage<=0||
                (!allowDeath&&reduce(damage,inventory,LiveCombatEnchantments.Source.MELEE,true,false)>=status.health()+status.absorption()))
            return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        float maxAbsorption=(float)Math.clamp(StockEquipmentSlots.attribute(inventory.equipment(),"minecraft:max_absorption",0)
                +effects.attribute(22),0,2048);
        var result=hurt.applyStockDirect(damage,maxAbsorption,.1F,amount->{
            float armored=inventory.stockDirectArmorDamage(amount,broken),after=resisted(armored);
            inventory.countDirectVictimDamage("damage_resisted",armored-after);
            return CombatRules.afterProtection(after,LiveCombatEnchantments.protection(inventory.equipment(),LiveCombatEnchantments.Source.MELEE));
        });
        if(result.accepted()){
            inventory.countDirectVictimDamage("damage_absorbed",result.absorbed());
            if(result.healthDamage()!=0F){
                healthLoss.run();
                inventory.countDirectVictimDamage("damage_taken",result.healthDamage());
                damagePost.run();
            }
        }
        return result;
    }
    /** A fully warded ordinary hit still runs the native zero hit cooldown
     * and HurtTime, but deals no armor wear, health loss or knockback. */
    PlayerHurt.Result stockShieldCooldown(){
        check();
        if(invulnerable())return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        return hurt.apply(0F,false,Float.MAX_VALUE,0F,value->0F);
    }
    PlayerHurt.Offer mobMeleeOffer(float amount){
        return mobDamageOffer(amount,LiveCombatEnchantments.Source.MOB_MELEE);
    }
    PlayerHurt.Offer mobDamageOffer(float amount,LiveCombatEnchantments.Source source){
        check();return invulnerable()||fireImmune(source)?null:hurt.offer(amount);
    }

    PlayerHurt.Result editedMobMelee(PlayerHurt.Offer offer,float amount,StockPlayInventoryOwner inventory,boolean allowDeath){
        return editedMobDamage(offer,amount,inventory,allowDeath,LiveCombatEnchantments.Source.MOB_MELEE);
    }
    private boolean fireImmune(LiveCombatEnchantments.Source source){
        return isFire(source)&&effects.chain().has(calcite.game.MobEffects.Kind.FIRE_RESISTANCE);
    }
    PlayerHurt.Result editedMobDamage(PlayerHurt.Offer offer,float amount,StockPlayInventoryOwner inventory,boolean allowDeath,
                                      LiveCombatEnchantments.Source source){
        check();
        if(invulnerable()||!allowDeath||fireImmune(source))return new PlayerHurt.Result(CombatRules.Hit.IGNORE,0,0,false);
        // An amount edited to zero still follows the original cooldown, but does not consume armor.
        return deathProtection(hurt.applyEdited(offer,amount,Float.MAX_VALUE,.1F,value->value==0?0:
                reduce(value,inventory,source,true,true)));
    }

    void exhaustStockMelee(){check();if(!invulnerable())status.exhaust(.1F);}
    private boolean invulnerable(){
        var current=mode.get();
        return current==calcite.game.AuthoritativeMovement.Mode.CREATIVE||current==calcite.game.AuthoritativeMovement.Mode.SPECTATOR;
    }
    int deathExperience(boolean keep){
        check();return keep?0:(int)Math.min(100,Math.max(0,7L*status.experience().level()));
    }
    byte[] giveExperience(int amount){
        check();status.giveExperiencePoints(amount);return experiencePacket();
    }
    void givePluginExperience(int amount){
        check();
        if(amount==0)return;
        status.giveExperiencePoints(amount);
        pendingPluginXp=true;includeScore=true;
    }
    java.util.List<byte[]> takePluginExperience(int entity){
        check();if(!pendingPluginXp)return java.util.List.of();pendingPluginXp=false;
        var out=new java.util.ArrayList<byte[]>();
        status.pollExperience().ifPresent(xp->out.add(PlayRespawnPackets.writeExperience(xp)));
        try{out.add(calcite.wire.PlayEntityMetadata.write(new calcite.wire.PlayEntityMetadata.Update(entity,java.util.List.of(scoreField()))));}
        catch(java.io.IOException invalid){throw new java.io.UncheckedIOException(invalid);}
        return java.util.List.copyOf(out);
    }
    /** Native Ready.spawn after read_status: only actual saved data with
     * an enchantment seed of zero consumes this private player draw. */
    void initializeSavedXpSeed(CompoundTag source,StockPlayerRandom random){
        check();java.util.Objects.requireNonNull(random);
        if(source!=null&&status.xpSeed()==0){
            var xp=status.experience();
            status.setExperience(xp.progress(),xp.level(),xp.total(),random.nextInt());
        }
    }
    void revive(boolean keep){
        check();var prior=status;effects.clear();environment.reset();status=new PlayerStatus(20);
        status.setScore(prior.score());
        if(keep){var xp=prior.experience();status.setExperience(xp.progress(),xp.level(),xp.total(),prior.xpSeed());}
        else status.setExperience(0,0,0,prior.xpSeed());
        hurt=PlayerHurt.read(null,status);ticks=0;deathTime=0;pendingPluginXp=false;
    }
    /** Narrow current-rule ordinary stock respawn: native retains XP seed,
     * but copies the old score/XP only when the respawn keeps inventory.
     * A prior death's already-zeroed dropped XP is never restored. */
    void reviveStockScalar(boolean keep){
        check();int seed=status.xpSeed();revive(keep);
        if(!keep){status.setScore(0);status.setExperience(0,0,0,seed);}
    }
    byte[] experiencePacket(){check();return PlayRespawnPackets.writeExperience(status.experience());}
    java.util.Optional<byte[]> setPluginFood(int food,float saturation) {
        check();
        if(!status.setFood(food,saturation))return java.util.Optional.empty();
        return status.pollHealth(true).map(PlayRespawnPackets::writeHealth);
    }
    public byte[] healthPacket(){check();return PlayRespawnPackets.writeHealth(new PlayRespawnPackets.Health(
            status.health(),status.food(),status.saturation()));}
    /** Detach only the fields owned here. Other player state stays with the save owner. */
    public CompoundTag snapshot(){
        check();var fields=new LinkedHashMap<String,Tag>();
        fields.put("DeathTime",new ShortTag((short)deathTime));
        if(lastDeath!=null)fields.put("LastDeathLocation",lastDeath);
        if(respawn!=null)fields.put("respawn",respawn.save());
        return environment.write(effects.write(hurt.write(status.write(new CompoundTag(fields)))));
    }
    public static CompoundTag merge(CompoundTag prior,CompoundTag snapshot){
        var fields=new LinkedHashMap<>(prior.children());
        fields.remove("active_effects");
        fields.remove("TicksFrozen");
        fields.remove("respawn");
        for(String key:FIELDS)if(snapshot.children().containsKey(key))fields.put(key,snapshot.children().get(key));
        if(snapshot.children().containsKey("active_effects"))fields.put("active_effects",snapshot.children().get("active_effects"));
        return new CompoundTag(fields);
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("vitals belong to the player owner");}
}
