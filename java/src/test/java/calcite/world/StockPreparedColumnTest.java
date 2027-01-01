package calcite.world;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Ordered corner first-touch and raw result proof for the isolated prepared lane.
 * The production native corpus separately verifies actual stock density/material. */
public final class StockPreparedColumnTest {
    private static final StockFiveGrid.Plan PLAN=new StockFiveGrid.Plan(-1,0,1,2,3,4,-1f,0f,64f,1.5625f);
    record Point(int node,int x,int y,int z){}
    static void require(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static float value(int mode,int node,int x,int y,int z){
        int h=x*0x9e3779b9^y*0x85ebca6b^z*0xc2b2ae35^node*0x27d4eb2d;
        h^=h>>>16;
        if(node==PLAN.trigger())return switch(mode){
            case 0->-.5f; // no gap/a/b samples
            case 1->.125f; // all outside
            case 2->(Math.floorDiv(y,8)&1)==0?-1f:.125f;
            case 3->(h&1)==0?Math.nextDown(-1f):Math.nextUp(-1f);
            case 4->(h&1)==0?-0f:Math.nextDown(0f);
            case 5->(x^z^y&8)==0?.5f:-.75f;
            default->(h%25)*.0625f;
        };
        return switch(mode){
            case 3->(h&1)==0?-0f:0f;
            case 4->(h&1)==0?Float.MIN_VALUE:-Float.MIN_VALUE;
            case 5->(h&3)==0?Float.MAX_VALUE/4f:-Float.MAX_VALUE/4f;
            default->(h%8192)*.000244140625f;
        };
    }
    private static StockFiveGrid.Corner taped(int mode,List<Point> tape){
        return (node,x,y,z)->{tape.add(new Point(node,x,y,z));return value(mode,node,x,y,z);};
    }
    static void equal(float[] a,float[] b,String context){
        require(a.length==b.length,context+" length");
        for(int i=0;i<a.length;i++)require(Float.floatToRawIntBits(a[i])==Float.floatToRawIntBits(b[i]),context+" word "+i);
    }
    public static void main(String[] args){
        int cases=0,words=0,calls=0,empty=0,onlyMain=0,withGap=0,partial=0;
        int[][] extents={{-64,384},{-64,16},{-48,192},{32,160},{256,64},{304,16}};
        for(int mode=0;mode<7;mode++)for(int[] e:extents){
            for(int[] at:new int[][]{{0,0},{1,0},{0,-1},{-1,1},{-3,-2},{-2,-3},{-17,16},{29_999_984,-30_000_000},{-30_000_000,29_999_984}}){
                var v=new TerrainNoise.Volume(1,e[1],1,at[0],e[0],at[1],1,1,1);
                for(int h:new int[]{0,8,e[1]/2/8*8,e[1]-8,e[1]}){
                    var left=new ArrayList<Point>();var right=new ArrayList<Point>();
                    float[] a=new float[h],b=new float[h];
                    StockFiveGrid.sampleColumnScalar(PLAN,v,taped(mode,left),a,h);
                    StockFiveGrid.sampleColumnPrepared(PLAN,v,taped(mode,right),b,h);
                    require(left.equals(right),"corner tape differed: "+mode+" "+v+" "+h);
                    require(new HashSet<>(right).size()==right.size(),"duplicate first-touch corner");
                    equal(a,b,"ordered material/density lane "+mode+" "+v+" "+h);
                    if(h==0){require(right.isEmpty(),"zero prefix sampled a corner");empty++;}
                    else if(right.stream().noneMatch(p->p.node()>=2)){require(mode==0||mode>=2,"expected outside branch");onlyMain++;}
                    else{require(mode!=0,"inside sampled gap");withGap++;}
                    if(h>0&&h<v.height())partial++;
                    cases++;words+=h;calls+=right.size();
                }
            }
        }
        require(cases==1890&&empty>0&&withGap>0&&onlyMain>0&&partial>0,"nontrivial coverage");
        System.out.printf("prepared column first-touch: %d cuts, %d exact f32 words, %d ordered Corner calls; %d empty, %d inside-only, %d outside, %d partial%n",cases,words,calls,empty,onlyMain,withGap,partial);
        // Allocation counter only, no time collection. The same primitive
        // callback/out array avoid counting a test tape or result allocation.
        var mx=ManagementFactory.getThreadMXBean();
        if(mx instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()){
            if(!a.isThreadAllocatedMemoryEnabled())a.setThreadAllocatedMemoryEnabled(true);
            var v=new TerrainNoise.Volume(1,384,1,-3,-64,1,1,1,1);
            StockFiveGrid.Corner source=(node,x,y,z)->value(6,node,x,y,z);
            float[] original=new float[v.height()],prepared=new float[v.height()];
            for(int i=0;i<2000;i++){
                StockFiveGrid.sampleColumnScalar(PLAN,v,source,original,v.height());
                StockFiveGrid.sampleColumnPrepared(PLAN,v,source,prepared,v.height());
            }
            equal(original,prepared,"allocation counter witness");
            int runs=2000;long id=Thread.currentThread().threadId();
            long begin=a.getThreadAllocatedBytes(id);
            for(int i=0;i<runs;i++)StockFiveGrid.sampleColumnScalar(PLAN,v,source,original,v.height());
            long scalar=a.getThreadAllocatedBytes(id)-begin;
            begin=a.getThreadAllocatedBytes(id);
            for(int i=0;i<runs;i++)StockFiveGrid.sampleColumnPrepared(PLAN,v,source,prepared,v.height());
            long next=a.getThreadAllocatedBytes(id)-begin;
            equal(original,prepared,"allocated actual output");
            System.out.printf("same-callback allocation counter (not latency): %,d scalar, %,d prepared bytes over %,d cuts%n",scalar,next,runs);
        }
    }
}
