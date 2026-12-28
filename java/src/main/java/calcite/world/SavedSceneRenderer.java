package calcite.world;

// Port of Calcite render/scene.calx, its unfiltered block/biome/height rays (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.*;
import calcite.world.SceneOutline.Hit;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Read-only 3D terrain pictures: native outline boxes, ray stepping, shading and alpha. */
public final class SavedSceneRenderer {
    private static final int INSIDE=3,NOTHING=-1,MOST_PIXELS=67108864,LONGEST=16384;
    private static final double SAME=.000001,HIDES=.6;
    private SavedSceneRenderer(){}
    public record Cuboid(int x1,int y1,int z1,int x2,int y2,int z2) {
        boolean has(int x,int y,int z){return x>=x1&&x<=x2&&y>=y1&&y<=y2&&z>=z1&&z<=z2;}
        boolean meets(Cuboid o){return x1<=o.x2&&x2>=o.x1&&y1<=o.y2&&y2>=o.y1&&z1<=o.z2&&z2>=o.z1;}
        Cuboid with(Cuboid o){return new Cuboid(Math.min(x1,o.x1),Math.min(y1,o.y1),Math.min(z1,o.z1),Math.max(x2,o.x2),Math.max(y2,o.y2),Math.max(z2,o.z2));}
        Point low(){return new Point(x1,y1,z1);}
        Point high(){return new Point((double)x2+1,(double)y2+1,(double)z2+1);}
    }
    public record Selection(String id,Cuboid box,List<String> available) {
        public Selection {available=List.copyOf(available);}
        public Area area(){if(box==null)throw new IllegalStateException("no selected structure");return new Area(box.x1,box.z1,box.x2,box.z2);}
        public HeightRange heights(){if(box==null)throw new IllegalStateException("no selected structure");return new HeightRange(box.y1,box.y2);}
    }
    public static Selection select(Path folder,String dimension,Area area,String structure)throws IOException{
        return SavedMapRenderer.selectSceneStructure(folder,dimension,area,structureId(structure));
    }
    public static String structureId(String value){
        if(value.isEmpty())throw new IllegalArgumentException("empty structure identifier");
        return ClimateRouter.qualified(value);
    }
    public record Sample(int color,float away){}
    public record Drawn(BufferedImage image,Area area,Cuboid visible,Lens lens,int chunks,int unreadable,int newer){}
    public static void size(int width,int height){
        if(width<1||height<1||width>LONGEST||height>LONGEST||(long)width*height>MOST_PIXELS)
            throw new IllegalArgumentException("3D picture exceeds 16384 each way or 67108864 pixels");
    }
    public static Scene read(Path folder,String dimension,View view,Area area,HeightRange range)throws IOException{
        return read(folder,dimension,view,area,range,null);
    }
    public static Scene read(Path folder,String dimension,View view,Area area,HeightRange range,RenderBlockFilter filter)throws IOException{
        return read(folder,dimension,view,area,range,filter,false);
    }
    public static Scene read(Path folder,String dimension,View view,Area area,HeightRange range,RenderBlockFilter filter,boolean structures)throws IOException{
        return read(folder,dimension,view,area,range,filter,structures,SavedMapRenderer.sceneLoadWorkers());
    }
    static Scene read(Path folder,String dimension,View view,Area area,HeightRange range,RenderBlockFilter filter,
                      boolean structures,int workers)throws IOException{
        Objects.requireNonNull(view);
        return new Scene(SavedMapRenderer.sceneInput(folder,dimension,area,filter,structures,view,range,workers),view,range,workers);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area area,HeightRange range,Camera camera,int width,int height)throws IOException{
        return draw(folder,dimension,view,area,range,camera,width,height,null);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area area,HeightRange range,Camera camera,int width,int height,RenderBlockFilter filter)throws IOException{
        return draw(folder,dimension,view,area,range,camera,width,height,filter,false);
    }
    public static Drawn draw(Path folder,String dimension,View view,Area area,HeightRange range,Camera camera,int width,int height,RenderBlockFilter filter,boolean structures)throws IOException{
        size(width,height);
        var scene=read(folder,dimension,view,area,range,filter,structures);
        if(scene.filled==null)throw new IOException("no blocks to draw");
        var lens=scene.lens(camera,width,height);
        return new Drawn(scene.draw(lens,width,height),scene.area,scene.filled,lens,scene.chunks,scene.unreadable,scene.newer);
    }
    public static final class Scene {
        private final View view;private final Area area;
        private final int x,y,z,wide,tall,deep;
        private final Layer[] layers;
        private final Cuboid filled;
        private final List<SceneStructureIndex.Start> structures;
        private final int chunks,unreadable,newer;
        private Scene(SceneInput input,View view,HeightRange range,int workers){
            this.view=view;area=input.area();chunks=input.chunks().size();unreadable=input.unreadable();newer=input.newer();
            x=area.x1()>>4;z=area.z1()>>4;wide=(area.x2()>>4)-x+1;deep=(area.z2()>>4)-z+1;
            if(chunks==0){y=tall=0;layers=new Layer[0];filled=null;structures=List.of();return;}
            int bottom=Integer.MAX_VALUE,top=Integer.MIN_VALUE;
            for(var c:input.chunks().values()){bottom=Math.min(bottom,c.bottom());top=Math.max(top,c.bottom()+c.layers().length);}
            y=bottom;tall=top-bottom;layers=new Layer[Math.multiplyExact(Math.multiplyExact(wide,deep),tall)];
            int low=range==null?bottom*16:range.low(),high=range==null?top*16-1:range.high();
            var all=new Cuboid(area.x1(),low,area.z1(),area.x2(),high,area.z2());
            structures=input.starts().stream().filter(s->s.whole().meets(all)).toList();
            for(var e:input.chunks().entrySet()){
                var c=e.getValue();var pos=e.getKey();
                for(int i=0;i<c.layers().length;i++){
                    int sy=c.bottom()+i;var layer=c.layers()[i];
                    if(layer!=null&&!layer.clear()&&sy*16<=high&&sy*16+15>=low)layers[index(pos.x(),sy,pos.z())]=layer;
                }
            }
            // Native fill / filled_in: independent layers. Summaries retain
            // at most one union per 64 layer slots, not a Cuboid per block.
            int count=(layers.length+63)/64;
            var bounds=new Cuboid[count];
            if(count>0)SceneBands.run(count,workers,(first,rows)->{
                for(int group=first;group<first+rows;group++){
                    Cuboid found=null;
                    for(int i=group*64;i<Math.min(layers.length,(group+1)*64);i++){
                        SceneBands.check();var part=filledIn(i,all);
                        if(part!=null)found=found==null?part:found.with(part);
                    }
                    bounds[group]=found;
                }
            });
            Cuboid seen=null;
            for(var part:bounds)if(part!=null)seen=seen==null?part:seen.with(part);
            filled=seen;
        }
        private Cuboid filledIn(int i,Cuboid all){
            var layer=layers[i];if(layer==null)return null;
            int bx=(x+i%wide)*16,bz=(z+i/wide%deep)*16,by=(y+i/wide/deep)*16;
            var part=new Cuboid(Math.max(bx,all.x1),Math.max(by,all.y1),Math.max(bz,all.z1),
                    Math.min(bx+15,all.x2),Math.min(by+15,all.y2),Math.min(bz+15,all.z2));
            if(part.x1>part.x2||part.y1>part.y2||part.z1>part.z2)return null;
            boolean complete=true;
            for(var look:layer.blocks().values())if(look.nothing()){complete=false;break;}
            if(complete)return part;
            int x1=Integer.MAX_VALUE,y1=Integer.MAX_VALUE,z1=Integer.MAX_VALUE;
            int x2=Integer.MIN_VALUE,y2=Integer.MIN_VALUE,z2=Integer.MIN_VALUE;
            for(int cy=part.y1;cy<=part.y2;cy++)for(int cz=part.z1;cz<=part.z2;cz++)for(int cx=part.x1;cx<=part.x2;cx++){
                if(!layer.blocks().at(cx&15,cy&15,cz&15,Look.CLEAR).nothing()){
                    x1=Math.min(x1,cx);y1=Math.min(y1,cy);z1=Math.min(z1,cz);
                    x2=Math.max(x2,cx);y2=Math.max(y2,cy);z2=Math.max(z2,cz);
                }
            }
            return x1>x2?null:new Cuboid(x1,y1,z1,x2,y2,z2);
        }
        private int index(int x,int y,int z){return ((y-this.y)*deep+z-this.z)*wide+x-this.x;}
        public Optional<Cuboid> visible(){return Optional.ofNullable(filled);}
        List<SceneStructureIndex.Start> structureBoxes(){return structures;}
        public int chunks(){return chunks;}public int unreadable(){return unreadable;}public int newer(){return newer;}
        public Lens lens(Camera camera,int width,int height){
            size(width,height);
            var b=filled==null?new Cuboid(0,0,0,0,0,0):filled;
            return Lens.of(camera,(double)width/height,b.low(),b.high());
        }
        public BufferedImage draw(Lens lens,int width,int height){
            size(width,height);
            return draw(lens,width,height,SceneBands.workers(width,height,!structures.isEmpty()));
        }
        BufferedImage draw(Lens lens,int width,int height,int workers){
            size(width,height);
            if(!structures.isEmpty())return SceneStrokes.draw(this,lens,width,height,structures,workers);
            var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
            int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
            int across=width*2,down=height*2;
            SceneBands.run(height,workers,(first,rows)->{
                for(int y=first;y<first+rows;y++){
                    SceneBands.check();
                    for(int x=0;x<width;x++){
                        int r=0,g=0,b=0,a=0;
                        for(int dy=0;dy<2;dy++)for(int dx=0;dx<2;dx++){
                            double up=1-((double)(2*y+dy)+.5)/down*2;
                            double right=((double)(2*x+dx)+.5)/across*2-1;
                            int color=look(lens.ray(right,up)).color;
                            r+=(color>>16)&255;g+=(color>>8)&255;b+=color&255;a+=color>>>24;
                        }
                        if(a!=0)pixels[y*width+x]=((a+2)/4<<24)|(Math.min(255,(r*255+a/2)/a)<<16)
                                |(Math.min(255,(g*255+a/2)/a)<<8)|Math.min(255,(b*255+a/2)/a);
                    }
                }
            });
            return image;
        }
        /** Same half-open scene box and layer/block stepping order as native render.scene.look. */
        public Sample look(Ray ray){
            var mix=new Mix();var box=filled;
            if(box==null)return mix.done();
            var start=SceneOutline.enters(ray,box.low(),box.high());
            if(start==null||start.until()<=0)return mix.done();
            double at=start.at();int side=start.side();
            if(at<0){at=0;side=INSIDE;}
            Point from=ray.from(),way=ray.way();
            int x=clampBlock(from.x()+way.x()*at,box.x1,box.x2),y=clampBlock(from.y()+way.y()*at,box.y1,box.y2),z=clampBlock(from.z()+way.z()*at,box.z1,box.z2);
            var ox=Way.of(from.x(),way.x());var oy=Way.of(from.y(),way.y());var oz=Way.of(from.z(),way.z());
            // A zero direction is not a camera ray. Native callers never produce it.
            if(way.x()==0&&way.y()==0&&way.z()==0)return mix.done();
            while(box.has(x,y,z)){
                var layer=layers[index(x>>4,y>>4,z>>4)];
                if(layer==null){
                    mix.last=NOTHING;
                    double tx=ox.leaves(x,16),ty=oy.leaves(y,16),tz=oz.leaves(z,16),next=Math.min(Math.min(tx,ty),tz);
                    int nx=Math.clamp(clampBlock(from.x()+way.x()*next,x&-16,x|15),box.x1,box.x2),
                        ny=Math.clamp(clampBlock(from.y()+way.y()*next,y&-16,y|15),box.y1,box.y2),
                        nz=Math.clamp(clampBlock(from.z()+way.z()*next,z&-16,z|15),box.z1,box.z2);
                    if(tx==next){side=0;x=ox.past(x,16);y=ny;z=nz;}
                    else if(ty==next){side=1;y=oy.past(y,16);x=nx;z=nz;}
                    else {side=2;z=oz.past(z,16);x=nx;y=ny;}
                    at=next;continue;
                }
                double tx=ox.leaves(x,1),ty=oy.leaves(y,1),tz=oz.leaves(z,1);
                int lx=x>>4,ly=y>>4,lz=z>>4;
                while((x>>4)==lx&&(y>>4)==ly&&(z>>4)==lz&&box.has(x,y,z)){
                    var look=layer.blocks().at(x&15,y&15,z&15,Look.CLEAR);
                    if(look.nothing())mix.last=NOTHING;
                    else if(meet(layer,look,x,y,z,ray,new Hit(at,side,at),mix))return mix.done();
                    if(tx<=ty&&tx<=tz){at=tx;side=0;x+=ox.step;tx=ox.leaves(x,1);}
                    else if(ty<=tz){at=ty;side=1;y+=oy.step;ty=oy.leaves(y,1);}
                    else {at=tz;side=2;z+=oz.step;tz=oz.leaves(z,1);}
                }
            }
            return mix.done();
        }
        private boolean meet(Layer layer,Look look,int x,int y,int z,Ray ray,Hit here,Mix mix){
            boolean blocks=view==View.BLOCKS;
            Hit hit=null;
            if(look.shape()==SceneOutline.WHOLE||(look.wet()&&!blocks))hit=here;
            else if(look.shape()!=SceneOutline.NONE)hit=SceneOutline.stock().hit(look.shape(),x,y,z,ray);
            boolean level=hit!=null&&here.side()!=INSIDE&&hit.at()<here.at()+SAME;
            if(look.wet()&&blocks&&!level)mix.through(SavedMapColors.BLOCKS[12],shade(here.side(),ray));
            if(hit==null){if(!look.wet())mix.last=NOTHING;return false;}
            if(look.through()&&blocks){mix.through(look.rgb(),shade(hit.side(),ray));return false;}
            if(hit.side()==INSIDE)return false;
            int color=switch(view){
                case BLOCKS->look.rgb();
                case HEIGHTS->SavedMapColors.height(y);
                case BIOMES->layer.biomes()==null?look.rgb():layer.biomes().at(x&15,y&15,z&15,layer.biomes().values().getFirst());
            };
            mix.add(color,shade(hit.side(),ray),1);mix.away=hit.at();return true;
        }
    }
    private static int clampBlock(double n,int low,int high){return Math.clamp((int)Math.floor(n),low,high);}
    private static double shade(int side,Ray ray){return switch(side){case 0->.6;case 1->ray.way().y()<0?1:.5;case 2->.8;default->1;};}
    private record Way(double from,double pace,int step){
        static Way of(double from,double way){return new Way(from,way==0?Double.POSITIVE_INFINITY:1/way,way>0?1:-1);}
        double leaves(int b,int size){if(pace==Double.POSITIVE_INFINITY)return Double.POSITIVE_INFINITY;int lo=b&-size;return ((step>0?lo+size:lo)-from)*pace;}
        int past(int b,int size){int lo=b&-size;return step>0?lo+size:lo-1;}
    }
    private static final class Mix{
        double r,g,b,left=1,away=Double.POSITIVE_INFINITY;int last=NOTHING;
        void add(int color,double light,double part){
            double share=left*part*light;r+=share*((color>>16)&255);g+=share*((color>>8)&255);b+=share*(color&255);left-=left*part;
        }
        void through(int color,double light){if(last!=color){add(color,light,HIDES);last=color;}}
        Sample done(){return new Sample((channel((1-left)*255)<<24)|(channel(r)<<16)|(channel(g)<<8)|channel(b),(float)away);}
        private static int channel(double v){return Math.clamp((int)(v+.5),0,255);}
    }
}
