package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.Vec3;
import java.util.Map;

/** Native Selector.area and distance tests for the existing positive-type,
 * read-only execute condition. Never a target selector or an admission request. */
public record StockResidentSelectorArea(Vec3 origin,Aabb box,Double low,Double high){
    static StockResidentSelectorArea resolve(Map<String,String> fields,Vec3 source){
        double x=coordinate(fields,"x",source.x()),y=coordinate(fields,"y",source.y()),z=coordinate(fields,"z",source.z());
        Double low=null,high=null;
        String distance=fields.get("distance");
        if(distance!=null){
            int split=distance.indexOf("..");
            if(split<0)low=high=number(distance);
            else{
                String a=distance.substring(0,split),b=distance.substring(split+2);
                low=a.isEmpty()?null:number(a);high=b.isEmpty()?null:number(b);
            }
            if(low!=null&&low<0||high!=null&&high<0||low!=null&&high!=null&&low>high)
                throw new IllegalArgumentException("invalid selector distance");
        }
        Aabb box=null;
        if(fields.containsKey("dx")||fields.containsKey("dy")||fields.containsKey("dz")){
            double dx=coordinate(fields,"dx",0),dy=coordinate(fields,"dy",0),dz=coordinate(fields,"dz",0);
            box=new Aabb(x+Math.min(dx,0),y+Math.min(dy,0),z+Math.min(dz,0),
                    x+(Math.max(dx,0)+1),y+(Math.max(dy,0)+1),z+(Math.max(dz,0)+1));
        }else if(high!=null)box=new Aabb(x-high,y-high,z-high,x+(high+1),y+(high+1),z+(high+1));
        if(box!=null&&(!Double.isFinite(box.minX())||!Double.isFinite(box.minY())||!Double.isFinite(box.minZ())||
                !Double.isFinite(box.maxX())||!Double.isFinite(box.maxY())||!Double.isFinite(box.maxZ())))
            throw new IllegalArgumentException("unbounded selector coordinates");
        return new StockResidentSelectorArea(new Vec3(x,y,z),box,low,high);
    }
    private static double coordinate(Map<String,String> fields,String key,double fallback){
        var value=fields.get(key);return value==null?fallback:number(value);
    }
    private static double number(String value){
        double v=Double.parseDouble(value);if(!Double.isFinite(v))throw new IllegalArgumentException("nonfinite selector value");
        return v;
    }
    boolean matches(Vec3 pos,Aabb bounds){
        if(box!=null&&(!bounds.foundFrom(box)||!box.intersects(bounds)))return false;
        if(low==null&&high==null)return true;
        double dx=pos.x()-origin.x(),dy=pos.y()-origin.y(),dz=pos.z()-origin.z();
        double square=dx*dx+dy*dy+dz*dz;
        return !(low!=null&&low*low>square||high!=null&&high*high<square);
    }
}
