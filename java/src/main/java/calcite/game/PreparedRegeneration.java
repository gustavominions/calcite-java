package calcite.game;

// Detached finite regeneration from pinned Calcite's PlayerEffects and player base tick (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.ProtocolException;
import java.util.LinkedHashMap;
import java.util.List;

/** The finite regeneration chain for a prepared, ordinary 20-health player. Not a live player owner. */
public final class PreparedRegeneration {
    public enum Pass { NO_PLAYER_TICK, NORMAL, WORLD_FROZEN }

    private final PlayerEffects<Void> effects;
    private final Health20 state;
    private final List<String> post;

    private PreparedRegeneration(PlayerEffects<Void> effects, float health, List<String> post) {
        this.effects = effects;
        this.state = new Health20(health);
        this.post = post;
    }

    /** Rejects state that would need an attribute, damage, spectator, raid, or food owner. */
    public static PreparedRegeneration read(CompoundTag saved) {
        var fields = saved.children();
        if (!(fields.get("Health") instanceof FloatTag health) || !(health.value() > 0F && health.value() <= 20F)
                || nonempty(fields.get("attributes")) || nonempty(fields.get("Attributes"))
                || (fields.containsKey("Glowing") && !new ByteTag((byte) 0).equals(fields.get("Glowing"))))
            throw new IllegalArgumentException("regeneration requires an ordinary 20-health save");
        var read = PlayerEffects.<Void>read(saved);
        var list = read.effects();
        if (nonempty(fields.get("active_effects")) && list.isEmpty())
            throw new IllegalArgumentException("unreadable active effect list");
        if (list.size() > 1 || list.stream().anyMatch(e -> e.kind() != MobEffects.Kind.REGENERATION
                || e.now().duration() <= 0 || e.hidden().stream().anyMatch(d -> d.duration() < 0)))
            throw new IllegalArgumentException("only finite regeneration is supported");
        return new PreparedRegeneration(read, health.value(), PlayerEffectPresentation.readSavedPostIds(fields.get("post_effects")));
    }

    /** A frozen world still runs an admitted player's base tick; a skipped player tick does not. */
    public List<PlayerEffects.Event<Void>> tick(Pass pass) {
        if (pass == Pass.NO_PLAYER_TICK || !effects.has(MobEffects.Kind.REGENERATION)) return List.of();
        var act = effects.act(0, state, 0, false, false, false);
        if (act.hurt() != PlayerEffects.Hurt.NONE) throw new AssertionError("regeneration cannot hurt the player");
        effects.end(0, act.kept(), state);
        return effects.drainEvents();
    }

    public float health() { return state.health(); }

    public PlayerEffectPresentation.Snapshot presentation() throws ProtocolException {
        return PlayerEffectPresentation.capture(effects, post, false, false);
    }

    public CompoundTag saved(CompoundTag prior) {
        var fields = new LinkedHashMap<>(prior.children());
        fields.put("Health", new FloatTag(health()));
        fields.put("post_effects", new ListTag(post.isEmpty() ? 0 : 8, post.stream().<Tag>map(StringTag::new).toList()));
        return effects.write(new CompoundTag(fields));
    }

    private static boolean nonempty(Tag value) {
        return value != null && !(value instanceof ListTag list && list.elements().isEmpty());
    }

    private static final class Health20 implements PlayerEffects.State {
        private float health;

        Health20(float health) { this.health = health; }

        @Override public boolean canBeAffected(MobEffects.Kind kind) { return kind == MobEffects.Kind.REGENERATION; }
        @Override public double attribute(int id) {
            if (id == 23) return 20;
            throw new AssertionError("unexpected regeneration attribute " + id);
        }
        @Override public boolean hasAttributeUpdate(int id) { return false; }
        @Override public boolean takeAttributeUpdate(int id) { return false; }
        @Override public float health() { return health; }
        @Override public void setHealth(float value) { health = value; }

        @Override public float absorption() { throw outside(); }
        @Override public void setAbsorption(float absorption) { throw outside(); }
        @Override public void removeModifier(int id, String name) { throw outside(); }
        @Override public void addPermanentModifier(int id, String name, double amount, int operation) { throw outside(); }
        @Override public void exhaust(float amount) { throw outside(); }
        @Override public void eat(int food, float saturation) { throw outside(); }

        private AssertionError outside() { return new AssertionError("not a regeneration operation"); }
    }
}
