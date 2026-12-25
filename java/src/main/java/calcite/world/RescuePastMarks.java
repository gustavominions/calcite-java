package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.TreeMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Narrow ordinary mark witnesses; ambiguous native written-past markers stay fenced. */
final class RescuePastMarks {
    private static final String PREFIX="rescue-past-";
    private RescuePastMarks() {}

    /** The native marks_in recognizes exactly two suffix fields: journal ID, then all or epoch second.
     * Inert .part and other unrelated names are not native marks. Do not open or alter their content. */
    static Map<String,String> names(Path world)throws IOException{
        var marks=new TreeMap<String,String>();
        try(var entries=Files.newDirectoryStream(world,PREFIX+"*")){
            for(Path entry:entries){
                String name=entry.getFileName().toString();
                String[] fields=name.substring(PREFIX.length()).split("-",-1);
                if(fields.length!=2)continue;
                if(!fields[1].equals("all")){
                    if(!fields[1].matches("[+]?[0-9]+"))continue;
                    try{Long.parseLong(fields[1]);}catch(NumberFormatException bad){continue;}
                }
                // Stable diagnostic if native made more than one mark for this journal.
                marks.merge(fields[0],name,(a,b)->a.compareTo(b)<=0?a:b);
            }
        }
        return Map.copyOf(marks);
    }

    static void requireAll(Path world,String mark)throws IOException{
        requireEmpty(world.resolve(mark));
    }

    record Timed(String name,long second,long modifiedMillis) {}

    /** One matching timed mark, with its actual filesystem timestamp.
     * Native chooses an all mark over timed, and otherwise first timed; this
     * narrow owner instead refuses multiple matching marks before writes. */
    static Timed requireTimed(Path world,String mark)throws IOException{
        if(!mark.startsWith(PREFIX))throw new IOException("invalid native timed written-past mark");
        String[] fields=mark.substring(PREFIX.length()).split("-",-1);
        if(fields.length!=2||!fields[0].matches("[0-9a-f]{1,64}")||!fields[1].matches("[+]?[0-9]+"))
            throw new IOException("invalid native timed written-past mark");
        long second;
        try{second=Long.parseLong(fields[1]);}
        catch(NumberFormatException bad){throw new IOException("invalid native timed written-past second",bad);}
        int count=0;
        try(var entries=Files.newDirectoryStream(world,PREFIX+fields[0]+"-*")){
            for(Path entry:entries){
                String suffix=entry.getFileName().toString().substring((PREFIX+fields[0]+"-").length());
                if(suffix.equals("all"))count++;
                else if(suffix.matches("[+]?[0-9]+")){
                    try{Long.parseLong(suffix);count++;}catch(NumberFormatException invalid){}
                }
            }
        }
        if(count!=1)throw new IOException("ambiguous native written-past marks for "+fields[0]);
        var attrs=requireEmpty(world.resolve(mark));
        return new Timed(mark,second,attrs.lastModifiedTime().toMillis());
    }

    private static BasicFileAttributes requireEmpty(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.size()!=0)
            throw new IOException("native written-past mark is not an empty regular file: "+path);
        return attrs;
    }

    /** A pending retirement may already have moved its logs. Do not guess their IDs from an
     * incomplete log set or delete them before a native written-past decision can be inspected. */
    static void beforeRetirement(Path world,Path rescue)throws IOException{
        for(String name:new String[]{"retiring.bin","retiring.bin.part"}){
            Path path=rescue.resolve(name);
            try{Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
            catch(NoSuchFileException absent){continue;}
            if(!names(world).isEmpty())
                throw new IOException("native written-past mark with a pending retirement; retaining "+path);
            return;
        }
    }
}
