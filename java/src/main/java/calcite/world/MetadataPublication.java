package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3142: once a metadata rename has succeeded, retries fence that move, not repeat it. */
public final class MetadataPublication {
    private MetadataPublication(){}
    private static final int TRIES=10;

    /**
     * The save owner holds its existing lease and has already atomically published target.
     * A failure leaves the published name in place and must be reported by the owner.
     */
    public static void syncMoved(Path target)throws IOException{
        syncMoved(target,RescueFilesystem::syncDirectory);
    }

    @FunctionalInterface interface DirectoryFence { void sync(Path parent)throws IOException; }

    static void syncMoved(Path target,DirectoryFence fence)throws IOException{
        var moved=regular(target);
        IOException failure=null;
        for(int attempt=0;attempt<TRIES;attempt++){
            verify(target,moved);
            try{fence.sync(target.getParent());}
            catch(IOException e){failure=e;continue;}
            verify(target,moved);
            return;
        }
        throw failure;
    }

    private static BasicFileAttributes regular(Path path)throws IOException{
        var found=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!found.isRegularFile())throw new IOException("published metadata is not a regular file: "+path);
        return found;
    }

    private static void verify(Path target,BasicFileAttributes moved)throws IOException{
        var found=regular(target);
        if(moved.fileKey()!=null&&!Objects.equals(moved.fileKey(),found.fileKey())
                ||found.size()!=moved.size()||!found.lastModifiedTime().equals(moved.lastModifiedTime()))
            throw new IOException("published metadata changed before directory sync: "+target);
    }
}
