package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.Mining;
import calcite.game.PlayDiggingBinding;
import calcite.game.PlayerDigging;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Empty-hand mining for blocks with no ordinary hand drops. Other blocks await the loot owner. */
final class LiveDiggingIngress {
    private static final Set<String> HAND_NO_DROP=Set.of("minecraft:stone","minecraft:cobblestone",
            "minecraft:deepslate","minecraft:glass");
    private final Thread owner=Thread.currentThread();
    private final LivePlayWorld world;
    private final StockPlayInventoryOwner inventory;
    private final LiveBlockUseIngress use;
    private final Supplier<AuthoritativeMovement.Snapshot> motion;
    private final Predicate<BlockPos> border;
    private final int entity,maxY;
    private final Mining.Blocks blocks;
    private final PlayerDigging digging;
    private final PlayDiggingBinding binding;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    private Consumer<byte[]> output;
    private Predicate<calcite.world.ChunkPos> visible;

    LiveDiggingIngress(LivePlayWorld world,StockPlayInventoryOwner inventory,LiveBlockUseIngress use,
            Supplier<AuthoritativeMovement.Snapshot> motion,Predicate<BlockPos> border,int entity,int maxY)throws IOException {
        this.world=Objects.requireNonNull(world);this.inventory=Objects.requireNonNull(inventory);this.use=Objects.requireNonNull(use);
        this.motion=Objects.requireNonNull(motion);this.border=Objects.requireNonNull(border);this.entity=entity;this.maxY=maxY;
        blocks=Mining.Blocks.builtin();digging=new PlayerDigging(new World(),blocks);binding=new PlayDiggingBinding(digging);
    }
    static boolean supports(int id){return PlayDiggingBinding.supports(id);}
    void beginTick(){check();binding.beginNetworkTick();}
    void receive(byte[] packet,Consumer<byte[]> send,Predicate<calcite.world.ChunkPos> sent)throws IOException {
        check();output=send;visible=sent;
        try{
            var request=calcite.wire.PlayBlockActionPackets.readAction(packet);
            if(request.action()>PlayerDigging.Action.STOP_DESTROY_BLOCK.ordinal())
                throw new calcite.wire.ProtocolException("unsupported non-digging action");
            binding.receive(request);
        }finally{output=null;visible=null;}
    }
    void tick(Consumer<byte[]> send,Predicate<calcite.world.ChunkPos> sent){
        check();output=send;visible=sent;
        try{binding.tickGameMode();}finally{output=null;visible=null;}
    }
    void releaseAcknowledgement(){
        check();use.acknowledgeSequence(digging.snapshot().pendingAck());
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("digging belongs to the world owner");}
    private boolean visible(BlockPos p){return visible!=null&&visible.test(new calcite.world.ChunkPos(p.x()>>4,p.z()>>4));}
    private final class World implements PlayerDigging.World {
        public PlayerDigging.View player(){
            var m=motion.get();var body=m.profile().body();
            return new PlayerDigging.View(entity,0,m.loaded()&&!m.awaitingTeleport()&&body.alive(),m.position(),body.pose(),
                    body.scale(),4.5,m.profile().mode(),false,true,0);
        }
        public PlayerDigging.Equipment equipment(){
            var m=motion.get();
            var attributes=new Mining.Attributes(){
                public double efficiency(){return 0;} public double breakSpeed(){return 1;}
                public double submergedSpeed(){return .2;}
            };
            return new PlayerDigging.Equipment(inventory.held()==null,null,attributes,false,m.physics().onGround(),-1,-1,false);
        }
        public PlayerDigging.Cell state(int dimension,BlockPos pos){
            if(!visible(pos))return null;
            var raw=world.state(pos);if(raw.isEmpty())return null;
            int state=raw.getAsInt(),type=registry.blockType(state);
            String text=registry.commandText(state);int bracket=text.indexOf('[');
            String name=bracket<0?text:text.substring(0,bracket);
            if(name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air"))
                return new PlayerDigging.Cell(state,type,0,true,false);
            if(!HAND_NO_DROP.contains(name)||type>=blocks.count())return null;
            return new PlayerDigging.Cell(state,type,blocks.hardness(type),false,false);
        }
        public int maximumY(int dimension){return maxY-1;}
        public boolean withinBorder(PlayerDigging.View player,BlockPos pos){return border.test(pos);}
        public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target target){
            var pos=target.block();var cell=state(0,pos);
            if(inventory.held()!=null||!player().clientLoaded()||!border.test(pos)||cell==null||cell.air()||!cell.equals(target.state()))
                return PlayerDigging.BreakOutcome.NOT_BROKEN;
            try{return world.replace(pos,0).isPresent()?PlayerDigging.BreakOutcome.BROKEN:PlayerDigging.BreakOutcome.NOT_BROKEN;}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        public void sendAck(PlayerDigging.View player,int sequence){use.acknowledgeSequence(sequence);}
        public void sendUpdate(PlayerDigging.View player,BlockPos pos,int state){
            if(visible(pos))output.accept(PlayDiggingBinding.blockUpdate(pos,state));
        }
    }
}
