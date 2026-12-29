package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;
import static calcite.world.NativeStockBlockText.literal;

/** Inert native Writer corner/column lowering for the pinned stock DAGs.
 * It reuses only independently verified owner/layer table spans. */
final class NativeStockCornerText {
    record Generated(String curves,String kernels,List<String> aquifer,int columns){}
    private enum Place { ANYWHERE, CORNERS, UP_COLUMN }
    private static IllegalArgumentException unsupported(String why){return new IllegalArgumentException("stock corner text: "+why);}
    private static float number(List<?> n,int i){return ((Number)n.get(i)).floatValue();}
    private static double decimal(List<?> n,int i){return ((Number)n.get(i)).doubleValue();}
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
    private final NativeNoiseLayers.Mapping bound;
    private final IntFunction<DensityBlended.Parts> old;
    private final IntFunction<TerrainNoise> noises;
    private final TerrainNoise islands;
    private final NativeStockSplineText splines;
    private final Place place;
    private final boolean points;
    private String by;
    private final Boolean[] flat,noisy;
    private final TerrainNoise.Range[] ranges;
    private final String[] known;
    private final List<Integer> named=new ArrayList<>(),columns=new ArrayList<>();
    private final Map<Integer,Integer> tableStarts=new HashMap<>();
    private final StringBuilder body=new StringBuilder();
    private int names,indent=1,tableWords;
    private NativeStockCornerText(List<?> nodes,NativeNoiseLayers.Mapping bound,
                IntFunction<DensityBlended.Parts> old,IntFunction<TerrainNoise> noises,TerrainNoise islands,
                NativeStockSplineText splines,Place place,boolean points,String by){
        this.nodes=nodes;this.bound=bound;this.old=old;this.noises=noises;this.islands=islands;this.splines=splines;this.place=place;this.points=points;
        this.by=by;flat=new Boolean[nodes.size()];noisy=new Boolean[nodes.size()];ranges=new TerrainNoise.Range[nodes.size()];known=new String[nodes.size()];
    }
    private List<?> node(int i){return list(nodes.get(i));}
    private boolean constant(int i){return node(i).getFirst().equals("v");}
    private String name(){return "v"+(++names);}
    private void line(String s){body.append("  ".repeat(indent)).append(s).append('\n');}
    private String let(String expression){String v=name();line("float "+v+"="+expression+";");return v;}
    private int[] children(List<?> n){
        return switch((String)n.getFirst()){
            case "v","end","old","d","g","n0","a","b","ba","bo" -> new int[0];
            case "n" -> new int[]{integer(n.get(4)),integer(n.get(5)),integer(n.get(6))};
            case "bd","abs","square","cube","squeeze","half_negative","quarter_negative","clamp" -> new int[]{integer(n.get(1))};
            case "add","sub","mul","div","min","max" -> new int[]{integer(n.get(1)),integer(n.get(2))};
            case "l" -> new int[]{integer(n.get(1)),integer(n.get(2)),integer(n.get(3))};
            case "range" -> new int[]{integer(n.get(1)),integer(n.get(4)),integer(n.get(5))};
            case "slice" -> new int[]{integer(n.get(3))};
            case "s" -> {
                var points=list(n.get(2));int[] out=new int[points.size()+1];out[0]=integer(n.get(1));
                for(int i=0;i<points.size();i++)out[i+1]=integer(list(points.get(i)).get(2));yield out;
            }
            case "select" -> {
                var choices=list(n.get(3));int[] out=new int[choices.size()+1];out[0]=integer(n.get(1));
                for(int i=0;i<choices.size();i++)out[i+1]=integer(choices.get(i));yield out;
            }
            default -> throw unsupported("stock child operation "+n.getFirst());
        };
    }
    private boolean allFlat(List<?> n){for(int child:children(n))if(!flat(child))return false;return true;}
    private boolean flat(int id){
        if(flat[id]!=null)return flat[id];
        var n=node(id);String op=(String)n.getFirst();
        return flat[id]=switch(op){
            case "v","end","ba","bo","a","b" -> true;
            case "slice" -> integer(n.get(1))==1;
            case "old","d" -> false;
            case "g" -> integer(n.get(1))!=1;
            case "n0" -> decimal(n,3)==0.0;
            case "n" -> decimal(n,3)==0.0&&allFlat(n);
            default -> allFlat(n);
        };
    }
    private boolean noisy(int id){
        if(place!=Place.ANYWHERE&&flat(id))return false;
        if(noisy[id]!=null)return noisy[id];
        var n=node(id);String op=(String)n.getFirst();
        boolean result=switch(op){case "old","end","a","b","n","n0" -> true;default -> false;};
        if(!result)for(int child:children(n))if(noisy(child)){result=true;break;}
        return noisy[id]=result;
    }

    private String value(int id){
        if(known[id]!=null)return known[id];
        var n=node(id);String op=(String)n.getFirst();
        if(op.equals("v"))return literal(number(n,1));
        String v;
        if(place!=Place.ANYWHERE&&flat(id)){
            int at=columns.indexOf(id);
            if(at<0){at=columns.size();columns.add(id);}
            v=place==Place.CORNERS?let("col["+at+"*NX*NX+iz*NX+ix]"):"f"+at;
        }else v=work(id,n,op);
        known[id]=v;named.add(id);return v;
    }
    private String work(int id,List<?> n,String op){
        return switch(op){
            case "ba" -> literal(1f);
            case "bo" -> literal(0f);
            case "bd" -> value(integer(n.get(1)));
            case "slice" -> {
                if(integer(n.get(1))!=1)throw unsupported("not a Y slice");
                int input=integer(n.get(3));String there="("+integer(n.get(2))+")";
                if(flat(input)||by.equals(there))yield value(input);
                String before=by;String[] previous=known.clone();var saved=new ArrayList<>(named);
                java.util.Arrays.fill(known,null);named.clear();by=there;
                String result=value(input);by=before;
                System.arraycopy(previous,0,known,0,known.length);named.clear();named.addAll(saved);
                yield result;
            }
            case "old" -> blended(id,old.apply(id));
            case "a" -> {
                String a=noise(id,0,noises.apply(integer(n.get(1))),.25,0);
                yield let(a+"*"+literal(4f));
            }
            case "b" -> {
                var noise=noises.apply(integer(n.get(1)));
                yield let("npt(perm,lay,"+bound.layerStart(noise)+","+noise.nativeLayerCount()+",(double)bz*0.25,(double)bx*0.25,0.0)*4.0f");
            }
            case "n0" -> noise(id,0,noises.apply(integer(n.get(1))),decimal(n,2),decimal(n,3));
            case "n" -> shifted(n);
            case "g" -> gradient(n);
            case "l" -> lerp(n);
            case "add","mul","sub","div" -> binary(n,op);
            case "min","max" -> least(n,op.equals("min"));
            case "clamp" -> let("jclamp("+value(integer(n.get(1)))+","+literal(number(n,2))+","+literal(number(n,3))+")");
            case "abs","square","cube","squeeze","half_negative","quarter_negative" -> {
                String a=value(integer(n.get(1)));
                yield let(switch(op){
                    case "abs" -> "fabs("+a+")";
                    case "square" -> a+"*"+a;
                    case "cube" -> a+"*"+a+"*"+a;
                    case "squeeze" -> "squeeze("+a+")";
                    case "half_negative" -> a+">0.0f?"+a+":"+a+"*0.5f";
                    case "quarter_negative" -> a+">0.0f?"+a+":"+a+"*0.25f";
                    default -> throw new AssertionError(op);
                });
            }
            case "range" -> choice(n);
            case "select" -> select(n);
            case "s" -> {
                var coordinates=splines.coordinates(id);var values=new ArrayList<String>();
                for(int c:coordinates)values.add(value(c));
                String v=name();line("float "+v+"c["+Math.max(1,values.size())+"]={"+String.join(",",values)+"};");
                String fn=splines.function(id,coordinates);
                yield let(fn+"("+v+"c)");
            }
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
            default -> throw unsupported("stock operation "+op);
        };
    }
    private String shifted(List<?> n){
        var noise=noises.apply(integer(n.get(1)));
        double xz=decimal(n,2),ys=decimal(n,3);
        int sy=integer(n.get(5));
        String a=value(integer(n.get(4))),m=constant(sy)&&number(node(sy),1)==0f?"":"+(double)"+value(sy),
                b=value(integer(n.get(6)));
        return let("npt(perm,lay,"+bound.layerStart(noise)+","+noise.nativeLayerCount()+",(double)bx*"+d64(xz)+"+(double)"+a
                +",(double)"+by+"*"+d64(ys)+m+",(double)bz*"+d64(xz)+"+(double)"+b+")");
    }
    private String lerp(List<?> n){
        String a=value(integer(n.get(1)));int first=integer(n.get(2)),second=integer(n.get(3));
        if(a.equals(literal(1f)))return value(second);
        if(a.equals(literal(0f)))return value(first);
        if(constant(first)){
            String c=value(first),v=let(c);line("if("+a+"!=0.0f){");
            arm(v,()->value(second));line("  "+v+"="+a+"==1.0f?"+v+":lp("+a+","+c+","+v+");");line("}");return v;
        }
        if(constant(second)){
            String c=value(second),v=let(c);line("if("+a+"!=1.0f){");
            arm(v,()->value(first));line("  "+v+"="+a+"==0.0f?"+v+":lp("+a+","+v+","+c+");");line("}");return v;
        }
        return generalLerp(a,()->value(first),()->value(second));
    }
    private String generalLerp(String a,Supplier<String> first,Supplier<String> second){
        String v=name();line("float "+v+","+v+"a=0.0f,"+v+"b=0.0f;");
        line("if("+a+"!=1.0f){");arm(v+"a",first);line("}");
        line("if("+a+"!=0.0f){");arm(v+"b",second);line("}");
        line(v+"="+a+"==0.0f?"+v+"a:("+a+"==1.0f?"+v+"b:lp("+a+","+v+"a,"+v+"b));");
        return v;
    }
    private String binary(List<?> n,String op){
        int left=integer(n.get(1)),right=integer(n.get(2));
        if(constant(left)){
            String b=value(right),a=value(left);
            return let(switch(op){case "add" -> b+"+"+a;case "mul" -> b+"*"+a;case "sub" -> a+"-"+b;case "div" -> a+"/"+b;default -> throw unsupported(op);});
        }
        if(constant(right)){
            String a=value(left);
            float b=number(node(right),1);
            return let(switch(op){case "add" -> a+"+"+literal(b);case "mul" -> a+"*"+literal(b);case "sub" -> a+"+"+literal(-b);case "div" -> a+"*"+literal(1f/b);default -> throw unsupported(op);});
        }
        String a=value(left);
        if(op.equals("add")||op.equals("sub"))return let(a+(op.equals("add")?"+":"-")+value(right));
        String sign=op.equals("mul")?"*":"/";
        if(!noisy(right))return let(a+"==0.0f?0.0f:"+a+sign+value(right));
        String v=let("0.0f");line("if("+a+"!=0.0f){");
        arm(v,()->value(right));line("  "+v+"="+a+sign+v+";");line("}");return v;
    }
    private String least(List<?> n,boolean min){
        int left=integer(n.get(1)),right=integer(n.get(2));var l=range(left);var r=range(right);
        if(r==null)throw unsupported("invalid stock right bound");
        if(l!=null){
            if(min&&l.max()<r.min()||!min&&l.min()>r.max())return value(left);
            if(min&&r.max()<l.min()||!min&&r.min()>l.max())return value(right);
        }
        String fn=min?"jmin":"jmax",past=min?"<=":">=";
        if(constant(left))return let(fn+"("+value(right)+","+value(left)+")");
        if(constant(right))return let(fn+"("+value(left)+","+value(right)+")");
        String a=value(left),test=a+past+literal(min?r.min():r.max());
        if(!noisy(right)){String b=value(right);return let(test+"?"+a+":"+fn+"("+a+","+b+")");}
        String v=let(a);line("if(!("+test+")){");arm(v,()->value(right));line("  "+v+"="+fn+"("+a+","+v+");");line("}");
        return v;
    }
    private String choice(List<?> n){
        String x=value(integer(n.get(1))),test=x+">="+literal(number(n,2))+"&&"+x+"<"+literal(number(n,3));
        int yes=integer(n.get(4)),no=integer(n.get(5));
        if(constant(yes)&&constant(no))return let("("+test+")?"+value(yes)+":"+value(no));
        String v=name();line("float "+v+";");line("if("+test+"){");arm(v,()->value(yes));line("} else {");arm(v,()->value(no));line("}");return v;
    }
    private String select(List<?> n){
        String x=value(integer(n.get(1)));String v=name();line("float "+v+";");
        var intervals=list(n.get(2));var arms=list(n.get(3));
        for(int i=0;i<arms.size();i++){
            String before=i==0?"":"else ";
            line(i<intervals.size()?before+"if("+x+"<"+literal(((Number)intervals.get(i)).floatValue())+"){":before+"{");
            int arm=integer(arms.get(i));arm(v,()->value(arm));line("}");
        }
        return v;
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
    private String noise(int id,int role,TerrainNoise noise,double xz,double y){
        int count=noise.nativeLayerCount();
        if(points)return let("npt(perm,lay,"+bound.layerStart(noise)+","+count+",(double)bx*"+d64(xz)+",(double)"+by+"*"+d64(y)+",(double)bz*"+d64(xz)+")");
        if(place!=Place.CORNERS)return let("nbl(perm,lay,"+bound.layerStart(noise)+","+count+",bx,"+by+",bz,"+d64(xz)+","+d64(y)+")");
        int key=id*4+role;
        Integer start=tableStarts.get(key);
        if(start==null){
            start=tableWords;bound.checkTableSpan(noise,xz,y,start);tableStarts.put(key,start);tableWords+=count;
        }
        return let("nv(perm,amp,pl,cxz,fxz,cy,fy,"+start+","+count+",ix,iy,iz)");
    }
    private String blended(int id,DensityBlended.Parts p){
        String central=noise(id,0,p.center(),p.centerX(),p.centerY());
        String shifted=let(central+"+"+literal(.5f)),alpha=let("jclamp("+shifted+","+literal(0f)+","+literal(1f)+")");
        return generalLerp(alpha,()->noise(id,1,p.lower(),p.xz(),p.ys()),()->noise(id,2,p.upper(),p.xz(),p.ys()));
    }
    private TerrainNoise.Range range(int id){
        if(ranges[id]!=null)return ranges[id];
        var n=node(id);String op=(String)n.getFirst();
        return ranges[id]=switch(op){
            case "v" -> {float v=number(n,1);yield new TerrainNoise.Range(v,v);}
            case "n0","n" -> noises.apply(integer(n.get(1))).normalParametersRange();
            case "a","b" -> DensityBinary.MUL.range(noises.apply(integer(n.get(1))).normalParametersRange(),new TerrainNoise.Range(4,4));
            case "old" -> old.apply(id).lower().range();
            case "end" -> new TerrainNoise.Range(-.84375f,.5625f);
            case "d" -> new TerrainNoise.Range(0f,Float.POSITIVE_INFINITY);
            case "g" -> new TerrainNoise.Range(Math.min(number(n,4),number(n,5)),Math.max(number(n,4),number(n,5)));
            case "ba" -> new TerrainNoise.Range(0f,1f);
            case "bo" -> new TerrainNoise.Range(Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY);
            case "bd" -> range(integer(n.get(1)));
            case "slice" -> range(integer(n.get(3)));
            case "abs","square","cube","squeeze","half_negative","quarter_negative" -> DensityUnary.named(op).range(range(integer(n.get(1))));
            case "add","sub","mul","div","min","max" -> DensityBinary.named(op).range(range(integer(n.get(1))),range(integer(n.get(2))));
            case "clamp" -> {
                var r=range(integer(n.get(1)));float lo=number(n,2),hi=number(n,3);
                yield new TerrainNoise.Range(Math.clamp(r.min(),lo,hi),Math.clamp(r.max(),lo,hi));
            }
            case "l" -> lerpRange(range(integer(n.get(1))),range(integer(n.get(2))),range(integer(n.get(3))));
            case "s" -> splineRange(n);
            case "range" -> union(range(integer(n.get(4))),range(integer(n.get(5))));
            case "select" -> {
                TerrainNoise.Range all=null;for(var arm:list(n.get(3)))all=union(all,range(integer(arm)));yield all;
            }
            default -> throw unsupported("unproved stock bound "+op);
        };
    }
    private static TerrainNoise.Range around(float a,float b){
        if(Float.isNaN(a))return Float.isNaN(b)?null:new TerrainNoise.Range(b,b);
        if(Float.isNaN(b))return new TerrainNoise.Range(a,a);
        return new TerrainNoise.Range(Math.min(a,b),Math.max(a,b));
    }
    private static float product(float a,float b){return a==0f||b==0f?0f:a*b;}
    private static float lerpInfinite(float a,float first,float second){
        float p=product(1f-a,first),q=product(a,second);
        if(!Float.isInfinite(p)||!Float.isInfinite(q))return p+q;
        if(a<=0f)return second>first?Float.NEGATIVE_INFINITY:Float.POSITIVE_INFINITY;
        if(a>=1f)return second>first?Float.POSITIVE_INFINITY:Float.NEGATIVE_INFINITY;
        return Float.NaN;
    }
    private static TerrainNoise.Range lerpBounds(TerrainNoise.Range a,float first,float second){
        if(Float.isFinite(first)&&Float.isFinite(second))return around(first+product(a.min(),second-first),first+product(a.max(),second-first));
        if(first==second)return new TerrainNoise.Range(first,first);
        float lo=lerpInfinite(a.min(),first,second),hi=lerpInfinite(a.max(),first,second);
        return Float.isNaN(lo)||Float.isNaN(hi)?null:around(lo,hi);
    }
    private static TerrainNoise.Range lerpRange(TerrainNoise.Range a,TerrainNoise.Range f,TerrainNoise.Range s){
        if(a==null||f==null||s==null)return null;
        TerrainNoise.Range out=null;
        for(float x:new float[]{f.min(),f.max()})for(float y:new float[]{s.min(),s.max()})out=union(out,lerpBounds(a,x,y));
        return out;
    }
    private TerrainNoise.Range splineRange(List<?> n){
        var input=range(integer(n.get(1)));if(input==null)return null;
        var ps=list(n.get(2));int size=ps.size(),last=size-1;
        float[] at=new float[size],d=new float[size];var values=new TerrainNoise.Range[size];
        for(int i=0;i<size;i++){
            var p=list(ps.get(i));at[i]=number(p,0);d[i]=number(p,1);values[i]=range(integer(p.get(2)));
            if(values[i]==null)return null;
        }
        TerrainNoise.Range out=null;
        if(input.min()<at[0]){
            var r=values[0];out=union(out,around(extend(input.min(),at[0],r.min(),d[0]),extend(input.min(),at[0],r.max(),d[0])));
        }
        if(input.max()>at[last]){
            var r=values[last];out=union(out,around(extend(input.max(),at[last],r.min(),d[last]),extend(input.max(),at[last],r.max(),d[last])));
        }
        for(var r:values)out=union(out,r);
        for(int i=0;i<last;i++)if(d[i]!=0f||d[i+1]!=0f){
            float dx=at[i+1]-at[i],p1=d[i]*dx,p2=d[i+1]*dx;
            var a=values[i];var b=values[i+1];
            float min1=Math.min(a.min(),b.min()),max1=Math.max(a.max(),b.max());
            float amin=p1-b.max()+a.min(),amax=p1-b.min()+a.max(),bmin=-p2+b.min()-a.max(),bmax=-p2+b.max()-a.min();
            out=union(out,around(min1+.25f*Math.min(amin,bmin),max1+.25f*Math.max(amax,bmax)));
        }
        return out;
    }
    private static float extend(float x,float at,float v,float d){return d==0f?v:v+d*(x-at);}
    private static TerrainNoise.Range union(TerrainNoise.Range a,TerrainNoise.Range b){
        if(a==null)return b;if(b==null)return a;
        return new TerrainNoise.Range(Math.min(a.min(),b.min()),Math.max(a.max(),b.max()));
    }

    private String function(String name,int root){
        String v=value(root);
        return "float "+name+"(global const uchar*perm,global const double*lay,int bx,int by,int bz){\n"
                +(body.isEmpty()?"\n":body.toString())+"  return "+v+";\n}";
    }
    private String surface(int root){
        var n=node(root);int at=0;
        while(n.getFirst().equals("slice")){
            if(integer(n.get(1))!=1)throw unsupported("non-Y surface slice");
            at=integer(n.get(2));n=node(integer(n.get(3)));
        }
        if(!n.getFirst().equals("top"))throw unsupported("not the stock FindTop surface owner");
        int density=integer(n.get(1)),upper=integer(n.get(2)),lower=integer(n.get(3)),cell=integer(n.get(4));
        var r=range(upper);
        if(cell<=0||Math.abs((long)lower)>1_000_000||r==null||!(Math.abs(r.max())<1_000_000f)
                ||(double)r.max()-lower>4096.0*cell)throw unsupported("unbounded stock FindTop");
        indent=2;String v=value(density);
        var first=new NativeStockCornerText(nodes,bound,old,noises,islands,splines,Place.ANYWHERE,true,"("+at+")");
        for(int i=0;i<columns.size();i++)first.line("float f"+i+"="+first.value(columns.get(i))+";");
        String top=first.value(upper);first.line("float first="+top+";");
        return "int surface_level(global const uchar*perm,global const double*lay,int bx,int bz){\n"
                +first.body+"  int top=down((double)(first/"+literal((float)cell)+"))*("+cell+");\n"
                +"  for(int by=top;by>=("+lower+");by-=("+cell+")){\n"+body+"    if("+v+">0.0f) return by;\n"
                +"  }\n  return ("+lower+");\n}";
    }

    static Generated emit(List<?> nodes,NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping bound,
                        IntFunction<DensityBlended.Parts> old,IntFunction<TerrainNoise> noises,TerrainNoise islands,int[] fields,boolean aquifer){
        if(grid.grids().size()!=1&&grid.grids().size()!=5)throw unsupported("not a pinned stock interpolation root");
        var curves=new NativeStockSplineText(nodes);
        var corner=new NativeStockCornerText(nodes,bound,old,noises,islands,curves,Place.CORNERS,false,"by");
        var cornerValues=new ArrayList<String>();
        for(var binding:grid.grids())cornerValues.add(corner.value(binding.source()));
        if(corner.tableWords!=bound.tableCount())throw unsupported("table coverage differs");
        var column=new NativeStockCornerText(nodes,bound,old,noises,islands,curves,Place.ANYWHERE,false,"(0)");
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
            .append(corner.body);
        int points=flatPoints*grid.up();
        for(int i=0;i<cornerValues.size();i++)out.append("  o[").append(i*points).append("+i]=").append(cornerValues.get(i)).append(";\n");
        out.append("}\n");
        var aq=new ArrayList<String>();
        if(aquifer&&fields.length>=14&&grid.grids().size()==5){
            String[] names={"wall","flooded","spread","lavas","exclusion"};
            for(int i=0;i<names.length;i++){
                var point=new NativeStockCornerText(nodes,bound,old,noises,islands,curves,Place.ANYWHERE,true,"by");
                aq.add(point.function(names[i],fields[8+i]));
            }
            var surface=new NativeStockCornerText(nodes,bound,old,noises,islands,curves,Place.UP_COLUMN,true,"by");
            aq.add(surface.surface(fields[13]));
        }
        return new Generated(curves.text(),out.toString(),List.copyOf(aq),values.size());
    }
}
