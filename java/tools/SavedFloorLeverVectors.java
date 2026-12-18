package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Actual official ordinary lever use with captured level callbacks, plus pinned stock Play bodies. */
public final class SavedFloorLeverVectors {
    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry=RegistriesProbe.access();
        var decorate=RegistryFriendlyByteBuf.decorator(registry);
        var inbound=GameProtocols.SERVERBOUND_TEMPLATE.bind(decorate,new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        }).codec();
        var outbound=GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorate).codec();
        var user=fixture();
        var level=user.world;
        var lever=new BlockPos(-4,64,-3);
        var gate=new BlockPos(-2,64,-6);
        var blocked=new BlockPos(-1,64,-4);
        var leverHit=hit(lever);
        var gateHit=hit(gate);
        var off=Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.FLOOR)
                .setValue(LeverBlock.FACING,Direction.NORTH).setValue(LeverBlock.POWERED,false);
        var gateClosed=Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING,Direction.NORTH)
                .setValue(FenceGateBlock.OPEN,false).setValue(FenceGateBlock.POWERED,false).setValue(FenceGateBlock.IN_WALL,false);
        level.state=off;
        try(var out=new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))){
            out.println("# Official native floor lever callback and pinned selected/saved interaction wire");
            emit(out,"lever-off",outbound,new ClientboundBlockUpdatePacket(lever,off));
            emit(out,"lever-air",outbound,new ClientboundBlockUpdatePacket(lever.north(),Blocks.AIR.defaultBlockState()));
            emit(out,"gate-air",outbound,new ClientboundBlockUpdatePacket(gate.north(),Blocks.AIR.defaultBlockState()));
            emit(out,"gate-closed",outbound,new ClientboundBlockUpdatePacket(gate,gateClosed));
            emit(out,"gate-open",outbound,new ClientboundBlockUpdatePacket(gate,gateClosed.setValue(FenceGateBlock.FACING,Direction.SOUTH).setValue(FenceGateBlock.OPEN,true)));
            emit(out,"select-paper",inbound,new ServerboundSetCarriedItemPacket(2));
            emit(out,"select-empty",inbound,new ServerboundSetCarriedItemPacket(5));
            emit(out,"blocked-off",outbound,new ClientboundBlockUpdatePacket(blocked,off));
            emit(out,"blocked-air",outbound,new ClientboundBlockUpdatePacket(blocked.north(),Blocks.AIR.defaultBlockState()));
            emit(out,"use-78",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit(blocked),78));
            emit(out,"ack-78",outbound,new ClientboundBlockChangedAckPacket(78));
            emit(out,"use-79",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,leverHit,79));
            emit(out,"ack-79",outbound,new ClientboundBlockChangedAckPacket(79));
            for(int seq=80;seq<=81;seq++){
                level.neighbors.clear();level.sound=null;level.event=null;
                emit(out,"use-"+seq,inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,leverHit,seq));
                if(!level.state.useWithoutItem(level,user,leverHit).consumesAction() || level.flags!=3
                        || !level.neighbors.equals(List.of(lever,lever.below())) || level.sound==null || level.event==null
                        || level.except!=null || level.eventOrigin!=null)throw new AssertionError("native ordinary lever effects");
                emit(out,"edit-"+seq,outbound,new ClientboundBlockUpdatePacket(lever,level.state));
                emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
                out.printf("feedback-%s\t%s%n",seq,HexFormat.of().formatHex(ByteBuffer.allocate(9).putFloat(level.volume)
                        .putFloat(level.pitch).put((byte)1).array()));
                out.printf("sound-%s\t%s%n",seq,level.sound);
                out.printf("event-%s\t%s%n",seq,level.event);
                out.printf("notice-%s\t%s%n",seq,HexFormat.of().formatHex(ByteBuffer.allocate(16)
                        .putLong(level.neighbors.get(0).asLong()).putLong(level.neighbors.get(1).asLong()).array()));
            }
            emit(out,"use-82",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,gateHit,82));
            emit(out,"ack-82",outbound,new ClientboundBlockChangedAckPacket(82));
        }
    }
    private static BlockHitResult hit(BlockPos p){return new BlockHitResult(new Vec3(p.getX()+.5,p.getY()+.5,p.getZ()),Direction.NORTH,p,false,false);}
    private static FixturePlayer fixture()throws ReflectiveOperationException{
        var unsafe=Class.forName("sun.misc.Unsafe");
        var f=unsafe.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var allocate=unsafe.getMethod("allocateInstance",Class.class);
        var p=(FixturePlayer)allocate.invoke(f.get(null),FixturePlayer.class);
        p.world=(FixtureLevel)allocate.invoke(f.get(null),FixtureLevel.class);
        p.world.neighbors=new ArrayList<>();
        return p;
    }
    private static final class FixtureLevel extends ServerLevel{
        BlockState state; BlockPos at; int flags;
        List<BlockPos> neighbors;
        String sound,event;
        Entity except,eventOrigin;
        float volume,pitch;
        FixtureLevel(){super(null,null,null,null,null,null,null,false);}
        @Override public FeatureFlagSet enabledFeatures(){return FeatureFlags.DEFAULT_FLAGS;}
        @Override public boolean setBlock(BlockPos p,BlockState next,int flags,int depth){state=next;at=p;this.flags=flags;return true;}
        @Override public void updateNeighborsAt(BlockPos p,Block b,Orientation o){
            if(b!=Blocks.LEVER||o!=null||flags!=3)throw new AssertionError("unexpected redstone notification");
            neighbors.add(p);
        }
        @Override public void playSound(Entity except,BlockPos p,SoundEvent sound,SoundSource category,float volume,float pitch){
            if(!at.equals(p)||category!=SoundSource.BLOCKS||neighbors.size()!=2)throw new AssertionError("lever sound order/scope");
            this.except=except;this.sound=sound.location().toString();this.volume=volume;this.pitch=pitch;
        }
        @Override public void gameEvent(Holder<GameEvent> event,Vec3 position,GameEvent.Context context){
            if(!position.equals(Vec3.atCenterOf(at))||sound==null)throw new AssertionError("lever event order/scope");
            this.event=event.unwrapKey().orElseThrow().identifier().toString();this.eventOrigin=context.sourceEntity();
        }
    }
    private static final class FixturePlayer extends Player{
        FixtureLevel world;
        FixturePlayer(){super(null,null);}
        @Override public FixtureLevel level(){return world;}
        @Override public ResolvableProfile getProfile(){return ResolvableProfile.createUnresolved("LeverWitness");}
        @Override public GameType gameMode(){return GameType.SURVIVAL;}
    }
    private static <T> void emit(PrintWriter out,String label,StreamCodec<ByteBuf,T> codec,T value){
        var raw=Unpooled.buffer();
        try{codec.encode(raw,value);out.printf("%s\t%s%n",label,ByteBufUtil.hexDump(raw));codec.decode(raw);
            if(raw.isReadable())throw new AssertionError("unconsumed official frame");}finally{raw.release();}
    }
}
