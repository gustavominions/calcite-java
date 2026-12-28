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

    /** A stock level/player replacement's two staged names share one directory.
     * If the backup rename actually completed but the directory cannot be opened
     * for its fence, the primary can still be published under the same lease.
     * The final directory force covers both names; it may not acknowledge one
     * without proving the other. Nothing rolls back or rotates after a lost fence. */
    @FunctionalInterface public interface Published {void published(Path path)throws IOException;}

    public static void replacePair(Path stagedBackup,Path backup,Path stagedPrimary,Path primary,
                                   Published observer)throws IOException{
        replacePair(stagedBackup,backup,stagedPrimary,primary,observer,RescueFilesystem::syncDirectory);
    }

    static void replacePair(Path stagedBackup,Path backup,Path stagedPrimary,Path primary,
                            Published observer,DirectoryFence fence)throws IOException{
        Path directory=primary.getParent();
        if(directory==null||!directory.equals(backup.getParent())||!directory.equals(stagedBackup.getParent())
                ||!directory.equals(stagedPrimary.getParent())
                ||new java.util.HashSet<>(java.util.List.of(stagedBackup,backup,stagedPrimary,primary)).size()!=4)
            throw new IOException("metadata pair must have four distinct names in one directory");
        var dir=realDirectory(directory);
        var before=image(primary);
        var old=image(stagedBackup);
        var next=image(stagedPrimary);
        if(before==null||old==null||next==null||before.attributes.size()!=old.attributes.size()
                ||!before.digest.equals(old.digest))
            throw new IOException("metadata backup is not the exact primary before-image");
        requireDirectory(directory,dir);
        requireImage(primary,before);
        requireImage(stagedPrimary,next);
        moveWithRetry(stagedBackup,backup);
        requireImage(stagedBackup,null);
        requireImage(backup,old);
        AccessDeniedException deferred=null;
        // Native MakeRoom/Keep resume after the actual backup rename. A proven
        // refusal of this same directory's fence is the only deferred failure.
        // Unknown I/O errors are not evidence of a retryable postmove refusal.
        try{fence.sync(directory);}
        catch(AccessDeniedException denied){
            if(dir.fileKey()==null)throw denied;
            deferred=denied;
        }
        requireDirectory(directory,dir);
        requireImage(primary,before);
        requireImage(backup,old);
        requireImage(stagedPrimary,next);
        if(deferred==null)observer.published(backup);
        requireDirectory(directory,dir);
        requireImage(primary,before);
        requireImage(backup,old);
        requireImage(stagedPrimary,next);
        try{
            moveWithRetry(stagedPrimary,primary);
            // Never reissue the rename or delete either file after it completes.
            // Verify both exact names before and after the same real directory force.
            IOException failed=null;
            for(int attempt=0;attempt<TRIES;attempt++){
                requireDirectory(directory,dir);
                requireImage(stagedPrimary,null);
                requireImage(stagedBackup,null);
                requireImage(primary,next);
                requireImage(backup,old);
                try{fence.sync(directory);}
                catch(IOException e){failed=e;continue;}
                requireDirectory(directory,dir);
                requireImage(primary,next);
                requireImage(backup,old);
                if(deferred!=null){
                    observer.published(backup);
                    requireDirectory(directory,dir);
                    requireImage(primary,next);
                    requireImage(backup,old);
                }
                observer.published(primary);
                requireDirectory(directory,dir);
                requireImage(primary,next);
                requireImage(backup,old);
                return;
            }
            throw failed;
        }catch(IOException failure){
            if(deferred!=null&&deferred!=failure)failure.addSuppressed(deferred);
            throw failure;
        }
    }

    private static BasicFileAttributes realDirectory(Path path)throws IOException{
        var found=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!found.isDirectory())throw new IOException("metadata pair directory changed: "+path);
        return found;
    }

    private static void requireDirectory(Path path,BasicFileAttributes expected)throws IOException{
        var found=realDirectory(path);
        if(!Objects.equals(expected.fileKey(),found.fileKey()))
            throw new IOException("metadata pair directory identity changed: "+path);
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
