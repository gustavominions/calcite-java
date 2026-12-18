package calcite.rig.vanilla;

import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stat;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

/** Pinned native ordinary mining tool rules, actual ItemStack.mineBlock wear, drop data and exact bound packet bodies. */
public final class StockStoneMiningVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access = RegistriesProbe.access();
        var decorate = RegistryFriendlyByteBuf.decorator(access);
        var inbound = GameProtocols.SERVERBOUND_TEMPLATE.bind(decorate, new GameProtocols.Context() {
            public boolean hasInfiniteMaterials() { return false; }
            public boolean canUseCommandBlocks() { return false; }
        }).codec();
        var outbound = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorate).codec();
        var nbt = access.createSerializationContext(NbtOps.INSTANCE);
        var start = new ItemStack(Items.IRON_PICKAXE);
        start.setDamageValue(3);
        var chosen = new ItemStack(Items.IRON_PICKAXE);
        chosen.setDamageValue(7);
        var at = new BlockPos(-2, 64, -1);
        var other = new BlockPos(-3, 64, -2);
        var stone = Blocks.STONE.defaultBlockState();
        var player = inertPlayer();
        var tool = chosen.get(DataComponents.TOOL);
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))) {
            out.println("# Official mining wear, stock save / loot data and native protocol bodies");
            var inputs = ByteBuffer.allocate(20).putFloat(chosen.getDestroySpeed(stone)).putFloat(stone.getDestroySpeed(player.level(),at))
                    .putInt(tool.damagePerBlock()).putInt(chosen.getMaxDamage()).putInt(
                            stone.requiresCorrectToolForDrops() && chosen.isCorrectToolForDrops(stone) ? 1 : 0).array();
            out.printf("metrics\t%s%n", HexFormat.of().formatHex(inputs));
            save(out,"start-tool",ItemStackWithSlot.CODEC.encodeStart(nbt,new ItemStackWithSlot(4,start)).getOrThrow());
            save(out,"chosen-tool",ItemStackWithSlot.CODEC.encodeStart(nbt,new ItemStackWithSlot(2,chosen)).getOrThrow());
            chosen.mineBlock(player.level(),stone,at,player);
            if(chosen.getDamageValue()!=8 || start.getDamageValue()!=3)throw new AssertionError("official selected tool wear");
            save(out,"worn-tool",ItemStackWithSlot.CODEC.encodeStart(nbt,new ItemStackWithSlot(2,chosen)).getOrThrow());
            try(var content = StockStoneMiningVectors.class.getResourceAsStream("/data/minecraft/loot_table/blocks/stone.json")){
                var pool = JsonParser.parseReader(new InputStreamReader(java.util.Objects.requireNonNull(content),StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonArray("pools").get(0).getAsJsonObject();
                var children = pool.getAsJsonArray("entries").get(0).getAsJsonObject().getAsJsonArray("children");
                var ordinary = children.get(1).getAsJsonObject();
                if(pool.get("rolls").getAsInt()!=1 || children.size()!=2 || !ordinary.get("name").getAsString().equals("minecraft:cobblestone")
                        || !children.get(0).getAsJsonObject().get("condition").getAsString().equals("minecraft:tool/can_silk_touch")
                        || !ordinary.getAsJsonObject("condition").get("type").getAsString().equals("minecraft:survives_explosion"))
                    throw new AssertionError("ordinary non-Silk, non-explosion branch changed");
            }
            save(out,"drop",ItemStack.CODEC.encodeStart(nbt,new ItemStack(Items.COBBLESTONE)).getOrThrow());
            emit(out,"selected",inbound,new ServerboundSetCarriedItemPacket(2));
            for(int seq=40;seq<=43;seq++){
                var action=seq%2==0?ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK:
                        ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK;
                emit(out,"action-"+seq,inbound,new ServerboundPlayerActionPacket(action,seq<42?at:other, Direction.UP,seq));
                emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
            }
            emit(out,"start-stage",outbound,new ClientboundBlockDestructionPacket(82,at,1));
            emit(out,"clear-stage",outbound,new ClientboundBlockDestructionPacket(82,at,-1));
            emit(out,"broke",outbound,new ClientboundBlockUpdatePacket(at,Blocks.AIR.defaultBlockState()));
            emit(out,"unchanged",outbound,new ClientboundBlockUpdatePacket(other,stone));
        }
    }
    private static FixturePlayer inertPlayer() throws ReflectiveOperationException {
        var type=Class.forName("sun.misc.Unsafe");
        var f=type.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var make=type.getMethod("allocateInstance",Class.class);
        var p=(FixturePlayer)make.invoke(f.get(null),FixturePlayer.class);
        p.world=(FixtureLevel)make.invoke(f.get(null),FixtureLevel.class);
        return p;
    }
    private static final class FixtureLevel extends ServerLevel {
        FixtureLevel(){super(null,null,null,null,null,null,null,false);}
        @Override public FeatureFlagSet enabledFeatures(){return FeatureFlags.DEFAULT_FLAGS;}
    }
    private static final class FixturePlayer extends Player {
        FixtureLevel world;
        FixturePlayer(){super(null,null);}
        @Override public FixtureLevel level(){return world;}
        @Override public GameType gameMode(){return GameType.SURVIVAL;}
        @Override public ResolvableProfile getProfile(){return ResolvableProfile.createUnresolved("MiningFixture");}
        @Override public void awardStat(Stat<?> ignored){}
    }
    private static void save(PrintWriter out,String label,Tag tag)throws Exception{
        var bytes=new ByteArrayOutputStream();
        try(var data=new DataOutputStream(bytes)){NbtIo.writeAnyTag(tag,data);}
        out.printf("%s\t%s%n",label,HexFormat.of().formatHex(bytes.toByteArray()));
    }
    private static <T> void emit(PrintWriter out,String label,StreamCodec<ByteBuf,T> codec,T packet){
        var raw=Unpooled.buffer();
        try{
            codec.encode(raw,packet);
            out.printf("%s\t%s%n",label,ByteBufUtil.hexDump(raw));
            codec.decode(raw);
            if(raw.isReadable())throw new AssertionError("unconsumed official bytes");
        }finally{raw.release();}
    }
}
