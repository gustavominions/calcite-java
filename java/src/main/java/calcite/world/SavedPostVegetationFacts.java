package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;
import java.util.function.IntUnaryOperator;
import java.util.zip.GZIPInputStream;

/** Complete native deterministic dry vegetation/snow/carpet and half-plant
 * survival support rows. The native table calls can_survive on a real
 * stock Region using every static support state; dynamic support stays
 * unknown, as do brightness-dependent or unproved live shape classes. */
final class SavedPostVegetationFacts {
    private static final int MAGIC=0x50564547,MAX_GROUPS=128;
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STATES=R.blockStates().size();
    private SavedPostVegetationFacts(){}
    private record Data(int[] groups,BitSet paired,byte[] support){}
    private static final class Table {
        static final Data DATA=load();
        private static Data load(){
            int types=R.blockTypeCount(),max=20+16*types+MAX_GROUPS*STATES;
            try(var file=Objects.requireNonNull(SavedPostVegetationFacts.class.getResourceAsStream("post-vegetation-26.4.1.bin.gz"));
                var gzip=new GZIPInputStream(file)){
                byte[] bytes=gzip.readNBytes(max+1);
                if(bytes.length<20||bytes.length>max)throw new IOException("invalid stock plant shape support table size");
                var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                if(b.getInt()!=MAGIC||b.getInt()!=types||b.getInt()!=STATES)throw new IOException("foreign stock plant shape support table");
                int count=b.getInt(),owners=b.getInt();
                if(count<1||count>MAX_GROUPS||owners<1||owners>types||bytes.length!=20+16*owners+count*STATES)
                    throw new IOException("invalid stock plant family counts");
                var groups=new int[types];Arrays.fill(groups,-1);var paired=new BitSet(types);var used=new BitSet(count);
                for(int i=0;i<owners;i++){
                    int type=b.getInt(),group=b.getInt(),state=b.getInt(),pair=b.getInt();
                    if(type<0||type>=types||group<0||group>=count||state<0||state>=STATES||R.blockType(state)!=type||
                            groups[type]>=0||pair<0||pair>1||ChunkProperties.vanilla26_4_1().fluid(state)||
                            pair==1&&FeatureFacts.property(state,"half","lower")!=state)
                        throw new IOException("invalid stock plant owner row");
                    groups[type]=group;used.set(group);if(pair==1)paired.set(type);
                }
                if(used.cardinality()!=count)throw new IOException("unused native plant support group");
                // Three native outcomes fit in two bits. The live lookup
                // keeps 189,200 bytes for these 756,800 decisions, with
                // no boxed values or per-mark support allocations.
                var support=new byte[(count*STATES+3)>>>2];
                for(int i=0;i<count*STATES;i++){
                    byte value=b.get();if(value<0||value>2)throw new IOException("invalid native plant support decision");
                    support[i>>>2]|=(byte)(value<<((i&3)<<1));
                }
                return new Data(groups,paired,support);
            }catch(IOException e){throw new ExceptionInInitializerError(e);}
        }
    }
    /** Native updateFromNeighbourShapes for a dry stock body with no
     * scheduled callbacks. Neighbor directions use the existing saved
     * shape reader; no outside column, new block, light guess or fluid tick. */
    static int update(int state,IntUnaryOperator neighbor){
        if(state<0||state>=STATES||ChunkProperties.vanilla26_4_1().fluid(state))return -1;
        var facts=Table.DATA;int type=R.blockType(state),group=facts.groups()[type];
        if(group<0)return -1;
        boolean lower=facts.paired().get(type)&&FeatureFacts.property(state,"half","lower")==state;
        int below=neighbor.applyAsInt(0);
        if(below<0||below>=STATES)return -1;
        if(facts.paired().get(type)&&!lower){
            if(FeatureFacts.property(state,"half","upper")!=state)return -1;
            return R.blockType(below)==type&&FeatureFacts.property(below,"half","lower")==below?state:0;
        }
        int index=group*STATES+below;
        int survives=(facts.support()[index>>>2]>>>((index&3)<<1))&3;
        if(survives==2)return -1;
        if(survives==0)return 0;
        if(lower){
            int above=neighbor.applyAsInt(1);
            if(above<0||above>=STATES)return -1;
            if(R.blockType(above)!=type||FeatureFacts.property(above,"half","upper")!=above)return 0;
        }
        return state;
    }
}
