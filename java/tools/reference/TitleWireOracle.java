package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundClearTitlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;

public final class TitleWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout = System.out;
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (int i = 0; i < 12; i++) {
                int n = in.readInt(); check(n > 1 && n < 512, "small title frame");
                byte[] b = in.readNBytes(n); check(b.length == n, "complete title body");
                var body = Unpooled.wrappedBuffer(b); var encode = Unpooled.buffer();
                try {
                    var p = codec.decode(body);
                    switch (p) {
                        case ClientboundSetTitleTextPacket title -> check((i == 2 || i == 4)
                                && title.text().getString().equals("Trial complete")
                                && title.text().getStyle().isBold()
                                && title.text().getStyle().getColor().getValue() == 0xffaa00,"styled title");
                        case ClientboundSetSubtitleTextPacket sub -> check(i == 1
                                ? sub.text().getString().equals("Nørth 🧭")
                                : i == 6 && sub.text().getString().isEmpty(),"subtitle versus absence");
                        case ClientboundSetActionBarTextPacket action -> {
                            check(i == 10 && action.text().getContents() instanceof TranslatableContents,"translation");
                            var translated = (TranslatableContents)action.text().getContents();
                            var a = translated.getArgs();
                            check(a.length == 1 && translated.getKey().equals("fixture.toast")
                                    && (a[0] instanceof Component c ? c.getString().equals("2/3") : a[0].equals("2/3")),
                                    "unchanged translation key and supplied argument");
                        }
                        case ClientboundClearTitlesPacket clear -> check((i == 8 || i == 9)
                                && clear.shouldResetTimes() == (i == 9),"clear versus reset");
                        case ClientboundSetTitlesAnimationPacket times -> {
                            int[] expected = switch(i) {
                                case 0 -> new int[]{10,70,20};
                                case 3 -> new int[]{1,3,7};
                                case 5 -> new int[]{0,0,0};
                                case 7 -> new int[]{0,Integer.MAX_VALUE,0};
                                case 11 -> new int[]{-1,Integer.MIN_VALUE,Integer.MAX_VALUE};
                                default -> throw new AssertionError("unexpected timing " + i);
                            };
                            check(times.getFadeIn() == expected[0] && times.getStay() == expected[1]
                                    && times.getFadeOut() == expected[2],"signed timing at " + i);
                        }
                        default -> throw new AssertionError("wrong title packet type " + p);
                    }
                    codec.encode(encode,p);
                    check(!body.isReadable() && Arrays.equals(b,ByteBufUtil.getBytes(encode)),"official byte identity " + i);
                } finally { body.release(); encode.release(); }
            }
            check(in.read() == -1,"all title fixtures consumed");
        }
        stdout.println("Official 26.4.1 titles: 12 exact bodies; styled/translated text, empty subtitle, independent reset and signed timing.");
    }
    private static void check(boolean ok,String why) { if(!ok)throw new AssertionError(why); }
}
