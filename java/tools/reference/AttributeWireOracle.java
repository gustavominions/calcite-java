package calcite.rig.vanilla;

import calcite.wire.PlayAttributePackets;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;

/** Independent stock Mojang attribute registry and canonical packet bytes. */
public final class AttributeWireOracle {
    public static void main(String[] args)throws Exception{
        var stdout=System.out;
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var registry=BuiltInRegistries.ATTRIBUTE;
        var names=PlayAttributePackets.pinnedNames();
        if(registry.size()!=names.size())throw new AssertionError("official attribute ID count");
        for(int id=0;id<names.size();id++){
            String name=registry.get(id).orElseThrow().key().identifier().toString();
            if(!name.equals(names.get(id)))throw new AssertionError("official attribute "+id+": "+name+" != "+names.get(id));
        }
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        int cases=0;
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(;;){
                int n;
                try{n=in.readInt();}catch(EOFException eof){break;}
                if(n<1||n>65536)throw new AssertionError("unexpected fixture size");
                byte[] bytes=in.readNBytes(n);
                if(bytes.length!=n)throw new AssertionError("fixture truncated");
                var body=Unpooled.wrappedBuffer(bytes);var encoded=Unpooled.buffer();
                try{
                    if(cases==6){
                        // This fixture is for a hypothetical modded registry. Stock 26.4.1
                        // must reject it; its exact bytes are checked only with original Calx.
                        try{codec.decode(body);}
                        catch(RuntimeException exception){
                            Throwable t=exception;
                            boolean found=false;
                            while(t!=null){
                                if(t.getMessage()!=null&&t.getMessage().contains("200")){found=true;break;}
                                t=t.getCause();
                            }
                            if(!found)throw new AssertionError("wrong cause for unknown stock attribute ID",exception);
                            cases++;continue;
                        }
                        throw new AssertionError("stock registry accepted modded ID 200");
                    }
                    var packet=(ClientboundUpdateAttributesPacket)codec.decode(body);
                    if(cases==0&&Double.doubleToRawLongBits(packet.getValues().getLast().base())!=Long.MIN_VALUE)
                        throw new AssertionError("official double signed zero");
                    if(cases==5){
                        var values=packet.getValues();
                        if(!values.getFirst().attribute().unwrapKey().orElseThrow().identifier().toString().equals("minecraft:bounciness")
                                ||!values.getLast().attribute().unwrapKey().orElseThrow().identifier().toString().equals("minecraft:attack_speed"))
                            throw new AssertionError("official decode of swapped registry IDs");
                    }
                    codec.encode(encoded,packet);
                    if(body.isReadable()||!Arrays.equals(bytes,ByteBufUtil.getBytes(encoded)))
                        throw new AssertionError("official round trip differs at fixture "+cases);
                    cases++;
                }finally{encoded.release();body.release();}
            }
        }
        if(cases!=7)throw new AssertionError("fixture accounting");
        stdout.println("Official attributes: "+names.size()+" exact built-in IDs, 6 exact packet bodies, modded ID 200 rejected");
    }
}
