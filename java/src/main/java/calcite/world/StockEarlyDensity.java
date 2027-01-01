package calcite.world;

/** Raw f32 words for the already admitted ordinary early material owner.
 * Each 4x8x4 UNKNOWN cell has an exact independent 128-word span.
 * Proved cells have no storage. This is a fresh, single-fill receipt. */
final class StockEarlyDensity {
    private static final boolean ENABLED=Boolean.getBoolean("calcite.referenceCompactEarlyDensity");
    private static final float[] EMPTY=new float[0];
    private final int height,layers;
    private final int[] offsets;
    private final float[][] tiles=new float[16][];
    private int prepared,words;

    StockEarlyDensity(int height){
        if(height<=0||height>384||(height&15)!=0)throw new IllegalArgumentException("invalid ordinary density height");
        this.height=height;layers=height>>3;offsets=new int[layers*16];
    }
    static boolean enabled(){return ENABLED;}
    boolean freshFor(int h){return height==h&&prepared==0;}
    boolean readyFor(int h){return height==h&&prepared==16;}
    int words(){return words;}

    /** First tile before the proof, later tiles after all existing proof
     * decisions. No tile's numeric values can be reused for another tile. */
    float[] prepare(int tile,int[] rows){
        if(tile!=prepared||tile>=16||rows.length!=height*16)
            throw new IllegalArgumentException("outside ordered density cut");
        int base=tile*layers,n=0;
        for(int layer=0;layer<layers;layer++){
            int at=tile*height+(layer<<3);
            if(TerrainAquifer.earlyRow(rows[at]))offsets[base+layer]=-1;
            else {offsets[base+layer]=n;n+=128;}
        }
        var data=n==0?EMPTY:new float[n];tiles[tile]=data;prepared++;words+=n;
        return data;
    }

    float[] tile(int tile){return tiles[tile];}
    int cellOffset(int tile,int y){
        if(tile<0||tile>=prepared||y<0||y>=height)throw new IllegalArgumentException("outside prepared density tile");
        int at=offsets[tile*layers+(y>>3)];
        if(at<0)throw new IllegalArgumentException("proved density cell has no raw words");
        return at;
    }
    // Cell order is local Z/X, with eight contiguous raw Y words.
    float value(int x,int y,int z){
        int tile=((z>>2)<<2)|(x>>2),column=((z&3)<<2)|(x&3);
        return tiles[tile][cellOffset(tile,y)+(column<<3)+(y&7)];
    }
}
