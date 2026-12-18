package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.sounds.SoundSource;

public final class BlockEventWireOracle {
    public static void main(String[] args)throws Exception{
        var stdout=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var protocol=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        int blocks=0,sounds=0;
        for(String line:Files.readAllLines(Path.of(args[0]))){
            var row=line.split(" ");
            if(row[0].equals("d")||row[0].equals("n"))continue;
            String label=row[1];
            byte[] capture=HexFormat.of().parseHex(row[2]);
            var input=Unpooled.wrappedBuffer(capture);
            var output=Unpooled.buffer();
            try{
                var packet=protocol.decode(input);
                if(packet instanceof ClientboundBlockEventPacket block){
                    check(row[0].equals("b"),"expected clientbound block event");
                    block(block,label);
                    blocks++;
                }else if(packet instanceof ClientboundSoundPacket sound){
                    check(row[0].equals("s"),"expected clientbound sound");
                    sound(sound,label);
                    sounds++;
                }else throw new AssertionError(packet);
                protocol.encode(output,packet);
                check(!input.isReadable()&&Arrays.equals(capture,ByteBufUtil.getBytes(output)),"exact stock body "+label);
            }finally{
                input.release();
                output.release();
            }
        }
        check(blocks==8&&sounds==5,"complete official block event witness");
        stdout.println("Official 26.4.1 block events: 8 exact registry-backed block bodies and 5 exact companion sounds.");
    }

    private static void block(ClientboundBlockEventPacket b,String label){
        var stock=BuiltInRegistries.BLOCK.getKey(b.getBlock()).toString();
        if(label.equals("note")){
            check(stock.equals("minecraft:note_block")&&b.getPos().equals(new BlockPos(4,-60,18))&&b.getB0()==0&&b.getB1()==0,"note event fields");
        }else if(label.startsWith("chest_")){
            int count=switch(label){
                case "chest_first","chest_still_open" -> 1;
                case "chest_second" -> 2;
                case "chest_last" -> 0;
                default -> throw new AssertionError(label);
            };
            check(stock.equals("minecraft:chest")&&b.getPos().equals(new BlockPos(8,-60,12))
                    &&b.getB0()==1&&b.getB1()==count,"chest viewer count "+label);
        }else if(label.equals("wire_extreme")){
            check(stock.equals("minecraft:piston")&&b.getPos().equals(new BlockPos(-33554432,-2048,33554431))
                    &&b.getB0()==255&&b.getB1()==0,"raw unsigned event and signed position");
        }else{
            int x=switch(label){
                case "piston_first" -> 0;case "piston_second" -> 2;default -> throw new AssertionError(label);
            };
            check(stock.equals("minecraft:piston")&&b.getPos().equals(new BlockPos(x,-60,2))
                    &&b.getB0()==0&&b.getB1()==3,"stock piston extension direction");
        }
    }

    private static void sound(ClientboundSoundPacket s,String label){
        var stock=s.getSound().unwrapKey().orElseThrow().identifier().toString();
        switch(label){
            case "note" -> check(stock.equals("minecraft:block.note_block.harp")&&s.getSource()==SoundSource.RECORDS
                    &&s.getX()==4.5&&s.getY()==-59.5&&s.getZ()==18.5&&s.getVolume()==3f
                    &&Float.floatToRawIntBits(s.getPitch())==0x3f3fc887,"stock note sound");
            case "chest_first","chest_last" -> check(stock.equals(label.equals("chest_first")?"minecraft:block.chest.open":"minecraft:block.chest.close")
                    &&s.getSource()==SoundSource.BLOCKS&&s.getX()==8.5&&s.getY()==-59.5&&s.getZ()==12.5,"stock chest sound");
            case "piston_first","piston_second" -> check(stock.equals("minecraft:block.piston.extend")
                    &&s.getSource()==SoundSource.BLOCKS&&s.getX()==(label.equals("piston_first")?0.5:2.5)
                    &&s.getY()==-59.5&&s.getZ()==2.5,"stock piston sound");
            default -> throw new AssertionError(label);
        }
    }

    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
