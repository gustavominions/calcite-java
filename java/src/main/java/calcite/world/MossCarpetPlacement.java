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
    private static int update(FeatureRegion w,Pos pos,int state) {
        boolean bottom=FeatureFacts.property(state,"bottom","true")==state;
        int above=w.state(pos.move(0,1,0)),below=w.state(pos.move(0,-1,0));
        for(int i=0;i<4;i++) {
            var d=DELTA[i];String side=SIDES[i];
            int neighbor=w.state(pos.move(d[0],0,d[1]));
            boolean attached=w.facts().sturdy(neighbor,d[2])||w.facts().collisionFace(neighbor,d[2]);
            String value="none";
            if(attached) {
                value="low";
                if(FeatureFacts.blockId(above)==FeatureFacts.blockId(CARPET)&&has(above,side)
                        &&FeatureFacts.property(above,"bottom","false")==above)value="tall";
                if(!bottom&&FeatureFacts.blockId(below)==FeatureFacts.blockId(CARPET)&&!has(below,side))value="none";
            }
            state=FeatureFacts.property(state,side,value);
        }
        return state;
    }
    static void place(FeatureRegion w,WorldgenRandom random,Pos pos) {
        int base=update(w,pos,CARPET);
        w.set(pos,base,2);
        Pos top=pos.move(0,1,0);
        int previous=w.state(top);
        boolean carpet=FeatureFacts.blockId(previous)==FeatureFacts.blockId(CARPET);
        if((carpet&&FeatureFacts.property(previous,"bottom","true")==previous)
                ||(!carpet&&!w.facts().replaceable(previous)))return;
        int state=update(w,top,FeatureFacts.property(CARPET,"bottom","false"));
        for(String side:SIDES)if(has(state,side)&&!random.nextBoolean())
            state=FeatureFacts.property(state,side,"none");
        boolean any=false;for(String side:SIDES)any|=has(state,side);
        if(any&&state!=previous) {
            w.set(top,state,2);
            w.set(pos,update(w,pos,base),2);
        }
    }
}
