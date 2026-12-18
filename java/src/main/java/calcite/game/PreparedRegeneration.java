package calcite.game;

// Detached finite regeneration from pinned Calcite's PlayerEffects and player base tick (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityMetadata.Field;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.ProtocolException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.OptionalInt;

/** The finite regeneration chain for a prepared, ordinary 20-health player. Not a live player owner. */
public final class PreparedRegeneration {
    public enum Pass { NO_PLAYER_TICK, NORMAL, WORLD_FROZEN }

    private static final float MAX_HEALTH = 20F;
    private final PlayerEffects<Void> effects;
    private final Health20 state;
    private final List<String> post;

    private PreparedRegeneration(PlayerEffects<Void> effects, PlayerStatus vitals, List<String> post) {
        this.effects = effects;
        this.state = new Health20(vitals);
        this.post = post;
    }

    public static PreparedRegeneration read(CompoundTag saved) {
        return read(saved, PlayerStatus.read(saved, MAX_HEALTH));
    }

    /** Bind to the health of the same ordinary player, not another copy from the save. */
    public static PreparedRegeneration read(CompoundTag saved, PlayerStatus vitals) {
        if (saved == null) throw new IllegalArgumentException("regeneration requires saved player state");
        var fields = saved.children();
        if (!(fields.get("Health") instanceof FloatTag health) || !(health.value() > 0F && health.value() <= MAX_HEALTH)
                || health.value() != vitals.health()
                || !emptyList(fields.get("attributes"), 10) || !emptyList(fields.get("Attributes"), 10)
                || (fields.containsKey("Glowing") && !new ByteTag((byte) 0).equals(fields.get("Glowing"))))
            throw new IllegalArgumentException("regeneration requires an ordinary 20-health save");
        var read = PlayerEffects.<Void>read(saved);
        var list = read.effects();
        var raw = fields.get("active_effects");
        if (!emptyList(raw, 10) && !raw.equals(read.write(saved).children().get("active_effects")))
            throw new IllegalArgumentException("expected one canonical saved effect chain");
        if (list.size() > 1 || list.stream().anyMatch(e -> e.kind() != MobEffects.Kind.REGENERATION
                || e.now().duration() <= 0 || e.hidden().stream().anyMatch(d -> d.duration() < 0)))
            throw new IllegalArgumentException("only finite regeneration is supported");
        var rawPost = fields.get("post_effects");
        var post = PlayerEffectPresentation.readSavedPostIds(rawPost);
        if (!emptyList(rawPost, 8) && (!(rawPost instanceof ListTag entries) || entries.elementType() != 8
                || entries.elements().size() != post.size()))
            throw new IllegalArgumentException("expected a list of saved post effect identifiers");
        return new PreparedRegeneration(read, vitals, post);
    }

    /** A frozen world still runs an admitted player's base tick; a skipped player tick does not. */
    public List<PlayerEffects.Event<Void>> tick(Pass pass) {
        return pass == Pass.NO_PLAYER_TICK ? List.of() : tickPlayer();
    }

    public List<PlayerEffects.Event<Void>> tickPlayer() {
        if (!effects.has(MobEffects.Kind.REGENERATION)) return List.of();
        var act = effects.act(0, state, 0, false, false, false);
        if (act.hurt() != PlayerEffects.Hurt.NONE) throw new AssertionError("regeneration cannot hurt the player");
        effects.end(0, act.kept(), state);
        return effects.drainEvents();
    }

    public float health() { return state.health(); }

    public PlayerEffectPresentation.Snapshot presentation() throws ProtocolException {
        return PlayerEffectPresentation.capture(effects, post, false, false);
    }

    /** The two living-effect assignments, not an entity tracker's dirty-field selection. */
    public List<Field> metadataFields() {
        return fields(effects.updateInvisibility(false));
    }

    /** Consume the effect's dirty flag only at an eligible player tracker pass. */
    public List<Field> takeDirtyMetadataAssignments() {
        var update = effects.updateDirty(false, false);
        return update == null ? List.of() : fields(update.invisibility());
    }

    private static List<Field> fields(PlayerEffects.Invisibility visibility) {
        var particles = visibility.particles();
        var color = particles.isEmpty() ? OptionalInt.empty() : OptionalInt.of(particles.getFirst().argb());
        var particleField = new Field(PlayEntityMetadata.EFFECT_PARTICLES_SLOT, new PlayEntityMetadata.EntityEffectParticles(color));
        return visibility.ambient() == null ? List.of(particleField) : List.of(particleField,
                new Field(PlayEntityMetadata.EFFECT_AMBIENCE_SLOT, new PlayEntityMetadata.Flag(visibility.ambient())));
    }

    public CompoundTag saved(CompoundTag prior) {
        var fields = new LinkedHashMap<>(prior.children());
        fields.put("Health", new FloatTag(health()));
        return writeEffects(new CompoundTag(fields));
    }

    /** The vitals owner writes Health; this adds only current active and post effects. */
    public CompoundTag writeEffects(CompoundTag prior) {
        var fields = new LinkedHashMap<>(prior.children());
        fields.put("post_effects", new ListTag(post.isEmpty() ? 0 : 8, post.stream().<Tag>map(StringTag::new).toList()));
        return effects.write(new CompoundTag(fields));
    }

    private static boolean emptyList(Tag value, int elementType) {
        return value == null || (value instanceof ListTag list && list.elements().isEmpty()
                && (list.elementType() == 0 || list.elementType() == elementType));
    }

    private record Health20(PlayerStatus vitals) implements PlayerEffects.State {
        @Override public boolean canBeAffected(MobEffects.Kind kind) { return kind == MobEffects.Kind.REGENERATION; }
        @Override public double attribute(int id) {
            if (id == 23) return MAX_HEALTH;
            throw new AssertionError("unexpected regeneration attribute " + id);
        }
        @Override public boolean hasAttributeUpdate(int id) { return false; }
        @Override public boolean takeAttributeUpdate(int id) { return false; }
        @Override public float health() { return vitals.health(); }
        @Override public void setHealth(float value) { vitals.setHealth(value, MAX_HEALTH); }

        @Override public float absorption() { throw outside(); }
        @Override public void setAbsorption(float absorption) { throw outside(); }
        @Override public void removeModifier(int id, String name) { throw outside(); }
        @Override public void addPermanentModifier(int id, String name, double amount, int operation) { throw outside(); }
        @Override public void exhaust(float amount) { throw outside(); }
        @Override public void eat(int food, float saturation) { throw outside(); }

        private AssertionError outside() { return new AssertionError("not a regeneration operation"); }
    }
}
