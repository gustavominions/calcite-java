package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Objects;
import java.util.function.IntUnaryOperator;
import java.util.zip.GZIPInputStream;

/** Native deterministic dry stock post-generation attachment and surface
 * shapes. Only already-held single-column reads, no fluid, BE or tick work. */
final class SavedPostDryAttachments {
    private static final int MAGIC=0x50444154;
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STATES=R.blockStates().size(),TYPES=R.blockTypeCount();
    private static final int SNOW=1,COCOA=2,DRIPLEAF=4,BAMBOO=8,DOWN_CENTER=16,TOP_ANY=32;
    private static final int STEM=SurfaceAssets.state("minecraft:big_dripleaf_stem"),BAMBOO_STATE=SurfaceAssets.state("minecraft:bamboo");
    private static final int[] SIDES={2,5,3,4}; // native NORTH,EAST,SOUTH,WEST
    private SavedPostDryAttachments() {}
    private record Facts(byte[] kinds,byte[] flags) {}
    private static final class Table {
        static final Facts DATA=load();
        private static Facts load(){
            int max=16+TYPES*8+STATES;
            try(var file=Objects.requireNonNull(SavedPostDryAttachments.class.getResourceAsStream("post-dry-attachments-26.4.1.bin.gz"));
                var gzip=new GZIPInputStream(file)){
                var bytes=gzip.readNBytes(max+1);
                if(bytes.length>max||bytes.length<16+STATES)throw new IOException("invalid stock dry attachment facts size");
                var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                if(b.getInt()!=MAGIC||b.getInt()!=TYPES||b.getInt()!=STATES)throw new IOException("foreign stock dry attachment facts");
                int count=b.getInt();
                if(count<1||count>TYPES||bytes.length!=16+count*8+STATES)throw new IOException("invalid stock dry attachment owners");
                var kinds=new byte[TYPES];int used=0;
                for(int i=0;i<count;i++){
                    int type=b.getInt(),k=b.getInt();
                    if(type<0||type>=TYPES||k<1||k>10||kinds[type]!=0)throw new IOException("invalid stock attachment kind");
                    kinds[type]=(byte)k;used|=1<<(k-1);
                }
                if(used!=1023)throw new IOException("incomplete stock attachment kinds");
                var flags=new byte[STATES];b.get(flags);
                for(int f:flags)if((f&~63)!=0)throw new IOException("invalid stock dry attachment flag");
                return new Facts(kinds,flags);
            }catch(IOException e){throw new ExceptionInInitializerError(e);}
        }
    }
    static boolean handles(int state){return state>=0&&state<STATES&&Table.DATA.kinds()[R.blockType(state)]!=0;}
    private static boolean flag(int state,int flag){return (Table.DATA.flags()[state]&flag)!=0;}
    private static boolean is(int state,String property,String value){return FeatureFacts.property(state,property,value)==state;}
    private static boolean same(int a,int b){return R.blockType(a)==R.blockType(b);}
    private static int full(int support,int face){
        if(SavedPostJoinFacts.dynamic(support))return -1;
        int mask=SavedPostProcessing.supportMask(support);
        return mask<0?-1:(mask>>>face)&1;
    }
    private static int center(int support,int face){
        if(SavedPostJoinFacts.dynamic(support))return -1;
        int mask=SavedPostProcessing.supportMask(support);
        if(mask<0)return -1;
        return face==0?(flag(support,DOWN_CENTER)?1:0):(mask>>>6)&1;
    }
    private static int survival(int state,int support){return support<0?-1:support==0?0:state;}

    static int update(int state,IntUnaryOperator neighbor){
        if(!handles(state)||ChunkProperties.vanilla26_4_1().fluid(state))return -1;
        // Native updateFromNeighbourShapes reads all six neighbors in this
        // order. The existing detached owner will not acquire a missing cut.
        int west=neighbor.applyAsInt(4),east=neighbor.applyAsInt(5),north=neighbor.applyAsInt(2),south=neighbor.applyAsInt(3),
                down=neighbor.applyAsInt(0),up=neighbor.applyAsInt(1);
        if(west<0||east<0||north<0||south<0||down<0||up<0)return -1;
        int kind=Table.DATA.kinds()[R.blockType(state)];
        switch(kind){
            case 1:return FeatureFacts.property(state,"snowy",Boolean.toString(flag(up,SNOW)));
            case 2,3:{
                int facing=FeaturePredicates.facing(state);if(facing<0||facing>5)return -1;
                int d=kind==2?facing^1:facing;
                int support=direction(d,down,up,north,south,west,east);
                return survival(state,kind==2?full(support,facing):flag(support,COCOA)?1:0);
            }
            case 4:return survival(state,center(up,0));
            case 5:{
                if(!same(state,down)&&!same(STEM,down)&&!flag(down,DRIPLEAF))return 0;
                return same(state,up)?FeatureFacts.copyProperties(STEM,state):state;
            }
            case 6:return !flag(down,BAMBOO)?0:same(BAMBOO_STATE,up)?BAMBOO_STATE:state;
            case 7:return moss(state,down,up,north,south,west,east);
            case 8:{
                boolean hanging=is(state,"hanging","true");
                return survival(state,center(hanging?up:down,hanging?0:1));
            }
            case 9:return survival(state,full(down,1));
            case 10:{
                if(SavedPostJoinFacts.dynamic(down))return -1;
                return survival(state,flag(down,TOP_ANY)?1:full(down,1));
            }
            default:return -1;
        }
    }
    private static int direction(int d,int down,int up,int north,int south,int west,int east){
        return switch(d){case 0->down;case 1->up;case 2->north;case 3->south;case 4->west;default->east;};
    }
    private static int moss(int state,int down,int up,int north,int south,int west,int east){
        boolean bottom=is(state,"bottom","true");
        if(bottom?ChunkProperties.vanilla26_4_1().air(down):!same(state,down)||!is(down,"bottom","true"))return 0;
        int attached=0;
        for(int d:SIDES){
            int support=direction(d,down,up,north,south,west,east);
            if(SavedPostJoinFacts.dynamic(support))return -1;
            int mask=SavedPostProcessing.attachmentMask(support);if(mask<0)return -1;
            if((mask&(1<<(d^1)))!=0)attached|=1<<d;
        }
        // Shape update calls mossy_updated for each of the six directions,
        // carrying the previous result; the world still contains the old body.
        for(int i=0;i<6;i++){
            for(int d:SIDES){
                String side=FeaturePredicates.direction(d),value="none";
                if((attached&(1<<d))!=0){
                    if(bottom||is(state,side,"low"))value="low";
                    else if(is(state,side,"tall"))value="tall";
                }
                if(value.equals("low")){
                    if(same(state,up)&&!is(up,side,"none")&&!is(up,"bottom","true"))value="tall";
                    if(!bottom&&same(state,down)&&is(down,side,"none"))value="none";
                }
                state=FeatureFacts.property(state,side,value);
            }
            if(!bottom){boolean any=false;for(int d:SIDES)any|=!is(state,FeaturePredicates.direction(d),"none");if(!any)return 0;}
        }
        return state;
    }
}
