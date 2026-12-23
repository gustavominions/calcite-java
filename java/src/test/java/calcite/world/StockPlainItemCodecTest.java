package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.*;

public final class StockPlainItemCodecTest {
    public static void main(String[] args)throws Exception{
        var items=ScalarItemStacks.builtin();var codec=items.stockMapCodec();
        int rows=0;
        for(int id=0;id<items.itemCount();id++){
            if(items.item(id).key().equals("minecraft:air"))continue;
            for(int count:new int[]{1,items.item(id).maximumStack()}){
                var stack=new Stack(id,count,List.of());var actual=new PacketWriter();codec.write(actual,stack);
                byte[] expected=new PacketWriter().varInt(count).varInt(id).varInt(0).varInt(0).toByteArray();
                assert Arrays.equals(expected,actual.toByteArray()):items.item(id).key();
                var read=new PacketReader(expected);assert codec.read(read).equals(stack);read.finish();
                assert StockItemData.hashVisiblePlay(stack).equals(new PlayContainerPackets.HashedStack(id,count,Map.of(),Set.of()));
                assert StockItemData.toSavedPlay(stack).equals(new CompoundTag(Map.of("id",new StringTag(items.item(id).key()),"count",new IntTag(count))));
                rows++;
            }
        }
        assert StockItemData.hashVisiblePlay(null).equals(PlayContainerPackets.HashedStack.EMPTY);
        System.out.println("stock plain live wire/hash/save "+rows+" valid item/count rows");
    }
}
