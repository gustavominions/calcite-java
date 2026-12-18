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
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Actual Mojang lever and copper bulb callbacks in a three-block inert local Level. */
public final class SavedLeverCopperBulbVectors {
    private static final BlockPos LEVER=new BlockPos(-5,64,-3), SUPPORT=LEVER.below(), BULB=LEVER.east();
    private static final BlockPos BLOCKED=new BlockPos(-2,64,-6);

    public static void main(String[] args)throws Exception{
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var decorate=RegistryFriendlyByteBuf.decorator(RegistriesProbe.access());
        var inbound=GameProtocols.SERVERBOUND_TEMPLATE.bind(decorate,new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        }).codec();
        var outbound=GameProtocols.CLIENTBOUND_TEMPLATE.bind(decorate).codec();
        var user=fixture();
        var level=user.world;
        var off=Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE,AttachFace.FLOOR)
                .setValue(LeverBlock.FACING,Direction.NORTH).setValue(LeverBlock.POWERED,false);
        level.lever=off;
        level.bulb=Blocks.COPPER_BULB.weathering().unaffected().defaultBlockState();
        try(var out=new PrintWriter(Files.newBufferedWriter(Path.of(args[0])))){
            out.println("# Mojang local lever + actual copper bulb neighbor callback; stock Play bodies");
            emit(out,"lever-off",outbound,new ClientboundBlockUpdatePacket(LEVER,off));
            emit(out,"bulb-off",outbound,new ClientboundBlockUpdatePacket(BULB,level.bulb));
            emit(out,"lever-air",outbound,new ClientboundBlockUpdatePacket(LEVER.north(),Blocks.AIR.defaultBlockState()));
            emit(out,"blocked-off",outbound,new ClientboundBlockUpdatePacket(BLOCKED,off));
            emit(out,"blocked-air",outbound,new ClientboundBlockUpdatePacket(BLOCKED.north(),Blocks.AIR.defaultBlockState()));
            emit(out,"select-paper",inbound,new ServerboundSetCarriedItemPacket(2));
            emit(out,"select-empty",inbound,new ServerboundSetCarriedItemPacket(5));
            emit(out,"use-98",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit(BLOCKED),98));
            emit(out,"ack-98",outbound,new ClientboundBlockChangedAckPacket(98));
            emit(out,"use-99",inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit(LEVER),99));
            emit(out,"ack-99",outbound,new ClientboundBlockChangedAckPacket(99));
            for(int seq=100;seq<=102;seq++){
                level.neighbors.clear();level.trace.clear();level.sound=null;level.event=null;level.bulbSound=null;
                emit(out,"use-"+seq,inbound,new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND,hit(LEVER),seq));
                if(!level.lever.useWithoutItem(level,user,hit(LEVER)).consumesAction()
                        || !level.neighbors.equals(List.of(LEVER,SUPPORT)) || level.sound==null || level.event==null
                        || level.except!=null || level.eventOrigin!=null)throw new AssertionError("native coupled effects");
                var expected=new ArrayList<>(List.of("lever"));
                if(seq!=101)expected.add("bulb-sound");
                expected.addAll(List.of("bulb","attached","support","click","event"));
                if(!level.trace.equals(expected))throw new AssertionError("native feedback sequence: "+level.trace);
                emit(out,"lever-"+seq,outbound,new ClientboundBlockUpdatePacket(LEVER,level.lever));
                emit(out,"bulb-"+seq,outbound,new ClientboundBlockUpdatePacket(BULB,level.bulb));
                emit(out,"ack-"+seq,outbound,new ClientboundBlockChangedAckPacket(seq));
                out.printf("feedback-%s\t%s%n",seq,HexFormat.of().formatHex(ByteBuffer.allocate(9).putFloat(level.volume)
                        .putFloat(level.pitch).put((byte)1).array()));
                out.printf("sound-%s\t%s%n",seq,level.sound);
                out.printf("event-%s\t%s%n",seq,level.event);
                out.printf("notice-%s\t%s%n",seq,HexFormat.of().formatHex(ByteBuffer.allocate(16)
                        .putLong(level.neighbors.get(0).asLong()).putLong(level.neighbors.get(1).asLong()).array()));
                out.printf("bulb-sound-%s\t%s%n",seq,level.bulbSound==null?"-":level.bulbSound);
                out.printf("emission-%s\t%d%n",seq,level.bulb.getLightEmission());
            }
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
        p.world.trace=new ArrayList<>();
        return p;
    }
    private static final class FixtureLevel extends ServerLevel{
        BlockState lever,bulb;
        List<BlockPos> neighbors;
        List<String> trace;
        String sound,event,bulbSound;
        Entity except,eventOrigin;
        float volume,pitch;
        FixtureLevel(){super(null,null,null,null,null,null,null,false);}
        @Override public FeatureFlagSet enabledFeatures(){return FeatureFlags.DEFAULT_FLAGS;}
        @Override public BlockState getBlockState(BlockPos p){
            if(p.equals(LEVER))return lever;
            if(p.equals(BULB))return bulb;
            return p.equals(SUPPORT)?Blocks.STONE.defaultBlockState():Blocks.AIR.defaultBlockState();
        }
        @Override public boolean setBlock(BlockPos p,BlockState next,int flags,int depth){
            if(flags!=3)throw new AssertionError("native state write flags "+flags);
            if(p.equals(LEVER)){
                lever=next;trace.add("lever");
                noticeBulb(); // The bulb is the only receiver of the initial flag-1 notification.
            }else if(p.equals(BULB)){
                bulb=next;trace.add("bulb");
            }else throw new AssertionError("unexpected native write at "+p);
            return true;
        }
        private void noticeBulb(){
            bulb.handleNeighborChanged(this,BULB,Blocks.LEVER,null,false);
        }
        @Override public void updateNeighborsAt(BlockPos p,Block b,Orientation o){
            if(b!=Blocks.LEVER||o!=null||(!p.equals(LEVER)&&!p.equals(SUPPORT)))
                throw new AssertionError("unexpected attached notification");
            neighbors.add(p);
            trace.add(p.equals(LEVER)?"attached":"support");
            if(p.equals(LEVER))noticeBulb(); // A duplicate signal is a no-op.
        }
        @Override public void playSound(Entity source,BlockPos p,SoundEvent sound,SoundSource category,float volume,float pitch){
            if(category!=SoundSource.BLOCKS)throw new AssertionError("native sound category");
            if(p.equals(BULB)){
                if(source!=null||volume!=1||pitch!=1||bulbSound!=null)throw new AssertionError("bulb sound properties");
                bulbSound=sound.location().toString();
                trace.add("bulb-sound");
            }else{
                if(!p.equals(LEVER)||neighbors.size()!=2)throw new AssertionError("lever sound order/scope");
                this.except=source;this.sound=sound.location().toString();this.volume=volume;this.pitch=pitch;
                trace.add("click");
            }
        }
        @Override public void gameEvent(Holder<GameEvent> event,Vec3 position,GameEvent.Context context){
            if(!position.equals(Vec3.atCenterOf(LEVER))||sound==null)throw new AssertionError("lever event order/scope");
            this.event=event.unwrapKey().orElseThrow().identifier().toString();this.eventOrigin=context.sourceEntity();
            trace.add("event");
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
