package calcite.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** Fixed-size column program from worldgen/sampler_eval.calx's FindTop plan. */
final class StockFindTop {
    private static final int MAX_COLUMNS=32, MAX_OPS=64;
    static final int SCRATCH=MAX_COLUMNS+MAX_OPS;
    interface Source { float get(int node,int x,int y,int z); }
    private interface Op { float get(float[] r,int y); }

    private final int[] columns;
    private final Op[] ops;
    private final int result;

    private StockFindTop(Builder builder,int output) {
        columns=builder.columns.stream().mapToInt(Integer::intValue).toArray();
        ops=builder.ops.toArray(Op[]::new);
        result=output;
    }

    static StockFindTop compile(List<?> table,int root) {
        var builder=new Builder(table);
        int output=builder.ref(root);
        return output<0?null:new StockFindTop(builder,output);
    }

    void prepare(Source source,float[] r,int x,int z) {
        for(int i=0;i<columns.length;i++) r[i]=source.get(columns[i],x,0,z);
    }

    float at(float[] r,int y) {
        for(int i=0;i<ops.length;i++) r[MAX_COLUMNS+i]=ops[i].get(r,y);
        return r[result];
    }

    private static final class Builder {
        final List<?> table;
        final byte[] fixed;
        final int[] refs;
        final ArrayList<Integer> columns=new ArrayList<>();
        final ArrayList<Op> ops=new ArrayList<>();

        Builder(List<?> table) {
            this.table=table;
            fixed=new byte[table.size()]; refs=new int[table.size()]; Arrays.fill(refs,-1);
        }

        // Unknown nodes are not hoisted. Blended contexts never enter the compiled plan.
        boolean column(int id) {
            if(fixed[id]!=0) return fixed[id]>0;
            var n=list(table.get(id));
            boolean ok=switch((String)n.getFirst()) {
                case "v","a","b","ba","bo","end" -> true;
                case "g" -> integer(n.get(1))!=1;
                case "n0" -> ((Number)n.get(3)).doubleValue()==0.0;
                case "n" -> ((Number)n.get(3)).doubleValue()==0.0 && col(n,4) && col(n,5) && col(n,6);
                case "add","sub","mul","div","min","max" -> col(n,1) && col(n,2);
                case "abs","half_negative","quarter_negative","squeeze","cube","square" -> col(n,1);
                case "clamp" -> validClamp(num(n,2),num(n,3)) && col(n,1);
                case "l" -> col(n,1) && col(n,2) && col(n,3);
                case "s" -> {
                    boolean all=col(n,1);
                    for(var p:list(n.get(2))) all&=col(list(p),2);
                    yield all;
                }
                default -> false;
            };
            fixed[id]=(byte)(ok?1:-1);
            return ok;
        }
        boolean col(List<?> node,int i) { return column(integer(node.get(i))); }
        int child(List<?> node,int i) { return ref(integer(node.get(i))); }

        int ref(int id) {
            if(refs[id]>=0) return refs[id];
            if(column(id)) {
                if(columns.size()==MAX_COLUMNS) return -1;
                int idx=columns.size(); columns.add(id); return refs[id]=idx;
            }
            var n=list(table.get(id));
            Op step;
            switch((String)n.getFirst()) {
                case "g" -> {
                    var g=DensityGradient.resolved(integer(n.get(1)),integer(n.get(6)),integer(n.get(2)),integer(n.get(3)),num(n,4),num(n,5));
                    step=(r,y)->g.sample(0,y,0);
                }
                case "add","mul" -> {
                    int a=child(n,1),b=child(n,2);
                    if(a<0 || b<0) return -1;
                    step=n.getFirst().equals("add")?(r,y)->r[a]+r[b]:(r,y)->r[a]==0f?0f:r[a]*r[b];
                }
                case "l" -> {
                    int a=child(n,1),f=child(n,2),s=child(n,3);
                    if(a<0 || f<0 || s<0) return -1;
                    step=(r,y)->r[a]==0f?r[f]:r[a]==1f?r[s]:r[f]+r[a]*(r[s]-r[f]);
                }
                case "clamp" -> {
                    int a=child(n,1); float low=num(n,2),high=num(n,3);
                    if(a<0 || !validClamp(low,high)) return -1;
                    step=(r,y)->Math.clamp(r[a],low,high);
                }
                case "quarter_negative" -> {
                    int a=child(n,1); if(a<0) return -1;
                    step=(r,y)->r[a]>0f?r[a]:r[a]*.25f;
                }
                default -> { return -1; }
            }
            if(ops.size()==MAX_OPS) return -1;
            int idx=MAX_COLUMNS+ops.size(); ops.add(step); return refs[id]=idx;
        }
        static boolean validClamp(float lo,float hi) {
            return !Float.isNaN(lo) && !Float.isNaN(hi) && Float.compare(lo,hi)<=0;
        }
        static float num(List<?> n,int i) { return ((Number)n.get(i)).floatValue(); }
    }
}
