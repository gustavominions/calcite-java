package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBossEventPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.BossEvent.BossBarColor;
import net.minecraft.world.BossEvent.BossBarOverlay;

/** Official codec and six-operation dispatch check for the original Calx boss event fixture. */
public final class BossEventCodecOracle {
    private record View(int operation,UUID uuid,Component name,int progressBits,
                        BossBarColor color,BossBarOverlay overlay,int flags) {}
    private static final class Handler implements ClientboundBossEventPacket.Handler {
        View operation;
        public void add(UUID id,Component n,float p,BossBarColor color,BossBarOverlay overlay,boolean d,boolean m,boolean f) {
            operation=new View(0,id,n,Float.floatToRawIntBits(p),color,overlay,flags(d,m,f));
        }
        public void remove(UUID id){operation=new View(1,id,null,0,null,null,0);}
        public void updateProgress(UUID id,float p){operation=new View(2,id,null,Float.floatToRawIntBits(p),null,null,0);}
        public void updateName(UUID id,Component n){operation=new View(3,id,n,0,null,null,0);}
        public void updateStyle(UUID id,BossBarColor c,BossBarOverlay o){operation=new View(4,id,null,0,c,o,0);}
        public void updateProperties(UUID id,boolean d,boolean m,boolean f){operation=new View(5,id,null,0,null,null,flags(d,m,f));}
        private static int flags(boolean d,boolean m,boolean f){return (d?1:0)|(m?2:0)|(f?4:0);}
    }
    private static View view(ClientboundBossEventPacket packet){
        var h=new Handler();packet.dispatch(h);
        if(h.operation==null)throw new AssertionError("official packet didn't dispatch");
        return h.operation;
    }

    public static void main(String[] args)throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var codec=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(RegistriesProbe.access())).codec();
        int[] expected={0,2,4,4,5,5,5,3,1,0,2,2,2,1};
        int index=0,exact=0,semantic=0;
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(;;){
                int state;
                try{state=in.readUnsignedByte();}catch(EOFException end){break;}
                int size=in.readInt();
                check(state==4&&size>0&&size<2048,"fixture header");
                byte[] body=in.readNBytes(size);
                check(body.length==size,"complete fixture body");
                var wrapped=Unpooled.wrappedBuffer(body);var encoded=Unpooled.buffer();
                try{
                    var packet=(ClientboundBossEventPacket)codec.decode(wrapped);
                    check(!wrapped.isReadable(),"fixture has trailing bytes");
                    var decoded=view(packet);
                    check(decoded.operation()==expected[index],"official operation dispatch ordering");
                    if(index==0) check(decoded.name().getString().equals("Portal trial")&&decoded.flags()==0,"initial literal title");
                    if(index==9) check(decoded.name().getString().equals("Last gate")&&decoded.flags()==7
                            &&decoded.overlay()==BossBarOverlay.NOTCHED_10,"updated styled title and properties");
                    if(index==11||index==12)check(decoded.progressBits()==0x7fc12345,"official raw binary32 progress payload");
                    codec.encode(encoded,packet);
                    if(Arrays.equals(ByteBufUtil.getBytes(encoded),body)){
                        exact++;
                    }else{
                        check(decoded.operation()==0||decoded.operation()==3,"only text-bearing packets may canonicalize NBT order");
                        var again=(ClientboundBossEventPacket)codec.decode(encoded);
                        check(!encoded.isReadable()&&decoded.equals(view(again)),"official canonical text round trip");
                        semantic++;
                    }
                    index++;
                }finally{encoded.release();wrapped.release();}
            }
        }
        check(index==expected.length,"all official boss events tested");
        stdout.println("Official Mojang boss codec: "+exact+" exact bodies, "+semantic+" equivalent text payloads; six dispatch variants");
    }
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
}
