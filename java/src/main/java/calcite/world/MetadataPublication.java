package calcite.world;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Objects;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3142: once a metadata rename has succeeded, retries fence that move, not repeat it. */
public final class MetadataPublication {
    private MetadataPublication(){}
    private static final int TRIES=10;


    /** Native safe_replace retries a refused rename before doing the next
     * step. Retain the Java copy-first order and atomic move: a retry is
     * allowed only while both exact before-images still match. */
    public static void moveWithRetry(Path staged,Path target)throws IOException{
        moveWithRetry(staged,target,(from,to)->Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING));
    }

    @FunctionalInterface interface Rename {void move(Path from,Path to)throws IOException;}

    private record Image(BasicFileAttributes attributes,String digest){}

    static void moveWithRetry(Path staged,Path target,Rename rename)throws IOException{
        if(staged.equals(target)||!Objects.equals(staged.getParent(),target.getParent()))
            throw new IOException("metadata move must stay in its staged directory");
        Image source=image(staged),prior=image(target);
        if(source==null)throw new NoSuchFileException(staged.toString());
        for(int attempt=0;attempt<TRIES;attempt++){
            try{
                rename.move(staged,target);
            }catch(IOException denied){
                if(attempt==TRIES-1||!heldRename(denied))throw denied;
                // A partial/uncertain rename must never be attempted again.
                // A same-size, same-mtime in-place edit is not the old image.
                try{
                    requireImage(staged,source);
                    requireImage(target,prior);
                }catch(IOException changed){changed.addSuppressed(denied);throw changed;}
                continue;
            }
            // A successful rename should have moved the exact staged inode,
            // not merely produced a same-sized target.
            requireImage(staged,null);
            requireImage(target,source);
            return;
        }
        throw new AssertionError("metadata rename retry loop");
    }

    private static boolean heldRename(IOException error){
        if(error instanceof AccessDeniedException)return true;
        if(!System.getProperty("os.name","").startsWith("Windows")||
                !(error instanceof FileSystemException file))return false;
        String reason=file.getReason();
        return reason!=null&&(reason.equalsIgnoreCase("The process cannot access the file because it is being used by another process")
                ||reason.equalsIgnoreCase("The process cannot access the file because another process has locked a portion of the file"));
    }

    private static Image image(Path path)throws IOException{
        BasicFileAttributes before;
        try{before=regular(path);}catch(NoSuchFileException absent){return null;}
        if(before.size()>AnvilCompression.MAX_COMPRESSED_BYTES)
            throw new IOException("metadata move input exceeds bound: "+path);
        MessageDigest digest;
        try{digest=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException missing){throw new AssertionError(missing);}
        long total=0;
        try(var input=Files.newInputStream(path,NOFOLLOW_LINKS)){
            byte[] buffer=new byte[8192];
            for(int n;(n=input.read(buffer))!=-1;){
                total+=n;
                if(total>before.size())throw new IOException("metadata grew while capturing move image: "+path);
                digest.update(buffer,0,n);
            }
        }
        var after=regular(path);
        if(total!=before.size()||!same(before,after))
            throw new IOException("metadata changed while capturing move image: "+path);
        return new Image(after,HexFormat.of().formatHex(digest.digest()));
    }

    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return Objects.equals(a.fileKey(),b.fileKey())&&a.size()==b.size()
                &&a.lastModifiedTime().equals(b.lastModifiedTime());
    }

    private static void requireImage(Path path,Image expected)throws IOException{
        Image found=image(path);
        if(expected==null?found!=null:found==null||!same(expected.attributes,found.attributes)
                ||!expected.digest.equals(found.digest))
            throw new IOException("metadata move before-image changed: "+path);
    }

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
