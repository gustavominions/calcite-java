package calcite.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static calcite.world.ClimateRouter.integer;
import static calcite.world.ClimateRouter.list;
import static calcite.world.NativeStockBlockText.literal;

/** Native Writer.curve and compile_curve coordinate order for the
 * immutable stock multipoint spline graph. Text is never executed. */
final class NativeStockSplineText {
    private final List<?> nodes;
    private final Map<String,Integer> names=new HashMap<>();
    private final StringBuilder text=new StringBuilder();
    NativeStockSplineText(List<?> nodes){this.nodes=nodes;}
    private List<?> node(int id){return list(nodes.get(id));}
    private static float num(List<?> p,int i){return ((Number)p.get(i)).floatValue();}
    List<Integer> coordinates(int root){
        var map=new LinkedHashMap<Integer,Integer>();coordinates(root,map);return List.copyOf(map.keySet());
    }
    private void coordinates(int id,LinkedHashMap<Integer,Integer> map){
        var n=node(id);if(n.getFirst().equals("v"))return;
        if(!n.getFirst().equals("s"))throw new IllegalArgumentException("non-stock spline value");
        int c=integer(n.get(1));map.putIfAbsent(c,map.size());
        for(var raw:list(n.get(2)))coordinates(integer(list(raw).get(2)),map);
    }
    String function(int root,List<Integer> co){
        return curve(root,co);
    }
    private void line(String s){text.append(s).append('\n');}
    String text(){return text.toString();}
    private String curve(int id,List<Integer> co){
        var n=node(id);
        if(!n.getFirst().equals("s"))throw new IllegalArgumentException("not a stock multipoint spline");
        int coordinate=co.indexOf(integer(n.get(1)));
        if(coordinate<0)throw new IllegalArgumentException("missing spline coordinate mapping");
        var points=list(n.get(2));int count=points.size();
        if(count==0)throw new IllegalArgumentException("empty spline");
        var of=new ArrayList<String>();var locations=new ArrayList<String>();var slope=new ArrayList<String>();
        boolean steady=true;
        for(var raw:points){
            var p=list(raw);int child=integer(p.get(2));var value=node(child);
            locations.add(literal(num(p,0)));slope.add(literal(num(p,1)));
            if(value.getFirst().equals("v"))of.add(literal(num(value,1)));
            else {steady=false;of.add(curve(child,co)+"(co)");}
        }
        String at=String.join(",",locations),d=String.join(",",slope),v=String.join(",",of);
        String key=coordinate+"|"+at+"|"+d+"|"+v;
        Integer known=names.get(key);if(known!=null)return "cv"+known;
        int number=names.size();names.put(key,number);String f="cv"+number;
        line("constant float "+f+"l["+count+"]={"+at+"},"+f+"d["+count+"]={"+d+"};");
        String value;
        if(steady){
            line("constant float "+f+"v["+count+"]={"+v+"};");
            value=f+"v[#]";
        }else{
            var cases=new ArrayList<String>();
            for(int i=0;i<count-1;i++)cases.add("case "+i+": return "+of.get(i)+";");
            line("CALLED float "+f+"s(int i,const float*co){ switch(i){ "+String.join(" ",cases)+" default: return "+of.getLast()+"; } }");
            value=f+"s(#,co)";
        }
        int last=count-1;String first=value.replace("#","0"),end=value.replace("#",Integer.toString(last));
        line("CALLED float "+f+"(const float*co){ float x=co["+coordinate+"];");
        if(count==1){
            line("  float y="+first+",d="+f+"d[0]; return d==0.0f?y:y+d*(x-"+f+"l[0]); }");
            return f;
        }
        line("  if(x<="+f+"l[0]){ float y="+first+",d="+f+"d[0]; return d==0.0f?y:y+d*(x-"+f+"l[0]); }");
        line("  if(!(x<"+f+"l["+last+"])){ float y="+end+",d="+f+"d["+last+"]; return d==0.0f?y:y+d*(x-"+f+"l["+last+"]); }");
        line("  int s=0; while(s<"+(count-2)+"&&!(x<"+f+"l[s+1])) s++;");
        line("  float x1="+f+"l[s],y1="+value.replace("#","s")+",y2="+value.replace("#","s+1")+",dx="+f+"l[s+1]-x1,dy=y2-y1,t=(x-x1)/dx,a="+f+"d[s]*dx-dy,b=-"+f+"d[s+1]*dx+dy,l1=y1+t*dy,l2=a+t*(b-a);");
        line("  return l1+t*(1.0f-t)*l2; }");
        return f;
    }
}
