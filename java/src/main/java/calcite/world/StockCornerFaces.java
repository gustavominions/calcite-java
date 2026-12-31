package calcite.world;

import java.util.Arrays;

/** Worker-local D301 face loan for the SHA-bound five-grid stock CPU path.
 * One owner, five samplers, 64 exact signed chunk places, no interior values.
 * Java's 192-block cuts and lazy branches keep per-face-column Y presence
 * rather than claiming every plane of a native whole grid was evaluated. */
final class StockCornerFaces {
    private static final int SIDE=5, PLANES=49, PLACES=64, MASK=7, COLS=4*SIDE;
    private static final int WORDS=PLACES*COLS*PLANES;
    private static final int WEST=0,EAST=1,NORTH=2,SOUTH=3;
    private final Table[] tables=new Table[5];
    private Object owner;
    private StockFiveGrid.Plan plan;

    void bind(Object graph,StockFiveGrid.Plan made){
        if(owner==null){owner=graph;plan=made;}
        else if(owner!=graph||plan!=made)throw new IllegalArgumentException("foreign stock corner face owner");
    }
    Table table(int node){
        if(plan==null)throw new IllegalStateException("unbound stock corner faces");
        int i=node==plan.main()?0:node==plan.trigger()?1:node==plan.gap()?2:node==plan.a()?3:node==plan.b()?4:-1;
        if(i<0)throw new IllegalArgumentException("foreign stock corner sampler");
        if(tables[i]==null)tables[i]=new Table();
        return tables[i];
    }
    long copiedWords(){
        long words=0;for(var table:tables)if(table!=null)words+=table.copies;return words;
    }
    int retainedWords(){
        int words=0;for(var table:tables)if(table!=null)words+=WORDS;return words;
    }

    static final class Table {
        private final long[] keys=new long[PLACES];
        private final long[] valid=new long[PLACES*COLS];
        private final float[] data=new float[WORDS];
        private long copies;

        Table(){Arrays.fill(keys,Long.MIN_VALUE);}
        private static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
        private static int place(int x,int z){return (x&MASK)|((z&MASK)<<3);}
        private static int column(int slot,int face,int i){return slot*COLS+face*SIDE+i;}
        private static int offset(TerrainNoise.Volume box){return (box.y()+64)>>3;}

        void read(TerrainNoise.Volume box,float[] values,boolean[] present){
            int cx=box.x()>>4,cz=box.z()>>4,planes=(box.height()>>3)+1,y0=offset(box);
            // Native order: west, east, north, south. Duplicate corners are identical.
            readSide(cx-1,cz,EAST,WEST,planes,y0,values,present);
            readSide(cx+1,cz,WEST,EAST,planes,y0,values,present);
            readSide(cx,cz-1,SOUTH,NORTH,planes,y0,values,present);
            readSide(cx,cz+1,NORTH,SOUTH,planes,y0,values,present);
        }
        private void readSide(int cx,int cz,int fromFace,int toFace,int planes,int y0,float[] values,boolean[] present){
            int slot=place(cx,cz);if(keys[slot]!=key(cx,cz))return;
            long all=(1L<<planes)-1;
            for(int i=0;i<SIDE;i++){
                int col=column(slot,fromFace,i);
                long live=(valid[col]>>>y0)&all;
                if(live==0)continue;
                int to=lattice(toFace,i)*planes,from=col*PLANES+y0;
                if(live==all){
                    System.arraycopy(data,from,values,to,planes);
                    Arrays.fill(present,to,to+planes,true);copies+=planes;
                }else{
                    for(long bits=live;bits!=0;bits&=bits-1){
                        int y=Long.numberOfTrailingZeros(bits);
                        values[to+y]=data[from+y];present[to+y]=true;copies++;
                    }
                }
            }
        }
        void write(TerrainNoise.Volume box,float[] values,boolean[] present){
            int cx=box.x()>>4,cz=box.z()>>4,planes=(box.height()>>3)+1,y0=offset(box);
            int slot=place(cx,cz);
            if(keys[slot]!=key(cx,cz)){
                keys[slot]=key(cx,cz);
                Arrays.fill(valid,slot*COLS,(slot+1)*COLS,0L);
            }
            for(int face=0;face<4;face++)for(int i=0;i<SIDE;i++){
                int from=lattice(face,i)*planes,col=column(slot,face,i),to=col*PLANES+y0;
                long live=0;
                for(int y=0;y<planes;y++)if(present[from+y]){
                    data[to+y]=values[from+y];live|=1L<<(y0+y);
                }
                valid[col]|=live;
            }
        }
        private static int lattice(int face,int i){
            return switch(face){case WEST->i;case EAST->(SIDE-1)*SIDE+i;case NORTH->i*SIDE;case SOUTH->i*SIDE+SIDE-1;default->throw new AssertionError(face);};
        }
    }
}
