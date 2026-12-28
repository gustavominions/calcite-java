package calcite;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Separate opt-in holder guard. The actual tick watchdog remains independent.
 * A fresh owned busy receipt has a fixed native 150-second grace, never a
 * caller-provided duration. The next fresh beat immediately ends it. */
final class LocalSaveHangGuard {
    static final String MARKER="heartbeat";
    static final long SAVE_GRACE=TimeUnit.SECONDS.toNanos(150);
    private final long normal;
    private long sequence,last,busyAt;
    private boolean active,busy;
    LocalSaveHangGuard(int seconds){
        if(seconds<1||seconds>3600)throw new IllegalArgumentException("invalid local hang duration");
        normal=TimeUnit.SECONDS.toNanos(seconds);
    }
    void observe(long next,boolean saving,long now){
        if(next<=sequence)return;
        sequence=next;active=true;
        if(saving){
            if(!busy){busyAt=now;busy=true;}
        }else{busy=false;last=now;}
    }
    boolean expired(long now){return active&&(busy?now-busyAt>=SAVE_GRACE:now-last>=normal);}
    void read(Path path,String nonce,long now)throws IOException{
        if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>128)return;
        byte[] bytes;
        try(var in=Files.newInputStream(path,NOFOLLOW_LINKS)){bytes=in.readNBytes(129);}
        if(bytes.length>128)return;
        String raw=new String(bytes,StandardCharsets.US_ASCII);
        String[] parts=raw.split("\n",-1);
        if(parts.length!=4||!parts[0].equals(nonce)||!parts[3].isEmpty())return;
        if(!parts[2].equals("beat")&&!parts[2].equals("busy"))return;
        try{observe(Long.parseLong(parts[1]),parts[2].equals("busy"),now);}
        catch(NumberFormatException malformed){/* untrusted/outdated marker */}
    }
}
