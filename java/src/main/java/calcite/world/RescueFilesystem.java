package calcite.world;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.util.ArrayDeque;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class RescueFilesystem {
    private RescueFilesystem() {}

    /** Persist each newly created directory name in its existing parent, top down. */
    static void createDirectories(Path directory)throws IOException {
        if(Files.isDirectory(directory,NOFOLLOW_LINKS))return;
        var missing=new ArrayDeque<Path>();
        Path at=directory;
        while(at!=null&&Files.notExists(at,NOFOLLOW_LINKS)){
            missing.addFirst(at);at=at.getParent();
        }
        if(at==null||!Files.isDirectory(at,NOFOLLOW_LINKS))
            throw new IOException("expected a real directory: "+at);
        for(var path:missing){
            try{
                Files.createDirectory(path);
            }catch(FileAlreadyExistsException exists){
                if(!Files.isDirectory(path,NOFOLLOW_LINKS))throw exists;
            }
            syncDirectory(path.getParent());
        }
    }

    /** Windows Java does not expose directory fsync. File contents are still forced. */
    static void syncDirectory(Path directory) throws IOException {
        try (var parent = FileChannel.open(directory, StandardOpenOption.READ, NOFOLLOW_LINKS)) {
            parent.force(true);
        } catch (AccessDeniedException denied) {
            if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows")
                    || !Files.isDirectory(directory, NOFOLLOW_LINKS)) throw denied;
        }
    }
}
