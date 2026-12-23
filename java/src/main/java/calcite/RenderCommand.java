package calcite;

import calcite.world.SavedMapRenderer;
import calcite.world.SavedMapRenderer.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Standalone map rendering; deliberately bypass the server and all writable world owners. */
final class RenderCommand {
    private record Job(Path world,View view,Area area,String dimension,int scale,Path out){}
    private static Job parse(String[] args){
        Path world=null,out=null; View view=View.BLOCKS;Area area=null;String dimension="minecraft:overworld";int scale=1;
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
                default->throw new IllegalArgumentException("unknown render option "+option);
            }
        }
        if(world==null)throw new IllegalArgumentException("expected --render WORLD");
        return new Job(world,view,area,dimension,scale,out);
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
            var map=SavedMapRenderer.draw(inside,job.dimension,job.view,job.area,job.scale);
            if(map.newer()>0)System.out.println("Skipped "+map.newer()+" newer-version chunks.");
            if(map.unreadable()>0)System.out.println("Skipped "+map.unreadable()+" unreadable chunks.");
            if(map.chunks()==0)throw new IOException("no chunks drawn");
            Path output=(job.out==null?unusedName(job):job.out).toAbsolutePath();
            Path temp=Files.createTempFile(output.getParent(),".calcite-render-", ".tmp");
            try{
                if(!ImageIO.write(map.image(),"png",temp.toFile()))throw new IOException("PNG writer unavailable");
                Files.move(temp,output,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(temp);}
            System.out.printf("Rendered %d chunks in %s to %s (%d × %d). Only saved region data was read; rescue journals were not replayed.%n",
                    map.chunks(),job.dimension,output,map.image().getWidth(),map.image().getHeight());
            return 0;
        }catch(IOException|RuntimeException e){System.err.println("Render failed: "+e.getMessage());return 1;}
    }
}
