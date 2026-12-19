package calcite.rig.vanilla;

import calcite.wire.PlayParticlePackets.Layout;
import calcite.wire.PlayParticlePackets.Type;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.EntityPositionSource;

public final class ParticleWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var registry = BuiltInRegistries.PARTICLE_TYPE;
        check(registry.size() == Type.values().length, "stock registry size");
        int simple = 0;
        for (var t : Type.values()) {
            var holder = registry.get(t.ordinal()).orElseThrow();
            check(t.key().equals(holder.key().identifier().toString()), "official ID " + t.ordinal());
            check((holder.value() instanceof SimpleParticleType) == (t.layout() == Layout.SIMPLE), "official options shape " + t);
            if (t.layout() == Layout.SIMPLE) simple++;
        }
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var order = new ArrayList<>(List.of(Type.FLAME,Type.SMOKE,Type.FIREFLY,
                Type.BLOCK,Type.BLOCK_MARKER,Type.FALLING_DUST,Type.DUST_PILLAR,Type.BLOCK_CRUMBLE,
                Type.GEYSER,Type.GEYSER_PLUME,Type.GEYSER_BASE,Type.GEYSER_POOF,Type.DRAGON_BREATH,
                Type.DUST,Type.DUST_COLOR_TRANSITION,Type.EFFECT,Type.INSTANT_EFFECT,
                Type.ENTITY_EFFECT,Type.TINTED_LEAVES,Type.FLASH,Type.VIBRATION,Type.TRAIL,Type.SHRIEK,
                Type.SCULK_CHARGE,Type.CURRENT_DOWN,Type.BUBBLE_COLUMN_UP,Type.VIBRATION));
        for (var t : Type.values()) if(t.layout() == Layout.SIMPLE) order.add(t);
        int[] counts = {0,17,250,1,1,1,1,1,2,2,2,2,3,3,4,4,5,6,6,6,7,8,9,10,10,10,1};
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i = 0; i < order.size(); i++) {
                int n = in.readInt(); check(n > 32 && n < 256, "bounded fixture");
                byte[] bytes = in.readNBytes(n); check(bytes.length == n, "frame complete");
                var wrap = Unpooled.wrappedBuffer(bytes); var encoded = Unpooled.buffer();
                try {
                    var p = (ClientboundLevelParticlesPacket)codec.decode(wrap);
                    var t = order.get(i);
                    check(registry.getId(p.particle().getType()) == t.ordinal(), "particle registry fixture " + i);
                    check(p.x() == -1.25 && p.y() == 64.5 && p.z() == 3.125
                                    && p.xDist() == .25f && p.yDist() == .5f && p.zDist() == -.75f
                                    && p.xMaxSpeed() == .125f && p.yMaxSpeed() == .375f && p.zMaxSpeed() == -.625f,
                            "exact position and independent spread/speed axes " + i);
                    check(p.overrideLimiter() == (i == 1 || i == 2 || i == 13)
                            && p.alwaysShow() == (i == 2) && p.count() == (i < counts.length ? counts[i] : 0)
                            && p.randomizationType().ordinal() == (i == 1 || i == 2 ? i : 0),
                            "count, independent flags and randomization " + i);
                    options(i, t, p.particle());
                    codec.encode(encoded, p);
                    check(!wrap.isReadable() && Arrays.equals(bytes, ByteBufUtil.getBytes(encoded)),
                            "official byte round trip particle " + i + " " + t.key());
                } finally { wrap.release(); encoded.release(); }
            }
            check(in.read() == -1, "no unexpected frames");
        }
        stdout.println("Official 26.4.1 particles: " + registry.size() + " exact stock IDs, 27 native and "
                + simple + " exhaustive simple packet bodies re-emitted unchanged.");
    }
    private static void options(int i, Type t, ParticleOptions p) {
        boolean ok = switch (t.layout()) {
            case SIMPLE -> p instanceof SimpleParticleType;
            case BLOCK -> p instanceof BlockParticleOption q && q.getState() == Blocks.STONE.defaultBlockState();
            case INTEGER -> p instanceof GeyserParticleOptions q && q.waterBlocks() == (i == 8 ? 4 : 2);
            case GEYSER_IMPULSE -> p instanceof GeyserBaseParticleOptions q
                    && q.waterBlocks() == (i == 10 ? 5 : 2) && q.burstImpulseBase() == (i == 10 ? .5f : .125f);
            case SPELL -> p instanceof SpellParticleOption q && q.getPower() == (i == 15 ? 1f : .75f);
            case DUST -> p instanceof DustParticleOptions q && q.getScale() == 1.25f;
            case DUST_TRANSITION -> p instanceof DustColorTransitionOptions q && q.getScale() == 2.5f;
            case COLOR -> p instanceof ColorParticleOption q && q.getBlue() == 1.0f;
            case VIBRATION -> p instanceof VibrationParticleOption q && (i==26
                    ? q.getArrivalInTicks()==145 && q.getDestination() instanceof EntityPositionSource
                    : q.getArrivalInTicks()==101 && q.getDestination() instanceof BlockPositionSource source
                            && source.pos().equals(new BlockPos(-8,-4,19)));
            case TRAIL -> p instanceof TrailParticleOption q && q.duration() == 47 && q.color() == 0x00998877
                    && q.target().x() == 10.125 && q.target().y() == 73.75 && q.target().z() == -11.5;
            case SHRIEK -> p instanceof ShriekParticleOption q && q.getDelay() == 130;
            case DECIMAL -> switch (t) {
                case DRAGON_BREATH -> p instanceof PowerParticleOption q && q.getPower() == .75f;
                case SCULK_CHARGE -> p instanceof SculkChargeParticleOptions q && q.roll() == -.25f;
                case CURRENT_DOWN -> p instanceof WaterCurrentDownParticleOptions q && q.radius() == .5f;
                case BUBBLE_COLUMN_UP -> p instanceof BubbleColumnUpParticleOptions q && q.popChance() == .25f;
                default -> false;
            };
            case ITEM_TEMPLATE -> false;
        };
        check(ok, "typed official options " + i + " (" + t.key() + ")");
    }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}
