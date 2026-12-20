package calcite.runtime;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;

/** Private world copies for opt-in recording and offline replay. */
public final class ReplayWorldSnapshot {
    private ReplayWorldSnapshot() {}
    public static Path beside(Path log){return log.resolveSibling(log.getFileName()+".world");}

    /** Copy while holding the same exclusive session lock used by the server. */
    public static void capture(Path world,Path destination)throws IOException{
        Path source=world.toRealPath();
        Path dest=destination.toAbsolutePath().normalize();
        if(dest.getParent()==null||dest.getFileName()==null)throw new IOException("invalid snapshot path");
        Path parent=dest.getParent().toRealPath();dest=parent.resolve(dest.getFileName());
        if(dest.startsWith(source)||source.startsWith(dest))throw new IOException("snapshot must be outside the world");
        Path lock=source.resolve("session.lock");
        try(var channel=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.READ,
                StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            java.nio.channels.FileLock lease;
            try{lease=channel.tryLock();}catch(OverlappingFileLockException busy){throw new IOException("world is already locked",busy);}
            if(lease==null)throw new IOException("world is already locked");
            try(lease){copyNew(source,dest);}
        }
    }

    /** Copy an immutable recording snapshot into a new directory for replay writes. */
    public static void materialize(Path snapshot,Path destination)throws IOException{
        Path source=snapshot.toRealPath();Path dest=destination.toAbsolutePath().normalize();
        if(dest.getParent()==null||dest.getFileName()==null)throw new IOException("invalid replay world path");
        dest=dest.getParent().toRealPath().resolve(dest.getFileName());
        if(dest.startsWith(source)||source.startsWith(dest))throw new IOException("replay world must be outside the snapshot");
        copyNew(source,dest);
    }
    private static void copyNew(Path source,Path dest)throws IOException{
        if(!Files.isDirectory(source,LinkOption.NOFOLLOW_LINKS))throw new IOException("snapshot source is not a directory");
        Files.createDirectory(dest);
        // No links are followed. A partial copy is left for inspection on failure.
        try(var paths=Files.walk(source)){
            for(Path path:paths.sorted(Comparator.comparingInt(Path::getNameCount)).toList()){
                if(path.equals(source)||path.equals(source.resolve("session.lock")))continue;
                Path target=dest.resolve(source.relativize(path));
                if(Files.isSymbolicLink(path))throw new IOException("snapshot contains a symbolic link: "+path);
                if(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))Files.createDirectory(target);
                else if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){
                    Files.copy(path,target,LinkOption.NOFOLLOW_LINKS);
                    if(!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))throw new IOException("snapshot file changed: "+path);
                }else throw new IOException("snapshot contains a nonregular file: "+path);
            }
        }catch(IOException failure){throw new IOException("snapshot copy incomplete at "+dest,failure);}
    }
}
