package calcite.world;

import calcite.world.FeatureRegion.Pos;

final class FeatureWallAttachments {
    private static final int[] HORIZONTAL={2,5,3,4};
    private static final int MOVING_PISTON=FeatureFacts.blockId(SurfaceAssets.state("minecraft:moving_piston"));
    private FeatureWallAttachments() {}

    static boolean supports(FeatureFacts facts,int support,int face) {
        // no moving piston collision pieces in a detached feature region
        return FeatureFacts.blockId(support)!=MOVING_PISTON
                &&(facts.sturdy(support,face)||facts.collisionFace(support,face));
    }

    static int vine(FeatureRegion world,Pos pos,int state) {
        int above=world.state(pos.move(0,1,0));
        boolean aboveVine=FeatureFacts.blockId(above)==FeatureFacts.blockId(state);
        boolean any=false;
        if(active(state,"up")) {
            // stock vine update checks the top face of the block above
            if(supports(world.facts(),above,1)) any=true;
            else state=FeatureFacts.property(state,"up","false");
        }
        for(int direction:HORIZONTAL) {
            String face=FeaturePredicates.direction(direction);
            if(!active(state,face)) continue;
            var neighbor=NetherDecoration.moved(pos,NetherDecoration.SIDES[direction]);
            if(supports(world.facts(),world.state(neighbor),direction^1)||aboveVine&&active(above,face)) any=true;
            else state=FeatureFacts.property(state,face,"false");
        }
        return any?state:FeatureRegion.AIR;
    }

    static int multiface(FeatureFacts facts,int state,int direction,int neighbor) {
        String face=FeaturePredicates.direction(direction);
        if(active(state,face)&&!supports(facts,neighbor,direction^1))
            state=FeatureFacts.property(state,face,"false");
        for(int d=0;d<6;d++) if(active(state,FeaturePredicates.direction(d))) return state;
        return FeatureRegion.AIR;
    }

    private static boolean active(int state,String face) {
        return FeatureFacts.property(state,face,"true")==state;
    }
}
