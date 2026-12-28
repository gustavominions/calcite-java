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
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Survival mining on the live block, inventory and item owners. */
final class LiveDiggingIngress {
    private static final java.util.Set<String> RESTRICTED=java.util.Set.of("minecraft:barrier","minecraft:light",
            "minecraft:structure_void","minecraft:structure_block","minecraft:jigsaw","minecraft:command_block",
            "minecraft:chain_command_block","minecraft:repeating_command_block","minecraft:debug_stick");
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
    private final StockMiningTools tools;
    private final StockBlockLoot loot;
    private final LiveItemEntities items;
    private final StockPlayVitals vitals;
    private final java.util.function.BooleanSupplier blockDrops;
    private PreparedWorldPlay.BlockBreakHandler blockBreak;
    private final java.util.random.RandomGenerator random=java.util.random.RandomGenerator.getDefault();
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    private Consumer<byte[]> output;
    private Predicate<calcite.world.ChunkPos> visible;

    LiveDiggingIngress(LivePlayWorld world,StockPlayInventoryOwner inventory,LiveBlockUseIngress use,
            Supplier<AuthoritativeMovement.Snapshot> motion,Predicate<BlockPos> border,int entity,int maxY,
            StockMiningTools tools,StockBlockLoot loot,LiveItemEntities items,StockPlayVitals vitals)throws IOException {
        this(world,inventory,use,motion,border,entity,maxY,tools,loot,items,vitals,true);
    }
    LiveDiggingIngress(LivePlayWorld world,StockPlayInventoryOwner inventory,LiveBlockUseIngress use,
            Supplier<AuthoritativeMovement.Snapshot> motion,Predicate<BlockPos> border,int entity,int maxY,
            StockMiningTools tools,StockBlockLoot loot,LiveItemEntities items,StockPlayVitals vitals,
            boolean blockDrops)throws IOException {
        this(world,inventory,use,motion,border,entity,maxY,tools,loot,items,vitals,()->blockDrops);
    }
    LiveDiggingIngress(LivePlayWorld world,StockPlayInventoryOwner inventory,LiveBlockUseIngress use,
            Supplier<AuthoritativeMovement.Snapshot> motion,Predicate<BlockPos> border,int entity,int maxY,
            StockMiningTools tools,StockBlockLoot loot,LiveItemEntities items,StockPlayVitals vitals,
            java.util.function.BooleanSupplier blockDrops)throws IOException {
        this.world=Objects.requireNonNull(world);this.inventory=Objects.requireNonNull(inventory);this.use=Objects.requireNonNull(use);
        this.motion=Objects.requireNonNull(motion);this.border=Objects.requireNonNull(border);this.entity=entity;this.maxY=maxY;
        this.tools=Objects.requireNonNull(tools);this.loot=Objects.requireNonNull(loot);this.items=items;this.vitals=vitals;
        this.blockDrops=Objects.requireNonNull(blockDrops);
        blocks=Mining.Blocks.builtin();digging=new PlayerDigging(new World(),blocks);binding=new PlayDiggingBinding(digging);
    }
    static boolean supports(int id){return PlayDiggingBinding.supports(id);}
    void withBreak(PreparedWorldPlay.BlockBreakHandler handler){
        check();if(blockBreak!=null)throw new IllegalStateException("block break already bound");
        blockBreak=Objects.requireNonNull(handler);
    }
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
    /** A local relative move has no active native mining batch to interrupt. */
    boolean idleForLocalRelativeMove(){
        check();var state=digging.snapshot();
        return !state.destroying()&&!state.delayed()&&!state.stopCancelled()
                &&state.pendingAck()<0&&state.pendingEntities().isEmpty();
    }
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("digging belongs to the world owner");}
    private boolean visible(BlockPos p){return visible!=null&&visible.test(new calcite.world.ChunkPos(p.x()>>4,p.z()>>4));}
    private final class World implements PlayerDigging.World {
        public PlayerDigging.View player(){
            var m=motion.get();var body=m.profile().body();var mode=m.profile().mode();
            return new PlayerDigging.View(entity,0,m.loaded()&&!m.awaitingTeleport()&&body.alive(),m.position(),body.pose(),
                    body.scale(),4.5,mode,mode==AuthoritativeMovement.Mode.CREATIVE,true,0);
        }
        public PlayerDigging.Equipment equipment(){
            var m=motion.get();
            var held=inventory.held();
            int efficiency=StockEnchantments.level(held,"minecraft:efficiency");
            var attributes=new Mining.Attributes(){
                public double efficiency(){return efficiency==0?0:Math.min(1024,1.0+efficiency*efficiency);}
                public double breakSpeed(){return 1;}
                public double submergedSpeed(){
                    var helmet=inventory.equipment().get(calcite.game.PlayerInventory.Equipment.HEAD);
                    return StockEnchantments.level(helmet,"minecraft:aqua_affinity")>0?1:.2;
                }
            };
            int haste=-1,fatigue=-1;
            if(vitals!=null){
                var effects=vitals.effects().chain();
                haste=Math.max(effects.amplifier(calcite.game.MobEffects.Kind.HASTE),
                        effects.amplifier(calcite.game.MobEffects.Kind.CONDUIT_POWER));
                fatigue=effects.amplifier(calcite.game.MobEffects.Kind.MINING_FATIGUE);
            }
            return new PlayerDigging.Equipment(StockEnchantments.mining(held),tools.tool(held),attributes,submerged(m),
                    m.physics().onGround(),haste,fatigue,false);
        }
        public PlayerDigging.Cell state(int dimension,BlockPos pos){
            if(!visible(pos))return null;
            var raw=world.state(pos);if(raw.isEmpty())return null;
            int state=raw.getAsInt(),type=registry.blockType(state);
            String text=registry.commandText(state);int bracket=text.indexOf('[');
            String name=bracket<0?text:text.substring(0,bracket);
            if(name.equals("minecraft:air")||name.equals("minecraft:cave_air")||name.equals("minecraft:void_air"))
                return new PlayerDigging.Cell(state,type,0,true,false);
            if(type>=blocks.count()||registry.hasBlockEntity(state)&&!(calcite.world.LiveChunkEditor.skull(state)?
                    world.canMineSkull(pos):world.canMineBanner(pos))||text.contains("waterlogged=true")
                    ||RESTRICTED.contains(name)||name.equals("minecraft:water")||name.equals("minecraft:lava")
                    ||name.equals("minecraft:bubble_column"))return null;
            return new PlayerDigging.Cell(state,type,blocks.hardness(type),false,false);
        }
        public int maximumY(int dimension){return maxY-1;}
        public boolean withinBorder(PlayerDigging.View player,BlockPos pos){return border.test(pos);}
        public void hitBlock(PlayerDigging.View player,BlockPos pos,PlayerDigging.Cell cell){
            if(use.hitNote(pos,cell.state()))inventory.countCustom("play_noteblock");
        }
        public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target target){
            var pos=target.block();var cell=state(0,pos);
            if(!player().clientLoaded()||!border.test(pos)||cell==null||cell.air()||!cell.equals(target.state()))
                return PlayerDigging.BreakOutcome.NOT_BROKEN;
            var held=inventory.held();
            boolean counts=!target.player().instabuild()&&target.player().mode()!=AuthoritativeMovement.Mode.CREATIVE;
            boolean harvest=counts&&target.correctTool();
            try{
                var savedEntity=registry.hasBlockEntity(cell.state())?world.blockEntity(pos):
                        java.util.Optional.<calcite.wire.NbtCodec.CompoundTag>empty();
                List<calcite.wire.ScalarItemStacks.Stack> drops;
                try { drops=harvest?loot.drops(cell.state(),held,random,new StockBlockLoot.BlockContext(true,
                        (dx,dy,dz)->world.state(new BlockPos(pos.x()+dx,pos.y()+dy,pos.z()+dz)),
                        savedEntity)):List.of(); }
                catch(UnsupportedOperationException unsupported){return PlayerDigging.BreakOutcome.NOT_BROKEN;}
                if(!blockDrops.getAsBoolean()) {
                    // popResource chooses a position even when block_drops suppresses the entity.
                    for(var stack:drops) { random.nextDouble();random.nextDouble();random.nextDouble(); }
                    drops=List.of();
                }
                boolean skull=calcite.world.LiveChunkEditor.skull(cell.state());
                if(blockBreak!=null) {
                    var decision=blockBreak.decide(pos,cell.state(),drops);
                    if(decision.cancelled()||!cell.equals(state(0,pos))||!Objects.equals(held,inventory.held())
                            || savedEntity.isPresent()&&!savedEntity.equals(world.blockEntity(pos))) {
                        if(visible(pos)){
                            world.state(pos).ifPresent(s->output.accept(PlayDiggingBinding.blockUpdate(pos,s)));
                            // Correct optimistically destroyed skulls with the current projection, never the old snapshot.
                            if(skull)resyncSkull(pos);
                        }
                        return skull&&decision.cancelled()?PlayerDigging.BreakOutcome.CANCELLED:PlayerDigging.BreakOutcome.NOT_BROKEN;
                    }
                    if(decision.clearDrops())drops=List.of();
                }
                LiveItemEntities.BlockDrops reserved=null;
                if(!drops.isEmpty()){
                    if(items==null)return PlayerDigging.BreakOutcome.NOT_BROKEN;
                    reserved=items.prepareBlockDrops(pos,drops,random).orElse(null);
                    if(reserved==null)return PlayerDigging.BreakOutcome.NOT_BROKEN;
                }
                var edit=savedEntity.isPresent()?(skull?world.removeSkull(pos,savedEntity.orElseThrow()):
                        world.removeBanner(pos,savedEntity.orElseThrow())):world.replace(pos,0);
                if(edit.isEmpty())return PlayerDigging.BreakOutcome.NOT_BROKEN;
                if(reserved!=null)reserved.commit();
                var tool=target.equipment().tool();
                if(counts&&tool!=null&&cell.hardness()!=0)inventory.wearMiningTool(held,tool.damagePerBlock(),true);
                if(harvest) {
                    inventory.countMined(registry.blockName(cell.template()));
                    if(vitals!=null)vitals.status().exhaust(0.005F);
                }
                return PlayerDigging.BreakOutcome.BROKEN;
            }
            catch(IOException failure){throw new UncheckedIOException(failure);}
        }
        public void sendAck(PlayerDigging.View player,int sequence){use.acknowledgeSequence(sequence);}
        public void sendUpdate(PlayerDigging.View player,BlockPos pos,int state){
            if(visible(pos))output.accept(PlayDiggingBinding.blockUpdate(pos,state));
        }
    }
    private void resyncSkull(BlockPos pos)throws IOException{
        var state=world.state(pos);
        if(state.isEmpty()||!calcite.world.LiveChunkEditor.skull(state.getAsInt()))return;
        var entity=world.blockEntity(pos);
        if(entity.isEmpty()||!new calcite.wire.NbtCodec.StringTag("minecraft:skull").equals(entity.get().children().get("id")))return;
        var at=new calcite.world.BlockPos(pos.x(),pos.y(),pos.z());
        var visible=calcite.world.FreshStockLighting.project(at.chunk(),entity.get());
        if(visible.isEmpty())return;
        var e=visible.get();
        var tag=e.data() instanceof calcite.wire.NbtCodec.CompoundTag c?c:new calcite.wire.NbtCodec.CompoundTag(java.util.Map.of());
        output.accept(new calcite.wire.PlayBlockEntityDataPacket(at,e.kind(),tag).encode());
    }
    private boolean submerged(AuthoritativeMovement.Snapshot motion) {
        var p=motion.position();
        double eye=p.y()+motion.profile().body().pose().eyeHeight(motion.profile().body().scale());
        int x=(int)Math.floor(p.x()),y=(int)Math.floor(eye),z=(int)Math.floor(p.z());
        var state=world.state(new BlockPos(x,y,z));
        if(state.isEmpty())return false;
        String text=registry.commandText(state.getAsInt());
        boolean water=text.startsWith("minecraft:water[")||text.contains("waterlogged=true")||
                text.equals("minecraft:bubble_column")||text.equals("minecraft:kelp")||text.equals("minecraft:kelp_plant")||
                text.equals("minecraft:seagrass")||text.startsWith("minecraft:tall_seagrass[");
        if(!water)return false;
        var above=world.state(new BlockPos(x,y+1,z));
        if(above.isPresent()&&registry.commandText(above.getAsInt()).startsWith("minecraft:water["))return true;
        int level=0,at=text.indexOf("level=");
        if(at>=0&&text.startsWith("minecraft:water[")){
            int end=text.indexOf(']',at);try{level=Integer.parseInt(text.substring(at+6,end));}catch(NumberFormatException ignored){}
        }
        return eye-y<(level>=8?8:8-level)/9.0;
    }
}
