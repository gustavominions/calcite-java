package calcite.world;

import calcite.config.OrderedProperties;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3272 native setting edit, only through the explicit local holder. No updater network or executable action. */
public final class ReleaseChannelOwner implements AutoCloseable {
    private static final String KEY="update-channel";
    private final Path file;
    private final String runningTag;
    private final LocalReleaseHandoff.Offer localOffer;
    private final Runnable requestLocalUpdate;
    private String setting;
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(16),r->{
        var t=new Thread(r,"local-release-channel");t.setDaemon(true);return t;
    });
    public ReleaseChannelOwner(Path file){this(file,null,null);}
    public ReleaseChannelOwner(Path file,LocalReleaseHandoff.Offer localOffer,Runnable requestLocalUpdate){
        if((localOffer==null)!=(requestLocalUpdate==null))throw new IllegalArgumentException("incomplete local release owner");
        this.localOffer=localOffer;this.requestLocalUpdate=requestLocalUpdate;
        this.file=file.toAbsolutePath().normalize();runningTag=WorldBuildRecord.runningIdentity().map(WorldBuildRecord.Identity::tag).orElse("");
        try{setting=ReleasePlan.setting(OrderedProperties.decode(snapshot(this.file).bytes).properties());}
        catch(IOException|IllegalArgumentException invalid){setting="auto";System.err.println("Local release channel settings unreadable; using auto.");}
    }
    /** Native exact last uncontinued key line, including CRLF and escaped trailing backslashes. */
    static String withSetting(String text,String value){
        var lines=text.split("\n",-1);int at=-1;boolean goesOn=false,open=false;
        for(int i=0;i<lines.length;i++){
            String line=lines[i].strip();boolean inside=goesOn,comment=!inside&&(line.startsWith("#")||line.startsWith("!"));
            String whole=lines[i].endsWith("\r")?lines[i].substring(0,lines[i].length()-1):lines[i];
            int slashes=0;while(slashes<whole.length()&&whole.charAt(whole.length()-1-slashes)=='\\')slashes++;
            goesOn=!comment&&(slashes&1)!=0;open=i+1==lines.length&&text.endsWith("\n")?inside:goesOn;
            if(inside||comment||!line.startsWith(KEY))continue;
            String after=line.substring(KEY.length());if(after.isEmpty()||" \t=:".indexOf(after.charAt(0))>=0)at=i;
        }
        if(at>=0){lines[at]=KEY+"="+value+(lines[at].endsWith("\r")?"\r":"");return String.join("\n",lines);}
        String end=text.contains("\r\n")?"\r\n":"\n",gap=text.isEmpty()||text.endsWith("\n")?"":end;
        return text+gap+(open?end:"")+KEY+"="+value+end;
    }
    private final java.util.concurrent.atomic.AtomicInteger outstanding=new java.util.concurrent.atomic.AtomicInteger();
    /** Do not sleep over an accepted local settings operation, including its
     * unpublished write or read-only response on the existing worker. */
    public boolean pending(){return outstanding.get()!=0;}
    public void submit(String command){
        if(!Set.of("update channel","update channel release","update channel nightly","update check","update local").contains(command))return;
        if((command.equals("update check")||command.equals("update local"))&&localOffer==null){System.err.println("No explicitly pinned local project successor; no update is run.");return;}
        outstanding.incrementAndGet();
        try{worker.execute(()->{try{follow(command);}finally{outstanding.decrementAndGet();}});}
        catch(RejectedExecutionException refused){outstanding.decrementAndGet();System.err.println("Local release channel request refused: worker busy or stopped.");}
    }
    private void follow(String command){
        if(command.equals("update check")||command.equals("update local")){
            try{
                if(command.equals("update check"))System.out.println(localOffer.check(setting));
                else if(localOffer.accepts(setting)){requestLocalUpdate.run();System.out.println("Pinned local successor approved by current channel; requesting clean stop and new process.");}
                else System.err.println("Pinned local successor refused by current channel or forward-build guard; server remains running.");
            }catch(IOException|RuntimeException refused){System.err.println("Local update refused: "+refused.getMessage());}
            return;
        }
        if(command.equals("update channel")){
            String channel=ReleasePlan.channel(setting,runningTag).name().toLowerCase(Locale.ROOT);
            System.out.println("Local release channel: "+channel+" (setting="+setting+"). No automatic download or installation.");return;
        }
        setting=command.substring("update channel ".length());
        try{save(file,setting);System.out.println("Local release channel saved: "+setting+". No automatic download or installation.");}
        catch(IOException|RuntimeException failure){System.err.println("Local release channel selected: "+setting+"; settings write not confirmed: "+failure.getMessage());}
    }
    private record Snapshot(BasicFileAttributes attributes,byte[] bytes){}
    private static Snapshot snapshot(Path file)throws IOException{
        try{
            var attrs=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!attrs.isRegularFile()||attrs.size()>ReleasePlan.MAX_META_BYTES)throw new IOException("expected bounded regular calcite.properties");
            byte[] bytes;try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){bytes=in.readNBytes(ReleasePlan.MAX_META_BYTES+1);}
            if(bytes.length!=attrs.size()||bytes.length>ReleasePlan.MAX_META_BYTES)throw new IOException("settings changed while reading");
            var after=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!same(attrs,after))throw new IOException("settings changed while reading");return new Snapshot(attrs,bytes);
        }catch(NoSuchFileException absent){if(Files.exists(file,NOFOLLOW_LINKS))throw absent;return new Snapshot(null,new byte[0]);}
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return a==null||b==null?a==b:a.isRegularFile()&&b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    static void save(Path file,String setting)throws IOException{
        if(!setting.equals("release")&&!setting.equals("nightly"))throw new IllegalArgumentException("invalid update channel");
        file=file.toAbsolutePath().normalize();Path parent=file.getParent();if(!Files.isDirectory(parent,NOFOLLOW_LINKS))throw new IOException("settings parent is not a real directory");
        var before=snapshot(file);String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(before.bytes)).toString();
        byte[] next=withSetting(text,setting).getBytes(StandardCharsets.UTF_8);if(next.length>ReleasePlan.MAX_META_BYTES)throw new IOException("settings exceed byte budget");
        if(Arrays.equals(before.bytes,next))return;
        if(before.attributes!=null)try(var access=FileChannel.open(file,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){} // native writable target, no truncate
        var staged=Files.createTempFile(parent,".calcite-channel-",".part");
        try{
            if(before.attributes!=null&&Files.getFileAttributeView(file,PosixFileAttributeView.class,NOFOLLOW_LINKS)!=null)
                Files.setPosixFilePermissions(staged,Files.getPosixFilePermissions(file,NOFOLLOW_LINKS));
            try(var output=FileChannel.open(staged,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                var bytes=ByteBuffer.wrap(next);while(bytes.hasRemaining())output.write(bytes);output.force(true);
            }
            var latest=snapshot(file);if(!same(before.attributes,latest.attributes)||!Arrays.equals(before.bytes,latest.bytes))throw new IOException("settings changed before publication");
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("local release channel interrupted");
            if(before.attributes==null)Files.createLink(file,staged); // no overwrite of a newly created settings file
            else Files.move(staged,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            RescueFilesystem.syncDirectory(parent);
        }finally{Files.deleteIfExists(staged);}
    }
    @Override public void close(){worker.shutdown();try{if(!worker.awaitTermination(5,TimeUnit.SECONDS))worker.shutdownNow();}catch(InterruptedException interrupted){worker.shutdownNow();Thread.currentThread().interrupt();}}
}
