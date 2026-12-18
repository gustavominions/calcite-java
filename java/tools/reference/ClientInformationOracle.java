package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;

public final class ClientInformationOracle {
    private static final HexFormat HEX=HexFormat.of();
    private static final UUID ID=UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210");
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
        var client=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var configuration=ConfigurationProtocols.SERVERBOUND.codec();
        int requests=0,hats=0,metadata=0,forgets=0,normalized=0;
        for(String line:Files.readAllLines(Path.of(args[0]))){
            var row=line.split(" ");
            if(row[0].equals("v")||row[2].equals("-"))continue;
            byte[] capture=HEX.parseHex(row[2]);
            String label=row[1];
            switch(row[0]){
                case "r","c","e" -> {
                    var codec=row[0].equals("c")?configuration:server;
                    var p=round(codec,capture,row[0].equals("e")?HEX.parseHex(row[3]):capture,label);
                    check(p instanceof ServerboundClientInformationPacket,"options type "+label);
                    info(((ServerboundClientInformationPacket)p).information(),label);
                    if(row[0].equals("e"))normalized++;else requests++;
                }
                case "h" -> {
                    var p=(ClientboundPlayerInfoUpdatePacket)round(client,capture,capture,label);
                    check(p.actions().equals(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT))
                            &&p.entries().size()==1&&p.entries().getFirst().profileId().equals(ID)
                            &&p.entries().getFirst().showHat()==label.equals("revert_a"),"stock hat bit/action/subject "+label);
                    hats++;
                }
                case "m" -> {
                    var p=(ClientboundSetEntityDataPacket)round(client,capture,capture,label);
                    boolean both=!label.equals("cosmetic");
                    check(p.id()==301&&p.packedItems().size()==(both?2:1),"stock metadata subject and count");
                    if(both){
                        var arm=p.packedItems().getFirst();
                        check(arm.id()==15&&arm.serializer()==EntityDataSerializers.HUMANOID_ARM
                                &&arm.value()==HumanoidArm.LEFT,"stock arm variable-length serializer");
                    }
                    var skin=p.packedItems().getLast();
                    check(skin.id()==16&&skin.serializer()==EntityDataSerializers.BYTE
                            &&skin.value().equals((byte)(label.equals("near")||label.equals("no_profile")?63:191)),"stock skin byte");
                    metadata++;
                }
                case "f" -> {
                    var p=(ClientboundForgetLevelChunkPacket)round(client,capture,capture,label);
                    check(p.pos().x()!=0||p.pos().z()!=0,"center never forgotten");
                    forgets++;
                }
                default -> throw new AssertionError(line);
            }
        }
        check(requests==9&&hats==3&&metadata==4&&forgets==424&&normalized==1,"complete independent fixture");
        stdout.println("Official 26.4.1 client options: 440 exact packet bodies, plus one malformed-enum/boolean normalization to identical canonical bytes.");
    }

    private static <P extends Packet<?>> P round(StreamCodec<ByteBuf,P> codec,byte[] in,byte[] expected,String label){
        var source=Unpooled.wrappedBuffer(in);
        var target=Unpooled.buffer();
        try{
            var p=codec.decode(source);
            check(!source.isReadable(),"stock consumed all fields "+label);
            codec.encode(target,p);
            check(Arrays.equals(expected,ByteBufUtil.getBytes(target)),"stock reemitted body "+label);
            return p;
        }finally{
            source.release();
            target.release();
        }
    }

    private static void info(ClientInformation c,String label){
        int radius=switch(label){
            case "initial" -> 12;case "near","no_profile" -> 4;case "cosmetic" -> -128;
            case "revert_a","revert_b","cosmetic_only" -> 127;case "forced" -> -4;case "unusual" -> -1;
            default -> throw new AssertionError(label);
        };
        int skin=switch(label){
            case "initial","forced" -> 127;case "near","no_profile" -> 63;
            case "cosmetic","revert_b","cosmetic_only" -> 191;case "revert_a","unusual" -> 255;
            default -> throw new AssertionError(label);
        };
        String language=switch(label){
            case "cosmetic","revert_a","revert_b" -> "abcdefghijklmž🧭";
            case "cosmetic_only","unusual" -> "pt_br";
            default -> "en_us";
        };
        boolean unusual=label.equals("unusual");
        boolean filtered=skin>127&&!unusual;
        boolean right=skin==127||label.equals("revert_a");
        check(c.viewDistance()==radius&&c.modelCustomisation()==skin&&c.language().equals(language),"stock signed field and skin/language "+label);
        check(c.mainHand()==(right?HumanoidArm.RIGHT:HumanoidArm.LEFT)
                &&c.chatVisibility()==(skin>127?ChatVisiblity.HIDDEN:ChatVisiblity.FULL),"stock hand/visibility "+label);
        check(c.textFilteringEnabled()==filtered&&c.allowsListing()==(!filtered||label.equals("cosmetic_only"))
                &&c.chatColors()==(!filtered||label.equals("cosmetic_only"))
                &&c.particleStatus()==(unusual?ParticleStatus.DECREASED:filtered?ParticleStatus.MINIMAL:ParticleStatus.ALL),
                "stock remaining options "+label);
    }

    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
