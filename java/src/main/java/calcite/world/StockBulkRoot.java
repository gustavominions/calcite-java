package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** Masked volume instructions above the stock interpolation grids (sampler_eval.calx). */
final class StockBulkRoot {
    private static final int LIMIT=32, LANES=32;
    private enum Op { VALUE, GRID, SQUEEZE, ABS, ADD, MUL, MIN, MAX, RANGE }
    private record Instr(Op op,int a,int b,int c,float lo,float hi) {}
    interface Grid {
        float at(int node,int x,int y,int z);
        default void column(int node,int x,int y,int z,int step,int mask,float[] out){
            for(int m=mask;m!=0;m&=m-1){
                int i=Integer.numberOfTrailingZeros(m);
                out[i]=at(node,x,y+i*step,z);
            }
        }
    }

    static final class Scratch {
        final float[][] value;
        final int[] done;
        Scratch(int count) { value=new float[count][LANES]; done=new int[count]; }
    }
    private final Instr[] code;
    private final int root;
    private StockBulkRoot(Builder b,int root) { this.code=b.code.toArray(Instr[]::new); this.root=root; }
    Scratch scratch() { return new Scratch(code.length); }
    // The native compiler assigns ids while lowering each selected
    // root, not while building the global seven-preset Java table.
    // Its sorted compiled ids therefore correspond to this postorder.
    int[] gridNodes(){return Arrays.stream(code).filter(i->i.op==Op.GRID).mapToInt(Instr::a).distinct().toArray();}

    static StockBulkRoot compile(List<?> table,int root) {
        var b=new Builder(table);
        int r=b.lower(root,0);
        return r<0||!b.hasGrid?null:new StockBulkRoot(b,r);
    }

    private static final class Builder {
        final List<?> nodes;
        final int[] lowered;
        final ArrayList<Instr> code=new ArrayList<>();
        boolean hasGrid;
        Builder(List<?> nodes) {
            this.nodes=nodes; lowered=new int[nodes.size()]; Arrays.fill(lowered,-1);
        }
        int child(int parent,List<?> raw,int k,int depth) {
            int child=integer(raw.get(k));
            return child<parent?lower(child,depth+1):-1;
        }
        int lower(int node,int depth) {
            if(node<0||node>=nodes.size()) return -1;
            if(lowered[node]>=0) return lowered[node];
            if(depth>=LIMIT) return -1;
            var n=list(nodes.get(node));
            int a=-1,b=-1,c=-1;
            float lo=0f,hi=0f;
            Op op=switch((String)n.getFirst()) {
                case "v" -> Op.VALUE;
                case "grid" -> Op.GRID;
                case "abs" -> Op.ABS;
                case "squeeze" -> Op.SQUEEZE;
                case "add" -> Op.ADD;
                case "mul" -> Op.MUL;
                case "min" -> Op.MIN;
                case "max" -> Op.MAX;
                case "range" -> Op.RANGE;
                default -> null;
            };
            if(op==null) return -1;
            switch(op) {
                case VALUE -> lo=((Number)n.get(1)).floatValue();
                case GRID -> { a=node; hasGrid=true; }
                default -> {
                    a=child(node,n,1,depth);
                    if(a<0) return -1;
                    if(op==Op.RANGE) {
                        lo=((Number)n.get(2)).floatValue(); hi=((Number)n.get(3)).floatValue();
                        b=child(node,n,4,depth); c=child(node,n,5,depth);
                        if(b<0||c<0) return -1;
                    } else if(op!=Op.ABS&&op!=Op.SQUEEZE) {
                        b=child(node,n,2,depth);
                        if(b<0) return -1;
                    }
                }
            }
            if(code.size()>=LIMIT) return -1;
            int id=code.size(); code.add(new Instr(op,a,b,c,lo,hi));
            return lowered[node]=id;
        }
    }

    void fill(Grid grids,Scratch s,TerrainNoise.Volume box,float[] out) {
        int pos=0;
        for(int ix=0;ix<box.width();ix++) for(int iz=0;iz<box.depth();iz++) for(int iy=0;iy<box.height();iy+=LANES) {
            int size=Math.min(LANES,box.height()-iy);
            Arrays.fill(s.done,0);
            eval(root,-1>>>(LANES-size),grids,s,box.x()+ix*box.stepX(),box.y()+iy*box.stepY(),
                    box.z()+iz*box.stepZ(),box.stepY());
            System.arraycopy(s.value[root],0,out,pos,size);
            pos+=size;
        }
    }

    @FunctionalInterface interface MaterialMatch { boolean test(int y,float density); }

    /** Same full-column interpolation and live masks, but the structure
     * height query stops after the first qualifying material, top down. */
    int highest(Grid grids,Scratch s,TerrainNoise.Volume whole,MaterialMatch match) {
        for(int iy=(whole.height()-1)/LANES*LANES;iy>=0;iy-=LANES){
            int n=Math.min(LANES,whole.height()-iy),y=whole.y()+iy;
            Arrays.fill(s.done,0);
            eval(root,-1>>>(LANES-n),grids,s,whole.x(),y,whole.z(),1);
            for(int i=n-1;i>=0;i--)if(match.test(y+i,s.value[root][i]))return y+i+1;
        }
        return Integer.MIN_VALUE;
    }

    private void eval(int id,int mask,Grid grids,Scratch s,int x,int y,int z,int step) {
        mask&=~s.done[id];
        if(mask==0) return;
        var ins=code[id]; float[] out=s.value[id];
        if(ins.op==Op.GRID) grids.column(ins.a,x,y,z,step,mask,out);
        else if(ins.op==Op.VALUE) {
            for(int m=mask;m!=0;m&=m-1) out[Integer.numberOfTrailingZeros(m)]=ins.lo;
        } else {
            eval(ins.a,mask,grids,s,x,y,z,step);
            float[] a=s.value[ins.a];
            int right=mask;
            if(ins.op==Op.RANGE || ins.op==Op.MUL) {
                right=0;
                for(int m=mask;m!=0;m&=m-1) {
                    int i=Integer.numberOfTrailingZeros(m);
                    if(ins.op==Op.MUL ? a[i]!=0f : DensitySelector.inRange(a[i],ins.lo,ins.hi)) right|=1<<i;
                }
            }
            if(ins.b>=0) eval(ins.b,right,grids,s,x,y,z,step);
            if(ins.c>=0) eval(ins.c,mask&~right,grids,s,x,y,z,step);
            for(int m=mask;m!=0;m&=m-1) {
                int i=Integer.numberOfTrailingZeros(m);
                out[i]=switch(ins.op) {
                    case ABS -> Math.abs(a[i]);
                    case SQUEEZE -> DensityUnary.SQUEEZE.sample(a[i]);
                    case ADD -> a[i]+s.value[ins.b][i];
                    case MUL -> a[i]==0f?0f:a[i]*s.value[ins.b][i];
                    case MIN -> Math.min(a[i],s.value[ins.b][i]);
                    case MAX -> Math.max(a[i],s.value[ins.b][i]);
                    case RANGE -> s.value[(right&(1<<i))!=0?ins.b:ins.c][i];
                    default -> throw new AssertionError(ins.op);
                };
            }
        }
        s.done[id]|=mask;
    }
}
