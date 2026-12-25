package calcite.world;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read-only startup diagnostic for Paper/Spigot's pre-26.1 split
 * Nether/End folders (CAL-3246). Never opens a chunk or migrates a world. */
public final class OlderDimensions {
    private OlderDimensions() {}

    public record Warning(String dimension,Path older,Path current) {
        public Warning {
            Objects.requireNonNull(dimension);Objects.requireNonNull(older);Objects.requireNonNull(current);
        }
        public String message() {
            return "The "+dimension+" of an older Paper or Spigot server is in "+older+
                    " and isn't opened. The server starts a new "+dimension+" in "+current+
                    " and leaves the old one unchanged. To use the old one, stop the server, back up both worlds, " +
                    "and manually copy the region, entities and poi folders from "+older+" to "+current+
                    " (convert older storage first if required).";
        }
    }

    /** Each dimension is considered independently. Existing own region files
     * suppress only that dimension's warning. No filesystem changes occur. */
    public static List<Warning> warnings(Path path) {
        var world=Objects.requireNonNull(path).toAbsolutePath().normalize();
        var name=world.getFileName();
        if(name==null||world.getParent()==null)return List.of();
        var out=new ArrayList<Warning>(2);
        inspect(out,"Nether",world.resolveSibling(name+"_nether").resolve("DIM-1"),
                world.resolve("dimensions/minecraft/the_nether"));
        inspect(out,"End",world.resolveSibling(name+"_the_end").resolve("DIM1"),
                world.resolve("dimensions/minecraft/the_end"));
        return List.copyOf(out);
    }

    private static void inspect(List<Warning> out,String dimension,Path older,Path current) {
        if(hasRegion(older)&&!hasRegion(current))out.add(new Warning(dimension,older,current));
    }

    private static boolean hasRegion(Path folder) {
        var region=folder.resolve("region");
        try {
            // Do not traverse abandoned linked storage for an advisory
            // diagnostic. Only actual region files count, not contents.
            for(Path p=region;p!=null;p=p.getParent())
                if(!Files.isDirectory(p,NOFOLLOW_LINKS))return false;
            try(var entries=Files.list(region)) {
                return entries.anyMatch(p->p.getFileName().toString().endsWith(".mca")
                        &&Files.isRegularFile(p,NOFOLLOW_LINKS));
            }
        }catch(IOException|UncheckedIOException|SecurityException unreadable){
            return false; // an unreadable optional sibling must not block startup
        }
    }
}
