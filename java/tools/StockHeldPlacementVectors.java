package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Official registry states, stock saved-row codecs, and exact inbound/response bodies for the bounded fixture. */
public final class StockHeldPlacementVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var reg = RegistriesProbe.access();
        var decor = RegistryFriendlyByteBuf.decorator(reg);
        var inbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decor, new GameProtocols.Context() {
            public boolean hasInfiniteMaterials() { return false; }
            public boolean canUseCommandBlocks() { return false; }
        }).codec();
        var outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decor).codec();
        var support = new BlockPos(-3, 63, -2);
        var dest = support.above();
        var place = new BlockHitResult(new Vec3(-2.5, 64, -1.5), Direction.UP, support, false, false);
        var distant = new BlockPos(-11, 63, -11);
        var far = new BlockHitResult(new Vec3(-10.5, 64, -10.5), Direction.UP, distant, false, false);
        var ops = reg.createSerializationContext(NbtOps.INSTANCE);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official bound play codec bytes and native current-version inventory row codec");
            save(out, "stock-before", (CompoundTag)ItemStackWithSlot.CODEC.encodeStart(ops,
                    new ItemStackWithSlot(2,new ItemStack(Items.GLOWSTONE,2))).getOrThrow());
            save(out, "stock-after", (CompoundTag)ItemStackWithSlot.CODEC.encodeStart(ops,
                    new ItemStackWithSlot(2,new ItemStack(Items.GLOWSTONE,1))).getOrThrow());
            var named = new ItemStack(Items.GLOWSTONE, 2);
            named.set(DataComponents.CUSTOM_NAME, Component.literal("Outside narrow stock placement"));
            save(out, "named", (CompoundTag)ItemStackWithSlot.CODEC.encodeStart(ops,new ItemStackWithSlot(2,named)).getOrThrow());
            emit(out,"invalid-selection",inbound,new ServerboundSetCarriedItemPacket(9));
            emit(out,"select",inbound,new ServerboundSetCarriedItemPacket(2));
            for(int seq=20;seq<=26;seq++){
                var hand=seq==22?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND;
                emit(out,"use-"+seq,inbound,new ServerboundUseItemOnPacket(hand,seq==25?far:place,seq));
                emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
            }
            emit(out,"support",outbound,new ClientboundBlockUpdatePacket(support,Blocks.STONE.defaultBlockState()));
            emit(out,"empty",outbound,new ClientboundBlockUpdatePacket(dest,Blocks.AIR.defaultBlockState()));
            emit(out,"placed",outbound,new ClientboundBlockUpdatePacket(dest,Blocks.GLOWSTONE.defaultBlockState()));
            emit(out,"consumed-slot",outbound,new ClientboundContainerSetSlotPacket(0,2,38,new ItemStack(Items.GLOWSTONE,1)));
        }
    }
    private static void save(PrintWriter out,String label,CompoundTag tag)throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var d=new DataOutputStream(bytes)){NbtIo.writeAnyTag(tag,d);}
        out.printf("%s\t%s%n",label,java.util.HexFormat.of().formatHex(bytes.toByteArray()));
    }
    private static <T> void emit(PrintWriter out,String label,StreamCodec<ByteBuf,T> codec,T packet){
        var raw=Unpooled.buffer();
        try{
            codec.encode(raw,packet);
            out.printf("%s\t%s%n",label,ByteBufUtil.hexDump(raw));
            codec.decode(raw);
            if(raw.isReadable())throw new AssertionError("official body was not exhausted");
        }finally{raw.release();}
    }
}
