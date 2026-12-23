package calcite.world;
import java.util.*;
public final class HeightmapPrimeTest {
    static WorldChunk make(int sections,int mode){
        var props=ChunkProperties.vanilla26_4_1();
        var c=new WorldChunk(-64,sections,props);
        var r=new Random(129);
        for(int i=0;i<sections;i++){
            int initial=mode==0||(mode==1&&i>0)||(mode==2&&i%3==0)||(mode==3&&i%4!=0)?0:1;
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,props.stateCount(),initial);
            if(mode==2&&i%3==1)for(int j=0;j<4096;j++)blocks.set(j,r.nextInt(props.stateCount()));
            c.restoreSection(-64+i*16,blocks,null);
        }
        return c;
    }
    static void same(WorldChunk c,Set<WorldChunk.Heightmap> kinds){
        var props=ChunkProperties.vanilla26_4_1();
        var maps=WorldChunk.Heightmap.values();
        var r=new Random(44);
        var expected=new long[maps.length][];
        int bits=32-Integer.numberOfLeadingZeros(c.sectionCount()*16);
        for(var kind:maps){
            var m=new BitStorage(bits,256);
            for(int col=0;col<256;col++)m.set(col,r.nextInt(c.sectionCount()*16+1));
            // Nonzero unused high bits and final padding must remain byte-exact.
            var words=m.words();int perWord=64/bits;
            for(int w=0;w<words.length;w++){
                int used=Math.min(perWord,256-w*perWord)*bits;
                if(used<64)words[w]|=(r.nextLong() & (-1L<<used));
            }
            m=new BitStorage(bits,256,words);
            c.setHeightWords(kind,words);
            if(kinds.contains(kind))for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                for(int y=c.maxYExclusive()-1;y>=c.minY();y--){
                    int section=(y-c.minY())>>4;
                    if(c.counts(section).nonEmpty()==0){y=c.minY()+section*16;continue;}
                    if(props.height(c.block(x,y,z),kind.mask())){m.set(z*16+x,y+1-c.minY());break;}
                }
            }
            expected[kind.ordinal()]=m.words();
        }
        c.primeHeightmaps(kinds);
        for(var kind:maps)if(!Arrays.equals(expected[kind.ordinal()],c.heightWords(kind)))
            throw new AssertionError("prime mismatch "+kind+" "+c.sectionCount()+" "+kinds);
    }
    public static void main(String[] args){
        var kinds=WorldChunk.Heightmap.values();
        int cases=0;
        for(int mode=0;mode<4;mode++)for(int sections:new int[]{1,5,24,67}){
            var c=make(sections,mode);
            for(int m=0;m<64;m++){
                var selected=EnumSet.noneOf(WorldChunk.Heightmap.class);
                for(var k:kinds)if((m&k.mask())!=0)selected.add(k);
                same(c,selected);cases++;
            }
        }
        System.out.println(cases+" exact six-map prime cases including stale empty maps, all masks and >64 sections");
    }
}
