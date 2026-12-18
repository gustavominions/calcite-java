package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignTextSlot;

public final class SignWireOracle {
    private static final BlockPos OAK=new BlockPos(-17,-51,136),HANGING=new BlockPos(300,81,-301),STATUE=new BlockPos(2,72,4);
    public static void main(String[] args)throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var context=new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        };
        var client=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var server=GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access),context).codec();
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(int i=0;i<10;i++){
                boolean toClient=in.readBoolean();
                int n=in.readInt();check(n>1&&n<8192,"small frame");
                byte[] b=in.readNBytes(n);check(n==b.length,"complete frame");
                var body=Unpooled.wrappedBuffer(b);var enc=Unpooled.buffer();
                try{
                    if(toClient){
                        var p=client.decode(body);
                        switch(p){
                            case ClientboundBlockUpdatePacket u -> {
                                check((i==0&&u.getPos().equals(OAK)&&u.getBlockState()==Blocks.OAK_SIGN.defaultBlockState()
                                        &&Block.getId(u.getBlockState())==6908)||(i==4&&u.getPos().equals(HANGING)
                                        &&u.getBlockState()==Blocks.OAK_HANGING_SIGN.defaultBlockState()
                                        &&Block.getId(u.getBlockState())==7552),"editor preceding visible state");
                            }
                            case ClientboundOpenSignEditorPacket editor -> {
                                check((i==1&&editor.pos().equals(OAK)&&editor.slot()==SignTextSlot.FRONT)
                                        ||(i==5&&editor.pos().equals(HANGING)&&editor.slot()==SignTextSlot.BACK),"native editor sides");
                            }
                            case ClientboundBlockEntityDataPacket block -> validateUpdate(i,block);
                            default -> throw new AssertionError("unexpected sign clientbound packet");
                        }
                        client.encode(enc,p);
                    }else{
                        var request=(ServerboundSignUpdatePacket)server.decode(body);
                        check(request.lines().size()==4,"four sign lines");
                        switch(i){
                            case 2 -> check(request.pos().equals(OAK)&&request.slot()==SignTextSlot.FRONT
                                    &&request.lines().equals(List.of("§aGuides","Nørth 🧭","","Shore")),"raw front text");
                            case 6 -> check(request.pos().equals(HANGING)&&request.slot()==SignTextSlot.BACK
                                    &&request.lines().equals(List.of("Rear","South","Entry","")),"raw back text");
                            case 9 -> check(request.pos().equals(OAK)&&request.slot()==SignTextSlot.BACK
                                    &&request.lines().getFirst().equals("x".repeat(382)+"🧭")
                                    &&request.lines().getFirst().length()==384,"maximum UTF-16 line");
                            default -> throw new AssertionError("unexpected sign submission frame");
                        }
                        server.encode(enc,request);
                    }
                    check(!body.isReadable()&&Arrays.equals(b,ByteBufUtil.getBytes(enc)),"exact stock sign bytes "+i);
                }finally{body.release();enc.release();}
            }
            check(in.read()==-1,"all sign fixtures");
        }
        stdout.println("Official 26.4.1 sign/block data: 10 exact bodies, two actual sign states, side ordering and typed compound payloads.");
    }
    private static void validateUpdate(int i,ClientboundBlockEntityDataPacket block){
        var kind=BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(block.getType()).toString();
        var tag=block.getTag();
        switch(i){
            case 3 -> {
                check(kind.equals("minecraft:sign")&&block.getPos().equals(OAK),"sign type and position");
                var front=tag.getCompoundOrEmpty("front_text");
                var lines=front.getListOrEmpty("messages");
                check(lines.size()==4&&lines.getCompoundOrEmpty(0).getStringOr("text","").equals("Guides")
                        &&lines.getCompoundOrEmpty(0).getStringOr("color","").equals("gold")
                        &&line(lines,1).equals("Nørth 🧭")&&!front.contains("filtered_messages"),"style and stripped color/filter outcome");
            }
            case 7 -> check(kind.equals("minecraft:hanging_sign")&&block.getPos().equals(HANGING)
                    &&tag.getCompoundOrEmpty("back_text").getListOrEmpty("messages").getStringOr(1,"").equals("South")
                    &&tag.getCompoundOrEmpty("back_text").getListOrEmpty("filtered_messages").getStringOr(1,"missing").isEmpty(),
                    "filtered hanging-sign rear update");
            case 8 -> check(kind.equals("minecraft:copper_golem_statue")&&block.getPos().equals(STATUE)&&tag.isEmpty(),
                    "empty update compound");
            default -> throw new AssertionError("unexpected block entity packet");
        }
        for(var key:List.of("id","x","y","z","keepPacked","components"))check(!tag.contains(key),"disk metadata omitted: "+key);
    }
    private static String line(ListTag t,int i){
        return t.getString(i).orElseGet(()->t.getCompoundOrEmpty(i).getStringOr("",""));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
