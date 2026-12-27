package calcite.world;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3142: retry only a definitely refused atomic metadata move. */
public final class MetadataRenameRetryTest {
    private static final byte[] BEFORE={1,2,3},AFTER={6,7,8},OTHER={9,0,4};
    private enum Case{RELEASE,NEW_TARGET,PERMANENT,CHANGED_SOURCE,CHANGED_TARGET,GENERIC,UNCERTAIN}

    public static void main(String[] args)throws Exception{
        String missing=run();
        if(missing!=null)calcite.test.StandaloneSkip.missing(missing);
    }

    private static String run()throws Exception{
        var root=Files.createTempDirectory("calcite-metadata-rename-retry");
        try{
            if(!Files.getFileStore(root).supportsFileAttributeView("posix")){
                return "MetadataRenameRetryTest: POSIX denial unavailable";
            }
            Path probe=Files.createDirectory(root.resolve("probe"));
            var mode=Files.getPosixFilePermissions(probe);
            try{
                restrict(probe);
                if(Files.isWritable(probe)){return "MetadataRenameRetryTest: privileged user cannot deny rename";}
            }finally{Files.setPosixFilePermissions(probe,mode);}
            for(var c:Case.values())exercise(Files.createDirectory(root.resolve(c.name())),c);
            System.out.println("MetadataRenameRetryTest: real POSIX move refusal/release, 10 attempts, exact staged/target images and unknown/partial-move fences");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        return null;
    }

    private static void exercise(Path dir,Case c)throws Exception{
        Path target=dir.resolve("level.dat"),staged=Files.write(dir.resolve("level.pending"),AFTER);
        if(c!=Case.NEW_TARGET)Files.write(target,BEFORE);
        var backup=Files.write(dir.resolve("level.dat_old"),new byte[]{5});
        var mode=Files.getPosixFilePermissions(dir);
        var calls=new AtomicInteger();
        var stagedStamp=Files.getLastModifiedTime(staged);
        var targetStamp=c==Case.NEW_TARGET?null:Files.getLastModifiedTime(target);
        try{
            if(c!=Case.GENERIC&&c!=Case.UNCERTAIN)restrict(dir);
            try{
                MetadataPublication.moveWithRetry(staged,target,(from,to)->{
                    int n=calls.incrementAndGet();
                    if(c==Case.GENERIC)throw new IOException("unknown metadata move failure");
                    if(c==Case.UNCERTAIN){
                        rename(from,to);
                        throw new AccessDeniedException(from.toString(),to.toString(),"uncertain after move");
                    }
                    try{
                        rename(from,to);
                        require(n>=2,"permission-denied move unexpectedly succeeded");
                    }catch(AccessDeniedException refused){
                        require(Arrays.equals(Files.readAllBytes(from),AFTER),"refused move changed stage");
                        if(c!=Case.NEW_TARGET)require(Arrays.equals(Files.readAllBytes(to),BEFORE),"refused move changed target");
                        else require(Files.notExists(to),"refused move created target");
                        if(c!=Case.PERMANENT){
                            Files.setPosixFilePermissions(dir,mode);
                            if(c==Case.CHANGED_SOURCE){
                                Files.write(from,OTHER);
                                Files.setLastModifiedTime(from,stagedStamp);
                            }else if(c==Case.CHANGED_TARGET){
                                Files.write(to,OTHER);
                                Files.setLastModifiedTime(to,targetStamp);
                            }
                        }
                        throw refused;
                    }
                });
                require(c==Case.RELEASE||c==Case.NEW_TARGET,"invalid move reported successful");
                require(calls.get()==2,"rename did not retry only once after release");
                MetadataPublication.syncMoved(target);
                require(Files.notExists(staged)&&Arrays.equals(Files.readAllBytes(target),AFTER),"wrong published bytes");
            }catch(IOException refused){
                require(c!=Case.RELEASE&&c!=Case.NEW_TARGET,"held release was not retried: "+refused);
                require(calls.get()==(c==Case.PERMANENT?10:1),"refused move had wrong number of attempts");
                if(c==Case.UNCERTAIN){
                    require(Files.notExists(staged)&&Arrays.equals(Files.readAllBytes(target),AFTER),"partial move not preserved");
                }else{
                    require(Arrays.equals(Files.readAllBytes(staged),c==Case.CHANGED_SOURCE?OTHER:AFTER),"unknown stage changed again");
                    require(Arrays.equals(Files.readAllBytes(target),c==Case.CHANGED_TARGET?OTHER:BEFORE),"unknown target overwritten");
                }
            }
            require(Arrays.equals(Files.readAllBytes(backup),new byte[]{5}),"backup consumed by retry");
        }finally{Files.setPosixFilePermissions(dir,mode);}
    }

    private static void restrict(Path dir)throws IOException{
        Files.setPosixFilePermissions(dir,PosixFilePermissions.fromString("r-x------"));
    }
    private static void rename(Path from,Path to)throws IOException{
        Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
