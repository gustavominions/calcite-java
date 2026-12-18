package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;

public final class SavedSignedChatControlOracle {
    public static void main(String[] args)throws Exception{
        var stdout=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var play=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        int count=0;
        for(String line:Files.readAllLines(Path.of(args[0]))){
            var row=line.split(" ");
            var raw=HexFormat.of().parseHex(row[1]);
            var in=Unpooled.wrappedBuffer(raw);
            var out=Unpooled.buffer();
            try{
                var packet=play.decode(in);
                var content=packet instanceof ClientboundSystemChatPacket system?system.content():
                        ((ClientboundDisconnectPacket)packet).reason();
                var text=(TranslatableContents)content.getContents();
                if(!text.getKey().equals(row[0])||in.isReadable())throw new AssertionError(row[0]);
                play.encode(out,packet);
                if(!Arrays.equals(raw,ByteBufUtil.getBytes(out)))throw new AssertionError("stock re-emission differs: "+row[0]);
                count++;
            }finally{
                in.release();out.release();
            }
        }
        if(count!=4)throw new AssertionError("unverified signed-chat controls");
        stdout.println("Official 26.4.1 signed-chat controls: exact independent re-emission of three native notices and one disconnect.");
    }
}
