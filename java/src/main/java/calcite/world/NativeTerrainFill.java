package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** CPU reference for D2619's FillLayout. The only producer is a fresh unblended stock fill.
 * Packed integer data is kept as integer bits even when the native f32 carrier is a NaN. */
final class NativeTerrainFill {
    record Layout(int states,int marks,int markWords,int heights,int cells,int cellCount,int end) {
        static Layout of(NativeTerrainCorners.Layout grid,boolean layered) {
            int h=grid.height(),low=grid.low();
            if(grid.ys()<2 || h<1 || h>65535) throw new IllegalArgumentException("unsupported stock fill extent");
            int states=grid.words(),marks=states+h*16,markWords=(h+31)/32;
            int heights=marks+256*markWords,cells=heights+512;
            int rows=layered?9*(Math.floorDiv(low+h,12)-Math.floorDiv(low+1,12)+3):0;
            // GridProgram's stride always reserves the first cells word,
            // including the unused cell section of a non-layered fill.
            return new Layout(states,marks,markWords,heights,cells,rows,cells+1+rows*2);
        }
    }

    private final NoiseTerrain owner;
    private final NoiseTerrain.Level level;
    private final NativeTerrainCorners.Layout grid;
    private final Layout at;
    private final int[] blocks,words;
    private NativeTerrainFill(Writer w) {
        owner=w.owner;level=w.level;grid=w.grid;at=w.at;blocks=w.blocks;
        words=Objects.requireNonNull(w.words);w.words=null;
        checkWords(words,at,grid.height());
    }

    static final class Writer {
        private final NoiseTerrain owner;
        private final NoiseTerrain.Level level;
        private final NativeTerrainCorners.Layout grid;
        private final Layout at;
        private final int[] blocks;
        private int[] words;
        Writer(NoiseTerrain owner,NoiseTerrain.Level level,NativeTerrainCorners corners,
               int air,int solid,int fluid,int lava,TerrainAquifer aq) {
            this.owner=owner;this.level=level;grid=corners.layout();
            at=Layout.of(grid,aq!=null);blocks=new int[]{air,solid,fluid,lava};
            for(int id:blocks) if((id & ~65535)!=0) throw new IllegalArgumentException("non-stock material");
            words=Arrays.copyOf(corners.nativeWords(),at.end);
            if(aq!=null) {
                words[at.cells]=aq.maximumSurface();
                int minGY=Math.floorDiv(grid.low()+1,12)-1;
                for(int i=0;i<at.cellCount;i++) {
                    var status=aq.gridStatus(grid.chunkX()-1+i%3,minGY+i/9,grid.chunkZ()-1+i/3%3);
                    int p=at.cells+1+i*2;
                    words[p]=status.level();words[p+1]=code(status.block());
                }
            }
        }

        // In nether the default fluid is lava (3), in end it is air (0).
        private int code(int id) {
            if(id==blocks[0])return 0;
            if(id==blocks[1])return 1;
            if(id==blocks[3])return 3;
            if(id==blocks[2])return 2;
            throw new IllegalArgumentException("non-stock fill material");
        }
        void block(int x,int y,int z,int id,boolean flows) {
            int q=code(id);
            if(q==0) return;
            words[at.states+y*16+z]|=q<<(2*x);
            int h=at.heights+(z*16+x)*2,t=y+1;
            if(q==1) words[h]=(words[h]&0xffff0000)|t;
            else if(q==2) words[h]=(words[h]&65535)|(t<<16);
            else words[h+1]=t;
            if(flows && q>=2) words[at.marks+(x*16+z)*at.markWords+y/32]|=1<<(y&31);
        }
        NativeTerrainFill finish(){ return new NativeTerrainFill(this); }
    }

    void verify(NoiseTerrain owner,int cx,int cz,NoiseTerrain.Level level) {
        if(this.owner!=owner || !this.level.equals(level) || cx!=grid.chunkX() || cz!=grid.chunkZ())
            throw new IllegalArgumentException("foreign stock fill or wrong extent");
    }
    Layout layout(){return at;}
    NativeTerrainCorners.Layout corners(){return grid;}
    int[] nativeWords(){return words.clone();}
    int maxSurface(){return words[at.cells];}
    TerrainAquifer.Status cell(int i) {
        int p=at.cells+1+Objects.checkIndex(i,at.cellCount)*2;
        return new TerrainAquifer.Status(words[p],blocks[words[p+1]]);
    }

    static void checkWords(int[] w,Layout a,int height) {
        if(w.length!=a.end) throw new IllegalArgumentException("wrong fill word count");
        for(int i=0;i<a.states;i++) if(!Float.isFinite(Float.intBitsToFloat(w[i])))
            throw new IllegalArgumentException("non-finite corner");
        for(int i=0;i<256;i++) {
            int h=w[a.heights+i*2],lava=w[a.heights+i*2+1];
            if((h&65535)>height || h>>>16>height || lava<0 || lava>height)
                throw new IllegalArgumentException("height outside fill");
            if((height&31)!=0 && (w[a.marks+(i+1)*a.markWords-1]>>>(height&31))!=0)
                throw new IllegalArgumentException("mark outside fill");
        }
        if(a.cellCount==0) return;
        if(!reachable(w[a.cells])) throw new IllegalArgumentException("invalid maximum surface");
        for(int i=0;i<a.cellCount;i++) {
            int p=a.cells+1+i*2;
            if(!reachable(w[p]) || (w[p+1]!=2 && w[p+1]!=3))
                throw new IllegalArgumentException("invalid stock aquifer status");
        }
    }
    private static boolean reachable(int y){return y>=-1000000 && y<=1000000;}

    NoiseTerrain.Chunk decode() {
        int low=grid.low(),height=grid.height();
        var states=new int[level.height()*256];
        if(blocks[0]!=0) Arrays.fill(states,blocks[0]);
        int first=(low-level.minY())*256;
        for(int row=0;row<height*16;row++) {
            int w=words[at.states+row];
            for(int x=0;x<16;x++) { states[first+row*16+x]=blocks[w&3];w>>>=2; }
        }
        var floor=new int[256];var surface=new int[256];
        var marks=new ArrayList<List<Integer>>(level.height()/16);
        for(int i=0;i<level.height()/16;i++) marks.add(new ArrayList<>());
        for(int i=0;i<256;i++) {
            int h=words[at.heights+i*2],s=h&65535,f=h>>>16,l=words[at.heights+i*2+1];
            int top=Math.max(s,Math.max(f,l));
            floor[i]=s>0?low+s:level.minY();
            surface[i]=top>0?low+top:level.minY();
            int x=i>>>4,z=i&15;
            for(int k=at.markWords-1;k>=0;k--) {
                int bits=words[at.marks+i*at.markWords+k];
                while(bits!=0) {
                    int bit=31-Integer.numberOfLeadingZeros(bits);
                    bits^=1<<bit;
                    int y=low+k*32+bit;
                    marks.get((y-level.minY())>>4).add(x|((y&15)<<4)|(z<<8));
                }
            }
        }
        return new NoiseTerrain.Chunk(level,states,floor,surface,marks.stream().map(List::copyOf).toList());
    }
}
