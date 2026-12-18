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
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundInitializeBorderPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderLerpSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderSizePacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDelayPacket;
import net.minecraft.network.protocol.game.ClientboundSetBorderWarningDistancePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.border.WorldBorder;

public final class BorderWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var codec=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var border=new WorldBorder();
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(int i=0;i<16;i++){
                int n=in.readInt();check(n>1&&n<128,"bounded frame");
                byte[] b=in.readNBytes(n);check(b.length==n,"complete frame");
                var body=Unpooled.wrappedBuffer(b);var enc=Unpooled.buffer();var state=Unpooled.buffer();
                try{
                    var p=codec.decode(body);
                    var projected=apply(i,p,border);
                    codec.encode(enc,p);
                    check(!body.isReadable()&&Arrays.equals(b,ByteBufUtil.getBytes(enc)),"exact official decode/re-encode "+i);
                    if(projected!=null){
                        codec.encode(state,projected);
                        check(Arrays.equals(b,ByteBufUtil.getBytes(state)),"exact stock world-border producer "+i);
                    }
                    if(i==5){
                        border.tick();border.tick();
                        check(border.getSize()==320&&border.getLerpTarget()==80&&border.getLerpTime()==6,
                                "two real ticks of original-sized shrink");
                    }
                    if(i==10){
                        for(int nTicks=0;nTicks<4;nTicks++)border.tick();
                        check(border.getSize()==32&&border.getLerpTime()==0,"center update did not cancel four-tick shrink");
                        check(border.getWarningTime()==128&&border.getWarningBlocks()==2_000_000,
                                "warnings survived size/center transitions");
                    }
                }finally{body.release();enc.release();state.release();}
            }
            check(in.read()==-1,"all border fixture bytes consumed");
        }
        stdout.println("Official 26.4.1 border: 15 exact updates and unchanged initialize; 12 matching stock state projections.");
    }
    private static Packet<ClientGamePacketListener> apply(int i,Packet<?> packet,WorldBorder border){
        return switch(packet){
            case ClientboundInitializeBorderPacket initial -> {
                check(i==0&&initial.getLerpTime()==0&&initial.getOldSize()==512&&initial.getNewSize()==512,
                        "initial static size");
                border.setCenter(initial.getNewCenterX(),initial.getNewCenterZ());
                border.setAbsoluteMaxSize(initial.getNewAbsoluteMaxSize());
                border.setWarningTime(initial.getWarningTime());border.setWarningBlocks(initial.getWarningBlocks());
                border.setSize(initial.getNewSize());
                yield new ClientboundInitializeBorderPacket(border);
            }
            case ClientboundSetBorderCenterPacket c -> {
                check((i==1&&Double.doubleToRawLongBits(c.getNewCenterX())==Long.MIN_VALUE&&c.getNewCenterZ()==19.5)
                        ||(i==10&&c.getNewCenterX()==-123.5&&c.getNewCenterZ()==.125&&border.getLerpTime()==4),
                        "center exact and independent from current interpolation");
                border.setCenter(c.getNewCenterX(),c.getNewCenterZ());
                yield new ClientboundSetBorderCenterPacket(border);
            }
            case ClientboundSetBorderWarningDelayPacket w -> {
                if(i==13){check(w.getWarningDelay()==-1,"signed warning delay");yield null;}
                check(i==2&&w.getWarningDelay()==128,"raw warning time");
                border.setWarningTime(w.getWarningDelay());
                yield new ClientboundSetBorderWarningDelayPacket(border);
            }
            case ClientboundSetBorderWarningDistancePacket w -> {
                if(i==14){check(w.getWarningBlocks()==Integer.MIN_VALUE,"signed warning distance");yield null;}
                check(i==3&&w.getWarningBlocks()==2_000_000,"raw warning distance");
                border.setWarningBlocks(w.getWarningBlocks());
                yield new ClientboundSetBorderWarningDistancePacket(border);
            }
            case ClientboundSetBorderSizePacket s -> {
                if(i==12){check(Double.doubleToRawLongBits(s.getSize())==0x7ff800000000125aL,"raw NaN");yield null;}
                check(s.getSize()==switch(i){case 4->400;case 7->320;case 8->64;case 11->32;
                            default->throw new AssertionError("unexpected static size");},"static diameter state");
                if(i==7){
                    border.lerpSizeBetween(border.getSize(),s.getSize(),64,1002);
                    check(border.getLerpTime()==0,"equal-size request has no motion");
                }else border.setSize(s.getSize());
                yield new ClientboundSetBorderSizePacket(border);
            }
            case ClientboundSetBorderLerpSizePacket s -> {
                if(i==15){check(s.getLerpTime()==Long.MIN_VALUE,"signed long timing fixture");yield null;}
                check(s.getOldSize()==border.getSize(),"lerp restarts at current diameter");
                check(switch(i){
                    case 5 -> s.getNewSize()==80&&s.getLerpTime()==8;
                    case 6 -> s.getNewSize()==960&&s.getLerpTime()==4_294_967_313L;
                    case 9 -> s.getNewSize()==32&&s.getLerpTime()==4;
                    default -> false;
                },"duration and target of actual motion");
                border.lerpSizeBetween(s.getOldSize(),s.getNewSize(),s.getLerpTime(),i==5?1000:1002);
                yield new ClientboundSetBorderLerpSizePacket(border);
            }
            default -> throw new AssertionError("unexpected border packet");
        };
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
