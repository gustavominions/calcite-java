package calcite.runtime;

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.game.ConsumeEffects;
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
    private final LinkedHashMap<String, Double> absorptionModifiers = new LinkedHashMap<>();
    private boolean absorptionChanged, absorptionPending;
    private int ticks;
    private long revision;
    private final LinkedHashMap<Integer, Long> effectRevisions = new LinkedHashMap<>();

    record Effect(PlayerEffects.Snapshot state, long revision) {}
    record Presentation(float health, java.util.Map<Integer, Effect> effects,
                        List<PlayEntityMetadata.Field> metadata, List<PlayAttributePackets.Attribute> attributes) {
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
        for (var effect : effects.effects()) {
            if (!supported(effect.kind())) throw new ProtocolException("unsupported saved effect " + effect.kind());
            if (effect.kind() == MobEffects.Kind.ABSORPTION) {
                var m = effect.kind().modifier().orElseThrow();
                absorptionModifiers.put("minecraft:" + m.path(), m.amount() * (effect.now().amplifier() + 1));
                absorptionChanged = true;
            }
        }
    }

    static boolean supported(MobEffects.Kind kind) {
        return switch (kind) {
            case REGENERATION, ABSORPTION, HUNGER, POISON, INSTANT_HEALTH, SATURATION,
                    RESISTANCE, FIRE_RESISTANCE, NAUSEA -> true;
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
    List<calcite.wire.PlayPreChunkJoin.ActiveEffect> initialEffects() {
        return effects.effects().stream().map(e -> new calcite.wire.PlayPreChunkJoin.ActiveEffect(
                e.kind().id(), e.now().amplifier(), e.now().duration(), e.now().ambient(),
                e.now().visible(), e.now().showIcon())).toList();
    }
    void instant(MobEffects.Active effect) {
        int amp = effect.amplifier();
        if (effect.kind() == MobEffects.Kind.INSTANT_HEALTH) vitals.status().heal(Math.max(0, 4 << amp), 20);
        else if (effect.kind() == MobEffects.Kind.SATURATION) vitals.status().eat(amp + 1, 1);
        else throw new IllegalArgumentException("unsupported instant effect");
    }

    void tick() {
        ticks++;
        for (int i = 0; i < effects.effects().size();) {
            long revision = effects.modCount();
            var action = effects.act(i, this, ticks, false, false, false);
            if (action.hurt() == PlayerEffects.Hurt.MAGIC)
                vitals.effectHit(action.amount(), true);
            else if (action.hurt() != PlayerEffects.Hurt.NONE)
                throw new IllegalStateException("unsupported effect damage");
            if (revision != effects.modCount()) continue;
            if (effects.end(i, action.kept(), this)) i++;
        }
    }

    void flush(int entity, Consumer<byte[]> send) throws java.io.IOException {
        for (var event : effects.drainEvents()) {
            switch (event) {
                case PlayerEffects.Added<Stack> added -> {
                    effectRevisions.put(added.effect().kind().id(), ++revision);
                    send.accept(update(entity, added.effect()));
                }
                case PlayerEffects.Updated<Stack> updated -> {
                    effectRevisions.put(updated.effect().kind().id(), ++revision);
                    send.accept(update(entity, updated.effect()));
                }
                case PlayerEffects.Removed<Stack> removed -> {
                    effectRevisions.remove(removed.kind().id());
                    revision++;
                    send.accept(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(entity, removed.kind().id())));
                }
                case PlayerEffects.Sound<Stack> sound -> sound(entity, "minecraft:" + sound.name(), null, send);
                default -> { }
            }
        }
        if (absorptionChanged) {
            var modifiers = new ArrayList<PlayAttributePackets.Modifier>();
            absorptionModifiers.forEach((id, amount) -> modifiers.add(new PlayAttributePackets.Modifier(
                    id, amount, PlayAttributePackets.Operation.ADD_VALUE)));
            send.accept(PlayAttributePackets.write(new PlayAttributePackets.Update(entity,
                    List.of(new PlayAttributePackets.Attribute(22, 0, modifiers)))));
            absorptionChanged = false;
        }
        var view = effects.updateDirty(false, false);
        if (view != null) {
            var fields = effectMetadata(view.invisibility());
            send.accept(PlayEntityMetadata.write(new PlayEntityMetadata.Update(entity, fields)));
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

    Presentation presentation(float health) {
        var active = new LinkedHashMap<Integer, Effect>();
        for (var effect : effects.effects()) active.put(effect.kind().id(),
                new Effect(effect, effectRevisions.getOrDefault(effect.kind().id(), 0L)));
        var metadata = new ArrayList<PlayEntityMetadata.Field>();
        metadata.add(new PlayEntityMetadata.Field(9, new PlayEntityMetadata.Decimal(health)));
        metadata.addAll(effectMetadata(effects.updateInvisibility(false)));
        var modifiers = new ArrayList<PlayAttributePackets.Modifier>();
        absorptionModifiers.forEach((id, amount) -> modifiers.add(new PlayAttributePackets.Modifier(
                id, amount, PlayAttributePackets.Operation.ADD_VALUE)));
        var attributes = modifiers.isEmpty() ? List.<PlayAttributePackets.Attribute>of()
                : List.of(new PlayAttributePackets.Attribute(22, 0, modifiers));
        return new Presentation(health, active, metadata, attributes);
    }

    static byte[] update(int entity, PlayerEffects.Snapshot effect) throws ProtocolException {
        var d = effect.now();
        int flags = (d.ambient() ? 1 : 0) | (d.visible() ? 2 : 0) | (d.showIcon() ? 4 : 0);
        return PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(entity, effect.kind().id(),
                d.amplifier(), d.duration(), flags));
    }

    static void sound(int entity, String name, Float range, Consumer<byte[]> send) throws ProtocolException {
        send.accept(new PlaySoundPackets.FromEntity(new PlaySoundPackets.Direct(name, Optional.ofNullable(range)),
                PlaySoundPackets.Source.PLAYERS, entity, 1, 1, java.util.concurrent.ThreadLocalRandom.current().nextLong()).encode());
    }

    NbtCodec.CompoundTag write(NbtCodec.CompoundTag prior) { return effects.write(prior); }
    void clear() {
        effects.removeAll(this);
        ticks = 0;
    }
    public boolean canBeAffected(MobEffects.Kind kind) { return supported(kind); }
    public double attribute(int id) {
        if (id == 23) return 20;
        if (id == 22) return absorptionModifiers.values().stream().mapToDouble(Double::doubleValue).sum();
        return 0;
    }
    public boolean hasAttributeUpdate(int id) { return id == 22 && absorptionChanged; }
    public boolean takeAttributeUpdate(int id) {
        if (id != 22 || !absorptionPending) return false;
        absorptionPending = false;
        return true;
    }
    public void removeModifier(int id, String name) {
        if (id != 22) throw new IllegalArgumentException("unsupported effect attribute");
        if (absorptionModifiers.remove(name) != null) absorptionChanged = absorptionPending = true;
    }
    public void addPermanentModifier(int id, String name, double amount, int operation) {
        if (id != 22 || operation != 0) throw new IllegalArgumentException("unsupported effect modifier");
        absorptionModifiers.put(name, amount);
        absorptionChanged = absorptionPending = true;
    }
    public float health() { return vitals.status().health(); }
    public void setHealth(float health) { vitals.status().setHealth(health, 20); }
    public float absorption() { return vitals.status().absorption(); }
    public void setAbsorption(float value) { vitals.status().setAbsorption(value); }
    public void exhaust(float amount) { vitals.status().exhaust(amount); }
    public void eat(int food, float saturation) { vitals.status().eat(food, saturation); }
}
