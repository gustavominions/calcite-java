package calcite.plugin;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Local CJP1 owner's deletion intent, not a native external storage provider.
 * CAL-3208: force the rename away from the live name before retiring the intent. */
final class PluginRecordTombstone {
    private static final String HEADER="calcite plugin records deletion v1\nsha256=";
    private static final String LIVE="records-v1.bin";
    private final Path dir,live,intent,gone;
    private final long limit;
    private PluginDataStore.DirectoryOwner directoryOwner;
    void bindDirectoryOwner(PluginDataStore.DirectoryOwner owner){directoryOwner=owner;}
    private void requireDirectoryOwner()throws IOException{if(directoryOwner!=null)directoryOwner.requireCurrent();}
    private boolean retiring; // last intent-name fence may need a retry in this owner
    PluginRecordTombstone(Path directory,long limit){
        dir=directory;this.limit=limit;live=dir.resolve(LIVE);
        intent=dir.resolve(LIVE+".delete");gone=dir.resolve(LIVE+".gone");
    }

    static void forceFile(Path path)throws IOException{
        try(var channel=FileChannel.open(path,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
    }
    static void forceDirectory(Path dir)throws IOException{
        try(var channel=FileChannel.open(dir,StandardOpenOption.READ,NOFOLLOW_LINKS)){channel.force(true);}
        catch(AccessDeniedException denied){
            // Match the existing Java Anvil directory fence policy. Windows
            // Java lacks a directory fsync, so no crash-durability claim there.
            if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")
                    ||!Files.isDirectory(dir,NOFOLLOW_LINKS))throw denied;
        }
    }

    String image()throws IOException{return digest(live);}
    String digest(Path file)throws IOException{
        requireDirectoryOwner();
        if(Files.notExists(file,NOFOLLOW_LINKS))return null;
        var prior=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!prior.isRegularFile()||prior.size()>limit)throw new IOException("invalid plugin-owned record image");
        try(var input=Files.newInputStream(file,NOFOLLOW_LINKS)){
            var sha=MessageDigest.getInstance("SHA-256");byte[] buf=new byte[8192];long total=0;
            for(int n;(n=input.read(buf))!=-1;){
                if((total+=n)>limit)throw new IOException("plugin record image exceeds limit");
                sha.update(buf,0,n);
            }
            var after=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!after.isRegularFile()||after.size()!=prior.size()||total!=prior.size()
                    ||!Objects.equals(prior.fileKey(),after.fileKey())||!prior.lastModifiedTime().equals(after.lastModifiedTime()))
                throw new IOException("plugin record image changed during fingerprint");
            requireDirectoryOwner();
            return HexFormat.of().formatHex(sha.digest());
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    void delete(String expected)throws IOException{
        recover();
        if(!Objects.equals(expected,image()))throw new IOException("plugin record image changed before deletion");
        if(expected==null){forceDirectory(dir);return;}
        byte[] marker=(HEADER+expected+"\n").getBytes(StandardCharsets.US_ASCII);
        Path staged=Files.createTempFile(dir,".records-delete-",".pending");
        try{
            Files.write(staged,marker,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
            forceFile(staged);
            if(!Files.notExists(intent,NOFOLLOW_LINKS)||!expected.equals(image()))
                throw new IOException("plugin record deletion before-image changed");
            requireDirectoryOwner();
            Files.move(staged,intent,StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(dir); // intent precedes first destructive change
        }finally{requireDirectoryOwner();Files.deleteIfExists(staged);}
        recover();
    }

    boolean recoverPending()throws IOException{
        boolean pending=retiring||!Files.notExists(intent,NOFOLLOW_LINKS);
        recover();return pending;
    }

    void recover()throws IOException{
        requireDirectoryOwner();
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("invalid plugin state directory");
        if(Files.notExists(intent,NOFOLLOW_LINKS)){
            if(!Files.notExists(gone,NOFOLLOW_LINKS))throw new IOException("unowned plugin deletion aside");
            if(retiring){forceDirectory(dir);retiring=false;}
            return;
        }
        int size=HEADER.length()+65;
        if(!Files.isRegularFile(intent,NOFOLLOW_LINKS)||Files.size(intent)!=size)
            throw new IOException("invalid plugin deletion intent");
        byte[] mark;
        try(var in=Files.newInputStream(intent,NOFOLLOW_LINKS)){mark=in.readNBytes(size+1);}
        String text=new String(mark,StandardCharsets.US_ASCII);
        if(mark.length!=size||!text.startsWith(HEADER)||!text.endsWith("\n"))
            throw new IOException("invalid plugin deletion intent");
        String expected=text.substring(HEADER.length(),text.length()-1);
        if(!expected.matches("[a-f0-9]{64}"))throw new IOException("invalid plugin deletion fingerprint");
        forceFile(intent);forceDirectory(dir); // a cold visible intent must be known durable before applying it
        String current=digest(live),aside=digest(gone);
        if(current!=null){
            if(aside!=null||!current.equals(expected))throw new IOException("plugin deletion conflicts with current data");
            // Never replace an existing independent aside.
            var identity=Files.readAttributes(live,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS).fileKey();
            requireDirectoryOwner();
            Files.move(live,gone,StandardCopyOption.ATOMIC_MOVE);
            var moved=Files.readAttributes(gone,java.nio.file.attribute.BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!moved.isRegularFile()||!Objects.equals(identity,moved.fileKey()))
                throw new IOException("plugin deletion moved a different physical record image");
            forceDirectory(dir); // live name is durably gone, only then retire
            aside=digest(gone);
        }
        if(aside!=null){
            if(!aside.equals(expected)||!Files.notExists(live,NOFOLLOW_LINKS))
                throw new IOException("plugin deletion aside differs from intent");
            requireDirectoryOwner();
            Files.delete(gone);
        }
        forceDirectory(dir);
        if(!Files.notExists(live,NOFOLLOW_LINKS)||!Files.notExists(gone,NOFOLLOW_LINKS))
            throw new IOException("plugin deletion was not complete");
        byte[] latest;
        try(var in=Files.newInputStream(intent,NOFOLLOW_LINKS)){latest=in.readNBytes(size+1);}
        if(!java.util.Arrays.equals(mark,latest))throw new IOException("plugin deletion intent changed");
        retiring=true;
        requireDirectoryOwner();
        Files.delete(intent);
        forceDirectory(dir);retiring=false;
    }
}
