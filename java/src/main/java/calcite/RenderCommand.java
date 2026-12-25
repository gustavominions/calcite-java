package calcite;

import calcite.world.SavedMapRenderer;
import calcite.world.SavedMapRenderer.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Standalone map rendering; deliberately bypass the server and all writable world owners. */
final class RenderCommand {
    private record Job(Path world,View view,Area area,Line line,HeightRange heights,String dimension,int scale,Path out){}
    private static Job parse(String[] args){
        Path world=null,out=null; View view=View.BLOCKS;Area area=null;String dimension="minecraft:overworld";int scale=1;Line line=null;HeightRange heights=null;
        for(int i=0;i<args.length;i++){
            String option=args[i];
            if(i+1>=args.length)throw new IllegalArgumentException("missing value for "+option);
            String value=args[++i];
            switch(option){
                case "--render"->world=Path.of(value);
                case "--out"->{if(!value.endsWith(".png"))throw new IllegalArgumentException("expected .png path");out=Path.of(value);}
                case "--view"->view=View.valueOf(value.toUpperCase(Locale.ROOT));
                case "--scale"->{scale=Integer.parseInt(value);if(scale<1||scale>1024)throw new IllegalArgumentException("scale must be 1..1024");}
                case "--dimension"->{dimension=value.contains(":")?value:"minecraft:"+value;checkDimension(dimension);}
                case "--area"->{
                    String[] fields=value.split(",",-1);
                    if(fields.length!=4)throw new IllegalArgumentException("expected X1,Z1,X2,Z2");
                    int[] n=new int[4];
                    for(int j=0;j<4;j++){n[j]=Integer.parseInt(fields[j].trim());if(Math.abs((long)n[j])>30000000)throw new IllegalArgumentException("area exceeds world border");}
                    area=new Area(Math.min(n[0],n[2]),Math.min(n[1],n[3]),Math.max(n[0],n[2]),Math.max(n[1],n[3]));
                }
                case "--slice"->{
                    String[] f=value.split(",",-1);
                    if(f.length!=4)throw new IllegalArgumentException("expected X1,Z1,X2,Z2");
                    line=new Line(Integer.parseInt(f[0].trim()),Integer.parseInt(f[1].trim()),Integer.parseInt(f[2].trim()),Integer.parseInt(f[3].trim()));
                }
                case "--y"->{
                    String[] f=value.split(",",-1);
                    if(f.length<1||f.length>2)throw new IllegalArgumentException("expected one height or LOW,HIGH");
                    int a=Integer.parseInt(f[0].trim()),b=Integer.parseInt(f[f.length-1].trim());
                    if(a==Integer.MIN_VALUE||b==Integer.MIN_VALUE)throw new IllegalArgumentException("height out of range");
                    heights=new HeightRange(Math.min(a,b),Math.max(a,b));
                }
                default->throw new IllegalArgumentException("unknown render option "+option);
            }
        }
        if(world==null)throw new IllegalArgumentException("expected --render WORLD");
        if(line==null&&heights!=null)throw new IllegalArgumentException("--y only goes with --slice");
        if(line!=null&&area!=null)throw new IllegalArgumentException("--area can't be used with --slice");
        if(line!=null&&view==View.HEIGHTS)throw new IllegalArgumentException("--view heights can't be used with --slice");
        return new Job(world,view,area,line,heights,dimension,scale,out);
    }
    private static void checkDimension(String dimension){
        if(!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+"))throw new IllegalArgumentException("invalid dimension");
        for(String part:dimension.replace(':','/').split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))
            throw new IllegalArgumentException("invalid dimension");
    }
    private static Path region(Job job){
        var now=job.world.resolve("dimensions").resolve(job.dimension.replace(':','/')).resolve("region");
        Path before=switch(job.dimension){
            case "minecraft:overworld"->job.world.resolve("region");case "minecraft:the_nether"->job.world.resolve("DIM-1/region");
            case "minecraft:the_end"->job.world.resolve("DIM1/region");default->now;
        };
        return Files.isDirectory(before)&&!Files.isDirectory(now)?before:now;
    }
    private static Path unusedName(Job job)throws IOException{
        String base=job.world.toRealPath().getFileName().toString();
        if(!job.dimension.equals("minecraft:overworld"))base+="-"+job.dimension.split(":",2)[1].replace('/','_');
        base+="-"+job.view.name().toLowerCase(Locale.ROOT);
        if(job.line!=null)base+="-slice";
        Path p=Path.of(base+".png");
        for(int n=2;Files.exists(p,LinkOption.NOFOLLOW_LINKS);n++)p=Path.of(base+"-"+n+".png");
        return p;
    }
    static int run(String[] args){
        Job job;
        try{job=parse(args);}
        catch(IllegalArgumentException e){System.err.println("Invalid render options: "+e.getMessage());return 2;}
        try{
            if(!Files.isDirectory(job.world))throw new IOException("world is not a folder");
            Path inside=region(job);
            if(calcite.world.SavedMapHistory.hasJournalChunk(job.world,inside))
                System.out.println("A rescue journal contains map chunks; the saved files may not include recent changes.");
            final java.awt.image.BufferedImage image;
            final int chunks,newer,unreadable;
            Cut cut=null;
            if(job.line!=null){
                var slice=SavedMapRenderer.drawSlice(inside,job.dimension,job.view,job.line,job.heights,job.scale);
                image=slice.image();chunks=slice.chunks();newer=slice.newer();unreadable=slice.unreadable();cut=slice.cut();
                if(chunks==0&&slice.firstSavedHeights().isPresent()&&!cut.heights().meets(slice.firstSavedHeights().orElseThrow())){
                    var actual=slice.firstSavedHeights().orElseThrow();
                    throw new IOException(job.dimension+" has nothing at the heights --y gives: it goes from "+actual.low()+" to "+actual.high());
                }
            }else{
                var map=SavedMapRenderer.draw(inside,job.dimension,job.view,job.area,job.scale);
                image=map.image();chunks=map.chunks();newer=map.newer();unreadable=map.unreadable();
            }
            if(newer>0)System.out.println("Skipped "+newer+" newer-version chunks.");
            if(unreadable>0)System.out.println("Skipped "+unreadable+" unreadable chunks.");
            if(chunks==0)throw new IOException("no chunks drawn");
            Path output=(job.out==null?unusedName(job):job.out).toAbsolutePath();
            Path temp=Files.createTempFile(output.getParent(),".calcite-render-", ".tmp");
            try{
                if(!ImageIO.write(image,"png",temp.toFile()))throw new IOException("PNG writer unavailable");
                Files.move(temp,output,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(temp);}
            if(cut!=null)System.out.printf("Drew a slice through %d chunks of %s, from %d, %d to %d, %d and height %d to %d, into %s (%d × %d pixels)%n",
                    chunks,job.dimension,cut.line().x1(),cut.line().z1(),cut.line().x2(),cut.line().z2(),
                    cut.heights().low(),cut.heights().high(),output,image.getWidth(),image.getHeight());
            else System.out.printf("Rendered %d chunks in %s to %s (%d × %d). Only saved region data was read; rescue journals were not replayed.%n",
                    chunks,job.dimension,output,image.getWidth(),image.getHeight());
            return 0;
        }catch(IOException|RuntimeException e){System.err.println("Render failed: "+e.getMessage());return 1;}
    }
}
