package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;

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
        return vine(state,d->world.state(NetherDecoration.moved(pos,NetherDecoration.SIDES[d])),
                (support,face)->supports(world.facts(),support,face)?1:0);
    }

    /** A live face may also be kept by the corresponding face of the vine directly above. */
    static int vine(int state,IntUnaryOperator neighbor,IntBinaryOperator supports) {
        int above=neighbor.applyAsInt(1);
        boolean aboveVine=above>=0&&FeatureFacts.blockId(above)==FeatureFacts.blockId(state);
        boolean any=false;
        if(active(state,"up")) {
            // VineBlock tests the top face of the block above, not its underside.
            int face=above<0?-1:supports.applyAsInt(above,1);
            if(face<0)return -1;
            if(face!=0)any=true;
            else state=FeatureFacts.property(state,"up","false");
        }
        for(int direction:HORIZONTAL) {
            String face=FeaturePredicates.direction(direction);
            if(!active(state,face))continue;
            if(aboveVine&&active(above,face)){any=true;continue;}
            int side=neighbor.applyAsInt(direction);
            int held=side<0?-1:supports.applyAsInt(side,direction^1);
            if(held<0||held==0&&above<0)return -1;
            if(held!=0)any=true;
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
