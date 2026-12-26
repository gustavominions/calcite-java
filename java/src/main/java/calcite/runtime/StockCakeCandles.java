package calcite.runtime;

import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.Arrays;

/** The pinned vanilla candles tag and its ordinary default candle cake states. */
final class StockCakeCandles {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int WHOLE=R.blockStates().decode(new StringTag("minecraft:cake"));
    private static final int[] CAKE_BY_ITEM=new int[ScalarItemStacks.builtin().itemCount()];
    private static final int[] CAKES=new int[17];
    static{
        Arrays.fill(CAKE_BY_ITEM,-1);
        for(int i=0;i<CAKES.length;i++){
            var candle=R.blockName(1044+i);var cake=R.blockName(1061+i);
            if(!cake.equals(candle+"_cake"))throw new IllegalStateException("unexpected pinned candle cake pair");
            int item=StockItemData.id(candle),state=R.blockStates().decode(new StringTag(cake));
            if(CAKE_BY_ITEM[item]!=-1)throw new IllegalStateException("duplicate stock cake candle");
            CAKE_BY_ITEM[item]=state;CAKES[i]=state;
        }
        Arrays.sort(CAKES);
    }
    private StockCakeCandles(){}
    static int cake(ScalarItemStacks.Stack stack){
        int item=stack==null?-1:stack.item();return item<0||item>=CAKE_BY_ITEM.length?-1:CAKE_BY_ITEM[item];
    }
    static boolean defaultCandleCake(int state){return Arrays.binarySearch(CAKES,state)>=0;}
}
