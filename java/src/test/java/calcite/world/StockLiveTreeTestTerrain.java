package calcite.world;

/** The explicit native mega-spruce fixture's held soil tiers, mirrored in
 * physical test columns. Other tree fixtures retain their original flat soil. */
public final class StockLiveTreeTestTerrain {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int GRASS=BlockStateSyntax.parse(R,"grass_block",false).state();
    private static final int DIRT=BlockStateSyntax.parse(R,"dirt",false).state();
    private static final int STONE=BlockStateSyntax.parse(R,"stone",false).state();
    private StockLiveTreeTestTerrain(){}
    public static int groundY(int rootY,boolean giant,int scene,int x,int z){
        int dx=x-8,dz=z-8;
        if(giant&&scene==2){
            if(dx>=-5&&dx<=-3&&dz>=-4&&dz<=-3)return rootY-4;
            if(dx>=4&&dx<=5&&dz>=-1&&dz<=1)return rootY+1;
        }
        return rootY-1;
    }
    public static int ground(boolean giant,int scene,int x,int z){
        if(giant&&scene==2&&x-8==-5&&z-8>=3&&z-8<=5)return STONE;
        return scene==0?GRASS:DIRT;
    }
}
