package calcite.world;

import calcite.world.FeatureRegion.Pos;

/** Pale moss carpet and the randomly sided topper placed above it. */
final class MossCarpetPlacement {
    private static final String[] SIDES={"north","east","south","west"};
    private static final int[][] DELTA={{0,-1,3},{1,0,4},{0,1,2},{-1,0,5}};
    private static final int CARPET=SurfaceAssets.state("minecraft:pale_moss_carpet");
    private MossCarpetPlacement() {}

    private static boolean has(int state,String side) {
        return FeatureFacts.property(state,side,"none")!=state;
    }
    static int update(FeatureRegion w,Pos pos,int state,boolean createSides) {
        boolean bottom=FeatureFacts.property(state,"bottom","true")==state;
        int above=w.state(pos.move(0,1,0)),below=w.state(pos.move(0,-1,0));
        int carpet=FeatureFacts.blockId(state);
        for(int i=0;i<4;i++) {
            var d=DELTA[i];String side=SIDES[i];
            int neighbor=w.state(pos.move(d[0],0,d[1]));
            String value="none";
            if(FeatureWallAttachments.supports(w.facts(),neighbor,d[2])) {
                if(createSides||bottom||FeatureFacts.property(state,side,"low")==state) value="low";
                else if(FeatureFacts.property(state,side,"tall")==state) value="tall";
            }
            if(value.equals("low")) {
                if(FeatureFacts.blockId(above)==carpet&&has(above,side)
                        &&FeatureFacts.property(above,"bottom","false")==above)value="tall";
                if(!bottom&&FeatureFacts.blockId(below)==carpet&&!has(below,side))value="none";
            }
            state=FeatureFacts.property(state,side,value);
        }
        return state;
    }
    static boolean hasFaces(int state) {
        if(FeatureFacts.property(state,"bottom","true")==state) return true;
        for(String side:SIDES) if(has(state,side)) return true;
        return false;
    }
    static void place(FeatureRegion w,Pos pos) {
        int base=update(w,pos,CARPET,true);
        w.set(pos,base,2);
        Pos top=pos.move(0,1,0);
        int previous=w.state(top);
        boolean carpet=FeatureFacts.blockId(previous)==FeatureFacts.blockId(CARPET);
        if((carpet&&FeatureFacts.property(previous,"bottom","true")==previous)
                ||(!carpet&&!w.facts().replaceable(previous)))return;
        int state=update(w,top,FeatureFacts.property(CARPET,"bottom","false"),true);
        // worldgen toppers use the region's random, not the feature's random
        for(String side:SIDES)if(has(state,side)&&!w.regionRandom().nextBoolean())
            state=FeatureFacts.property(state,side,"none");
        if(hasFaces(state)&&state!=previous) {
            w.set(top,state,2);
            w.set(pos,update(w,pos,base,true),2);
        }
    }
}
