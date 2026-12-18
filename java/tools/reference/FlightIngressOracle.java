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
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.server.Bootstrap;

public final class FlightIngressOracle {
    public static void main(String[] args)throws Exception{
        var stdout=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var context=new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        };
        var server=GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access),context).codec();
        int count=0,direct=0;
        for(String line:Files.readAllLines(Path.of(args[0]))){
            var row=line.split(" ");
            int flags=Integer.parseInt(row[0]);
            byte[] body=HexFormat.of().parseHex(row[1]);
            var input=Unpooled.wrappedBuffer(body);
            var out=Unpooled.buffer();
            try{
                var request=(ServerboundPlayerAbilitiesPacket)server.decode(input);
                if(input.isReadable()||request.isFlying()!=Boolean.parseBoolean(row[3]))throw new AssertionError(line);
                server.encode(out,request);
                byte[] expected={body[0],(byte)(flags&2)};
                byte[] encoded=ByteBufUtil.getBytes(out);
                if(!Arrays.equals(expected,encoded))throw new AssertionError("stock canonical normalization: "+line);
                if(Arrays.equals(encoded,body))direct++;
                count++;
            }finally{
                input.release();
                out.release();
            }
        }
        if(count!=256||direct!=2)throw new AssertionError("incomplete stock ability oracle");
        stdout.println("Official 26.4.1 player abilities: two direct packet matches and 254 unknown-bit cases accepted then canonically masked.");
    }
}
