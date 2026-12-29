package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;
import static calcite.world.NativeStockBlockText.literal;

/** Inert native Writer corner/column lowering for the single-grid stock
 * DAGs. It reuses the independently verified layer table spans, not a
 * saved shader body or replacement density graph. */
final class NativeStockCornerText {
    private static IllegalArgumentException unsupported(String why){return new IllegalArgumentException("stock corner text: "+why);}
    private static float number(List<?> n,int i){return ((Number)n.get(i)).floatValue();}
    private static String d64(double d){
        if(!Double.isFinite(d))throw unsupported("non-finite double");
        long bits=Double.doubleToRawLongBits(d),m=bits&0xfffffffffffffL;int e=(int)(bits>>>52)&2047;
        String sign=bits<0?"-":"",mantissa=String.format(Locale.ROOT,"%013x",m);
        return e==0?"("+sign+"0x0."+mantissa+"p-1022)":"("+sign+"0x1."+mantissa+"p"+(e-1023)+")";
    }

    static String directNoiseFunction(String name,int start,int count,double xz,double ys){
        return "float "+name+"(global const uchar*perm,global const double*lay,int bx,int by,int bz){\n"
            +"  float v1=npt(perm,lay,"+start+","+count+",(double)bx*"+d64(xz)+",(double)by*"+d64(ys)+",(double)bz*"+d64(xz)+");\n"
            +"  return v1;\n}";
    }

    private final List<?> nodes;
    private final NativeNoiseLayers.Bound bound;
    private final IntFunction<DensityBlended.Parts> old;
    private final TerrainNoise islands;
    private final boolean corners;
    private final String by;
    private final Boolean[] flat;
    private final String[] known;
    private final List<Integer> named=new ArrayList<>(),columns=new ArrayList<>();
    private final StringBuilder body=new StringBuilder();
    private int names,indent=1,tableWords;
    private NativeStockCornerText(List<?> nodes,NativeNoiseLayers.Bound bound,
                IntFunction<DensityBlended.Parts> old,TerrainNoise islands,boolean corners){
        this.nodes=nodes;this.bound=bound;this.old=old;this.islands=islands;this.corners=corners;
        by=corners?"by":"(0)";flat=new Boolean[nodes.size()];known=new String[nodes.size()];
    }
    private List<?> node(int i){return list(nodes.get(i));}
    private boolean constant(int i){return node(i).getFirst().equals("v");}
    private String name(){return "v"+(++names);}
    private void line(String s){body.append("  ".repeat(indent)).append(s).append('\n');}
    private String let(String expression){String v=name();line("float "+v+"="+expression+";");return v;}
    private boolean flat(int id){
        if(flat[id]!=null)return flat[id];
        var n=node(id);String op=(String)n.getFirst();
        return flat[id]=switch(op){
            case "v","end" -> true;
            case "slice" -> integer(n.get(1))==1;
            case "old","d" -> false;
            case "g" -> integer(n.get(1))!=1;
            case "bd","abs","clamp" -> flat(integer(n.get(1)));
            case "add","sub","mul","min","max" -> flat(integer(n.get(1)))&&flat(integer(n.get(2)));
            case "l" -> flat(integer(n.get(1)))&&flat(integer(n.get(2)))&&flat(integer(n.get(3)));
            default -> throw unsupported("single-grid flat operation "+op);
        };
    }

    private String value(int id){
        if(known[id]!=null)return known[id];
        var n=node(id);String op=(String)n.getFirst();
        if(op.equals("v"))return literal(number(n,1));
        String v;
        if(corners&&flat(id)){
            int at=columns.indexOf(id);
            if(at<0){at=columns.size();columns.add(id);}
            v=let("col["+at+"*NX*NX+iz*NX+ix]");
        }else v=work(id,n,op);
        known[id]=v;named.add(id);return v;
    }
    private String work(int id,List<?> n,String op){
        return switch(op){
            case "bd" -> value(integer(n.get(1)));
            case "slice" -> {
                if(integer(n.get(1))!=1||!by.equals("("+integer(n.get(2))+")"))
                    throw unsupported("slice outside precomputed Y");
                yield value(integer(n.get(3)));
            }
            case "old" -> blended(old.apply(id));
            case "g" -> gradient(n);
            case "l" -> {
                String a=value(integer(n.get(1)));int first=integer(n.get(2)),second=integer(n.get(3));
                if(!constant(first))throw unsupported("not a stock constant-first lerp");
                String c=value(first),v=let(c);line("if("+a+"!=0.0f){");
                arm(v,()->value(second));line("  "+v+"="+a+"==1.0f?"+v+":lp("+a+","+c+","+v+");");line("}");
                yield v;
            }
            case "add","mul","sub" -> {
                int left=integer(n.get(1)),right=integer(n.get(2));String a=value(left),b=value(right);
                if(op.equals("mul")&&!constant(left)&&!constant(right))throw unsupported("nonconstant single-grid multiply");
                if(op.equals("sub")&&constant(right))yield let(a+"+"+literal(-number(node(right),1)));
                if((op.equals("add")||op.equals("mul"))&&constant(left))yield let(b+(op.equals("mul")?"*":"+")+a);
                yield let(a+(op.equals("mul")?"*":op.equals("sub")?"-":"+")+b);
            }
            case "clamp" -> let("jclamp("+value(integer(n.get(1)))+","+literal(number(n,2))+","+literal(number(n,3))+")");
            case "d" -> {
                if(integer(n.get(4))!=0)throw unsupported("not the stock Euclidean distance");
                String v=name();
                line("float "+v+"x=(float)(("+integer(n.get(1))+")-bx),"+v+"y=(float)(("+integer(n.get(2))+")-"+by+"),"+v+"z=(float)(("+integer(n.get(3))+")-bz);");
                yield let("convert_float_rte(sqrt((double)("+v+"x*"+v+"x+"+v+"y*"+v+"y+"+v+"z*"+v+"z)))");
            }
            case "end" -> {
                if(islands==null)throw unsupported("missing stock simplex owner");
                int at=bound.layerStart(islands);yield let("islands(perm+"+at*256+",lay+"+at*8+",bx,bz)");
            }
            case "max" -> {
                int left=integer(n.get(1)),right=integer(n.get(2));
                if(!node(right).getFirst().equals("end"))throw unsupported("not the stock island maximum");
                String a=value(left),v=let(a);
                // EndIslands original density range is (-0.84375,0.5625).
                line("if(!("+a+">="+literal((80f-8f)/128f)+")){");
                arm(v,()->value(right));line("  "+v+"=jmax("+a+","+v+");");line("}");
                yield v;
            }
            default -> throw unsupported("single-grid operation "+op);
        };
    }
    private String gradient(List<?> n){
        if(integer(n.get(1))!=1||integer(n.get(6))!=0)throw unsupported("not a stock clamped Y gradient");
        int from=integer(n.get(2)),to=integer(n.get(3)),low=Math.min(from,to),high=Math.max(from,to);
        float first=number(n,4),factor=(number(n,5)-first)/(float)(to-from);
        return let(literal(first)+"+(float)(("+by+"<("+low+")?("+low+"):min("+by+",("+high+")))-("+from+"))*"+literal(factor));
    }
    private void arm(String dst,Supplier<String> source){
        int mark=named.size();indent++;String v=source.get();line(dst+"="+v+";");indent--;
        while(named.size()>mark)known[named.removeLast()]=null;
    }
    private String noise(TerrainNoise noise,double xz,double y){
        if(!corners)throw unsupported("column FBM");
        int start=bound.tableStart(noise,xz,y),count=noise.nativeLayerCount();
        if(start!=tableWords)throw unsupported("native first-use table order differs");
        tableWords+=count;
        return let("nv(perm,amp,pl,cxz,fxz,cy,fy,"+start+","+count+",ix,iy,iz)");
    }
    private String blended(DensityBlended.Parts p){
        String central=noise(p.center(),p.centerX(),p.centerY());
        String shifted=let(central+"+"+literal(.5f)),alpha=let("jclamp("+shifted+","+literal(0f)+","+literal(1f)+")");
        String v=name();line("float "+v+","+v+"a=0.0f,"+v+"b=0.0f;");
        line("if("+alpha+"!=1.0f){");arm(v+"a",()->noise(p.lower(),p.xz(),p.ys()));line("}");
        line("if("+alpha+"!=0.0f){");arm(v+"b",()->noise(p.upper(),p.xz(),p.ys()));line("}");
        line(v+"="+alpha+"==0.0f?"+v+"a:("+alpha+"==1.0f?"+v+"b:lp("+alpha+","+v+"a,"+v+"b));");
        return v;
    }

    static String emit(List<?> nodes,NativeTerrainCorners.Layout grid,NativeNoiseLayers.Bound bound,
                        IntFunction<DensityBlended.Parts> old,TerrainNoise islands){
        if(grid.grids().size()!=1)throw unsupported("requires a single interpolation grid");
        var corner=new NativeStockCornerText(nodes,bound,old,islands,true);
        String value=corner.value(grid.grids().getFirst().source());
        if(corner.tableWords!=bound.tableCount())throw unsupported("table coverage differs");
        var column=new NativeStockCornerText(nodes,bound,old,islands,false);
        var values=new ArrayList<String>();
        for(int id:corner.columns)values.add(column.value(id));
        int flatPoints=grid.across()*grid.across(),columnWords=flatPoints*values.size();
        var out=new StringBuilder();
        out.append("kernel void columns(global const uchar*perm,global const double*lay,global const int*chunks,global float*out){\n")
            .append("  int i=get_global_id(0),c=get_global_id(1),bx=chunks[c*2]*16+(i%NX)*STEP,bz=chunks[c*2+1]*16+(i/NX)*STEP; global float*o=out+c*").append(columnWords).append(";\n")
            .append(column.body);
        for(int i=0;i<values.size();i++)out.append("  o[").append(i*flatPoints).append("+i]=").append(values.get(i)).append(";\n");
        out.append("}\nkernel void corners(global const uchar*perm,global const double*lay,global const float*amp,global const int*pl,global const int*chunks,global const int*cx_,global const float*fx_,global const int*cy,global const float2*fy,global const float*col_,global float*out){\n")
            .append("  int i=get_global_id(0),c=get_global_id(1),iy=i%NY,ix=(i/NY)%NX,iz=i/(NX*NY),bx=chunks[c*2]*16+ix*STEP,by=MINY+iy*RISE,bz=chunks[c*2+1]*16+iz*STEP;\n")
            .append("  global const int*cxz=cx_+c*NVL*2*NX; global const float*fxz=fx_+c*NVL*2*NX; global const float*col=col_+c*").append(columnWords).append("; global float*o=out+c*STRIDE;\n")
            .append(corner.body).append("  o[0+i]=").append(value).append(";\n}\n");
        return out.toString();
    }
}
