package calcite;

import calcite.world.StockGeneratorRenderer;
import calcite.world.RenderBlockFilter;
import calcite.world.SavedSceneRenderer;
import calcite.world.SceneCamera.*;
import calcite.world.SavedMapRenderer.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import javax.imageio.ImageIO;

/** Offline stock generator picture. Plugin source and active server worlds are not loaded. */
final class GeneratorRenderCommand {
    private record Job(Path assets,long seed,String dimension,View view,boolean density,String function,Area area,Line line,
                       HeightRange y,int scale,Path out,Camera camera,int width,int height,String only,String without,boolean boxes,String structure){}
    static long seed(String value){
        String trimmed=value.trim();if(trimmed.isEmpty())return 0;
        try{return Long.parseLong(trimmed);}catch(NumberFormatException nonNumeric){return trimmed.hashCode();}
    }
    private static int[] numbers(String text,int... lengths){
        String[] parts=text.split(",",-1);
        if(Arrays.stream(lengths).noneMatch(n->n==parts.length))throw new IllegalArgumentException("wrong number of coordinates");
        int[] out=new int[parts.length];for(int i=0;i<parts.length;i++)out[i]=Integer.parseInt(parts[i].trim());
        return out;
    }
    private static Job parse(String[] args){
        if(args.length<2||!args[1].equals("vanilla"))throw new IllegalArgumentException("only the stock vanilla generator is available");
        Path assets=null,out=null;long seed=0;String dimension="minecraft:overworld",function=null;
        View view=View.BLOCKS;boolean density=false;Area area=null;Line line=null;HeightRange y=null;int scale=1;double[] look=null;Double fov=null;Point from=null;int width=1280,height=960;boolean sight=false;String only=null,without=null,structure=null;boolean boxes=false;
        for(int i=2;i<args.length;i++){
            String option=args[i];if(option.equals("--structures")){boxes=true;sight=true;continue;}
            if(++i>=args.length)throw new IllegalArgumentException("missing value for "+option);
            String value=args[i];
            switch(option){
                case "--assets"->assets=Path.of(value);
                case "--seed"->seed=seed(value);
                case "--dimension"->dimension=value.contains(":")?value:"minecraft:"+value;
                case "--view"->{density=value.equals("density");view=density?View.BLOCKS:View.valueOf(value.toUpperCase(Locale.ROOT));}
                case "--function"->function=value;
                case "--area"->{
                    int[] a=numbers(value,4);for(int n:a)if(Math.abs((long)n)>30000000)throw new IllegalArgumentException("area exceeds world border");
                    area=new Area(Math.min(a[0],a[2]),Math.min(a[1],a[3]),Math.max(a[0],a[2]),Math.max(a[1],a[3]));
                }
                case "--slice"->{int[] a=numbers(value,4);line=new Line(a[0],a[1],a[2],a[3]);}
                case "--y"->{int[] a=numbers(value,1,2);int other=a[a.length-1];
                    if(a[0]==Integer.MIN_VALUE||other==Integer.MIN_VALUE)throw new IllegalArgumentException("height out of range");
                    y=new HeightRange(Math.min(a[0],other),Math.max(a[0],other));}
                case "--scale"->{scale=Integer.parseInt(value);if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");}
                case "--out"->{if(!value.endsWith(".png"))throw new IllegalArgumentException("expected .png path");out=Path.of(value);}
                case "--only"->only=value;
                case "--without"->without=value;
                case "--structure"->{structure=SavedSceneRenderer.structureId(value);sight=true;}
                case "--look"->look=decimals(value,2);
                case "--fov"->{fov=Double.parseDouble(value);sight=true;}
                case "--from"->{double[] n=decimals(value,3);from=new Point(n[0],n[1],n[2]);sight=true;}
                case "--size"->{int[] a=numbers(value,2);width=a[0];height=a[1];SavedSceneRenderer.size(width,height);sight=true;}
                default->throw new IllegalArgumentException("unknown generator render option "+option);
            }
        }
        if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension))
            throw new IllegalArgumentException("there's no stock dimension "+dimension);
        if(!density&&assets==null)throw new IllegalArgumentException("--assets DIR is required for stock generation");
        if(density&&(only!=null||without!=null))throw new IllegalArgumentException("--view density can't be used with --only or --without");
        if(density&&function==null)throw new IllegalArgumentException("density needs --function");
        if(!density&&function!=null)throw new IllegalArgumentException("--function only goes with --view density");
        if(line!=null&&area!=null)throw new IllegalArgumentException("--area can't be used with --slice");
        if(line!=null&&!density&&view==View.HEIGHTS)throw new IllegalArgumentException("--view heights can't be used with --slice");
        if(look==null&&sight)throw new IllegalArgumentException("camera and structure options only go with --look");
        if(look!=null&&(line!=null||scale!=1||density))throw new IllegalArgumentException("--look can't be used with --slice, a nonunit --scale or --view density");
        if(line==null&&look==null&&y!=null&&(!density||y.low()!=y.high()))throw new IllegalArgumentException("--y needs --slice, --look or a single density height");
        var camera=look==null?null:new Camera(look[0],look[1],fov,from);
        return new Job(assets,seed,dimension,view,density,function,area,line,y,scale,out,camera,width,height,only,without,boxes,structure);
    }
    private static double[] decimals(String text,int count){
        String[] f=text.split(",",-1);if(f.length!=count)throw new IllegalArgumentException("expected "+count+" coordinates");
        double[] values=new double[count];for(int i=0;i<count;i++){
            values[i]=Double.parseDouble(f[i].trim());if(!Double.isFinite(values[i]))throw new IllegalArgumentException("nonfinite camera coordinate");
        }
        return values;
    }
    private static Path output(Job j){
        if(j.out!=null)return j.out;
        String name="vanilla"+(j.dimension.equals("minecraft:overworld")?"":"-"+j.dimension.substring(10))
                +"-"+(j.density?"density":j.view.name().toLowerCase(Locale.ROOT))+(j.camera!=null?"-3d":j.line==null?"":"-slice");
        Path path=Path.of(name+".png");for(int i=2;Files.exists(path,LinkOption.NOFOLLOW_LINKS);i++)path=Path.of(name+"-"+i+".png");
        return path;
    }
    private static String place(Area area,Cut cut){
        if(cut!=null)return "from "+cut.line().x1()+", "+cut.line().z1()+" to "+cut.line().x2()+", "+cut.line().z2()
                +" and height "+cut.heights().low()+" to "+cut.heights().high();
        return "from "+area.x1()+", "+area.z1()+" to "+area.x2()+", "+area.z2();
    }
    /** Keep the requested output unchanged until a complete picture wins
     * the atomic publication. A process cancellation marks this fence
     * before interrupting the generation/PNG owner and awaits its cleanup. */
    private static final class PublicationFence implements AutoCloseable{
        private final Thread owner=Thread.currentThread();
        private final CountDownLatch finished=new CountDownLatch(1);
        private final Thread shutdown=Thread.ofPlatform().name("calcite-render-publication-cleanup").unstarted(this::cancel);
        private boolean canceled;
        PublicationFence(){Runtime.getRuntime().addShutdownHook(shutdown);}
        private void cancel(){
            synchronized(this){
                if(finished.getCount()!=0){
                    canceled=true;
                    owner.interrupt();
                }
            }
            boolean interrupted=false;
            for(;;)try{finished.await();break;}catch(InterruptedException e){interrupted=true;}
            if(interrupted)Thread.currentThread().interrupt();
        }
        synchronized void check()throws InterruptedIOException{
            if(canceled||owner.isInterrupted())throw new InterruptedIOException("generator render canceled");
        }
        synchronized void publish(Path ownTemp,Path output)throws IOException{
            check();
            Files.move(ownTemp,output,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }
        @Override public void close(){
            synchronized(this){finished.countDown();}
            try{Runtime.getRuntime().removeShutdownHook(shutdown);}
            catch(IllegalStateException shuttingDown){/* The shutdown hook is released. */}
        }
    }
    static int run(String[] args){
        Job job;
        try{job=parse(args);}catch(IllegalArgumentException invalid){System.err.println("Invalid generator render options: "+invalid.getMessage());return 2;}
        try(var publication=new PublicationFence()){
            final BufferedImage image;final String result;String range=null;
            var filter=RenderBlockFilter.parse(job.only,job.without,job.assets==null?null:job.assets.resolve("features.gz"));
            if(job.density){
                var drawn=job.assets==null
                        ?StockGeneratorRenderer.density(job.seed,job.dimension,job.function,job.area,job.line,job.y,job.scale)
                        :StockGeneratorRenderer.density(job.assets.resolve("server-26.4.1.jar"),job.seed,job.dimension,job.function,job.area,job.line,job.y,job.scale);
                image=drawn.image();
                String function=job.function.contains(":")?job.function:"minecraft:"+job.function;
                result=(drawn.cut()==null?"Drew "+function+" at height "+drawn.y():"Drew a slice of "+function)
                        +", "+place(drawn.area(),drawn.cut());
                range="Its values go from "+drawn.least()+" to "+drawn.most()+": blue below 0, brown above 0, and white at 0";
            }else if(job.camera!=null){
                var scene=StockGeneratorRenderer.renderScene(StockGeneratorRenderer.Inputs.in(job.assets),job.seed,job.dimension,
                        job.view,job.area,job.y,job.camera,job.width,job.height,filter,job.boxes,job.structure);
                var drawn=scene.drawn();
                if(scene.selection()!=null){var b=scene.selection().box();System.out.printf("%s goes from %d, %d, %d to %d, %d, %d%n",
                        scene.selection().id(),b.x1(),b.y1(),b.z1(),b.x2(),b.y2(),b.z2());}
                image=drawn.image();
                if(job.camera.fov()!=null&&job.camera.from()==null){
                    var at=drawn.lens().from();System.out.printf(Locale.ROOT,"The camera is at %.1f, %.1f, %.1f%n",at.x(),at.y(),at.z());
                }
                result="Drew "+drawn.chunks()+(drawn.chunks()==1?" chunk of ":" chunks of ")+job.dimension+", "+place(drawn.area(),null);
            }else{
                var drawn=StockGeneratorRenderer.render(StockGeneratorRenderer.Inputs.in(job.assets),job.seed,job.dimension,job.view,job.area,job.line,job.y,job.scale,filter);
                image=drawn.image();
                result=(drawn.cut()==null?"Drew ":"Drew a slice through ")+drawn.chunks()+(drawn.chunks()==1?" chunk of ":" chunks of ")
                        +job.dimension+", "+place(drawn.area(),drawn.cut());
            }
            publication.check();
            Path output=output(job).toAbsolutePath();
            Path temp=Files.createTempFile(output.getParent(),".calcite-render-", ".tmp");
            try{
                if(!ImageIO.write(image,"png",temp.toFile()))throw new IOException("PNG writer unavailable");
                publication.publish(temp,output);
            }finally{Files.deleteIfExists(temp);}
            System.out.printf("%s, into %s (%d × %d pixels)%n",result,output,image.getWidth(),image.getHeight());
            if(range!=null)System.out.println(range);
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Generator render failed: "+failure.getMessage());return 1;}
    }
}
