package calcite.world;

// Port of Calcite render/camera.calx, CAL-2498 (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

/** Minecraft camera angles and orthographic/perspective rays. */
public final class SceneCamera {
    private static final double FILLED=.96,APART=.1,NEAR=.05;
    private SceneCamera(){}
    public record Point(double x,double y,double z) {
        public Point plus(Point o){return new Point(x+o.x,y+o.y,z+o.z);}
        public Point minus(Point o){return new Point(x-o.x,y-o.y,z-o.z);}
        public Point times(double n){return new Point(x*n,y*n,z*n);}
        double along(Point o){return x*o.x+y*o.y+z*o.z;}
    }
    public record Camera(double yaw,double pitch,Double fov,Point from) {
        public Camera {
            if(!Double.isFinite(yaw)||!Double.isFinite(pitch)||Math.abs(yaw)>360||Math.abs(pitch)>90)
                throw new IllegalArgumentException("look expects yaw -360..360, pitch -90..90");
            if(fov!=null&&(!Double.isFinite(fov)||fov<1||fov>170))throw new IllegalArgumentException("fov must be 1..170");
            if(from!=null){
                for(double n:new double[]{from.x,from.y,from.z})if(!Double.isFinite(n)||Math.abs(n)>100000000)
                    throw new IllegalArgumentException("camera position outside permitted coordinates");
                if(fov==null)fov=70.0;
            }
        }
    }
    public record Ray(Point from,Point way){}
    public record Seen(double right,double up,double away){}
    public record SeenLine(Seen from,Seen to){}
    public record Lens(Point from,Point ahead,Point right,Point up,double across,double high,boolean spreads){
        public static Lens of(Camera camera,double shape,Point low,Point high){
            if(!Double.isFinite(shape)||shape<=0)throw new IllegalArgumentException("invalid picture aspect");
            double[] yaw=turned(camera.yaw),pitch=turned(camera.pitch);
            double sy=yaw[0],cy=yaw[1],sp=pitch[0],cp=pitch[1];
            var ahead=new Point(-sy*cp,-sp,cy*cp);
            var right=new Point(-cy,0,-sy);var up=new Point(-sy*sp,cp,cy*sp);
            var center=low.plus(high).times(.5);var half=high.minus(low).times(.5);
            Point[] corners=new Point[8];int i=0;
            for(double x:new double[]{-1,1})for(double y:new double[]{-1,1})for(double z:new double[]{-1,1})
                corners[i++]=new Point(half.x*x,half.y*y,half.z*z);
            if(camera.fov!=null){
                double tall=Math.tan(camera.fov*Math.PI/360),wide=tall*shape;
                if(camera.from!=null)return new Lens(camera.from,ahead,right,up,wide,tall,true);
                double[] aside=fitted(corners,right,ahead,wide*FILLED),above=fitted(corners,up,ahead,tall*FILLED);
                double deep=0;
                for(Point corner:corners)deep=Math.max(deep,corner.along(ahead));
                double least=deep+deep*2*APART;
                var from=center.plus(right.times(aside[0])).plus(up.times(above[0]))
                        .minus(ahead.times(Math.max(Math.max(aside[1],above[1]),least)));
                return new Lens(from,ahead,right,up,wide,tall,true);
            }
            double wide=0,tall=0,deep=0;
            for(Point corner:corners){wide=Math.max(wide,corner.along(right));tall=Math.max(tall,corner.along(up));deep=Math.max(deep,corner.along(ahead));}
            tall=Math.max(tall,wide/shape)/FILLED;wide=tall*shape;
            return new Lens(center.minus(ahead.times(deep+1)),ahead,right,up,wide,tall,false);
        }
        public Ray ray(double right,double up){
            Point aside=this.right.times(right*across).plus(this.up.times(up*high));
            return spreads?new Ray(from,ahead.plus(aside)):new Ray(from.plus(aside),ahead);
        }
        /** Visible ends of a line, clipped in perspective to the same near plane. */
        public SeenLine line(Point a,Point b){
            Point start=a.minus(from),end=b.minus(from);
            if(spreads){
                double near=start.along(ahead),far=end.along(ahead);
                if(near<NEAR&&far<NEAR)return null;
                var way=end.minus(start);
                if(near<NEAR)start=start.plus(way.times((NEAR-near)/(far-near)));
                else if(far<NEAR)end=start.plus(way.times((NEAR-near)/(far-near)));
            }
            return new SeenLine(seen(start),seen(end));
        }
        public double between(double a,double b,double part){return spreads?1/(1/a+(1/b-1/a)*part):a+(b-a)*part;}
        public double reach(double away){return spreads?high*away:high;}
        private Seen seen(Point p){
            double away=p.along(ahead),part=spreads?away:1;
            return new Seen(p.along(right)/(across*part),p.along(up)/(high*part),away);
        }
    }
    private static double[] turned(double degrees){
        double quarter=Math.rint(degrees/90);
        if(quarter*90==degrees)return switch(((int)quarter)&3){
            case 0->new double[]{0,1};case 1->new double[]{1,0};case 2->new double[]{0,-1};default->new double[]{-1,0};};
        double a=degrees*Math.PI/180;return new double[]{Math.sin(a),Math.cos(a)};
    }
    private static double[] fitted(Point[] corners,Point side,Point ahead,double reach){
        double one=Double.NEGATIVE_INFINITY,other=Double.NEGATIVE_INFINITY;
        for(Point c:corners){one=Math.max(one,c.along(side)/reach-c.along(ahead));other=Math.max(other,-c.along(side)/reach-c.along(ahead));}
        return new double[]{reach*(one-other)/2,(one+other)/2};
    }
}
