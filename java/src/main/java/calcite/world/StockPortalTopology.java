package calcite.world;

import calcite.world.FeatureRegion.Pos;

/** Detached shape check when a tree or structure changes a portal's neighbors. */
final class StockPortalTopology {
    private static final int MAX_WIDTH=21,MAX_HEIGHT=21,MIN_WIDTH=2,MIN_HEIGHT=3;
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private StockPortalTopology() {}

    static int update(FeaturePredicates checks,FeatureRegion world,Pos pos,int state,int side,int neighbor) {
        boolean x=FeatureFacts.property(state,"axis","z")!=state;
        if((side>=2&&(side>=4)!=x)||portal(neighbor))return state;
        return complete(checks,world,pos,x)?state:FeatureRegion.AIR;
    }

    private static boolean complete(FeaturePredicates checks,FeatureRegion world,Pos pos,boolean x) {
        int right=x?4:3,left=right^1;
        int bottom=Math.max(world.level().minY(),pos.y()-MAX_HEIGHT);
        while(pos.y()>bottom&&empty(checks,world.state(pos.move(0,-1,0))))pos=pos.move(0,-1,0);
        int fromLeft=edge(checks,world,pos,left)-1;
        if(fromLeft<0)return false;
        pos=along(pos,left,fromLeft);
        int width=edge(checks,world,pos,right);
        if(width<MIN_WIDTH)return false;
        int blocks=0,height=0;
        Pos row=pos;
        rows: for(;height<MAX_HEIGHT;height++,row=row.move(0,1,0)) {
            if(!frame(checks,world.state(along(row,left,1)))||!frame(checks,world.state(along(row,right,width))))break;
            for(int i=0;i<width;i++) {
                int inside=world.state(along(row,right,i));
                if(!empty(checks,inside))break rows;
                if(portal(inside))blocks++;
            }
        }
        if(height<MIN_HEIGHT)return false;
        for(int i=0;i<width;i++)if(!frame(checks,world.state(along(row,right,i))))return false;
        return blocks==width*height;
    }

    private static int edge(FeaturePredicates checks,FeatureRegion world,Pos pos,int direction) {
        for(int i=0;i<=MAX_WIDTH;i++) {
            Pos at=along(pos,direction,i);
            int state=world.state(at);
            if(!empty(checks,state))return frame(checks,state)?i:0;
            if(!frame(checks,world.state(at.move(0,-1,0))))return 0;
        }
        return 0;
    }
    private static Pos along(Pos pos,int direction,int steps) {
        int[] delta=NetherDecoration.SIDES[direction];
        return pos.move(delta[0]*steps,0,delta[2]*steps);
    }
    private static boolean empty(FeaturePredicates checks,int state) {
        return PROPERTIES.air(state)||checks.member(state,"minecraft:fire")||portal(state);
    }
    private static boolean frame(FeaturePredicates checks,int state) {
        return checks.member(state,"minecraft:nether_portal_frame");
    }
    private static boolean portal(int state) {
        return FeatureFacts.block(state).equals("minecraft:nether_portal");
    }
}
