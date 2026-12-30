package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;

/** Stock crafter pulse and countdown. Ordinary nonempty success is restricted to a verified
 * same-column idle barrel or crafter which can hold the complete plain result and remainders. */
final class StockEmptyCrafter {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int KIND=R.blockTypeId("minecraft:crafter"),FIRST=first(KIND),END=first(KIND+1);
    private static int first(int kind){
        int lo=0,hi=R.blockStates().size();
        while(lo<hi){int mid=lo+(hi-lo)/2;if(R.blockType(mid)<kind)lo=mid+1;else hi=mid;}
        return lo;
    }
    private static final byte[] FLAGS=flags();
    private static byte[] flags(){
        var out=new byte[END-FIRST];for(int s=FIRST;s<END;s++){
            var name=R.commandText(s);out[s-FIRST]=(byte)((name.contains("triggered=true")?1:0)|(name.contains("crafting=true")?2:0));
        }
        return out;
    }
    private static final StringTag ID=new StringTag("minecraft:crafter");
    private static final Set<String> FIELDS=Set.of("id","x","y","z","Items","disabled_slots","triggered","crafting_ticks_remaining",
            "LootTable","LootTableSeed");
    private static boolean stockTable(Tag raw){
        if(!(raw instanceof StringTag table))return false;
        var name=table.value();if(!name.startsWith("minecraft:")||name.length()==10)return false;
        for(int i=10;i<name.length();i++){
            char c=name.charAt(i);
            if(!(c>='a'&&c<='z'||c>='0'&&c<='9'||c=='_'||c=='.'||c=='/'||c=='-'))return false;
        }
        return true;
    }
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final LiveBlockUpdates blocks;
    private final LiveFluidWorld fluids;
    private StockCraftingRecipes recipes;
    void bindRecipes(StockCraftingRecipes catalog){
        if(recipes!=null)throw new IllegalStateException("stock crafter recipes already bound");
        recipes=Objects.requireNonNull(catalog);world.bindStockCrafterRecipes();
    }
    StockEmptyCrafter(LivePlayWorld world,TicketedStockLevel level,LiveBlockUpdates blocks,LiveFluidWorld fluids){
        this.world=world;this.level=level;this.blocks=blocks;this.fluids=fluids;
    }
    static boolean handles(int state){return state>=FIRST&&state<END;}
    private static int field(CompoundTag row,String key){
        var value=row.children().get(key);return value==null?0:value instanceof IntTag i?i.value():-1;
    }
    static int remaining(CompoundTag row){return field(row,"crafting_ticks_remaining");}
    /** Canonical loaded slots are ordered, distinct indices from 0 to 8. */
    static int disabled(CompoundTag row){
        var raw=row.children().get("disabled_slots");if(raw==null)return 0;
        if(!(raw instanceof IntArrayTag array))return -1;
        int prev=-1;var values=array.value();for(int slot:values){if(slot<=prev||slot>=9)return -1;prev=slot;}
        return values.length;
    }
    static boolean canonical(BlockPos p,int state,CompoundTag row){return canonical(p,state,row,false);}
    static boolean canonical(BlockPos p,int state,CompoundTag row,boolean nonempty){
        if(!handles(state)||row==null)return false;
        var fields=row.children();
        if(!FIELDS.containsAll(fields.keySet())||!ID.equals(fields.get("id"))||
                !new IntTag(p.x()).equals(fields.get("x"))||!new IntTag(p.y()).equals(fields.get("y"))||
                !new IntTag(p.z()).equals(fields.get("z")))return false;
        // Native has_loot_table fails before recipe or loot access, and
        // getRedstoneSignal reads only disabled slots while loot is pending.
        // Admit only the supported canonical saved table and seed fields;
        // never resolve, generate or replace the table.
        var table=fields.get("LootTable");var seed=fields.get("LootTableSeed");
        if(table==null?seed!=null:!stockTable(table)||seed!=null&&!(seed instanceof LongTag))return false;
        var items=fields.get("Items");
        if(items!=null&&(!(items instanceof ListTag list)||list.elementType()!=0&&list.elementType()!=10))return false;
        if(items instanceof ListTag list&&!list.elements().isEmpty()){
            if(!nonempty||table!=null)return false;
            var slots=StockCrafterGrid.read(row,9);if(slots==null)return false;
            if(fields.get("disabled_slots") instanceof IntArrayTag off)for(int slot:off.value())
                if(slot<0||slot>=9||slots.get(slot)!=null)return false;
        }
        int triggered=field(row,"triggered"),left=remaining(row);
        int flags=FLAGS[state-FIRST];
        return disabled(row)>=0&&triggered>=0&&triggered<=1&&left>=0&&left<=6&&
                (flags&1)==triggered&&((flags&2)==0||left>0);
    }
    static CompoundTag admitted(LivePlayWorld world,BlockPos p,int state){
        var row=world.blockEntity(p).orElse(null);
        return canonical(p,state,row,world.hasStockCrafterRecipes())&&world.uniqueBlockEntity(p,row)?row:null;
    }
    static OptionalInt signal(LivePlayWorld world,BlockPos p,int state){
        var row=admitted(world,p,state);if(row==null)return OptionalInt.empty();
        int occupied=row.children().get("Items") instanceof ListTag list?list.elements().size():0;
        return OptionalInt.of(disabled(row)+occupied);
    }
    void power(BlockPos at,int state,boolean powered)throws IOException{
        if(!handles(state)||powered==((FLAGS[state-FIRST]&1)!=0))return;
        var row=admitted(world,at,state);if(row==null)return;
        int next=blocks.with(state,"triggered",Boolean.toString(powered));
        if(!powered)next=blocks.with(next,"crafting","false");
        long due=Math.addExact(world.gameTime(),4);
        world.replaceEmptyCrafter(at,state,next,row,"triggered",powered?1:0,2,
                powered?()->world.scheduleBlockAt(blocks.blockKind(state),at,due,0):null);
    }
    void scheduled(BlockPos at,int state){
        var row=admitted(world,at,state);if(row==null)return;
        if(!(row.children().get("Items") instanceof ListTag items)||items.elements().isEmpty()){
            // Native CRAFTER_FAIL without opening pending loot or drawing RNG.
            fluids.eventFrom(at,1050,0,-1);return;
        }
        if(recipes==null)return;
        try{
            var grid=StockCrafterGrid.read(row,9);if(grid==null)return;
            String orientation=blocks.prop(state,"orientation");if(orientation==null)return;
            var facing=calcite.game.FlowingFluid.Direction.valueOf(orientation.substring(0,orientation.indexOf('_')).toUpperCase(Locale.ROOT));
            var target=facing.move(at);if(!at.chunk().equals(target.chunk()))return;
            int targetState=world.state(target).orElse(-1);
            if(targetState<0)return;
            var targetRow=world.blockEntity(target).orElse(null);
            if(!StockCrafterGrid.canonicalDestination(target,targetState,targetRow)||!world.uniqueBlockEntity(target,targetRow))return;
            boolean balanced=handles(targetState);
            // Native notifies target comparators after every inserted item. Do
            // not coalesce an observable chain of intermediate signal states.
            if(balanced&&blocks.hasStockOutputComparator(target))return;
            var plan=StockCrafterGrid.craft(recipes,grid,StockCrafterGrid.read(targetRow,balanced?9:27),
                    balanced?StockCrafterGrid.disabledMask(targetRow):0);
            if(plan==null)return; // no speculative spill, custom recipe or map post-processing
            int next=blocks.with(state,"crafting","true");
            if(world.completeStockCrafter(at,state,next,row,target,targetState,targetRow,plan)){
                blocks.analogChanged(target);blocks.analogChanged(at);
            }
        }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var f=row.children();if(!ID.equals(f.get("id")))return false;
        if(remaining(row)<=0)return true; // no current supported operation can start a crafting countdown
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var p=new BlockPos(x.value(),y.value(),z.value());if(!p.chunk().equals(column))return true;
        int state=world.state(p).orElse(-1);var actual=admitted(world,p,state);if(actual==null)return true;
        int nextLeft=remaining(actual)-1;if(nextLeft<0)return true;
        int next=nextLeft==0?blocks.with(state,"crafting","false"):state;
        world.replaceEmptyCrafter(p,state,next,actual,"crafting_ticks_remaining",nextLeft,3,null);
        return true;
    }
    void tick(Set<BlockPos.ChunkPos> columns)throws IOException{
        for(var column:columns){
            var full=level.full(new ChunkPos(column.x(),column.z()));
            if(full.isEmpty()||full.get().document()==null||
                    !(full.get().document().tag().children().get("block_entities") instanceof ListTag list))continue;
            for(var row:list.elements())if(row instanceof CompoundTag c)tickRow(column,c);
        }
    }
}
