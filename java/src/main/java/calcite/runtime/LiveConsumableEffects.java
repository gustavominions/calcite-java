package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.game.ConsumeEffects;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec;
import calcite.wire.PlayAttributePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayMobEffectPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;

/** The effect chain belonging to one ticketed survival player. */
final class LiveConsumableEffects implements PlayerEffects.State {
    private final StockPlayVitals vitals;
    private PlayerEffects<Stack> effects;
    private final LiveEffectAttributes attributes = new LiveEffectAttributes();
    private List<PlayAttributePackets.Attribute> sentAttributes = List.of();
    private int ticks;
    private long revision;
    private final LinkedHashMap<Integer, Long> effectRevisions = new LinkedHashMap<>();
    private java.util.function.BooleanSupplier listensRemoval;
    private Consumer<MobEffects.Kind> removalReceipt;
    void bindRemovalReceipt(java.util.function.BooleanSupplier listens,Consumer<MobEffects.Kind> receiver){
        if(removalReceipt!=null)throw new IllegalStateException("effect removal owner already bound");
        listensRemoval=java.util.Objects.requireNonNull(listens);removalReceipt=java.util.Objects.requireNonNull(receiver);
    }

    record Effect(PlayerEffects.Snapshot state, long revision) {}
    record Presentation(float health, java.util.Map<Integer, Effect> effects,
                        List<PlayEntityMetadata.Field> metadata, List<PlayAttributePackets.Attribute> attributes,long frostSpeedRevision) {
        Presentation(float health, java.util.Map<Integer, Effect> effects,List<PlayEntityMetadata.Field> metadata,List<PlayAttributePackets.Attribute> attributes){
            this(health,effects,metadata,attributes,0);
        }
        static final Presentation EMPTY = new Presentation(20, java.util.Map.of(), List.of(), List.of());
        Presentation {
            effects = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(effects));
            metadata = List.copyOf(metadata);
            attributes = List.copyOf(attributes);
        }
    }

    LiveConsumableEffects(StockPlayVitals vitals, NbtCodec.CompoundTag saved) throws ProtocolException {
        this.vitals = vitals;
        effects = PlayerEffects.read(saved);
        var raw = saved == null ? null : saved.children().get("active_effects");
        var decoded = effects.write(new NbtCodec.CompoundTag(java.util.Map.of())).children().get("active_effects");
        if (raw != null && !(raw instanceof NbtCodec.ListTag list && list.elements().isEmpty())
                && !raw.equals(decoded)) throw new ProtocolException("unsupported saved effect chain");
        for (var effect : effects.effects())
            if (!supported(effect.kind())) throw new ProtocolException("unsupported saved effect " + effect.kind());
        attributes.restore(effects.effects());
    }

    static boolean supported(MobEffects.Kind kind) {
        return switch (kind) {
            case REGENERATION, ABSORPTION, HUNGER, POISON, WITHER, INSTANT_HEALTH, INSTANT_DAMAGE, SATURATION,
                    RESISTANCE, FIRE_RESISTANCE, WATER_BREATHING, NAUSEA, HASTE, MINING_FATIGUE, CONDUIT_POWER,
                    NIGHT_VISION, DARKNESS, STRENGTH, WEAKNESS, BLINDNESS, DOLPHINS_GRACE, SLOW_FALLING -> true;
            default -> false;
        };
    }

    static boolean supports(List<ConsumeEffects.Effect> list) {
        for (var effect : list) {
            if (effect instanceof ConsumeEffects.Apply apply) {
                if (apply.effects().stream().anyMatch(e -> !supported(e.kind()))) return false;
            } else if (effect instanceof ConsumeEffects.Remove remove) {
                if (remove.kinds().stream().anyMatch(k -> !supported(k))) return false;
            } else if (effect != ConsumeEffects.ClearAll.INSTANCE && !(effect instanceof ConsumeEffects.Sound)) return false;
        }
        return true;
    }

    PlayerEffects<Stack> chain() { return effects; }
    /** Ordinary aquatic effects with no tick action, attribute modifier,
     * or external removal observer. Read the actual pre-countdown chain. */
    boolean stockPassiveAquaticOnly(){
        if(!stockBreathesNow()&&!effects.has(MobEffects.Kind.DOLPHINS_GRACE))return false;
        if(effects.hasPendingEvents()||!sentAttributes.isEmpty()||!attributes.activeIds().isEmpty()
                ||listensRemoval!=null&&listensRemoval.getAsBoolean())return false;
        var active=effects.effects();
        return !active.isEmpty()&&active.stream().allMatch(e->
                e.kind()==MobEffects.Kind.WATER_BREATHING||e.kind()==MobEffects.Kind.CONDUIT_POWER||
                        e.kind()==MobEffects.Kind.DOLPHINS_GRACE);
    }
    /** Native base air reads the preceding chain; this must not be
     * conflated with whether the passive effects owner is deferred. */
    boolean stockBreathesNow(){
        return effects.has(MobEffects.Kind.WATER_BREATHING)||effects.has(MobEffects.Kind.CONDUIT_POWER);
    }
    /** Preflight on a detached copy of the exact active effect, using the
     * same countdown/promotion as PlayerEffects.end. The real owner still
     * ticks once after base air and must agree before body_back. */
    boolean stockGraceAfterCountdown(){return stockRetainedAfterCountdown(MobEffects.Kind.DOLPHINS_GRACE);}
    boolean stockFireResistanceAfterCountdown(){return stockRetainedAfterCountdown(MobEffects.Kind.FIRE_RESISTANCE);}
    boolean stockSlowFallAfterCountdown(){return stockRetainedAfterCountdown(MobEffects.Kind.SLOW_FALLING);}
    private boolean stockRetainedAfterCountdown(MobEffects.Kind kind){
        for(var e:effects.effects())if(e.kind()==kind){
            var active=new MobEffects.Active(e.kind(),e.now(),e.hidden());
            if(!active.remaining())return false;
            active.tickDown();
            return active.remaining();
        }
        return false;
    }
    /** No levitation, attribute/action, mixed effect, or removal observer
     * in this already admitted ordinary airborne slow-falling lane. */
    boolean stockSlowFallOnly(){
        if(!effects.has(MobEffects.Kind.SLOW_FALLING)||effects.hasPendingEvents()
                ||!sentAttributes.isEmpty()||!attributes.activeIds().isEmpty()
                ||listensRemoval!=null&&listensRemoval.getAsBoolean())return false;
        return effects.effects().size()==1;
    }
    boolean stockFireResistanceOnly(){
        return effects.has(MobEffects.Kind.FIRE_RESISTANCE)&&effects.effects().size()==1&&!effects.hasPendingEvents()
                &&sentAttributes.isEmpty()&&attributes.activeIds().isEmpty()
                &&(listensRemoval==null||!listensRemoval.getAsBoolean());
    }
    boolean stockFireEffects(){
        return !effects.hasPendingEvents()&&(effects.effects().isEmpty()||stockFireResistanceOnly());
    }
    List<calcite.wire.PlayPreChunkJoin.ActiveEffect> initialEffects() {
        return effects.effects().stream().map(e -> new calcite.wire.PlayPreChunkJoin.ActiveEffect(
                e.kind().id(), e.now().amplifier(), e.now().duration(), e.now().ambient(),
                e.now().visible(), e.now().showIcon())).toList();
    }
    List<PlayDimensionTransition.ActiveEffect> transferEffects() {
        return effects.effects().stream().map(e -> new PlayDimensionTransition.ActiveEffect(
                e.kind().id(),e.now().amplifier(),e.now().duration(),e.now().ambient(),
                e.now().visible(),e.now().showIcon())).toList();
    }

    void instant(MobEffects.Active effect) {
        int amp = effect.amplifier();
        if (effect.kind() == MobEffects.Kind.INSTANT_HEALTH) vitals.gameHeal(Math.max(0,4<<amp),20F,"magic");
        else if (effect.kind() == MobEffects.Kind.INSTANT_DAMAGE) vitals.effectHit(6 << amp, false);
        else if (effect.kind() == MobEffects.Kind.SATURATION) vitals.status().eat(amp + 1, 1);
        else throw new IllegalArgumentException("unsupported instant effect");
    }

    void tick() {
        ticks++;
        for (int i = 0; i < effects.effects().size();) {
            long revision = effects.modCount();
            var action = effects.act(i, this, ticks, false, false, false);
            if (action.hurt() == PlayerEffects.Hurt.MAGIC || action.hurt() == PlayerEffects.Hurt.WITHER)
                vitals.effectHit(action.amount(), effects.effects().get(i).kind() == MobEffects.Kind.POISON);
            else if (action.hurt() != PlayerEffects.Hurt.NONE)
                throw new IllegalStateException("unsupported effect damage");
            // Native CAL-1417: a totem popped during effect damage replaces the
            // chain. Do not tick the new chain again in this same turn.
            if (revision != effects.modCount()) break;
            if (effects.end(i, action.kept(), this)) i++;
        }
    }

    void flush(int entity, Consumer<byte[]> send, java.util.Map<Equipment,Stack> equipment) throws java.io.IOException {
        flushNotices(entity,send);
        flushPresentation(entity,send,equipment);
    }

    void flushNotices(int entity, Consumer<byte[]> send)throws java.io.IOException{
        for (var event : effects.drainEvents()) {
            switch (event) {
                case PlayerEffects.Added<Stack> added -> {
                    effectRevisions.put(added.effect().kind().id(), ++revision);
                    send.accept(update(entity,added.effect(),true));
                }
                case PlayerEffects.Updated<Stack> updated -> {
                    effectRevisions.put(updated.effect().kind().id(), ++revision);
                    send.accept(update(entity, updated.effect()));
                }
                case PlayerEffects.Removed<Stack> removed -> {
                    effectRevisions.remove(removed.kind().id());
                    revision++;
                    send.accept(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(entity, removed.kind().id())));
                    if(removed.notifyOwner()&&removalReceipt!=null&&listensRemoval.getAsBoolean())
                        removalReceipt.accept(removed.kind());
                }
                case PlayerEffects.Sound<Stack> sound -> sound(entity, "minecraft:" + sound.name(), null, send);
                default -> { }
            }
        }
    }

    // Actual last presented values, for the exact native dirty merge
    // of the surface water body's passive effect owner.
    private PlayEntityMetadata.Field sentEffectParticles=new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_PARTICLES_SLOT,
            new PlayEntityMetadata.EntityEffectParticles(OptionalInt.empty()));
    private PlayEntityMetadata.Field sentEffectAmbient=new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_AMBIENCE_SLOT,
            new PlayEntityMetadata.Flag(false));
    List<PlayEntityMetadata.Field> takeSurfacePresentation(){
        if(!sentAttributes.isEmpty()||!attributes.activeIds().isEmpty())
            throw new IllegalStateException("unproved surface effect attributes");
        var view=effects.updateDirty(false,false);if(view==null)return List.of();
        var desired=effectMetadata(view.invisibility());
        var fields=new ArrayList<PlayEntityMetadata.Field>(2);
        if(!desired.get(0).equals(sentEffectParticles)){fields.add(desired.get(0));sentEffectParticles=desired.get(0);}
        // Native empty-effect path clears only the particle list;
        // the ambience value is not written there.
        if(view.invisibility().ambient()!=null&&!desired.get(1).equals(sentEffectAmbient)){
            fields.add(desired.get(1));sentEffectAmbient=desired.get(1);
        }
        return List.copyOf(fields);
    }

    void flushPresentation(int entity, Consumer<byte[]> send, java.util.Map<Equipment,Stack> equipment)throws java.io.IOException{
        var currentAttributes=packetAttributes(equipment);
        if (!currentAttributes.equals(sentAttributes)) {
            var updates=new ArrayList<PlayAttributePackets.Attribute>(currentAttributes);
            for(var prior:sentAttributes)if(currentAttributes.stream().noneMatch(a->a.networkId()==prior.networkId()))
                updates.add(LiveEffectAttributes.packet(prior.networkId(),equipment,attributes));
            if(!updates.isEmpty())send.accept(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,updates)));
            sentAttributes=currentAttributes;
        }
        var view = effects.updateDirty(false, false);
        if (view != null) {
            var fields = effectMetadata(view.invisibility());
            send.accept(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity, fields)));
            sentEffectParticles=fields.get(0);sentEffectAmbient=fields.get(1);
        }
    }

    private static List<PlayEntityMetadata.Field> effectMetadata(PlayerEffects.Invisibility view) {
        var fields = new ArrayList<PlayEntityMetadata.Field>();
        var colors = view.particles().stream().map(p -> java.util.Objects.requireNonNull(p.argb())).toList();
        var particleValue = colors.size() > 1 ? new PlayEntityMetadata.EntityEffectParticleList(colors)
                : new PlayEntityMetadata.EntityEffectParticles(colors.isEmpty() ? OptionalInt.empty()
                        : OptionalInt.of(colors.getFirst()));
        fields.add(new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_PARTICLES_SLOT, particleValue));
        fields.add(new PlayEntityMetadata.Field(PlayEntityMetadata.EFFECT_AMBIENCE_SLOT,
                new PlayEntityMetadata.Flag(Boolean.TRUE.equals(view.ambient()))));
        return List.copyOf(fields);
    }

    private List<PlayAttributePackets.Attribute> packetAttributes(java.util.Map<Equipment,Stack> equipment) {
        return attributes.activeIds().stream().sorted().map(id->LiveEffectAttributes.packet(id,equipment,attributes)).toList();
    }
    Presentation presentation(float health, java.util.Map<Equipment,Stack> equipment) {
        var active = new LinkedHashMap<Integer, Effect>();
        for (var effect : effects.effects()) active.put(effect.kind().id(),
                new Effect(effect, effectRevisions.getOrDefault(effect.kind().id(), 0L)));
        var metadata = new ArrayList<PlayEntityMetadata.Field>();
        metadata.add(new PlayEntityMetadata.Field(9, new PlayEntityMetadata.Decimal(health)));
        metadata.addAll(effectMetadata(effects.updateInvisibility(false)));
        return new Presentation(health, active, metadata, packetAttributes(equipment));
    }

    static byte[] update(int entity, PlayerEffects.Snapshot effect) throws ProtocolException {
        return update(entity,effect,false);
    }

    private static byte[] update(int entity,PlayerEffects.Snapshot effect,boolean blend) throws ProtocolException {
        var d = effect.now();
        int flags = (d.ambient() ? 1 : 0) | (d.visible() ? 2 : 0) | (d.showIcon() ? 4 : 0) | (blend ? 8 : 0);
        return PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(entity, effect.kind().id(),
                d.amplifier(), d.duration(), flags));
    }

    static void sound(int entity, String name, Float range, Consumer<byte[]> send) throws ProtocolException {
        send.accept(new PlaySoundPackets.FromEntity(new PlaySoundPackets.Direct(name, Optional.ofNullable(range)),
                PlaySoundPackets.Source.PLAYERS, entity, 1, 1, java.util.concurrent.ThreadLocalRandom.current().nextLong()).encode());
    }

    NbtCodec.CompoundTag write(NbtCodec.CompoundTag prior) { return effects.write(prior); }
    void clear() {
        effects.removeAll(this,false);
        ticks = 0;
    }
    public boolean canBeAffected(MobEffects.Kind kind) { return supported(kind); }
    public double attribute(int id) {
        if (id == 23) return 20;
        return attributes.apply(id,0);
    }
    double attackSpeed(double base) { return attributes.apply(5,base); }
    public boolean hasAttributeUpdate(int id) { return attributes.active(id); }
    public boolean takeAttributeUpdate(int id) { return attributes.takePending(id); }
    public void removeModifier(int id, String name) { attributes.remove(id,name); }
    public void addPermanentModifier(int id, String name, double amount, int operation) { attributes.add(id,name,amount,operation); }
    public float health() { return vitals.status().health(); }
    public void setHealth(float health) { vitals.status().setHealth(health, 20); }
    @Override public void heal(float amount,float most,String reason){vitals.gameHeal(amount,most,reason);}
    public float absorption() { return vitals.status().absorption(); }
    public void setAbsorption(float value) { vitals.status().setAbsorption(value); }
    public void exhaust(float amount) { vitals.status().exhaust(amount); }
    public void eat(int food, float saturation) { vitals.status().eat(food, saturation); }
}
