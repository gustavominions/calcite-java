package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;

/** Waterlogging and adjacent source refill for a single stock template placement. */
final class StockTemplateFluids {
    private static final int WATER=1;
    private static final int[] REFILL={1,2,5,3,4};
    // inclusive stock block registry ranges from waterloggable_blocks
    private static final int[] WATERLOGGABLE_RANGES={
        34,34,61,61,94,107,136,137,167,198,223,235,244,245,254,264,
        266,305,329,331,337,337,369,379,395,413,421,422,424,426,431,433,
        436,437,452,452,455,455,459,461,464,465,527,527,538,539,557,580,
        582,584,588,593,616,618,661,685,687,687,701,710,725,725,727,727,
        794,825,847,847,858,888,890,890,897,937,949,960,985,986,989,992,
        995,996,1001,1004,1025,1027,1032,1034,1036,1037,1040,1040,1044,1060,1079,1079,
        1081,1084,1086,1088,1090,1092,1095,1097,1101,1103,1105,1107,1109,1111,1114,1116,
        1118,1120,1122,1124,1128,1130,1132,1134,1136,1138,1141,1142,1144,1144,1146,1146,
        1174,1189,1198,1213,1222,1245,1247,1249,1260,1263,1268,1270,1272,1274,1276,1278,
        1280,1282,1298,1298,1302,1302,
    };
    private static final BitSet WATERLOGGABLE=new BitSet();
    static {
        for(int i=0;i<WATERLOGGABLE_RANGES.length;i+=2)
            WATERLOGGABLE.set(WATERLOGGABLE_RANGES[i],WATERLOGGABLE_RANGES[i+1]+1);
    }

    private final FeatureRegion world;
    private final FeatureFacts facts;
    private final HashSet<Pos> placedSources=new HashSet<>();
    private ArrayList<Pos> pending=new ArrayList<>();

    StockTemplateFluids(FeatureRegion world) {
        this.world=world;
        this.facts=world.facts();
    }

    void placed(Pos pos,int state,int previous) {
        if(facts.fluidSource(state)) {
            placedSources.add(pos);
            return;
        }
        if(!container(state)) return;
        waterlog(pos,state,previous);
        if(!facts.fluidSource(previous)) pending.add(pos);
    }

    void refill() {
        boolean changed=true;
        while(changed&&!pending.isEmpty()) {
            changed=false;
            var left=new ArrayList<Pos>();
            for(var pos:pending) {
                int state=world.state(pos),source=state;
                for(int direction:REFILL) {
                    if(facts.fluidSource(source)) break;
                    var neighbor=NetherDecoration.moved(pos,NetherDecoration.SIDES[direction]);
                    int next=world.state(neighbor);
                    if(facts.fluidSource(next)&&!placedSources.contains(neighbor)) source=next;
                }
                if(facts.fluidSource(source)&&container(state)) {
                    waterlog(pos,state,source);
                    changed=true;
                } else left.add(pos);
            }
            pending=left;
        }
    }

    private static boolean container(int state) {
        int id=FeatureFacts.blockId(state);
        return WATERLOGGABLE.get(id)||id==147||id==148||id==842||id==843;
    }

    private void waterlog(Pos pos,int state,int source) {
        if(facts.fluid(source)!=WATER||!facts.fluidSource(source)
                ||!WATERLOGGABLE.get(FeatureFacts.blockId(state))) return;
        String shape=facts.shape(state);
        if(shape.equals("SlabBlock")&&FeatureFacts.property(state,"type","double")==state) return;
        int wet=FeatureFacts.property(state,"waterlogged","true");
        if(wet<0||wet==state) return;
        int flags=3;
        if((shape.equals("CampfireBlock")||shape.equals("CandleBlock"))&&FeatureFacts.property(state,"lit","true")==state) {
            wet=FeatureFacts.property(wet,"lit","false");
            if(shape.equals("CandleBlock")) flags=11;
        }
        world.set(pos,wet,flags);
        world.schedule(true,WATER,pos,0);
    }
}
