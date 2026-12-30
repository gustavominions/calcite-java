package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Hopper transfers between live block containers, with saved cooldowns and comparator notices. */
final class LiveHoppers {
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final Map<BlockPos,Long> readyAt=new HashMap<>();
    // Native tickedGameTime is not saved. Its value is shared only by
    // the current live row cohort and is forgotten on retirement.
    private final Map<BlockPos,Long> rowTicked=new HashMap<>();
    private boolean managedRows,ordinaryRows;
    private enum Timing { SCHEDULED, ORDINARY_ROW, MANAGED_ROW }
    void bindOrdinaryRows(){if(ordinaryRows||managedRows||stations==null||!readyAt.isEmpty())throw new IllegalStateException("hopper row owner already admitted");ordinaryRows=true;}
    private StockStationRecipes stations;
    private LiveStockStations stationOwner;
    void stationOwner(LiveStockStations owner){stationOwner=Objects.requireNonNull(owner);}
    void bindStations(StockStationRecipes recipes){if(stations!=null)throw new IllegalStateException("hopper station recipes already bound");stations=Objects.requireNonNull(recipes);}
    void bindManagedRows(){if(managedRows||ordinaryRows||!readyAt.isEmpty())throw new IllegalStateException("hopper owner already admitted");managedRows=true;}
    LiveHoppers(LivePlayWorld world,LiveBlockUpdates blocks) { this.world=world;this.blocks=blocks; }
    private record Store(BlockPos pos,String kind,CompoundTag[] slots) {}
    private static int number(Tag tag,int fallback) {
        return tag instanceof IntTag i?i.value():tag instanceof ByteTag b?b.value():
                tag instanceof ShortTag s?s.value():fallback;
    }
    private String path(int state) {
        String name=blocks.name(state);return name.startsWith("minecraft:")?name.substring(10):name;
    }
    private Store store(BlockPos p) {
        var state=world.state(p);var entity=world.blockEntity(p);
        if(state.isEmpty()||entity.isEmpty())return null;
        String name=path(state.getAsInt());
        int size=switch(name) {
            case "hopper","brewing_stand"->5;case "chest","trapped_chest","barrel"->27;
            case "dispenser","dropper"->9;case "furnace","blast_furnace","smoker"->3;
            default->name.endsWith("shulker_box")?27:0;
        };
        if(size==0)return null;
        var fields=entity.get().children();
        String id=name.endsWith("shulker_box")?"minecraft:shulker_box":blocks.name(state.getAsInt());
        if(!new StringTag(id).equals(fields.get("id"))||fields.containsKey("LootTable"))return null;
        CompoundTag[] slots=new CompoundTag[size];
        if(fields.get("Items") instanceof ListTag list)for(var t:list.elements())if(t instanceof CompoundTag item) {
            int slot=number(item.children().get("Slot"),0)&255;
            if(slot<size&&item.children().get("id") instanceof StringTag
                    &&number(item.children().get("count"),1)>0)slots[slot]=item;
        }
        return new Store(p,name,slots);
    }
    private static int count(CompoundTag stack) { return number(stack.children().get("count"),1); }
    private static Map<String,Tag> itemFields(CompoundTag stack) {
        var f=new LinkedHashMap<>(stack.children());f.remove("Slot");f.remove("count");return f;
    }
    private static boolean same(CompoundTag a,CompoundTag b) { return itemFields(a).equals(itemFields(b)); }
    private static CompoundTag stack(CompoundTag from,int count,int slot) {
        var fields=new LinkedHashMap<>(from.children());fields.put("count",new IntTag(count));
        fields.put("Slot",new ByteTag((byte)slot));return new CompoundTag(fields);
    }
    private boolean mayInsert(Store target,int slot,CompoundTag item,Direction side) {
        return switch(target.kind) {
            case "furnace","blast_furnace","smoker","brewing_stand" -> false; // checked station owner below
            default -> !(target.kind.endsWith("shulker_box") && item.children().get("id") instanceof StringTag id
                    && id.value().endsWith("shulker_box"));
        };
    }
    private boolean mayExtract(Store source,int slot,Direction side) {
        return switch(source.kind) {
            case "furnace","blast_furnace","smoker","brewing_stand" -> false; // checked station owner below
            default -> true;
        };
    }
    private boolean transfer(Store from,Store into,Direction fromSide,Direction intoSide,Timing timing) throws IOException {
        if(from==null||into==null||from.pos.equals(into.pos))return false;
        if(StockHopperStation.station(from.kind)||StockHopperStation.station(into.kind)){
            if(timing==Timing.MANAGED_ROW||stations==null||!from.pos.chunk().equals(into.pos.chunk())||
                    blocks.hasStockOutputComparator(from.pos)||blocks.hasStockOutputComparator(into.pos))return false;
            var a=world.blockEntity(from.pos).orElse(null);var b=world.blockEntity(into.pos).orElse(null);
            int as=world.state(from.pos).orElse(-1),bs=world.state(into.pos).orElse(-1);
            var heater=stationOwner!=null&&StockHopperStation.heater(into.kind)?stationOwner.hopperHeater(into.pos):null;
            var plan=StockHopperStation.plan(stations,from.pos,from.kind,a,fromSide,into.pos,into.kind,b,intoSide,heater);
            if(plan==null||!world.completeStockHopperPair(from.pos,as,a,into.pos,bs,b,plan))return false;
            if(heater!=null&&plan.inputHint()!=null)stationOwner.acceptHopperCookingHint(into.pos,heater,plan.inputHint());
            // These checked pairs publish one physical image. The next pull in
            // this same hopper turn reads the actual inventory, not an old plan.
            blocks.analogChanged(into.pos);blocks.analogChanged(from.pos);return true;
        }
        boolean empty=Arrays.stream(into.slots).allMatch(Objects::isNull);
        if(timing==Timing.ORDINARY_ROW&&from.pos.chunk().equals(into.pos.chunk())&&world.idleStockHopperPair(from.pos,into.pos)&&
                !blocks.hasStockOutputComparator(from.pos)&&!blocks.hasStockOutputComparator(into.pos)&&
                (from.kind.equals("hopper")&&(into.kind.equals("hopper")||StockHopperStation.plainHolder(into.kind))||
                 into.kind.equals("hopper")&&StockHopperStation.plainHolder(from.kind))){
            var a=world.blockEntity(from.pos).orElse(null);var b=world.blockEntity(into.pos).orElse(null);
            int as=world.state(from.pos).orElse(-1),bs=world.state(into.pos).orElse(-1);
            if(StockHopperStation.matches(from.pos,as,a,a)&&StockHopperStation.matches(into.pos,bs,b,b)){
                int receive=empty&&into.kind.equals("hopper")&&number(b.children().get("TransferCooldown"),0)<=8
                        ?8-(from.kind.equals("hopper")&&rowTicked.getOrDefault(into.pos,0L)>=rowTicked.getOrDefault(from.pos,0L)?1:0):-1;
                var plan=StockHopperStation.planPlain(stations,from.pos,from.kind,a,fromSide,into.pos,into.kind,b,intoSide,receive);
                if(plan==null)return false;
                if(!world.completeStockHopperPair(from.pos,as,a,into.pos,bs,b,plan))return false;
                blocks.analogChanged(into.pos);blocks.analogChanged(from.pos);return true;
            }
        }
        for(int i=0;i<from.slots.length;i++) {
            var item=from.slots[i];if(item==null||!mayExtract(from,i,fromSide))continue;
            for(int j=0;j<into.slots.length;j++) {
                if(!mayInsert(into,j, item,intoSide))continue;
                var prior=into.slots[j];int limit=LiveAnalogOutputs.maximumStack(item);
                if(prior!=null&&(!same(prior,item)||count(prior)>=limit))continue;
                into.slots[j]=stack(item,prior==null?1:count(prior)+1,j);
                from.slots[i]=count(item)<=1?null:stack(item,count(item)-1,i);
                if(timing!=Timing.SCHEDULED){save(from);save(into);}else{save(into);save(from);}
                blocks.analogChanged(into.pos);blocks.analogChanged(from.pos);
                if(empty&&into.kind.equals("hopper")) {
                    var priorCooldown=world.blockEntity(into.pos).orElseThrow(()->new IOException("hopper receiver disappeared"));
                    int receiverState=world.state(into.pos).orElse(-1);
                    if(timing==Timing.MANAGED_ROW||timing==Timing.ORDINARY_ROW&&ordinaryOwner(into.pos,receiverState,priorCooldown)){
                        if(number(priorCooldown.children().get("TransferCooldown"),0)<=8){
                            int skip=from.kind.equals("hopper")&&rowTicked.getOrDefault(into.pos,0L)>=rowTicked.getOrDefault(from.pos,0L)?1:0;
                            world.blockEntityField(into.pos,"TransferCooldown",new IntTag(8-skip));
                        }
                    }else{
                        readyAt.put(into.pos,world.gameTime()+8);
                        world.blockEntityField(into.pos,"TransferCooldown",new IntTag(8));
                    }
                }
                return true;
            }
        }
        return false;
    }
    private void save(Store store) throws IOException {
        var list=new ArrayList<Tag>();for(int i=0;i<store.slots.length;i++)if(store.slots[i]!=null)list.add(store.slots[i]);
        // Native ShulkerBoxBlockEntity saves its slotted list only when nonempty.
        // The store's actual stock block and entity were checked at admission;
        // ordinary hopper/chest/etc. saves still retain an explicit empty list.
        if(list.isEmpty()&&store.kind.endsWith("shulker_box"))
            world.blockEntityFields(store.pos,Map.of(),Set.of("Items"));
        else world.blockEntityField(store.pos,"Items",new ListTag(list.isEmpty()?0:10,list));
    }
    private boolean ordinaryOwner(BlockPos p,int state,CompoundTag row){
        return ordinaryRows&&state>=0&&path(state).equals("hopper")&&StockHopperStation.canonicalHopper(p,row)&&world.uniqueBlockEntity(p,row);
    }
    void resume(CompoundTag entity) {
        if(managedRows)return;
        var f=entity.children();
        if(!new StringTag("minecraft:hopper").equals(f.get("id")) || !(f.get("x") instanceof IntTag x)
                || !(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return;
        var p=new BlockPos(x.value(),y.value(),z.value());var s=world.state(p);
        if(s.isPresent()&&path(s.getAsInt()).equals("hopper")) {
            rowTicked.remove(p);
            if(ordinaryOwner(p,s.getAsInt(),entity)){readyAt.remove(p);return;}
            int delay=Math.max(1,number(f.get("TransferCooldown"),0));
            readyAt.put(p,world.gameTime()+delay);
            if("true".equals(blocks.prop(s.getAsInt(),"enabled")))world.scheduleBlock(blocks.blockKind(s.getAsInt()),p,delay,0);
        }
    }
    void enabled(BlockPos p,int state) {
        if(!managedRows&&"true".equals(blocks.prop(state,"enabled"))&&
                !ordinaryOwner(p,state,world.blockEntity(p).orElse(null)))world.scheduleBlock(blocks.blockKind(state),p,1,0);
    }
    void forget(BlockPos p){readyAt.remove(p);rowTicked.remove(p);}
    void unload(BlockPos.ChunkPos chunk) { readyAt.keySet().removeIf(p->p.chunk().equals(chunk));rowTicked.keySet().removeIf(p->p.chunk().equals(chunk)); }
    /** Native HopperBlockEntity.pushItemsTick on the actual current row, in
     * the shared block-entity roster (not the earlier scheduled-block phase).
     * The snapshot may predate another hopper's already accepted transfer. */
    boolean tickOrdinaryRow(BlockPos.ChunkPos column,CompoundTag snapshot)throws IOException{
        if(!ordinaryRows||!new StringTag("minecraft:hopper").equals(snapshot.children().get("id")))return false;
        var f=snapshot.children();
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var p=new BlockPos(x.value(),y.value(),z.value());if(!p.chunk().equals(column))return true;
        int state=world.state(p).orElse(-1);var actual=world.blockEntity(p).orElse(null);
        if(!ordinaryOwner(p,state,actual)){
            // A live row may acquire unsupported metadata. Retire the
            // row clock and reinstate its original scheduled wake once.
            if(state>=0&&path(state).equals("hopper")&&actual!=null&&!readyAt.containsKey(p))resume(actual);
            return true;
        }
        rowTicked.put(p,world.gameTime());readyAt.remove(p);
        int delay=((IntTag)actual.children().get("TransferCooldown")).value();
        if(delay>1){world.blockEntityField(p,"TransferCooldown",new IntTag(delay-1));return true;}
        if(delay!=0)world.blockEntityField(p,"TransferCooldown",new IntTag(0));
        if(!"true".equals(blocks.prop(state,"enabled")))return true;
        var facing=blocks.facing(state);if(facing==null||facing==Direction.UP)return true;
        var self=store(p);if(self==null)return true;
        boolean pushed=transfer(self,store(facing.move(p)),Direction.DOWN,facing.opposite(),Timing.ORDINARY_ROW);
        if(pushed)self=store(p);
        boolean pulled=transfer(store(Direction.UP.move(p)),self,Direction.DOWN,Direction.UP,Timing.ORDINARY_ROW);
        if(pushed||pulled){world.blockEntityField(p,"TransferCooldown",new IntTag(8));blocks.analogChanged(p);}
        return true;
    }
    /** Actual bounded native add_stack into the hopper's existing ordered
     * slots. Partial absorption preserves the entity and does not itself
     * report a completed suck; the receipt owns the real body decrement. */
    private boolean suckManagedItem(Store self,LiveItemEntities.ManagedHopperItem receipt,calcite.world.ManagedRuntimeLease lease)throws IOException{
        if(receipt==null)return false;var source=receipt.source();var item=receipt.stack();
        if(!source.hopper().equals(self.pos)||count(item)!=source.count())throw new IOException("managed suction owner differs");
        int remaining=count(item);
        for(int slot=0;slot<self.slots.length&&remaining>0;slot++){
            var prior=self.slots[slot];if(prior!=null&&!same(prior,item))continue;
            int had=prior==null?0:count(prior),moved=Math.min(remaining,LiveAnalogOutputs.maximumStack(item)-had);
            if(moved<=0)continue;self.slots[slot]=stack(item,had+moved,slot);remaining-=moved;
        }
        int moved=source.count()-remaining;if(moved==0)return false;
        lease.beginHopperSuction(source,moved,world.gameTime());
        save(self);receipt.consume(moved);lease.completedHopperSuction(source,moved,world.gameTime());
        blocks.analogChanged(self.pos);return remaining==0;
    }
    /** Native ordinary block-entity row timing. The private caller proves
     * exact physical stores and the optional actual stationary item; no synthetic
     * scheduled wake or global random draws. */
    void tickManaged(BlockPos p,int state,Set<BlockPos> stores,LiveItemEntities.ManagedHopperItem suction,calcite.world.ManagedRuntimeLease lease)throws IOException{
        var source=world.blockEntity(p).orElseThrow(()->new IOException("managed hopper source disappeared"));
        if(!managedRows||!calcite.world.ManagedHopperContainer.canonical(source)||!stores.contains(p)||!path(state).equals("hopper"))throw new IOException("managed hopper source differs");
        rowTicked.put(p,world.gameTime());
        int delay=((IntTag)source.children().get("TransferCooldown")).value();
        if(delay>1){world.blockEntityField(p,"TransferCooldown",new IntTag(delay-1));return;}
        if(delay!=0)world.blockEntityField(p,"TransferCooldown",new IntTag(0));
        if(!"true".equals(blocks.prop(state,"enabled")))return;
        var facing=blocks.facing(state);if(facing==null||facing==Direction.UP)throw new IOException("managed hopper facing unavailable");
        var self=store(p);if(self==null)throw new IOException("managed hopper store absent");
        var output=facing.move(p);var input=Direction.UP.move(p);
        var target=stores.contains(output)?store(output):null;var from=stores.contains(input)?store(input):null;
        if(stores.contains(output)&&target==null||stores.contains(input)&&from==null)throw new IOException("managed hopper neighbor store disappeared");
        boolean pushed=transfer(self,target,Direction.DOWN,facing.opposite(),Timing.MANAGED_ROW);
        boolean pulled=transfer(from,self,Direction.DOWN,Direction.UP,Timing.MANAGED_ROW);
        if(suction!=null){if(from!=null)throw new IOException("managed hopper item cannot bypass input store");pulled=suckManagedItem(self,suction,lease);}
        if(pushed||pulled)world.blockEntityField(p,"TransferCooldown",new IntTag(8));
    }
    void tick(BlockPos p,int state) {
        if(managedRows)throw new IllegalStateException("managed hopper has native block-entity ticks, not scheduled wakes");
        // A synthetic wake persisted by an older Java build is drained as
        // a no-op; it can never double-tick a newly row-owned hopper.
        if(ordinaryOwner(p,state,world.blockEntity(p).orElse(null))){readyAt.remove(p);return;}
        if(!"true".equals(blocks.prop(state,"enabled")))return;
        long now=world.gameTime(),ready=readyAt.getOrDefault(p,now);
        if(ready>now) {world.scheduleBlock(blocks.blockKind(state),p,(int)Math.min(Integer.MAX_VALUE,ready-now),0);return;}
        var facing=blocks.facing(state);if(facing==null)return;
        try {
            var self=store(p);if(self==null)return;
            boolean pushed=transfer(self,store(facing.move(p)),Direction.DOWN,facing.opposite(),Timing.SCHEDULED);
            if(pushed)self=store(p);
            boolean pulled=transfer(store(Direction.UP.move(p)),self,Direction.DOWN,Direction.UP,Timing.SCHEDULED);
            boolean changed=pushed||pulled;
            readyAt.put(p,now+(changed?8:1));
            world.blockEntityField(p,"TransferCooldown",new IntTag(changed?8:0));
            world.scheduleBlock(blocks.blockKind(state),p,changed?8:1,0);
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
}
