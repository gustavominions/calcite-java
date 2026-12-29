package calcite.world;

import calcite.game.MovementShapeCatalog;
import calcite.world.FeatureRegion.Pos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Stock Facts.pieces_face_* and pieces_wall_cover, with the native
 * two-dimensional rectangle union and exact positional offset.
 * Pure detached geometry; no dynamic block entities or custom shapes.
 */
final class StockCollisionFaces {
    static final int FULL=0,CENTER=1,RIGID=2;
    private static final double EPS=1.0e-7;
    private static final int[][] WALL={{7,7,9,9},{7,0,9,9},{7,7,16,9},{7,7,9,16},{0,7,9,9}};
    private StockCollisionFaces(){}

    record Piece(int state,double dx,double dy,double dz){
        Piece{
            if(!Double.isFinite(dx)||!Double.isFinite(dy)||!Double.isFinite(dz))
                throw new IllegalArgumentException("nonfinite stock shift");
        }
    }
    private record Rect(double u0,double v0,double u1,double v1){}
    private static void direction(int d){if(d<0||d>=6)throw new IllegalArgumentException("not a stock face");}
    private static final class Geometry{
        static final MovementShapeCatalog DATA=load();
        private static MovementShapeCatalog load(){
            try{return MovementShapeCatalog.builtin();}
            catch(IOException error){throw new ExceptionInInitializerError(error);}
        }
    }
    private static double offsetLimit(int state){
        return switch(FeatureFacts.block(state)){
            case "minecraft:bamboo" -> .25;
            case "minecraft:pointed_dripstone","minecraft:sulfur_spike" -> .125;
            default -> 0;
        };
    }
    static boolean hasOffsetCollision(int state){
        return offsetLimit(state)!=0&&!Geometry.DATA.byState(state).boxes().isEmpty();
    }
    static Piece offsetState(int state,int x,int z){
        double most=offsetLimit(state);
        if(most==0)return new Piece(state,0,0,0);
        long seed=WorldgenRandom.positionSeed(x,0,z);
        double dx=Math.clamp(((double)((seed&15)/15f)-.5)*.5,-most,most);
        double dz=Math.clamp(((double)(((seed>>8)&15)/15f)-.5)*.5,-most,most);
        return new Piece(state,dx,0,dz);
    }

    static boolean full(List<Piece> pieces,int face){
        var rects=rectangles(pieces,face);
        return !rects.isEmpty()&&covers(rects,0,0,1,1);
    }
    static boolean nonEmpty(List<Piece> pieces,int face){return !rectangles(pieces,face).isEmpty();}
    static boolean sturdy(List<Piece> pieces,int face,int support){
        var rects=rectangles(pieces,face);
        if(support!=FULL&&support!=CENTER&&support!=RIGID)throw new IllegalArgumentException("not a stock support type");
        if(rects.isEmpty())return false;
        if(support==CENTER){
            if(face<=1)return covers(rects,.4375,.4375,.5625,.5625);
            return face<=3?covers(rects,.4375,0,.5625,.625):covers(rects,0,.4375,.625,.5625);
        }
        if(support==RIGID&&face<=1)
            return covers(rects,0,0,.125,1)&&covers(rects,.875,0,1,1)
                    &&covers(rects,.125,0,.875,.125)&&covers(rects,.125,.875,.875,1);
        return covers(rects,0,0,1,1);
    }
    static int wallCover(List<Piece> pieces){
        var rects=rectangles(pieces,0);int mask=0;
        if(!rects.isEmpty())for(int i=0;i<WALL.length;i++){
            var a=WALL[i];
            if(covers(rects,a[0]/16d,a[1]/16d,a[2]/16d,a[3]/16d))mask|=1<<i;
        }
        return mask;
    }

    /** The existing detached predicate's native sturdy_at branch:
     * offset collision geometry only, pinned static flags otherwise. */
    static boolean sturdyAt(FeatureFacts facts,int state,Pos pos,int face,int support){
        direction(face);
        if(hasOffsetCollision(state))
            return sturdy(List.of(offsetState(state,pos.x(),pos.z())),face,support);
        return switch(support){
            case FULL -> facts.sturdy(state,face);
            case CENTER -> facts.sturdyCenter(state,face);
            case RIGID -> facts.sturdyRigid(state,face);
            default -> throw new IllegalArgumentException("not a stock support type");
        };
    }
    private static List<Rect> rectangles(List<Piece> pieces,int d){
        direction(d);
        var out=new ArrayList<Rect>();
        double c=(d&1)==0?EPS:.9999999;
        for(var p:pieces)for(var b:Geometry.DATA.byState(p.state).boxes()){
            double x0=b.minX()+p.dx,y0=b.minY()+p.dy,z0=b.minZ()+p.dz,
                    x1=b.maxX()+p.dx,y1=b.maxY()+p.dy,z1=b.maxZ()+p.dz;
            if(d<=1){if(y0<=c&&y1>c)out.add(new Rect(x0,z0,x1,z1));}
            else if(d<=3){if(z0<=c&&z1>c)out.add(new Rect(x0,y0,x1,y1));}
            else if(x0<=c&&x1>c)out.add(new Rect(y0,z0,y1,z1));
        }
        return out;
    }
    private static boolean covers(List<Rect> r,double u0,double v0,double u1,double v1){
        var us=new ArrayList<>(List.of(u0,u1));var vs=new ArrayList<>(List.of(v0,v1));
        for(var q:r){
            inside(us,q.u0,u0,u1);inside(us,q.u1,u0,u1);
            inside(vs,q.v0,v0,v1);inside(vs,q.v1,v0,v1);
        }
        var u=merged(us);var v=merged(vs);
        for(int i=1;i<u.size();i++)for(int j=1;j<v.size();j++){
            double cu=(u.get(i-1)+u.get(i))/2.0,cv=(v.get(j-1)+v.get(j))/2.0;
            boolean found=false;
            for(var q:r)if(q.u0<cu&&cu<q.u1&&q.v0<cv&&cv<q.v1){found=true;break;}
            if(!found)return false;
        }
        return true;
    }
    private static void inside(List<Double> list,double v,double lo,double hi){if(v>lo&&v<hi)list.add(v);}
    private static List<Double> merged(List<Double> xs){
        // Native stable insertion order at equal/epsilon-close faces.
        for(int i=1;i<xs.size();i++){
            int j=i;double v=xs.get(j);
            while(j>0&&xs.get(j-1)>v){xs.set(j,xs.get(j-1));j--;}
            xs.set(j,v);
        }
        var out=new ArrayList<Double>();
        for(double x:xs)if(out.isEmpty()||!(out.getLast()>=x-EPS))out.add(x);
        return out;
    }
}
