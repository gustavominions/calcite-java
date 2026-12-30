package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemLock;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** A live view of ordinary block inventory slots. Saved block entities remain authoritative. */
final class StockStorageMenu extends StockMenuContents {
    enum Kind {
        CHEST(27,2,"chest"), DOUBLE_CHEST(54,5,"chestDouble"), BARREL(27,2,"barrel"),
        HOPPER(5,16,"hopper"), DISPENSER(9,6,"dispenser"), DROPPER(9,6,"dropper"),
        SHULKER(27,21,"shulkerBox");
        final int size,menu;
        final String title;
        Kind(int size,int menu,String title) { this.size=size;this.menu=menu;this.title=title; }
    }
    private final LivePlayWorld world;
    private final List<BlockPos> parts;
    final Kind kind;
    private final Stack[] slots;
    private final Tag[] readItems;
    private boolean readCurrent;
    private LiveShulkerLids.Menu lid;
    private LiveContainerOpeners.Menu counted;

    StockStorageMenu(LivePlayWorld world,List<BlockPos> parts,Kind kind,Stack key) throws ProtocolException {
        this(world,parts,kind,key,false);
    }
    StockStorageMenu(LivePlayWorld world,List<BlockPos> parts,Kind kind,Stack key,boolean command) throws ProtocolException {
        this.world=Objects.requireNonNull(world);this.parts=List.copyOf(parts);this.kind=Objects.requireNonNull(kind);
        if(parts.size()!=(kind==Kind.DOUBLE_CHEST?2:1))throw new IllegalArgumentException("invalid storage parts");
        slots=new Stack[kind.size];
        readItems=new Tag[parts.size()];
        for(var pos:parts) {
            var entity=world.blockEntity(pos).orElseThrow(()->new ProtocolException("missing storage block entity"));
            String expected=calcite.world.LiveChunkEditor.countedId(world.state(pos).orElse(-1));
            if((kind==Kind.CHEST||kind==Kind.DOUBLE_CHEST||kind==Kind.BARREL)
                    &&(expected==null||(kind==Kind.BARREL)!=expected.equals("minecraft:barrel")
                            ||!new StringTag(expected).equals(entity.children().get("id"))))
                throw new ProtocolException("wrong counted block entity");
            // Command-only admission of resolved ordinary hopper and 3x3 parts.
            // Do not give a saved tag of another owner the block's slot count.
            if(command&&(kind==Kind.HOPPER||kind==Kind.DISPENSER||kind==Kind.DROPPER)){
                String id="minecraft:"+kind.title;
                var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
                int state=world.state(pos).orElse(-1);
                if(state<0||registry.blockType(state)!=registry.blockTypeId(id)
                        ||!new StringTag(id).equals(entity.children().get("id")))
                    throw new ProtocolException("wrong storage block entity");
            }
            if(entity.children().containsKey("LootTable"))throw new ProtocolException("unresolved storage loot");
            var lock=entity.children().get("lock");
            if(lock!=null&&!command) {
                var parsed=lock instanceof CompoundTag c?StockItemLock.fromFields(c.children()):null;
                if(parsed==null||!parsed.matches(key))throw new ProtocolException("storage is locked");
            }
        }
        refresh();
    }
    boolean canOpen(boolean spectator){
        if(kind!=Kind.SHULKER||spectator)return true;
        var p=parts.getFirst();
        return world.blockEntity(p).filter(e->new StringTag("minecraft:shulker_box").equals(e.children().get("id"))).isPresent()
                &&world.lids.canOpen(p,world.state(p).orElse(-1));
    }
    void opened(java.util.function.BooleanSupplier spectator,java.util.function.Supplier<calcite.game.Aabb> viewer){
        if(kind==Kind.SHULKER)lid=world.lids.opened(parts.getFirst(),spectator.getAsBoolean());
        else if(kind==Kind.CHEST||kind==Kind.DOUBLE_CHEST||kind==Kind.BARREL)counted=world.containers.open(parts,spectator,viewer);
    }
    boolean sameOwner(){return (lid==null||lid.live())&&(counted==null||counted.live());}
    void closed(boolean spectator){
        if(lid!=null){lid.close(spectator);lid=null;}
        if(counted!=null){counted.close(spectator);counted=null;}
    }
    int size() { return slots.length; }
    Stack slot(int n) { return slots[n]; }
    void set(int n,Stack stack) { slots[n]=stack; readCurrent=false; }
    byte[] open(int id)throws ProtocolException {
        return PlayContainerPackets.writeOpenScreen(new PlayContainerPackets.OpenScreen(id,kind.menu,
                new PlayContainerPackets.TranslatedTitle("container."+kind.title)));
    }
    /** Only immutable Items lists which were fully validated on the last read count. */
    boolean stillSaved() {
        if(!readCurrent)return false;
        for(int p=0;p<parts.size();p++){
            var entity=world.blockEntity(parts.get(p));
            if(entity.isEmpty()||entity.get().children().get("Items")!=readItems[p])return false;
        }
        return true;
    }

    boolean readable(){
        if(stillSaved())return true;
        try{readSlots(null,null);return true;}catch(ProtocolException invalid){return false;}
    }
    void refresh() throws ProtocolException {
        readCurrent=false;
        java.util.Arrays.fill(slots,null);
        readSlots(slots,readItems);
        readCurrent=true;
    }
    private void readSlots(Stack[] target,Tag[] fields)throws ProtocolException{
        int width=slots.length/parts.size();
        for(int p=0;p<parts.size();p++) {
            var entity=world.blockEntity(parts.get(p)).orElseThrow(()->new ProtocolException("storage block entity disappeared"));
            var raw=entity.children().get("Items");
            if(fields!=null)fields[p]=raw;
            if(raw==null)continue;
            if(!(raw instanceof ListTag list))throw new ProtocolException("invalid storage item list");
            boolean[] seen=new boolean[width];
            for(var row:list.elements()) {
                if(!(row instanceof CompoundTag item)||!(item.children().get("Slot") instanceof ByteTag slot))
                    throw new ProtocolException("invalid storage item slot");
                int n=Byte.toUnsignedInt(slot.value());
                if(n>=width||seen[n])throw new ProtocolException("duplicate or invalid storage slot");
                seen[n]=true;
                var decoded=StockItemData.fromOwnedStockPlay(item);
                if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null)
                    throw new ProtocolException("unsupported storage stack");
                if(target!=null)target[p*width+n]=decoded.stack();
            }
        }
    }
    private boolean shulkerOwner(BlockPos pos){
        var state=world.state(pos);
        if(state.isEmpty())return false;
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int block=state.getAsInt();
        return block>=0&&block<registry.blockStates().size()&&registry.blockName(registry.blockType(block)).endsWith("shulker_box")
                &&world.blockEntity(pos).filter(e->new StringTag("minecraft:shulker_box").equals(e.children().get("id"))).isPresent();
    }

    /** Resolved ordinary shulker command admission; nested item-storage owners stay out. */
    boolean admitsCommandItems(){
        if(kind!=Kind.SHULKER)return true;
        if(!shulkerOwner(parts.getFirst()))return false;
        for(Stack stack:slots)if(!ordinaryCommandStack(stack))return false;
        return true;
    }
    private boolean ordinaryCommandStack(Stack stack){
        if(stack==null||kind!=Kind.SHULKER)return true;
        if(!mayPlace(stack))return false;
        for(var change:stack.patch()){
            if(change.value()==null)continue;
            switch(change.component()){
                case CONTAINER,BUNDLE_CONTENTS,CHARGED_PROJECTILES,CONTAINER_LOOT,USE_REMAINDER,
                        SULFUR_CUBE_CONTENT,BLOCK_ENTITY_DATA,ENTITY_DATA,BUCKET_ENTITY_DATA,BEES -> {return false;}
                default -> {}
            }
        }
        return true;
    }
    boolean writeCommandItem(int slot,Stack stack)throws IOException{
        if(!ordinaryCommandStack(stack))return false;
        set(slot,stack);save();return true;
    }
    void save() throws IOException {
        int width=slots.length/parts.size();
        for(int p=0;p<parts.size();p++) {
            var rows=new ArrayList<Tag>();
            for(int n=0;n<width;n++) {
                Stack stack=slots[p*width+n];if(stack==null)continue;
                var saved=StockItemData.toSavedPlay(stack);
                if(saved==null)throw new ProtocolException("empty storage stack");
                var fields=new java.util.LinkedHashMap<>(saved.children());
                fields.put("Slot",new ByteTag((byte)n));rows.add(new CompoundTag(fields));
            }
            // Native save of an empty shulker removes Items, unlike ordinary containers.
            if(kind==Kind.SHULKER&&rows.isEmpty()){
                if(!shulkerOwner(parts.get(p)))throw new ProtocolException("wrong shulker block entity");
                world.blockEntityFields(parts.get(p),java.util.Map.of(),java.util.Set.of("Items"));
            }else world.blockEntityField(parts.get(p),"Items",new ListTag(rows.isEmpty()?0:10,rows));
        }
    }
    boolean mayPlace(Stack stack) {
        return kind!=Kind.SHULKER || !StockItemData.name(stack.item()).endsWith("shulker_box");
    }
}
