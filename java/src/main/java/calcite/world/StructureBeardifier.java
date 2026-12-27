package calcite.world;

import java.util.List;

/** The scalar terrain adjustment for rigid structure boxes and jigsaw junctions. */
final class StructureBeardifier {
    static final int BURY=1,THIN=2,BEARD_BOX=3,ENCAPSULATE=4;
    private static final int RADIUS=12,SIDE=RADIUS*2;
    private static final float[] KERNEL=kernel();
    record Rigid(StructureStarts.Box box,int adjustment,int groundDelta) {}
    record Point(int x,int groundY,int z) {}
    /** Exact ordered density inputs, not a spatial approximation or a hash. */
    record Input(List<Rigid> rigids,List<Point> junctions){
        Input{rigids=List.copyOf(rigids);junctions=List.copyOf(junctions);}
        boolean adapted(){return !rigids.isEmpty()||!junctions.isEmpty();}
    }
    Input input(){return new Input(rigids,junctions);}
    private final List<Rigid> rigids;
    private final List<Point> junctions;
    private final StructureStarts.Box affected;

    StructureBeardifier(List<Rigid> pieces,List<Point> junctions) {
        rigids=List.copyOf(pieces); this.junctions=List.copyOf(junctions);
        StructureStarts.Box box=null;
        for(var piece:pieces) box=enclose(box,piece.box);
        for(var j:junctions) box=enclose(box,new StructureStarts.Box(j.x,j.groundY,j.z,j.x,j.groundY,j.z));
        affected=box==null?null:new StructureStarts.Box(box.minX()-24,box.minY()-24,box.minZ()-24,
                box.maxX()+24,box.maxY()+24,box.maxZ()+24);
    }

    StructureStarts.Box affected() { return affected; }

    static StructureStarts.Box enclose(StructureStarts.Box a,StructureStarts.Box b) {
        return a==null?b:new StructureStarts.Box(Math.min(a.minX(),b.minX()),Math.min(a.minY(),b.minY()),Math.min(a.minZ(),b.minZ()),
                Math.max(a.maxX(),b.maxX()),Math.max(a.maxY(),b.maxY()),Math.max(a.maxZ(),b.maxZ()));
    }

    float value(int x,int y,int z) {
        var a=affected;
        if(a==null||x<a.minX()||x>a.maxX()||y<a.minY()||y>a.maxY()||z<a.minZ()||z>a.maxZ()) return 0f;
        float output=0f;
        for(var rigid:rigids) {
            var b=rigid.box;
            int dx=gap(x,b.minX(),b.maxX()),dz=gap(z,b.minZ(),b.maxZ());
            int ground=b.minY()+rigid.groundDelta,rel=y-ground;
            int dy=switch(rigid.adjustment) {
                case BURY,THIN -> rel;
                case BEARD_BOX -> gap(y,ground,b.maxY());
                case ENCAPSULATE -> gap(y,b.minY(),b.maxY());
                default -> 0;
            };
            output+=switch(rigid.adjustment) {
                case BURY -> bury(dx,dy/2f,dz);
                case THIN,BEARD_BOX -> beard(dx,dy,dz,rel)*.8f;
                case ENCAPSULATE -> bury(dx/2f,dy/2f,dz/2f)*.8f;
                default -> 0f;
            };
        }
        for(var point:junctions) {
            int dy=y-point.groundY;
            output+=beard(x-point.x,dy,z-point.z,dy)*.4f;
        }
        return output;
    }

    private static int gap(int value,int low,int high) { return Math.max(0,Math.max(low-value,value-high)); }

    private static float bury(float x,float y,float z) {
        float d=x*x+y*y+z*z;
        return d>=36f?0f:1f-(float)Math.sqrt(d)/6f;
    }

    private static float beard(int dx,int dy,int dz,int relativeY) {
        int a=dx+RADIUS,b=dy+RADIUS,c=dz+RADIUS;
        if(a<0||a>=SIDE||b<0||b>=SIDE||c<0||c>=SIDE) return 0f;
        float y=relativeY+.5f,x=dx,z=dz,d=x*x+y*y+z*z;
        return (-y*(float)inverseSqrt(d/2f)/2f)*KERNEL[(c*SIDE+a)*SIDE+b];
    }

    private static double inverseSqrt(double n) {
        double x=Double.longBitsToDouble(6910469410427058090L-(Double.doubleToRawLongBits(n)>>1));
        return x*(1.5-.5*n*x*x);
    }

    private static float[] kernel() {
        float[] a=new float[SIDE*SIDE*SIDE];
        for(int z=0;z<SIDE;z++) for(int x=0;x<SIDE;x++) for(int y=0;y<SIDE;y++) {
            double dx=x-RADIUS,dy=y-RADIUS+.5,dz=z-RADIUS;
            a[(z*SIDE+x)*SIDE+y]=(float)StrictMath.pow(Math.E,-(dx*dx+dy*dy+dz*dz)/16.0);
        }
        return a;
    }
}
