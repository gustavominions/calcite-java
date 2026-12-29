package calcite.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;

/** Inert source lowering for the pinned stock root DAG after interpolation.
 * Mirrors gpu_program.filler/Writer's UP_A_COLUMN subset only. It cannot
 * translate arbitrary data packs, dispatch a kernel or activate a device. */
final class NativeStockBlockText {
    private final List<?> table;
    private final IntFunction<TerrainNoise.Range> noiseRange;
    private final int[] grids;
    private final String[] known;
    private final List<Integer> named=new ArrayList<>();
    private final StringBuilder body=new StringBuilder();
    private int names,indent=3;
    private NativeStockBlockText(List<?> table,int[] grids,IntFunction<TerrainNoise.Range> noiseRange){
        this.table=table;this.grids=grids;this.noiseRange=noiseRange;
        known=new String[table.size()];
    }

    private static IllegalArgumentException unsupported(String message){return new IllegalArgumentException("stock block text: "+message);}
    private static float number(List<?> n,int i){return ((Number)n.get(i)).floatValue();}
    private static String literal(float f){
        if(!Float.isFinite(f))throw unsupported("non-finite literal");
        int bits=Float.floatToRawIntBits(f),e=bits>>>23&255,m=(bits&0x7fffff)<<1;
        String sign=bits<0?"-":"",mantissa=String.format(Locale.ROOT,"%06x",m);
        return e==0?"("+sign+"0x0."+mantissa+"p-126f)":"("+sign+"0x1."+mantissa+"p"+(e-127)+"f)";
    }
    private String name(){return "v"+(++names);}
    private void line(String s){body.append("  ".repeat(indent)).append(s).append('\n');}
    private String let(String expression){String n=name();line("float "+n+"="+expression+";");return n;}
    private List<?> node(int id){return list(table.get(id));}
    private boolean constant(int id){return node(id).getFirst().equals("v");}
    private String value(int id){
        if(known[id]!=null)return known[id];
        var n=node(id);String op=(String)n.getFirst();
        if(op.equals("v"))return literal(number(n,1));
        String v=switch(op){
            case "grid" -> {
                int at=-1;for(int i=0;i<grids.length;i++)if(grids[i]==id){at=i;break;}
                if(at<0)throw unsupported("unbound grid");
                yield "g"+at;
            }
            case "abs" -> let("fabs("+value(integer(n.get(1)))+")");
            case "squeeze" -> let("squeeze("+value(integer(n.get(1)))+")");
            case "add" -> let(value(integer(n.get(1)))+"+"+value(integer(n.get(2))));
            case "mul" -> {
                int left=integer(n.get(1)),right=integer(n.get(2));
                String a=value(left),b=value(right);
                if(constant(left))yield let(b+"*"+a);
                if(constant(right))yield let(a+"*"+b);
                yield let(a+"==0.0f?0.0f:"+a+"*"+b);
            }
            case "min","max" -> {
                int left=integer(n.get(1)),right=integer(n.get(2));
                String a=value(left),b=value(right);
                String fn=op.equals("min")?"jmin":"jmax";
                if(constant(left))yield let(fn+"("+b+","+a+")");
                if(constant(right))yield let(fn+"("+a+","+b+")");
                var r=range(right);
                boolean min=op.equals("min");
                yield let(a+(min?"<=":">=")+literal(min?r.min():r.max())+"?"+a+":"+fn+"("+a+","+b+")");
            }
            case "range" -> {
                String x=value(integer(n.get(1)));
                String when=x+">="+literal(number(n,2))+"&&"+x+"<"+literal(number(n,3));
                int yes=integer(n.get(4)),no=integer(n.get(5));
                if(constant(yes)&&constant(no))yield let("("+when+")?"+value(yes)+":"+value(no));
                String result=name();line("float "+result+";");line("if("+when+"){");
                arm(result,yes);line("} else {");arm(result,no);line("}");
                yield result;
            }
            default -> throw unsupported("root operation "+op);
        };
        known[id]=v;named.add(id);
        return v;
    }
    private void arm(String name,int node){
        int mark=named.size();indent++;
        String v=value(node);line(name+"="+v+";");
        indent--;while(named.size()>mark)known[named.removeLast()]=null;
    }

    /** Original Functions.range on the closed stock right-side bound
     * dependencies. No sampler is evaluated or approximated to find a bound. */
    private TerrainNoise.Range range(int id){
        var n=node(id);String op=(String)n.getFirst();
        return switch(op){
            case "v" -> {float v=number(n,1);yield new TerrainNoise.Range(v,v);}
            case "n0","n" -> noiseRange.apply(integer(n.get(1)));
            case "grid" -> range(integer(n.get(1)));
            case "abs","squeeze" -> DensityUnary.named(op).range(range(integer(n.get(1))));
            case "add","mul","min","max" -> DensityBinary.named(op).range(range(integer(n.get(1))),range(integer(n.get(2))));
            case "range" -> {
                var a=range(integer(n.get(4)));var b=range(integer(n.get(5)));
                yield new TerrainNoise.Range(Math.min(a.min(),b.min()),Math.max(a.max(),b.max()));
            }
            default -> throw unsupported("unproved bound "+op);
        };
    }

    private static void line(StringBuilder out,String s){out.append(s).append('\n');}
    static String emit(List<?> nodes,int root,NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill,
            boolean fluidFlows,boolean lavaFlows,IntFunction<TerrainNoise.Range> noiseRange){
        int[] grids=grid.grids().stream().mapToInt(NativeTerrainCorners.Binding::node).toArray();
        var w=new NativeStockBlockText(nodes,grids,noiseRange);
        String density=w.value(root);
        int low=grid.low(),height=grid.height(),last=height-1;
        int cells=Math.floorDiv(low+last,grid.ys())-Math.floorDiv(low,grid.ys())+1;
        boolean layered=fill.cellCount()>0;
        var s=new StringBuilder();
        line(s,"float edge(global const float*g,int y,float ux,float ax,float uz,float az){ float a=ux*g[y]+ax*g[NY+y],b=ux*g[NX*NY+y]+ax*g[(NX+1)*NY+y]; return uz*a+az*b; }");
        line(s,"kernel void blocks(global const uchar*perm,global const double*lay,global const int*chunks,global const float*from,global const int*places,global uint*up,global uint*res){");
        line(s,"  int i=get_global_id(0),c=get_global_id(1),lx=i&15,lz=i>>4,bx=chunks[c*2]*16+lx,bz=chunks[c*2+1]*16+lz; global uint*o=res+c*STRIDE,*u=up+(c*256+i)*UPS;");
        line(s,"  float ax=(float)(lx%STEP)/(float)STEP,az=(float)(lz%STEP)/(float)STEP,ux=1.0f-ax,uz=1.0f-az; global const float*g=from+c*STRIDE+((lz/STEP)*NX+lx/STEP)*NY;");
        for(int k=0;k<grids.length;k++)line(s,"  global const float*e"+k+"=g+"+k+"*NX*NX*NY; float p"+k+"=edge(e"+k+",0,ux,ax,uz,az);");
        if(layered)line(s,"  int over=(fdiv(as_int(o[CELLS_AT])+20,12)+1)*12+10; global const int*cl=places+c*CELLS*8;");
        line(s,"  uint held=0,marks=0; int solid=0,fluid=0,lava=0;");
        line(s,"  for(int cy=0;cy<"+cells+";cy++){ int n=min(cy+1,NY-1);");
        for(int k=0;k<grids.length;k++)line(s,"    float q"+k+"=edge(e"+k+",n,ux,ax,uz,az),d"+k+"=(q"+k+"-p"+k+")*"+literal(1f/grid.ys())+";");
        line(s,"    for(int r=0;r<RISE;r++){ int by=MINY+cy*RISE+r,y=by-("+low+"); if(y<0||y>="+height+") continue;");
        for(int k=0;k<grids.length;k++)line(s,"      float g"+k+"=p"+k+"+d"+k+"*(float)r;");
        s.append(w.body);
        String otherwise=layered?"between(perm,lay,cl,over,chunks[c*2],chunks[c*2+1],bx,by,bz,(double)"+density+",&flows)":"fluid_at(everywhere(by),by)";
        line(s,"      int flows=0,what="+density+">0.0f?1:"+otherwise+";");
        line(s,"      held|=(uint)what<<((y&15)*2); if((y&15)==15||y=="+last+"){ u[y>>4]=held; held=0; }");
        line(s,"      if(what==1) solid=y+1; else if(what==2) fluid=y+1; else if(what==3) lava=y+1;");
        line(s,"      if(flows&&((what==2&&"+(fluidFlows?1:0)+")||(what==3&&"+(lavaFlows?1:0)+"))) marks|=1u<<(y&31);");
        line(s,"      if((y&31)==31||y=="+last+"){ o["+fill.marks()+"+(lx*16+lz)*"+fill.markWords()+"+(y>>5)]=marks; marks=0; }");
        line(s,"    }");
        for(int k=0;k<grids.length;k++)line(s,"    p"+k+"=q"+k+";");
        line(s,"  }");
        line(s,"  o["+fill.heights()+"+i*2]=(uint)solid|((uint)fluid<<16); o["+fill.heights()+"+i*2+1]=(uint)lava;");
        line(s,"}");
        line(s,"kernel void across(global const uint*up,global uint*res){");
        line(s,"  int i=get_global_id(0),c=get_global_id(1),z=i&15,y=i>>4,s=(y&15)*2; global const uint*u=up+(c*16+z)*16*UPS+(y>>4); uint v=0;");
        line(s,"  for(int x=0;x<16;x++) v|=((u[x*UPS]>>s)&3u)<<(x*2);");
        line(s,"  res[c*STRIDE+STATES_AT+i]=v;");
        return s.append('}').toString();
    }
}
