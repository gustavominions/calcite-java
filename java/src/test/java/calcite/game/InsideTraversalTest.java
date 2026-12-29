package calcite.game;

import calcite.world.WorldgenRandom;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;

/** Exact native CPU transcript: world.inside.intersected and swept_boxes,
 * independent of block state, chunk admission or runtime movement. */
public final class InsideTraversalTest {
    private static final ByteArrayOutputStream TRANSCRIPT=new ByteArrayOutputStream();
    private static long scenes,met,ends,boxes;
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void refuses(Runnable r){try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("unbounded geometry admitted");}
    private static void word(int v){TRANSCRIPT.write(v);TRANSCRIPT.write(v>>>8);TRANSCRIPT.write(v>>>16);TRANSCRIPT.write(v>>>24);}
    private static void block(BlockPos p){word(p.x());word(p.y());word(p.z());}
    private static void scene(Vec3 from,Vec3 step,float width,float height){
        var to=new Vec3(from.x()+step.x(),from.y()+step.y(),from.z()+step.z());
        double half=width/2F;
        var target=new Aabb(to.x()-half,to.y(),to.z()-half,to.x()+half,to.y()+height,to.z()+half);
        var walk=InsideTraversal.intersected(from,to,target);
        var spans=InsideTraversal.sweptBoxes(from,to,target);
        word(walk.met().size());word(walk.ends().size());word(spans.size());
        var visited=new HashSet<BlockPos>();var covered=new HashSet<BlockPos>();
        for(var m:walk.met()){
            block(m.position());word(m.step());word(m.group());
            check(visited.add(m.position()),"duplicate visited block");
            check(m.group()>=0&&m.group()<walk.ends().size(),"missing group cursor");
        }
        for(var e:walk.ends())block(e);
        for(var b:spans){
            word(b.x0());word(b.y0());word(b.z0());word(b.x1());word(b.y1());word(b.z1());
            for(int z=b.z0();z<=b.z1();z++)for(int y=b.y0();y<=b.y1();y++)for(int x=b.x0();x<=b.x1();x++){
                var p=new BlockPos(x,y,z);check(b.holds(p),"invalid closed box");covered.add(p);
            }
        }
        check(visited.equals(covered),"swept box union differs from actual traversal "+scenes);
        scenes++;met+=walk.met().size();ends+=walk.ends().size();boxes+=spans.size();
    }
    private static double someWay(WorldgenRandom.Legacy r){return r.nextDouble()*3.0-1.5;}
    public static void main(String[] args)throws Exception{
        var r=new WorldgenRandom.Legacy(3242);
        for(int i=0;i<20000;i++){
            var from=new Vec3(someWay(r),-50.0+someWay(r),someWay(r));
            boolean down=r.nextInt(2)==0;
            var step=new Vec3(down?0:someWay(r),someWay(r),down?0:someWay(r));
            r.nextInt(4);
            float w=new float[]{.25F,.98F,2.04F}[r.nextInt(3)];
            scene(from,step,w,w);
        }
        for(double x:new double[]{-1,1})for(double y:new double[]{-1,1})for(double z:new double[]{-1,1}){
            scene(new Vec3(.5,-50.5,.5),new Vec3(x*1.25,y*1.25,z*1.25),.98F,2.04F);
            scene(new Vec3(16,-48,-16),new Vec3(x*2,y*2,z*2),1F,1F);
        }
        for(var step:new Vec3[]{new Vec3(0,0,0),new Vec3(-0.0,0,-0.0),new Vec3(1e-6,0,0),
                new Vec3(1e-5,0,0),new Vec3(1.00001e-5,0,0),new Vec3(0,16,0),
                new Vec3(16,0,-16),new Vec3(-16,-16,16)})
            scene(new Vec3(-.5,-51,.5),step,.25F,.98F);
        for(var from:new Vec3[]{new Vec3(-29999984,-50,29999983),new Vec3(29999983,-50,-29999984),
                new Vec3(-16,-2032,-16),new Vec3(16,2016,16)}){
            scene(from,new Vec3(1.25,-.75,-1.25),2.04F,1F);
            scene(from,new Vec3(-1.25,.75,1.25),.98F,4.75F);
        }
        byte[] bytes=TRANSCRIPT.toByteArray();
        if(args.length==1){
            byte[] expected=Files.readAllBytes(Path.of(args[0]));
            check(Arrays.equals(expected,bytes),"native traversal transcript differs at "+Arrays.mismatch(expected,bytes));
        }
        var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        check(scenes==20032&&met==395079&&ends==70089&&boxes==70089&&bytes.length==10665168
                &&hash.equals("1378838540cf5ca6619ef48751cab7e4b427ee551b67bad31965f017eb97353d"),"pinned native transcript SHA");
        System.out.printf("native inside geometry: %d trajectories, %d block/step/group rows, %d cursor ends, %d boxes, %d bytes SHA %s%n",
                scenes,met,ends,boxes,bytes.length,hash);
        var zero=new Vec3(0,0,0);
        refuses(()->InsideTraversal.intersected(zero,new Vec3(65,0,0),new Aabb(65,0,0,66,1,1)));
        refuses(()->InsideTraversal.sweptBoxes(zero,zero,new Aabb(0,0,0,100,100,100)));
        refuses(()->InsideTraversal.intersected(new Vec3(Double.NaN,0,0),zero,new Aabb(0,0,0,1,1,1)));
    }
}
