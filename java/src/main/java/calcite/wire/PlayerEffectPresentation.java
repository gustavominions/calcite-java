package calcite.wire;

// Presentation from pinned Calcite's sendActivePlayerEffects and updateDirtyEffects (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.List;

/** Read-only projection from an already accepted effects state. Not a player owner or a packet sender. */
public final class PlayerEffectPresentation {
    private PlayerEffectPresentation() {}

    public record Appearance(boolean invisible, boolean glowing, List<MobEffects.Particle> particles, Boolean ambient) {
        public Appearance { particles = List.copyOf(particles); }

        /** Only the effect-dependent bits, to be combined with the other Minecraft shared flags. */
        public int metadataEffectBits() { return (invisible ? 32 : 0) | (glowing ? 64 : 0); }

        /** The corresponding bits of Calcite's plugin entity snapshot, not Minecraft metadata. */
        public int pluginAbiEffectBits() { return (invisible ? 16 : 0) | (glowing ? 32 : 0); }
    }

    public record Snapshot(List<PlayPreChunkJoin.ActiveEffect> active, List<String> post, Appearance appearance) {
        public Snapshot {
            active = List.copyOf(active);
            post = List.copyOf(post);
        }
    }

    /** Uses current effects in owner's order; the hidden chain only belongs to the simulation. */
    public static Snapshot capture(PlayerEffects<?> effects, List<String> post, boolean spectator, boolean savedGlowing)
            throws ProtocolException {
        var ids = new ArrayList<String>(post.size());
        for (String id : post) ids.add(ConfigurationPackets.id(id));

        var active = effects.effects().stream().map(effect -> {
            var now = effect.now();
            return new PlayPreChunkJoin.ActiveEffect(effect.kind().id(), now.amplifier(), now.duration(),
                    now.ambient(), now.visible(), now.showIcon());
        }).toList();
        var visibility = effects.updateInvisibility(spectator);
        return new Snapshot(active, ids, new Appearance(visibility.invisible(),
                effects.has(MobEffects.Kind.GLOWING) || savedGlowing, visibility.particles(), visibility.ambient()));
    }

    /** The saved post list reads all identifiers, in order, or none when an entry is invalid. */
    public static List<String> readSavedPostIds(Tag tag) {
        if (!(tag instanceof ListTag list)) return List.of();
        var ids = new ArrayList<String>(list.elements().size());
        for (Tag entry : list.elements()) {
            if (!(entry instanceof StringTag name)) return List.of();
            try {
                ids.add(ConfigurationPackets.id(name.value()));
            } catch (ProtocolException badIdentifier) {
                return List.of();
            }
        }
        return List.copyOf(ids);
    }
}
