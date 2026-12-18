package calcite.rig.vanilla;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Actual official gate callback with inert local level writes, sounds and game events. */
public final class SavedOakGateVectors {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry=RegistriesProbe.access();
        var decor=RegistryFriendlyByteBuf.decorator(registry);
        var inbound=GameProtocols.SERVERBOUND_TEMPLATE.bind(decor,new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        }).codec();
        var outbound=GameProtocols.CLIENTBOUND_TEMPLATE.bind(decor).codec();
        var person=fixture();
        var level=person.world;
        var base=Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING,Direction.NORTH)
                .setValue(FenceGateBlock.OPEN,false).setValue(FenceGateBlock.POWERED,false).setValue(FenceGateBlock.IN_WALL,false);
        level.state=base;
        try(var out=new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))){
            out.println("# Official native gate state transitions, sound pitch/audience, game event, plus exact bound Play bodies");
            var target=new BlockPos(-4,64,-4);
            var side=target.north();
            var hit=new BlockHitResult(new Vec3(-3.5,64.5,-4.0),Direction.NORTH,target,false,false);
            var powered=new BlockPos(-7,64,-4);
            var crowded=new BlockPos(-4,64,-8);
            emit(out,"initial",outbound,new ClientboundBlockUpdatePacket(target,base));
            emit(out,"neighbor",outbound,new ClientboundBlockUpdatePacket(side,Blocks.AIR.defaultBlockState()));
            int[] angles={0,180,90};
            for(int i=0;i<angles.length;i++){
                person.yaw=angles[i];
                level.feedback=null;
                level.event=null;
                int seq=70+i;
                emit(out,"use-"+seq,inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit,seq));
                if(!level.state.useWithoutItem(level,person,hit).consumesAction() || level.flags!=10
                        || level.feedback==null || level.event==null || level.audience!=person.getId()
                        || !level.originsMatch || level.eventOrigin!=person)throw new AssertionError("native normal gate effects");
                emit(out,"edit-"+seq,outbound,new ClientboundBlockUpdatePacket(target,level.state));
                emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
                out.printf("feedback-%s\t%s%n",seq,HexFormat.of().formatHex(ByteBuffer.allocate(12)
                        .putFloat(level.volume).putFloat(level.pitch).putInt(level.audience).array()));
                out.printf("sound-%s\t%s%n",seq,level.feedback);
                out.printf("event-%s\t%s%n",seq,level.event);
            }
            emit(out,"powered",outbound,new ClientboundBlockUpdatePacket(powered,base.setValue(FenceGateBlock.POWERED,true)));
            emit(out,"crowded",outbound,new ClientboundBlockUpdatePacket(crowded,base));
            emit(out,"use-73",inbound,new ServerboundUseItemOnPacket(InteractionHand.OFF_HAND,hit,73));
            emit(out,"use-74",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                    new BlockHitResult(new Vec3(-6.5,64.5,-4.0),Direction.NORTH,powered,false,false),74));
            emit(out,"use-75",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,
                    new BlockHitResult(new Vec3(-3.5,64.5,-8.0),Direction.NORTH,crowded,false,false),75));
            emit(out,"use-76",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit,76));
            for(int seq=73;seq<=76;seq++)emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
        }
    }
    private static FixturePlayer fixture()throws ReflectiveOperationException{
        var unsafe=Class.forName("sun.misc.Unsafe");
        var f=unsafe.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        var allocate=unsafe.getMethod("allocateInstance",Class.class);
        var p=(FixturePlayer)allocate.invoke(f.get(null),FixturePlayer.class);
        p.world=(FixtureLevel)allocate.invoke(f.get(null),FixtureLevel.class);
        p.world.random=RandomSource.create(79);
        p.setId(91);
        return p;
    }
    private static final class FixtureLevel extends ServerLevel{
        RandomSource random;
        BlockState state;
        BlockPos position;
        int flags,audience;
        float volume,pitch;
        String feedback,event;
        Entity eventOrigin;
        boolean originsMatch;
        FixtureLevel(){super(null,null,null,null,null,null,null,false);}
        @Override public boolean setBlock(BlockPos at,BlockState newState,int flags,int limit){
            state=newState;position=at;this.flags=flags;return true;
        }
        @Override public RandomSource getRandom(){return random;}
        @Override public void playSound(Entity except,BlockPos at,SoundEvent event,SoundSource category,float volume,float pitch){
            if(!at.equals(position)||category!=SoundSource.BLOCKS)throw new AssertionError("gate sound scope");
            feedback=event.location().toString();audience=except.getId();this.volume=volume;this.pitch=pitch;
        }
        @Override public void gameEvent(Holder<GameEvent> event,Vec3 point,GameEvent.Context context){
            originsMatch=Vec3.atCenterOf(position).equals(point);
            this.event=event.unwrapKey().orElseThrow().identifier().toString();
            eventOrigin=context.sourceEntity();
        }
    }
    private static final class FixturePlayer extends Player{
        FixtureLevel world;
        int yaw;
        FixturePlayer(){super(null,null);}
        @Override public FixtureLevel level(){return world;}
        @Override public Direction getDirection(){return Direction.fromYRot(yaw);}
        @Override public GameType gameMode(){return GameType.SURVIVAL;}
        @Override public ResolvableProfile getProfile(){return ResolvableProfile.createUnresolved("GateWitness");}
    }
    private static <T> void emit(PrintWriter out,String key,StreamCodec<ByteBuf,T> codec,T packet){
        var buf=Unpooled.buffer();
        try{
            codec.encode(buf,packet);out.printf("%s\t%s%n",key,ByteBufUtil.hexDump(buf));
            codec.decode(buf);
            if(buf.isReadable())throw new AssertionError("official payload not exhausted");
        }finally{buf.release();}
    }
}
