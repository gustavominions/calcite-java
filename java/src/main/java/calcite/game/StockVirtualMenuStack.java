package calcite.game;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.ArrayList;

/** Exact ordinary stock projection used by the explicitly admitted virtual menu owner. */
public final class StockVirtualMenuStack {
    private StockVirtualMenuStack(){}
    /** The older scalar projection intentionally rejects bundle components. Admit only the
     * already supported stock bundle tree, checking its bare scalar stack and every child;
     * no other new component family or custom registry can pass this virtual-menu gate. */
    public static boolean valid(Stack stack)throws calcite.wire.ProtocolException {
        var items=calcite.wire.ScalarItemStacks.builtin();
        return valid(stack,items,new calcite.game.BundleContents(items),0);
    }
    private static boolean valid(Stack stack,calcite.wire.ScalarItemStacks items,
                                          calcite.game.BundleContents bundles,int depth)throws calcite.wire.ProtocolException {
        if(depth>64)return false;
        var bare=new ArrayList<calcite.wire.ScalarItemStacks.Change>();
        boolean hasBundle=false;
        for(var change:stack.patch()){
            if(change.component()==calcite.wire.ScalarItemStacks.Component.BUNDLE_CONTENTS){
                if(!bundles.isBundle(stack)||!(change.value() instanceof calcite.wire.ScalarItemStacks.BundleValue))return false;
                hasBundle=true;
            }else bare.add(change);
        }
        if(items.scalarLimitError(hasBundle?new Stack(stack.item(),stack.count(),bare):stack)!=null)return false;
        if(!hasBundle)return true;
        var nested=bundles.contents(stack);
        var weight=bundles.contentWeight(nested);
        if(weight.isEmpty()||weight.orElseThrow().compareTo(calcite.game.BundleContents.Weight.ONE)>0)return false;
        for(var child:nested)if(!valid(child,items,bundles,depth+1))return false;
        return true;
    }
}
