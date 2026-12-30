package calcite.runtime;

import calcite.game.FlowingFluid.Direction;
import calcite.world.VanillaWorldRegistries;
import java.util.Set;
import java.util.HashSet;
import java.util.function.IntSupplier;

/** Stock FenceBlock and IronBarsBlock notified-side geometry. */
public final class LiveFencePaneSupport {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Set<Integer> FENCES=fences(),PANES=panes();
    private static final int NETHER=R.blockTypeId("minecraft:nether_brick_fence");
    private LiveFencePaneSupport(){}
    private static Set<Integer> fences(){var out=new HashSet<Integer>();for(String wood:java.util.List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar","nether_brick"))out.add(R.blockTypeId("minecraft:"+wood+"_fence"));
        if(out.size()!=14||out.contains(-1))throw new IllegalStateException("native fences");return Set.copyOf(out);}
    private static Set<Integer> panes(){var out=new HashSet<Integer>();for(String color:java.util.List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black"))out.add(R.blockTypeId("minecraft:"+color+"_stained_glass_pane"));
        for(String name:java.util.List.of("glass_pane","iron_bars","copper_bars","exposed_copper_bars","weathered_copper_bars","oxidized_copper_bars","waxed_copper_bars","waxed_exposed_copper_bars","waxed_weathered_copper_bars","waxed_oxidized_copper_bars"))out.add(R.blockTypeId("minecraft:"+name));
        if(out.size()!=26||out.contains(-1))throw new IllegalStateException("native panes");return Set.copyOf(out);}
    public static boolean fence(int state){return FENCES.contains(R.blockType(state));}
    public static boolean pane(int state){return PANES.contains(R.blockType(state));}
    public static boolean handles(int state){return fence(state)||pane(state);}
    public static boolean sameFence(int state,int neighbor){return fence(neighbor)&&(R.blockType(state)==NETHER)==(R.blockType(neighbor)==NETHER);}
    public static boolean gateAcross(Direction facing,Direction notified){return facing!=null&&facing.ordinal()/2!=notified.ordinal()/2;}
    /** Preserve the old shape on unknown geometry, unless a different native join term proves it. */
    public static int join(boolean linked,int exception,IntSupplier sturdy){
        if(linked)return 1;
        if(exception==1)return 0;
        if(exception<0)return -1;
        return sturdy.getAsInt();
    }
}
