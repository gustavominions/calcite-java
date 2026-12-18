package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Check Java-authored vectors in Mojang's unchanged 26.4.1 Play effect registry and codecs. */
public final class SoundWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        check(SoundSource.values().length == 11, "stock source count");
        var registry = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(registry)).codec();
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i = 0; i < 21; i++) {
                int n = in.readInt();
                check(n > 1 && n < 512, "sound frame size");
                byte[] bytes = in.readNBytes(n);
                check(n == bytes.length, "full sound fixture");
                var input = Unpooled.wrappedBuffer(bytes);
                var encoded = Unpooled.buffer();
                try {
                    var p = codec.decode(input);
                    switch (p) {
                        case ClientboundSoundPacket at -> {
                            check(i == 0 || i == 2 || i == 3, "positional fixture");
                            validate(i, at.getSound(), at.getSource(), at.getVolume(), at.getPitch(), at.getSeed());
                            int[] eighths = switch (i) {
                                case 0 -> new int[]{-9, 519, 0};
                                case 2 -> new int[]{-232, 0, -567};
                                default -> new int[]{Integer.MAX_VALUE, 2, Integer.MIN_VALUE};
                            };
                            check(at.getX() == eighths[0] / 8.0f && at.getY() == eighths[1] / 8.0f
                                    && at.getZ() == eighths[2] / 8.0f, "client binary32 playback coordinate conversion");
                        }
                        case ClientboundSoundEntityPacket e -> {
                            check(i == 1 || i == 4 || i == 5, "entity fixture");
                            validate(i, e.getSound(), e.getSource(), e.getVolume(), e.getPitch(), e.getSeed());
                            check(e.getId() == (i == 1 ? 300 : i == 4 ? 16384 : 0), "tracked entity ID");
                        }
                        case ClientboundStopSoundPacket s -> {
                            int category = switch (i) {
                                case 6, 8 -> -1;
                                case 7 -> 1;
                                case 9 -> 7;
                                default -> i - 10;
                            };
                            String expected = switch (i) {
                                case 8 -> "fixture:bell";
                                case 9 -> "minecraft:entity.player.levelup";
                                default -> null;
                            };
                            check(i >= 6 && (category < 0 ? s.getSource() == null : s.getSource().ordinal() == category)
                                    && (expected == null ? s.getName() == null : s.getName().toString().equals(expected)),
                                    "independent exact stop filters");
                        }
                        default -> throw new AssertionError("unexpected packet " + p);
                    }
                    codec.encode(encoded, p);
                    check(!input.isReadable() && Arrays.equals(bytes, ByteBufUtil.getBytes(encoded)), "sound byte identity " + i);
                } finally {
                    input.release(); encoded.release();
                }
            }
            check(in.read() == -1, "no unexpected fixture frames");
        }
        stdout.println("Official 26.4.1 sound codecs: 21 exact bodies, two registry IDs, four direct holders, and all source/stop filters.");
    }

    private static void validate(int i, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed) {
        String[] names = {"minecraft:block.note_block.harp", "minecraft:entity.player.levelup", "fixture:room/soft",
                "fixture:bell", "fixture:horn", "fixture:song"};
        int[] sourceIds = {4, 7, 8, 2, 9, 10};
        float[] volumes = {.75f, 1, 1.5f, 2, 0, 1};
        float[] pitches = {1.25f, .5f, 1, .125f, 1, 0};
        long[] seeds = {0xe220a8397b1dcdafL, 0x6e789e6aa1b965f4L, 123456789L, -1L, 0x06c45d188009454fL, 0xf88bb8a8724c81ecL};
        var id = sound.unwrapKey();
        check(id.isPresent() == (i < 2), "registry vs direct holder");
        check(sound.value().location().toString().equals(names[i]) && source.ordinal() == sourceIds[i]
                && volume == volumes[i] && pitch == pitches[i] && seed == seeds[i], "sound scalars " + i);
        if (i < 2) {
            check(BuiltInRegistries.SOUND_EVENT.getId(sound.value()) == (i == 0 ? 791 : 942), "registered ID without +1");
        } else {
            var range = sound.value().fixedRange();
            if (i == 3 || i == 4) check(range.orElseThrow() == (i == 3 ? 24.5f : 0), "fixed explicit range");
            else check(range.isEmpty(), "variable range");
        }
    }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
}
