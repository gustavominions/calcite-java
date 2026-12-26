package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Native chiseled bookshelf selection and canonical ordinary saved stock slots. */
final class StockChiseledBookshelf {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> BOOKS=Set.of("book","written_book","enchanted_book","writable_book","knowledge_book")
            .stream().map(n->StockItemData.id("minecraft:"+n)).collect(java.util.stream.Collectors.toUnmodifiableSet());
    static boolean handles(int state){return R.blockName(R.blockType(state)).equals("minecraft:chiseled_bookshelf");}
    static boolean book(Stack stack){return stack!=null&&BOOKS.contains(stack.item());}
    static boolean enchanted(Stack stack){return stack!=null&&StockItemData.name(stack.item()).equals("minecraft:enchanted_book");}
    static boolean occupied(int state,int slot){return R.commandText(state).contains("slot_"+slot+"_occupied=true");}
    static int slot(int state,PlayerBlockUse.Hit hit){
        if(!handles(state))return -1;
        var face=hit.face();
        if(face==PlayerBlockUse.Face.DOWN||face==PlayerBlockUse.Face.UP
                ||!R.commandText(state).contains("facing="+face.name().toLowerCase(Locale.ROOT)))return -1;
        var adjacent=face.neighbor(hit.pos());var at=hit.location();
        double rx=at.x()-adjacent.x(),ry=at.y()-adjacent.y(),rz=at.z()-adjacent.z();
        float across=switch(face){case NORTH->(float)(1-rx);case SOUTH->(float)rx;case WEST->(float)rz;case EAST->(float)(1-rz);default->throw new AssertionError(face);};
        return section(across,3)+3*section(1f-(float)ry,2);
    }
    private static int section(float along,int most){return Math.clamp((int)Math.floor((along*16f)/(16f/most)),0,most-1);}
    static CompoundTag bookTag(Stack held){
        if(!book(held)||held.count()<1)return null;
        // Only ordinary stock book content (not arbitrary attached item components).
        var name=StockItemData.name(held.item());
        if(!held.patch().isEmpty()){
            if(held.patch().size()!=1||held.patch().getFirst().value()==null)return null;
            var c=held.patch().getFirst().component();
            if(!(name.equals("minecraft:writable_book")&&c==Component.WRITABLE_BOOK
                    ||name.equals("minecraft:written_book")&&c==Component.WRITTEN_BOOK
                    ||name.equals("minecraft:enchanted_book")&&c==Component.STORED_ENCHANTMENTS
                    ||name.equals("minecraft:knowledge_book")&&c==Component.RECIPES))return null;
        }
        try{return StockItemData.toSavedPlay(new Stack(held.item(),1,held.patch()));}
        catch(calcite.wire.ProtocolException unsupported){return null;}
    }
    static boolean next(int before,int after,int slot,boolean put){
        if(slot<0||slot>=6||!handles(before)||!handles(after)||occupied(before,slot)==put)return false;
        String key="slot_"+slot+"_occupied=";
        return R.commandText(after).equals(R.commandText(before).replace(key+!put,key+put));
    }
    record Books(CompoundTag row,CompoundTag[] entries,Stack[] stacks) {
        CompoundTag changed(int slot,CompoundTag item){
            var elements=new ArrayList<Tag>();
            for(int i=0;i<6;i++){
                if(i==slot){
                    if(item!=null){var f=new LinkedHashMap<>(item.children());f.put("Slot",new ByteTag((byte)i));elements.add(new CompoundTag(f));}
                }else if(entries[i]!=null)elements.add(entries[i]);
            }
            var f=new LinkedHashMap<>(row.children());f.put("Items",new ListTag(elements.isEmpty()?0:10,elements));
            f.put("last_interacted_slot",new IntTag(slot));return new CompoundTag(f);
        }
    }
    static Books read(BlockPos p,int state,CompoundTag row){
        var f=row.children();
        if(!handles(state)||!Set.of("id","x","y","z","Items","last_interacted_slot","keepPacked").containsAll(f.keySet())
                ||!new StringTag("minecraft:chiseled_bookshelf").equals(f.get("id"))
                ||!new IntTag(p.x()).equals(f.get("x"))||!new IntTag(p.y()).equals(f.get("y"))||!new IntTag(p.z()).equals(f.get("z"))
                ||f.containsKey("keepPacked")&&!new ByteTag((byte)0).equals(f.get("keepPacked"))
                ||!(f.get("last_interacted_slot") instanceof IntTag last)||last.value()<-1||last.value()>5
                ||!(f.get("Items") instanceof ListTag list)||(list.elements().isEmpty()?list.elementType()!=0:list.elementType()!=10))return null;
        var entries=new CompoundTag[6];var stacks=new Stack[6];int previous=-1;
        for(var value:list.elements()){
            if(!(value instanceof CompoundTag entry)||!(entry.children().get("Slot") instanceof ByteTag index))return null;
            int slot=index.value();
            if(slot<=previous||slot>=6)return null;
            previous=slot;var body=new LinkedHashMap<>(entry.children());body.remove("Slot");
            var tag=new CompoundTag(body);var decoded=StockItemData.fromSavedPlay(tag);var stack=decoded.stack();
            if(decoded.partial()||stack==null||stack.count()!=1||!Objects.equals(bookTag(stack),tag))return null;
            entries[slot]=entry;stacks[slot]=stack;
        }
        for(int slot=0;slot<6;slot++)if(occupied(state,slot)!=(stacks[slot]!=null))return null;
        return new Books(row,entries,stacks);
    }
    private StockChiseledBookshelf(){}
}
