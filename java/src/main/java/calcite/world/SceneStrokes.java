package calcite.world;

// Port of Calcite render.scene's structure strokes and band composition (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.world.SceneCamera.*;
import calcite.world.SavedSceneRenderer.Cuboid;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.*;

/** Native structure-whole and piece edges, marked at subpixel sample depth. */
final class SceneStrokes {
    static final int STRUCTURE=0xFF2BD6, PIECE=0xFFE02B;
    private static final double HIDDEN=.3;
    private static final int HIDDEN_PIECE=1,HIDDEN_WHOLE=2,PIECE_MARK=3,WHOLE_MARK=4;
    private SceneStrokes(){}
    private record Stroke(double x1,double y1,double away1,double x2,double y2,double away2,boolean whole){
        void mark(Lens lens,float[] depth,int across,int down,int first,byte[] marks){
            int rows=depth.length/across;
            double dx=x2-x1,dy=y2-y1;boolean steep=Math.abs(dy)>Math.abs(dx);
            double steps=Math.max(1,Math.ceil(Math.max(Math.abs(dx),Math.abs(dy))));
            double[] x=within(x1,dx,-2,across+2.0),y=within(y1,dy,first-2.0,first+rows+2.0);
            double from=Math.max(0,Math.max(x[0],y[0])),to=Math.min(1,Math.min(x[1],y[1]));
            if(from>to)return;
            int reach=whole?1:0;
            long end=(long)Math.ceil(to*steps);
            for(long i=(long)Math.floor(from*steps);i<=end;){
                double part=(double)i/steps;
                long bx=(long)Math.floor(x1+dx*part),by=(long)Math.floor(y1+dy*part);
                double away=lens.between(away1,away2,part),slack=.25+lens.reach(away)/down*8;
                for(int k=-1;k<=reach;k++){
                    long px=steep?bx+k:bx,py=(steep?by:by+k)-first;
                    if(px<0||py<0||px>=across||py>=rows)continue;
                    int at=(int)py*across+(int)px;
                    boolean hidden=away>(double)depth[at]+slack;
                    int mark=whole?(hidden?HIDDEN_WHOLE:WHOLE_MARK):(hidden?HIDDEN_PIECE:PIECE_MARK);
                    if(mark>marks[at])marks[at]=(byte)mark;
                }
                if(i==end)break;
                i++;
            }
        }
    }
    private static double[] within(double from,double way,double low,double high){
        if(way==0)return from>=low&&from<=high?new double[]{0,1}:new double[]{1,0};
        double a=(low-from)/way,b=(high-from)/way;
        return a<b?new double[]{a,b}:new double[]{b,a};
    }
    private static Point corner(Point low,Point high,int i){
        return new Point((i&1)==0?low.x():high.x(),(i&2)==0?low.y():high.y(),(i&4)==0?low.z():high.z());
    }
    private static void edges(Cuboid box,boolean whole,Lens lens,int across,int down,List<Stroke> out){
        Point low=box.low(),high=box.high();
        for(int i=0;i<8;i++)for(int bit:new int[]{1,2,4})if((i&bit)==0){
            var edge=lens.line(corner(low,high,i),corner(low,high,i|bit));
            if(edge==null)continue;
            var a=edge.from();var b=edge.to();
            out.add(new Stroke((a.right()+1)/2*across,(1-a.up())/2*down,a.away(),
                    (b.right()+1)/2*across,(1-b.up())/2*down,b.away(),whole));
        }
    }
    private static int channel(double v){return Math.clamp((int)(v+.5),0,255);}
    private static int over(int color,double part,int under){
        double rest=1-part;
        double r=((color>>16)&255)*part+((under>>16)&255)*rest,
                g=((color>>8)&255)*part+((under>>8)&255)*rest,b=(color&255)*part+(under&255)*rest,
                a=part+(double)(under>>>24)/255*rest;
        return channel(a*255)<<24|channel(r)<<16|channel(g)<<8|channel(b);
    }
    static BufferedImage draw(SavedSceneRenderer.Scene scene,Lens lens,int width,int height,List<SceneStructureIndex.Start> starts,int workers){
        int across=width*2,down=height*2;
        var strokes=new ArrayList<Stroke>();
        for(var start:starts){
            for(var piece:start.pieces())if(!piece.equals(start.whole()))edges(piece,false,lens,across,down,strokes);
            edges(start.whole(),true,lens,across,down,strokes);
        }
        var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        SceneBands.run(height,workers,(first,rows)->{
            int top=first*2,length=across*rows*2;
            var colors=new int[length];var depth=new float[length];var marks=new byte[length];
            for(int y=0;y<rows*2;y++){
                SceneBands.check();
                double up=1-((double)(top+y)+.5)/down*2;
                for(int x=0;x<across;x++){
                    double right=((double)x+.5)/across*2-1;
                    var ray=scene.look(lens.ray(right,up));
                    int at=y*across+x;colors[at]=ray.color();depth[at]=ray.away();
                }
            }
            for(var stroke:strokes){SceneBands.check();stroke.mark(lens,depth,across,down,top,marks);}
            for(int y=0;y<rows;y++)for(int x=0;x<width;x++){
                int r=0,g=0,b=0,a=0;
                for(int dy=0;dy<2;dy++)for(int dx=0;dx<2;dx++){
                    int i=(y*2+dy)*across+x*2+dx,color=colors[i];
                    color=switch(marks[i]){
                        case HIDDEN_PIECE->over(PIECE,HIDDEN,color);case HIDDEN_WHOLE->over(STRUCTURE,HIDDEN,color);
                        case PIECE_MARK->over(PIECE,1,color);case WHOLE_MARK->over(STRUCTURE,1,color);default->color;};
                    r+=(color>>16)&255;g+=(color>>8)&255;b+=color&255;a+=color>>>24;
                }
                if(a!=0)pixels[(first+y)*width+x]=((a+2)/4<<24)|(Math.min(255,(r*255+a/2)/a)<<16)
                        |(Math.min(255,(g*255+a/2)/a)<<8)|Math.min(255,(b*255+a/2)/a);
            }
        });
        return image;
    }
}
