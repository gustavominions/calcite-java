package calcite.world;

// Port of Calcite render/shapes.calx and pinned world/outline_shapes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SceneCamera.Point;
import calcite.world.SceneCamera.Ray;
import java.util.*;

/** Exact pinned outline shapes, clamped to their block as the native picture does. */
final class SceneOutline {
    static final int NONE=0,WHOLE=1,THIN=65536,SHAPES=StockSelectionGeometry.SHAPES,STATES=StockSelectionGeometry.STATES;
    private static final String[] PLANTS={"short_grass","tall_grass","fern","large_fern","dead_bush","bush","firefly_bush",
            "short_dry_grass","tall_dry_grass","sunflower","lilac","rose_bush","peony","pitcher_plant","sapling",
            "mangrove_propagule","sugar_cane","crimson_roots","warped_roots","nether_sprouts","hanging_roots","pale_hanging_moss",
            "cobweb","cave_vines","cave_vines_plant","twisting_vines","twisting_vines_plant","weeping_vines","weeping_vines_plant","spore_blossom","coral"};
    record Box(Point low,Point high){}
    record Hit(double at,int side,double until){}
    private final StockSelectionGeometry source;
    private final int[] starts;
    private final Box[] boxes;
    private SceneOutline(StockSelectionGeometry source,int[] starts,Box[] boxes){this.source=source;this.starts=starts;this.boxes=boxes;}
    private static final class Data {static final SceneOutline STOCK=load();}
    static SceneOutline stock(){return Data.STOCK;}
    int ofState(int state){return source.shapeId(state);}
    int fluid(int state){return source.fluid(state);}
    int boxCount(){return boxes.length;}
    static boolean thin(String name){for(String plant:PLANTS)if(name.equals(plant)||name.endsWith("_"+plant))return true;return false;}
    private static SceneOutline load(){
        var source=StockSelectionGeometry.stock();var starts=new int[SHAPES+1];
        var boxes=new ArrayList<Box>(StockSelectionGeometry.BOXES);
        // Native render.Shapes.part_of deliberately clamps the raw outline;
        // do not apply the selection geometry's world-position offsets here.
        for(int shape=0;shape<SHAPES;shape++){
            starts[shape]=boxes.size();
            for(var b:source.rawShape(shape))boxes.add(new Box(
                    new Point(Math.max(0,b.minX()),Math.max(0,b.minY()),Math.max(0,b.minZ())),
                    new Point(Math.min(1,b.maxX()),Math.min(1,b.maxY()),Math.min(1,b.maxZ()))));
        }
        starts[SHAPES]=boxes.size();return new SceneOutline(source,starts,boxes.toArray(Box[]::new));
    }
    Hit hit(int shape,int x,int y,int z,Ray ray){
        boolean thin=shape>=THIN;int number=thin?shape-THIN:shape;
        var corner=new Point(x,y,z);Hit first=null;
        for(int i=starts[number];i<starts[number+1];i++){
            var part=boxes[i];Point low=part.low,high=part.high;
            if(thin){
                low=new Point(Math.max(low.x(),.3125),low.y(),Math.max(low.z(),.3125));
                high=new Point(Math.min(high.x(),.6875),high.y(),Math.min(high.z(),.6875));
            }
            var h=enters(ray,corner.plus(low),corner.plus(high));
            if(h!=null&&h.at>0&&(first==null||h.at<first.at))first=h;
        }
        return first;
    }
    static Hit enters(Ray ray,Point low,Point high){
        double[] x=between(ray.from().x(),ray.way().x(),low.x(),high.x()),
                y=between(ray.from().y(),ray.way().y(),low.y(),high.y()),
                z=between(ray.from().z(),ray.way().z(),low.z(),high.z());
        double at=x[0],last=Math.min(Math.min(x[1],y[1]),z[1]);int side=0;
        if(y[0]>at){at=y[0];side=1;}if(z[0]>at){at=z[0];side=2;}
        return at<last?new Hit(at,side,last):null;
    }
    private static double[] between(double from,double way,double lo,double hi){
        if(way==0)return from>=lo&&from<hi?new double[]{Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY}:
                new double[]{Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
        double a=(lo-from)/way,b=(hi-from)/way;
        return a<b?new double[]{a,b}:new double[]{b,a};
    }
}
