package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Executed native vine shape (not random spread), every stock face state and support plot. */
public final class StockVineShapeNativeTest {
    static final BlockPos ROOT=new BlockPos(8,8,8);
    static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    static record Row(int mask,int upper,int sides,int direction,int state,int above,int north,int east,int south,int west,
                      List<BlockPos> reads,int next){
        int support(Direction d){
            return switch(d){case NORTH->north;case EAST->east;case SOUTH->south;case WEST->west;case UP->above;default->0;};
        }
    }
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockVineShapeNativeTest.class.getResourceAsStream("stock-vine-shape-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int[] v=null;List<BlockPos> reads=null;
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");
                if(p[0].equals("C")){
                    v=new int[p.length-1];for(int i=0;i<v.length;i++)v[i]=Integer.parseInt(p[i+1]);reads=new ArrayList<>();
                }else if(p[0].equals("R"))reads.add(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])));
                else if(p[0].equals("Q"))out.add(new Row(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],v[8],v[9],List.copyOf(reads),Integer.parseInt(p[1])));
                else throw new AssertionError(line);
            }
        }return out;
    }
    static int state(Row row,BlockPos at){
        for(var d:new Direction[]{Direction.UP,Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST})
            if(at.equals(d.move(ROOT)))return row.support(d);
        return 0;
    }
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));var rows=rows(args.length>1?args[1]:null);
        int reads=0,changed=0,removed=0,retained=0,cachedFallback=0,down=0;
        var states=new HashSet<Integer>();
        for(var row:rows){
            states.add(row.state);var actual=new ArrayList<BlockPos>();
            var plot=new LiveVineGrowth.ShapePlot(){
                public int state(BlockPos p){actual.add(p);return StockVineShapeNativeTest.state(row,p);}
                public int attachment(BlockPos p,int state,Direction face){return facts.attachmentFace(state,face.ordinal())?1:0;}
            };
            // Existing shape dispatch explicitly ignores DOWN without reading.
            int next=row.direction==Direction.DOWN.ordinal()?row.state:LiveVineGrowth.updated(row.state,ROOT,plot);
            eq(row.next,next);
            if(!row.reads.equals(actual))throw new AssertionError(row+" -> "+actual);
            reads+=actual.size();
            if(row.direction==Direction.DOWN.ordinal()){eq(0,actual.size());down++;}
            if(next==row.state)retained++;else if(next==0)removed++;else changed++;
            long upperReads=actual.stream().filter(p->p.equals(ROOT.offset(0,1,0))).count();
            if(upperReads>=3)cachedFallback++;
        }
        eq(32,states.size());eq(32,down);
        eq(true,changed>0&&removed>0&&retained>0&&cachedFallback>0);
        // A missing input or dynamic face is unknown, never an invented air or support.
        int one=rows.stream().filter(r->r.mask==2).findFirst().orElseThrow().state();
        for(boolean missing:new boolean[]{true,false}){
            var plot=new LiveVineGrowth.ShapePlot(){
                public int state(BlockPos p){return missing?-1:0;}
                public int attachment(BlockPos p,int state,Direction face){
                    if(missing)throw new AssertionError("attachment of unknown state");return -1;
                }
            };
            eq(-1,LiveVineGrowth.updated(one,ROOT,plot));
        }
        System.out.println(rows.size()+" exact native retained-vine shapes across "+states.size()+" states; "+reads+
                " ordered reads, "+changed+" changed retained states, "+removed+" empty-face removals, "+
                retained+" quiet incl "+down+" DOWN no-op, "+cachedFallback+" multi-upper-read cases, two unknown refusals");
    }
}
