package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.*;

/** The stock writable book placement part of LecternBlock.placeBook. */
final class StockLecternPlacement {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int BOOK=StockItemData.id("minecraft:writable_book");
    static boolean book(Stack held){return held!=null&&held.item()==BOOK;}
    static boolean empty(int state){
        String s=R.commandText(state);
        return s.startsWith("minecraft:lectern[")&&s.contains("has_book=false");
    }
    static boolean next(int before,int after){
        if(!empty(before))return false;
        String s=R.commandText(before);
        return s.contains("powered=false")&&R.commandText(after).equals(s.replace("has_book=false","has_book=true"));
    }
    static CompoundTag bookTag(Stack held)throws IOException{
        if(!book(held)||held.count()!=1)return null;
        if(!held.patch().isEmpty()&&(held.patch().size()!=1||held.patch().getFirst().component()!=Component.WRITABLE_BOOK
                ||!(held.patch().getFirst().value() instanceof WritableBook)))return null;
        try{return StockItemData.toSavedPlay(held);}catch(calcite.wire.ProtocolException unsupported){return null;}
    }
    static boolean noComparators(LivePlayWorld world,BlockPos pos){
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}})
            for(int step=1;step<=2;step++){
                var cell=world.state(pos.offset(d[0]*step,0,d[1]*step));
                if(cell.isEmpty()||R.blockName(R.blockType(cell.getAsInt())).equals("minecraft:comparator"))return false;
            }
        return true;
    }
    static boolean row(BlockPos pos,CompoundTag row){
        var f=row.children();
        return Set.of("id","x","y","z","keepPacked").containsAll(f.keySet())
                &&new StringTag("minecraft:lectern").equals(f.get("id"))
                &&new IntTag(pos.x()).equals(f.get("x"))&&new IntTag(pos.y()).equals(f.get("y"))&&new IntTag(pos.z()).equals(f.get("z"))
                &&(!f.containsKey("keepPacked")||new ByteTag((byte)0).equals(f.get("keepPacked")));
    }
    static CompoundTag insert(CompoundTag old,CompoundTag book){
        var f=new LinkedHashMap<>(old.children());
        f.put("Book",book);f.put("Page",new IntTag(0));return new CompoundTag(f);
    }
    private StockLecternPlacement(){}
}
