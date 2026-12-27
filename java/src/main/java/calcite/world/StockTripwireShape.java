package calcite.world;

/** TripWireBlock.updateShape shared by stock structures and live block notifications.
 * Only the notified horizontal connection is written; hook-line and contact logic are separate owners. */
public final class StockTripwireShape {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int WIRE=R.blockTypeId("minecraft:tripwire"),HOOK=R.blockTypeId("minecraft:tripwire_hook");
    private static final int FIRST=R.definitionAt(WIRE).first(),END=R.definitionAt(WIRE+1).first();
    private StockTripwireShape(){}
    public static boolean handles(int state){return state>=FIRST&&state<END;}

    /** Native directions down/up/north/south/west/east. An unavailable neighbor is not air. */
    public static int updated(int state,int direction,int neighbor){
        if(!handles(state)||direction<2||direction>5||neighbor<0)return state;
        boolean connected=handles(neighbor)||(R.blockType(neighbor)==HOOK&&
                FeatureFacts.property(neighbor,"facing",FeaturePredicates.direction(direction^1))==neighbor);
        return FeatureFacts.property(state,FeaturePredicates.direction(direction),Boolean.toString(connected));
    }
}
