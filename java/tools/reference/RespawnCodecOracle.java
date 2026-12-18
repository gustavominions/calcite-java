package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetExperiencePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.server.Bootstrap;

/** Independent official 779 fields, canonical bytes and command bounds. */
public final class RespawnCodecOracle {
    public static void main(String[] args)throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var decoration=RegistryFriendlyByteBuf.decorator(RegistriesProbe.access());
        var cb=GameProtocols.CLIENTBOUND_TEMPLATE.bind(decoration).codec();
        var context=new GameProtocols.Context() {
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        };
        var sb=GameProtocols.SERVERBOUND_TEMPLATE.bind(decoration,context).codec();
        int clientbound=0,serverbound=0,denied=0,respawns=0,experience=0;
        String[] dimensions={"minecraft:overworld","minecraft:overworld","fixture:deep","minecraft:the_nether"};
        int[] flags={0,1,3,130};

        try(var stream=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(;;){
                int dir;
                try{dir=stream.readUnsignedByte();}catch(EOFException end){break;}
                int length=stream.readInt();
                check(length>0&&length<2048,"sane fixture size");
                var canonical=stream.readNBytes(length);
                check(canonical.length==length,"complete fixture");
                var in=Unpooled.wrappedBuffer(canonical);var out=Unpooled.buffer();
                try{
                    switch(dir){
                        case 0 -> {
                            var packet=cb.decode(in);
                            if(packet instanceof ClientboundRespawnPacket respawn){
                                var info=respawn.commonPlayerSpawnInfo();
                                check(info.dimension().identifier().toString().equals(dimensions[respawns]),"dimension name");
                                check(Byte.toUnsignedInt(respawn.dataToKeep())==flags[respawns],"opaque keep mask");
                                check(respawn.shouldKeep((byte)1)==((flags[respawns]&1)!=0),"attributes keep bit");
                                check(respawn.shouldKeep((byte)2)==((flags[respawns]&2)!=0),"entity data keep bit");
                                if(respawns==0){
                                    var death=info.lastDeathLocation().orElseThrow();
                                    check(death.dimension().identifier().toString().equals("minecraft:the_nether")
                                            &&death.pos().getX()==-30000000&&death.pos().getY()==-63&&death.pos().getZ()==29999999,
                                            "signed last death location");
                                }
                                if(respawns==2)check(info.portalCooldown()==301&&info.seaLevel()==-128&&info.isFlat(),"dimension fields");
                                respawns++;
                            }
                            if(packet instanceof ClientboundSetExperiencePacket xp){
                                if(experience==1)check(xp.getExperienceLevel()==260&&xp.getTotalExperience()==90001
                                        &&xp.getExperienceProgress()==.6875f,"official experience level/total");
                                experience++;
                            }
                            cb.encode(out,packet);clientbound++;
                        }
                        case 1 -> {
                            var command=(ServerboundClientCommandPacket)sb.decode(in);
                            check(command.getAction().ordinal()==serverbound,"official action order");
                            sb.encode(out,command);serverbound++;
                        }
                        case 2 -> {
                            try{sb.decode(in);}
                            catch(RuntimeException failure){
                                Throwable cause=failure;
                                while(cause!=null&&!(cause instanceof IndexOutOfBoundsException))cause=cause.getCause();
                                check(cause!=null,"Mojang command must fail on bounds, not another reason");
                                denied++;continue;
                            }
                            throw new AssertionError("Mojang accepted invalid action");
                        }
                        default -> throw new AssertionError("invalid fixture direction");
                    }
                    check(!in.isReadable(),"complete packet");
                    check(Arrays.equals(canonical,ByteBufUtil.getBytes(out)),"canonical official round trip");
                }finally{out.release();in.release();}
            }
        }
        check(clientbound==10&&serverbound==3&&denied==3&&respawns==4&&experience==3,"fixture accounting");
        stdout.println("Official Mojang respawn codec: "+clientbound+" exact clientbound, "+serverbound
                +" exact serverbound and "+denied+" out-of-bounds actions rejected");
    }
    private static void check(boolean condition,String why){if(!condition)throw new AssertionError(why);}
}
