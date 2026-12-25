package calcite.world;

// Port of Calcite render/shapes.calx and pinned world/outline_shapes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SceneCamera.Point;
import calcite.world.SceneCamera.Ray;
import java.io.*;
import java.util.*;
import java.security.*;
import java.util.zip.InflaterInputStream;

/** Exact pinned outline shapes, clamped to their block as the native picture does. */
final class SceneOutline {
    static final int NONE=0,WHOLE=1,THIN=65536,SHAPES=866,STATES=37840;
    static final String SHA256="f54315c8a5d0a26cbfad087f0a7784e0b2951c9e64d97b921a5adb20e6eadaed";
    private static final String[] PLANTS={"short_grass","tall_grass","fern","large_fern","dead_bush","bush","firefly_bush",
            "short_dry_grass","tall_dry_grass","sunflower","lilac","rose_bush","peony","pitcher_plant","sapling",
            "mangrove_propagule","sugar_cane","crimson_roots","warped_roots","nether_sprouts","hanging_roots","pale_hanging_moss",
            "cobweb","cave_vines","cave_vines_plant","twisting_vines","twisting_vines_plant","weeping_vines","weeping_vines_plant","spore_blossom","coral"};
    record Box(Point low,Point high){}
    record Hit(double at,int side,double until){}
    private final int[] shapes,starts;
    private final byte[] fluids;
    private final Box[] boxes;
    private SceneOutline(int[] shapes,int[] starts,byte[] fluids,Box[] boxes){this.shapes=shapes;this.starts=starts;this.fluids=fluids;this.boxes=boxes;}
    private static final class Data {static final SceneOutline STOCK=load();}
    static SceneOutline stock(){return Data.STOCK;}
    int ofState(int state){return shapes[state];}
    int fluid(int state){return fluids[state]&255;}
    int boxCount(){return boxes.length;}
    static boolean thin(String name){for(String plant:PLANTS)if(name.equals(plant)||name.endsWith("_"+plant))return true;return false;}
    private static SceneOutline load(){
        try(var file=Objects.requireNonNull(SceneOutline.class.getResourceAsStream("outline-scene-26.4.1.b64"))){
            byte[] packed=Base64.getMimeDecoder().decode(file.readAllBytes());
            byte[] raw;
            try(var in=new InflaterInputStream(new ByteArrayInputStream(packed))){raw=in.readNBytes(256*1024);}
            if(!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(SHA256))throw new IOException("scene outline digest differs");
            var in=new DataInputStream(new ByteArrayInputStream(raw));
            if(in.readInt()!=0x53434e31||in.readInt()!=STATES||in.readInt()!=SHAPES)throw new IOException("outline table schema");
            int[] shapes=new int[STATES],starts=new int[SHAPES+1];
            for(int i=0;i<shapes.length;i++){shapes[i]=in.readUnsignedShort();if(shapes[i]>=SHAPES)throw new IOException("shape index");}
            byte[] fluids=in.readNBytes(STATES);
            for(int i=0;i<starts.length;i++){starts[i]=in.readUnsignedShort();if(i>0&&starts[i]<starts[i-1])throw new IOException("shape starts");}
            var boxes=new Box[starts[SHAPES]];
            for(int i=0;i<boxes.length;i++)boxes[i]=new Box(new Point(in.readDouble(),in.readDouble(),in.readDouble()),
                    new Point(in.readDouble(),in.readDouble(),in.readDouble()));
            if(boxes.length!=2434||in.read()!=-1)throw new IOException("outline box count");
            return new SceneOutline(shapes,starts,fluids,boxes);
        }catch(IOException|NoSuchAlgorithmException invalid){throw new ExceptionInInitializerError(invalid);}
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
