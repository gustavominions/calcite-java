package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ProtocolException;
import java.io.UncheckedIOException;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/** Ordinary food use on the admitted player's inventory and vitals. */
final class LiveStockItemUseWorld extends StockItemUseWorld {
    private static final List<ScalarItemStacks.Component> LISTENERS = List.of(ScalarItemStacks.Component.FOOD,
            ScalarItemStacks.Component.POTION_CONTENTS, ScalarItemStacks.Component.SUSPICIOUS_STEW_EFFECTS,
            ScalarItemStacks.Component.OMINOUS_BOTTLE_AMPLIFIER);
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final RandomGenerator detachedRandom=RandomGenerator.getDefault();
    private Supplier<RandomGenerator> playerRandom=()->detachedRandom;
    private Consumer<SoundRequest> soundRequest=ignored->{};
    private boolean nativeConsumptionBound;
    record SoundRequest(ConsumeEffects.Sound sound,float volume,float pitch,boolean blockCenter,int except){}
    void bindConsumptionOwner(Supplier<RandomGenerator> random,Consumer<SoundRequest> sound){
        if(nativeConsumptionBound)throw new IllegalStateException("consumption owner already bound");
        nativeConsumptionBound=true;
        playerRandom=java.util.Objects.requireNonNull(random);
        soundRequest=java.util.Objects.requireNonNull(sound);
    }
    private StockTimedUse stockTimed;
    private java.util.function.BooleanSupplier timedActive;
    private Consumer<PlayerItemUse.Timed> hornSound;
    private Consumer<Boolean> timedEvent;
    void bindStockTimedUse(StockTimedUse timed,java.util.function.BooleanSupplier active,
                           Consumer<PlayerItemUse.Timed> hornSound,Consumer<Boolean> event){
        if(stockTimed!=null)throw new IllegalStateException("stock timed use owner already bound");
        stockTimed=java.util.Objects.requireNonNull(timed);timedActive=java.util.Objects.requireNonNull(active);
        this.hornSound=java.util.Objects.requireNonNull(hornSound);timedEvent=java.util.Objects.requireNonNull(event);
    }
    @Override public PlayerItemUse.Timed timedUse(Stack stack){
        return stockTimed!=null&&timedActive.getAsBoolean()?stockTimed.action(stack):null;
    }
    @Override public void spyglassSound(boolean opening){
        sound(new ConsumeEffects.Sound("minecraft:item.spyglass."+(opening?"use":"stop_using"),null,false),1F,1F,false,entity);
    }
    @Override public void timedEquipment(Hand hand,Stack stack){
        try{peerOutput.accept(calcite.wire.PlayEquipmentPackets.write(entity,List.of(
                new calcite.wire.PlayEquipmentPackets.Slot(hand==Hand.MAIN?PlayerInventory.Equipment.MAINHAND:
                        PlayerInventory.Equipment.OFFHAND,stack))));}
        catch(ProtocolException failure){throw new UncheckedIOException(failure);}
    }
    @Override public void instrumentPlayed(PlayerItemUse.Timed timed){
        hornSound.accept(timed);timedEvent.accept(true);
    }
    @Override public void timedFinished(Hand hand,Stack stack){
        if(stack!=null&&timedActive.getAsBoolean()&&ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.USE_EFFECTS)
                instanceof calcite.wire.StockItemTuning.UseEffects use&&use.vibrations())timedEvent.accept(false);
    }
    private PlayerItemUse<?> activeUse;
    void bindTimedDriver(PlayerItemUse<?> use){
        if(activeUse!=null)throw new IllegalStateException("held use driver already bound");
        activeUse=java.util.Objects.requireNonNull(use);
    }
    Hand activeUseHand(){return activeUse==null?null:activeUse.hand();}
    record ShieldHeld(Hand hand,Stack stack,int elapsed){}
    ShieldHeld raisedShield(){
        if(activeUse==null||activeUse.timedKind()!=PlayerItemUse.TimedKind.SHIELD||activeUse.hand()==null||
                timedActive==null||!timedActive.getAsBoolean())return null;
        var hand=activeUse.hand();var stack=held(hand);
        if(!StockTimedUse.shield(stack))return null;
        return new ShieldHeld(hand,stack,activeUse.duration()-activeUse.remaining());
    }
    void shieldUsedUp(ShieldHeld before){
        if(activeUse.hand()!=before.hand()||held(before.hand())!=null)throw new IllegalStateException("shield break lost its held hand");
        activeUse.usedUpShield();
    }
    void shieldDisabled(ShieldHeld before,int ticks){
        var now=raisedShield();
        if(now==null||now.hand()!=before.hand())throw new IllegalStateException("shield disable lost its held hand");
        cooldowns().add("minecraft:shield",ticks);cooldownStarted("minecraft:shield",ticks);
        activeUse.stop();
    }
    void shieldSound(String name,float volume,float pitch){
        sound(new ConsumeEffects.Sound(name,null,false),volume,pitch,false,-1);
    }
    void shieldHurtSound(){
        sound(new ConsumeEffects.Sound("minecraft:entity.player.hurt",null,false),1F,1F,false,entity);
    }
    private final Consumer<byte[]> output;
    private final java.util.function.Predicate<Stack> allowConsumption;
    private final Runnable inventoryRepair;
    private final Supplier<Mode> mode;
    private final Consumer<byte[]> peerOutput;
    record UsePlayer(String dimension,int teleport,Mode mode,boolean alive) {}
    @FunctionalInterface interface DirectUse {
        PreparedCohortService.DirectUseDecision decide(Hand hand,Stack item,boolean sneaking);
    }
    private java.util.function.BooleanSupplier listensForDirectUse;
    private Supplier<UsePlayer> usePlayer;
    private DirectUse directUse;
    void bindDirectUse(java.util.function.BooleanSupplier listens,Supplier<UsePlayer> player,DirectUse callback) {
        if(directUse!=null)throw new IllegalStateException("direct item use already bound");
        listensForDirectUse=java.util.Objects.requireNonNull(listens);
        usePlayer=java.util.Objects.requireNonNull(player);directUse=java.util.Objects.requireNonNull(callback);
    }
    /** Stock items whose ordinary air use is deliberately a no-op, but whose
     * pre-use event can still charge a cooldown. Never pretend an unported
     * projectile, horn, or other gameplay action is a no-op implementation. */
    boolean inertDirectUse(Stack stack){
        return switch(calcite.world.StockItemData.name(stack.item())){
            case "minecraft:feather","minecraft:stick","minecraft:paper","minecraft:clay_ball","minecraft:clock" -> true;
            default -> false;
        };
    }
    @Override public boolean listensForDirectUse(){return directUse!=null&&listensForDirectUse.getAsBoolean();}
    @Override public PlayerItemUse.UseAdmission beforeDirectUse(Hand hand,Stack stack,boolean sneaking) {
        if(directUse==null)return PlayerItemUse.UseAdmission.ALLOW;
        var player=usePlayer.get();
        if(!player.alive()||player.mode()==Mode.SPECTATOR)return PlayerItemUse.UseAdmission.REFUSE;
        var before=inventory.directUseHand(hand);
        if(!sameStack(before.stack(),stack)||inventory.cooling(stack))return PlayerItemUse.UseAdmission.REFUSE;
        var decision=directUse.decide(hand,stack,sneaking);
        var current=usePlayer.get();
        if(!current.alive())return PlayerItemUse.UseAdmission.REFUSE;
        var after=inventory.directUseHand(hand);
        final boolean unchanged=player.equals(current)&&before.selected()==after.selected()&&before.epoch()==after.epoch()
                &&before.pick()==after.pick()&&sameStack(after.stack(),stack);
        var component=StockConsumables.cooldown(stack);
        String group=StockPlayInventoryOwner.cooldownGroup(stack,component);
        if(unchanged&&!decision.cancelled()&&!inventory.cooling(after.stack())) {
            String charged=null;
            int ticks=decision.cooldownTicks();
            if(ticks>0&&ticks<=72000) {
                cooldowns().add(group,ticks);cooldownStarted(group,ticks);charged=group;
            }
            if(!decision.handled()&&before.menu()==after.menu())return new PlayerItemUse.UseAdmission(true,charged);
        }
        // Native take_back_use: repair only this group's predicted cooldown and current hand flags.
        if(component!=null&&!cooldowns().isOnCooldown(group))cooldownEnded(group);
        try {
            output.accept(livingFlagsPacket());
            inventory.repairDirectUse(hand,output);
        } catch(IOException failure){throw new UncheckedIOException(failure);}
        return PlayerItemUse.UseAdmission.REFUSE;
    }
    private Consumer<Stack> consumed=stack->{};
    void onConsumed(Consumer<Stack> listener){consumed=java.util.Objects.requireNonNull(listener);}
    private final int entity;
    private byte livingFlags;
    private StockCursorReturn.Plan remainderPlan;
    private LiveItemEntities.BlockDrops remainderDrop;

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory, StockPlayVitals vitals, int entity, Consumer<byte[]> output) {
        this(inventory,vitals,entity,output,null,null);
    }

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory,StockPlayVitals vitals,int entity,Consumer<byte[]> output,
            java.util.function.Predicate<Stack> allowConsumption,Runnable inventoryRepair) {
        this(inventory,vitals,entity,output,allowConsumption,inventoryRepair,()->Mode.SURVIVAL);
    }

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory,StockPlayVitals vitals,int entity,Consumer<byte[]> output,
            java.util.function.Predicate<Stack> allowConsumption,Runnable inventoryRepair,Supplier<Mode> mode) {
        this(inventory,vitals,entity,output,allowConsumption,inventoryRepair,mode,ignored->{});
    }

    LiveStockItemUseWorld(StockPlayInventoryOwner inventory,StockPlayVitals vitals,int entity,Consumer<byte[]> output,
            java.util.function.Predicate<Stack> allowConsumption,Runnable inventoryRepair,Supplier<Mode> mode,
            Consumer<byte[]> peerOutput) {
        super(inventory.inventory(), inventory::selected);
        this.inventory = inventory; this.vitals = vitals; this.entity = entity; this.output = output;
        this.allowConsumption=allowConsumption;this.inventoryRepair=inventoryRepair;
        this.mode=java.util.Objects.requireNonNull(mode);
        this.peerOutput=java.util.Objects.requireNonNull(peerOutput);
        vitals.bindEffects(entity, output, inventory::equipment);
    }

    @Override public void started(Hand hand, Stack stack, int ticks) {
        livingFlags = (byte)((livingFlags & ~3) | 1 | (hand == Hand.OFF ? 2 : 0));
        publishLivingFlags();
    }
    @Override public void stopped(Hand hand, Stack stack) {
        livingFlags = (byte)(livingFlags & ~1);
        publishLivingFlags();
    }
    private byte[] livingFlagsPacket()throws IOException {
        return PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity,List.of(
                new PlayEntityMetadata.Field(8,new PlayEntityMetadata.Tiny(livingFlags)))));
    }
    private void publishLivingFlags() {
        try {
            byte[] packet=livingFlagsPacket();
            output.accept(packet);
            peerOutput.accept(packet);
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    LiveConsumableEffects.Presentation presentation(LiveConsumableEffects.Presentation base) {
        var metadata = new java.util.ArrayList<>(base.metadata());
        metadata.add(new PlayEntityMetadata.Field(8, new PlayEntityMetadata.Tiny(livingFlags)));
        return new LiveConsumableEffects.Presentation(base.health(), base.effects(), metadata, base.attributes(),base.frostSpeedRevision());
    }
    @Override public PlayerItemUse.Consumable consumable(Stack stack) {
        var use = super.consumable(stack);
        if (use == null || !LiveConsumableEffects.supports(use.effects()) || stewEffects(stack) == null
                || !knownSound(use.sound())||use.effects().stream().anyMatch(e->e instanceof ConsumeEffects.Sound sound&&!knownSound(sound))) return null;
        var items = ScalarItemStacks.builtin();
        var potion = items.effective(stack, ScalarItemStacks.Component.POTION_CONTENTS);
        if (potion instanceof ScalarItemStacks.PotionValue value && calcite.wire.StockPotionContents.effects(value).stream()
                .anyMatch(e -> !LiveConsumableEffects.supported(e.kind()))) return null;
        // Omen requires the level's village and trial-spawner transitions.
        if (items.effective(stack, ScalarItemStacks.Component.OMINOUS_BOTTLE_AMPLIFIER) != null) return null;
        return use;
    }
    private static boolean knownSound(ConsumeEffects.Sound sound){
        return sound==null||sound.direct()||ScalarItemStacks.builtin().stockSoundId(sound.name())>=0;
    }
    @Override public void used(Stack stack) { inventory.countUsed(stack.item()); }
    @Override public void finishedAnimation(){
        output.accept(calcite.wire.PlayJoinBootstrap.writeEntityEvent(new calcite.wire.PlayJoinBootstrap.EntityEvent(entity,(byte)9)));
    }

    private static ScalarItemStacks.StewEffects stewEffects(Stack stack) {
        var component = ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.SUSPICIOUS_STEW_EFFECTS);
        if (component == null) return ScalarItemStacks.StewEffects.EMPTY;
        if (!(component instanceof ScalarItemStacks.StewEffects stew)) return null;
        if (stew.effects().isEmpty()) return stew;
        if (!stew.pinnedRecipe() || stew.effects().stream().anyMatch(e -> !LiveConsumableEffects.supported(e.kind())))
            return null;
        return stew;
    }

    @Override public void consumeListeners(Stack stack, PlayerItemUse.Consumable consumable) {
        consumed.accept(stack);
        // The component patch is visited before the item's default components.
        var order = new LinkedHashSet<ScalarItemStacks.Component>();
        for (var change : stack.patch()) if (LISTENERS.contains(change.component())) order.add(change.component());
        order.addAll(LISTENERS);
        var items = ScalarItemStacks.builtin();
        for (var component : order) {
            var value = items.effective(stack, component);
            if (value instanceof ScalarItemStacks.FoodValue food && component == ScalarItemStacks.Component.FOOD) {
                // FoodProperties.onConsume: a second sound and a burp.
                // Both player draws happen even when the consumable has no sound.
                var random=random();
                float first=random.nextFloat(), second=random.nextFloat();
                sound(consumable.sound(),1.0F,1.0F+0.4F*(first-second),false,entity);
                status().addFood(food.nutrition(),food.saturation());
                float burp=random.nextFloat()*(1.0F-0.9F)+0.9F;
                sound(new ConsumeEffects.Sound("minecraft:entity.player.burp",null,false),0.5F,burp,false,entity);
            } else if (value instanceof ScalarItemStacks.StewEffects stew && component == ScalarItemStacks.Component.SUSPICIOUS_STEW_EFFECTS) {
                for (var entry : stew.effects())
                    effects().add(new MobEffects.Active(entry.kind(),entry.duration(),0),null,effectState());
            } else if (value instanceof ScalarItemStacks.PotionValue potion && component == ScalarItemStacks.Component.POTION_CONTENTS)
                consumePotion(stack, potion);
        }
    }

    private void consumePotion(Stack stack, ScalarItemStacks.PotionValue potion) {
        var scale = ScalarItemStacks.builtin().effective(stack, ScalarItemStacks.Component.POTION_DURATION_SCALE);
        float factor = scale instanceof ScalarItemStacks.DurationScale durationScale ? durationScale.factor() : 1.0F;
        for (var entry : calcite.wire.StockPotionContents.effects(potion)) {
            var details = scaledPotionDuration(entry.current(), factor);
            var effect = new MobEffects.Active(entry.kind(), details, java.util.List.of());
            if (entry.kind().instantaneous()) instantEffect(effect, stack);
            else effects().add(effect, null, effectState());
        }
    }

    private static MobEffects.Details scaledPotionDuration(MobEffects.Details details, float factor) {
        if (details.infinite() || details.duration() == 0) return details;
        int ticks = Math.max(1, (int) Math.floor((float) details.duration() * factor));
        return new MobEffects.Details(ticks, details.amplifier(), details.ambient(), details.visible(), details.showIcon());
    }
    public PlayerStatus status() { return vitals.status(); }
    public PlayerEffects<Stack> effects() { return vitals.effects().chain(); }
    public ItemCooldowns cooldowns() { return inventory.cooldowns(); }
    public RandomGenerator random() { return playerRandom.get(); }
    public boolean spectator() { return mode.get() == Mode.SPECTATOR; }
    public boolean invulnerable() { return mode.get() == Mode.CREATIVE || mode.get() == Mode.SPECTATOR; }
    public boolean infiniteMaterials() { return mode.get() == Mode.CREATIVE; }
    public PlayerEffects.State effectState() { return vitals.effects(); }
    @Override public void instantEffect(MobEffects.Active effect, Stack source) { vitals.effects().instant(effect); }
    @Override public void setHeld(Hand hand, Stack stack) {
        super.setHeld(hand, stack);
        vitals.flushEffects();
    }
    @Override public void playSound(ConsumeEffects.Sound sound) {
        // ConsumeEffect.Sound is at block center, audible to the consumer too.
        sound(sound,1,1,true,-1);
    }
    private void sound(ConsumeEffects.Sound sound,float volume,float pitch,boolean centered,int except){
        if(sound!=null)soundRequest.accept(new SoundRequest(sound,volume,pitch,centered,except));
    }
    @Override public void cooldownStarted(String group,int ticks) { sendCooldown(group,ticks); }
    @Override public void cooldownEnded(String group) { sendCooldown(group,0); }
    private void sendCooldown(String group,int ticks) {
        try { output.accept(PlayItemUsePackets.writeCooldown(group,ticks)); }
        catch(ProtocolException failure){throw new UncheckedIOException(failure);}
    }

    @Override public boolean allowConsume(Hand hand, Stack stack) {
        remainderPlan = null;
        remainderDrop = null;
        if(allowConsumption!=null&&(!allowConsumption.test(stack)||!sameStack(held(hand),stack)))return false;
        Stack rest = remainder(stack);
        if (infiniteMaterials() || rest == null || stack.count() == 1) return true;
        try {
            remainderPlan = StockCursorReturn.plan(inventory.inventory(), inventory.selected(), rest).orElse(null);
            if (remainderPlan != null) return true;
            remainderDrop = inventory.prepareUseOverflow(rest).orElse(null);
            return remainderDrop != null;
        } catch (ProtocolException unsupported) { return false; }
    }
    @Override public void resyncInventory() {
        if(inventoryRepair!=null)inventoryRepair.run();
    }
    @Override public void giveOrDrop(Stack rest) {
        if (remainderPlan != null) {
            if (!remainderPlan.apply(inventory.inventory(), inventory.selected(), rest))
                throw new IllegalStateException("food remainder inventory changed during consumption");
        } else if (remainderDrop != null) {
            remainderDrop.commit();
        } else throw new IllegalStateException("food remainder was not reserved");
        remainderPlan = null;
        remainderDrop = null;
    }
    @Override public void emit(PlayerItemUse.Consumable use, int particles) {
        var random=random();
        // Native server emit_consume draws all particle values although the
        // server itself makes no particle packet for this animation.
        if(use.particles())for(int i=0;i<particles*4;i++)random.nextFloat();
        if(use.sound()==null)return;
        float volume=use.drinks()?0.5F:random.nextBoolean()?0.5F:1.0F;
        float pitch=use.drinks()?random.nextFloat()*(1.0F-0.9F)+0.9F:
                1.0F+0.2F*(random.nextFloat()-random.nextFloat());
        sound(use.sound(),volume,pitch,false,entity);
    }
}
