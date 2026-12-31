package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Executed native SHAPE_NETHER_PORTAL and actual PortalShape frame validation. */
public final class StockPortalSurvivalNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int X=s("nether_portal[axis=x]"),Z=s("nether_portal[axis=z]"),FRAME=s("obsidian"),
            CRYING=s("crying_obsidian"),STONE=s("stone"),FIRE=s("fire"),VOID_AIR=s("void_air");
    record Row(int axis,int width,int height,int scene,int direction,int bottom,int state,int neighbor,List<BlockPos> reads,int next){}
    static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int cell(Row row,int x,int y,int z){
        if(y<0||y>=32)return VOID_AIR;
        if(row.axis==0&&z!=8||row.axis==1&&x!=8)return 0;
        int col=(row.axis==0?x:z)-8,dy=y-row.bottom;
        if(col>=0&&col<row.width&&(dy==-1||dy==row.height)
                ||(col==-1||col==row.width)&&dy>=0&&dy<row.height){
            if(row.scene==1&&col==0&&dy==-1||row.scene==2&&col==-1&&dy==0
                    ||row.scene==3&&col==0&&dy==row.height)return 0;
            if(row.scene==8&&col==-1&&dy==0)return CRYING;
            return FRAME;
        }
        if(col>=0&&col<row.width&&dy>=0&&dy<row.height){
            if(col==row.width-1&&dy==row.height-1&&(col!=0||dy!=0)){
                if(row.scene==4)return 0;
                if(row.scene==5)return FIRE;
                if(row.scene==6)return STONE;
                if(row.scene==7)return row.axis==0?Z:X;
            }
            return row.state;
        }
        return 0;
    }
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockPortalSurvivalNativeTest.class.getResourceAsStream("stock-portal-survival-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int[] v=null;List<BlockPos> reads=null;
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");
                if(p[0].equals("C")){
                    v=new int[p.length-1];for(int i=0;i<v.length;i++)v[i]=Integer.parseInt(p[i+1]);reads=new ArrayList<>();
                }else if(p[0].equals("R"))reads.add(new BlockPos(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Integer.parseInt(p[3])));
                else if(p[0].equals("Q"))out.add(new Row(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7],List.copyOf(reads),Integer.parseInt(p[1])));
                else throw new AssertionError(line);
            }
        }return out;
    }
    public static void main(String[] args)throws Exception{
        var rows=rows(args.length==0?null:args[0]);
        int reads=0,retain=0,invalid=0,noRead=0,complete=0,wrongAxis=0,mixedAxis=0,minY=0;
        for(var row:rows){
            var actual=new ArrayList<BlockPos>();
            var p=new BlockPos(8,row.bottom,8);var d=Direction.values()[row.direction];
            eq(row.neighbor,cell(row,d.move(p).x(),d.move(p).y(),d.move(p).z()));
            int next=LivePortalShape.updated(row.state,p,d,row.neighbor,0,(x,y,z)->{actual.add(new BlockPos(x,y,z));return cell(row,x,y,z);});
            eq(row.next,next);
            if(!row.reads.equals(actual))throw new AssertionError(row+" -> "+actual);
            reads+=actual.size();
            if(next==0)invalid++;else{
                retain++;
                if(actual.isEmpty())noRead++;else{complete++;if(row.scene==7)mixedAxis++;}
            }
            if(actual.isEmpty()&&d!=Direction.DOWN&&d!=Direction.UP&&
                    (d==Direction.WEST||d==Direction.EAST)!=(row.axis==0))wrongAxis++;
            if(row.bottom==0&&!actual.isEmpty())minY++;
        }
        eq(true,invalid>0&&retain>0&&complete>0&&wrongAxis>0&&mixedAxis>0&&minY>0);
        var valid=rows.stream().filter(r->r.axis==0&&r.width==21&&r.height==21&&r.scene==0&&r.direction==0).findFirst().orElseThrow();
        eq(valid.next,valid.state);checkMissing(valid);
        System.out.println(rows.size()+" exact native portal shape turns, "+reads+" ordered reads, "+retain+" retained ("+complete+
                " complete validation, "+noRead+" no-read incl "+wrongAxis+" off-plane), "+invalid+" invalid frame, "+mixedAxis+
                " mixed-axis complete, "+minY+" min-height validations; five missing-input refusals");
    }
    private static void checkMissing(Row row){
        var pos=new BlockPos(8,row.bottom,8);
        for(int cutoff:new int[]{0,1,row.reads.size()/2,row.reads.size()-1}){
            var actual=new ArrayList<BlockPos>();
            int next=LivePortalShape.updated(row.state,pos,Direction.DOWN,row.neighbor,0,(x,y,z)->{
                actual.add(new BlockPos(x,y,z));
                return actual.size()-1==cutoff?-1:cell(row,x,y,z);
            });
            eq(-1,next);eq(row.reads.subList(0,cutoff+1),actual);
        }
        eq(-1,LivePortalShape.updated(row.state,pos,Direction.DOWN,-1,0,(x,y,z)->{throw new AssertionError("unheld neighbor read");}));
    }
}
