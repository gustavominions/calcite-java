package calcite.world;

import java.util.ArrayList;
import java.util.List;

/** CAL-2676: derived collision and support facts for an explicit custom-state shape.
 * Absent shape means inherit the template; an empty shape is an explicit override.
 * Coordinates are already converted to blocks, as plugin registries' boxes_of does. */
public final class CustomBlockShape {
    private CustomBlockShape() {}

    public record Box(double x0,double y0,double z0,double x1,double y1,double z1) {
        public Box {
            if(!Double.isFinite(x0)||!Double.isFinite(y0)||!Double.isFinite(z0)
                    ||!Double.isFinite(x1)||!Double.isFinite(y1)||!Double.isFinite(z1)
                    ||x0>x1||y0>y1||z0>z1)
                throw new IllegalArgumentException("invalid finite custom-state box");
        }
        private double lo(int axis){return switch(axis){case 0->x0;case 1->y0;default->z0;};}
        private double hi(int axis){return switch(axis){case 0->x1;case 1->y1;default->z1;};}
    }
    public record Collision(boolean empty,boolean fullBlock,boolean topAny,boolean large,int fullFaces) {}
    public record Support(int full,int center,int rigid) {
        public boolean full(int face){return (full&bit(face))!=0;}
        public boolean center(int face){return (center&bit(face))!=0;}
        public boolean rigid(int face){return (rigid&bit(face))!=0;}
    }
    /** Null components retain the corresponding template facts. */
    public record Facts(Collision collision,Support sturdy,Boolean legacySolid) {}

    private static int bit(int face){
        if(face<0||face>=6)throw new IllegalArgumentException("invalid face");
        return 1<<face;
    }
    private record Rect(double u0,double v0,double u1,double v1) {}
    private static final double EPS=1.0e-7;

    public static Facts derive(List<Box> collision,List<Box> support,Boolean solidOverride) {
        List<Box> boxes=collision==null?null:List.copyOf(collision);
        List<Box> supportBoxes=support==null?boxes:List.copyOf(support);
        Collision shape=null;Boolean solid=solidOverride;
        if(boxes!=null) {
            int full=0;
            for(int face=0;face<6;face++)if(holds(faceRects(boxes,face),face,0))full|=1<<face;
            boolean topAny=false,large=false,derivedSolid=false;
            if(!boxes.isEmpty()) {
                Box first=boxes.getFirst();
                double[] lo={first.x0,first.y0,first.z0},hi={first.x1,first.y1,first.z1};
                for(var b:boxes){
                    for(int a=0;a<3;a++){
                        if(b.lo(a)<lo[a])lo[a]=b.lo(a);
                        if(b.hi(a)>hi[a])hi[a]=b.hi(a);
                    }
                    large|=b.x0<0||b.y0<0||b.z0<0||b.x1>1||b.y1>1||b.z1>1;
                }
                double size=((hi[0]-lo[0])+(hi[1]-lo[1])+(hi[2]-lo[2]))/3.0;
                derivedSolid=size>=0.7291666666666666||hi[1]-lo[1]>=1.0;
                topAny=hi[1]>=1.0;
            }
            shape=new Collision(boxes.isEmpty(),full==63,topAny,large,full);
            if(solid==null)solid=derivedSolid;
        }
        Support sturdy=null;
        if(supportBoxes!=null){
            int full=0,center=0,rigid=0;
            for(int face=0;face<6;face++){
                var rects=faceRects(supportBoxes,face);
                int bit=1<<face;
                if(holds(rects,face,0))full|=bit;
                if(holds(rects,face,1))center|=bit;
                if(holds(rects,face,2))rigid|=bit;
            }
            sturdy=new Support(full,center,rigid);
        }
        return new Facts(shape,sturdy,solid);
    }

    private static List<Rect> faceRects(List<Box> boxes,int face){
        double c=(face&1)==1?0.9999999:EPS;
        int across=face<=1?1:face<=3?2:0;
        int u=face<=3?0:1,v=face<=1?2:face<=3?1:2;
        var rects=new ArrayList<Rect>();
        for(var b:boxes){
            if(b.lo(across)<=c&&b.hi(across)>c)
                rects.add(new Rect(b.lo(u),b.lo(v),b.hi(u),b.hi(v)));
        }
        return rects;
    }

    private static boolean holds(List<Rect> r,int face,int support){
        if(r.isEmpty())return false;
        if(support==0)for(var a:r)
            if(a.u0< -EPS||a.v0< -EPS||a.u1>1.0000001||a.v1>1.0000001)return false;
        if(support==1){
            if(face<=1)return covers(r,.4375,.4375,.5625,.5625);
            return face<=3?covers(r,.4375,0,.5625,.625):covers(r,0,.4375,.625,.5625);
        }
        if(support==2&&face<=1)
            return covers(r,0,0,.125,1)&&covers(r,.875,0,1,1)
                    &&covers(r,.125,0,.875,.125)&&covers(r,.125,.875,.875,1);
        return covers(r,0,0,1,1);
    }

    /** Exact native epsilon merge and strict interior rectangle-union witnesses. */
    private static boolean covers(List<Rect> r,double u0,double v0,double u1,double v1){
        var us=new ArrayList<Double>();var vs=new ArrayList<Double>();
        us.add(u0);us.add(u1);vs.add(v0);vs.add(v1);
        for(var a:r){
            if(a.u0>u0&&a.u0<u1)us.add(a.u0);
            if(a.u1>u0&&a.u1<u1)us.add(a.u1);
            if(a.v0>v0&&a.v0<v1)vs.add(a.v0);
            if(a.v1>v0&&a.v1<v1)vs.add(a.v1);
        }
        var u=merge(us);var v=merge(vs);
        for(int i=0;i+1<u.size();i++){
            double cu=(u.get(i)+u.get(i+1))/2.0;
            for(int j=0;j+1<v.size();j++){
                double cv=(v.get(j)+v.get(j+1))/2.0;
                boolean covered=false;
                for(var a:r){
                    if(a.u0<cu&&cu<a.u1&&a.v0<cv&&cv<a.v1){covered=true;break;}
                }
                if(!covered)return false;
            }
        }
        return true;
    }

    private static List<Double> merge(List<Double> xs){
        // Native insertion sort keeps the first value within the epsilon.
        for(int i=1;i<xs.size();i++){
            int j=i;
            while(j>0&&xs.get(j-1)>xs.get(j)){
                double x=xs.get(j-1);xs.set(j-1,xs.get(j));xs.set(j,x);j--;
            }
        }
        var out=new ArrayList<Double>();
        for(double x:xs)if(out.isEmpty()||!(out.getLast()>=x-EPS))out.add(x);
        return out;
    }
}
