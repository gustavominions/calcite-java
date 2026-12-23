package calcite.runtime;

import calcite.wire.MinecraftProtocol;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-2930, with the Java whole-owner phases. No per-tick snapshots are allocated. */
final class TickStallSnapshots implements AutoCloseable {
    static final long STALL_NS=5_000_000_000L,GAP_NS=60_000_000_000L;
    static final int BEFORE=100,KEPT=5,PHASES=5;
    private static final int RING=BEFORE+1,WIDTH=PHASES+1;
    private static final String[] PHASE_NAMES={"packets","global","world","barrier","finish","other"};
    private static final DateTimeFormatter STAMP=DateTimeFormatter.ofPattern("uuuu-MM-dd_HH.mm.ss",Locale.ROOT);
    private final Path folder;
    private final Clock clock;
    private final Consumer<String> report;
    private final long[] starts=new long[RING],totals=new long[RING],phases=new long[RING*WIDTH];
    private long tick,lastAttempt;
    private int next,count;
    private boolean attempted;
    private FutureTask<Written> pending;
    private long pendingNanos;

    TickStallSnapshots(Path folder,Clock clock,Consumer<String> report){
        this.folder=folder.toAbsolutePath().normalize();
        this.clock=Objects.requireNonNull(clock);
        this.report=Objects.requireNonNull(report);
    }

    /** Called only after a successful whole-owner tick. The caller's numeric buffer is borrowed. */
    void accepted(long started,long total,long[] measured){
        poll();
        starts[next]=started;totals[next]=total;
        int at=next*WIDTH;
        long sum=0;
        for(int i=0;i<PHASES;i++){
            phases[at+i]=measured[i];
            sum+=measured[i];
        }
        phases[at+PHASES]=Math.max(0,total-sum);
        next=(next+1)%RING;count=Math.min(RING,count+1);tick++;
        long over=started+total;
        if(total<STALL_NS||pending!=null||attempted&&over-lastAttempt<GAP_NS)return;
        attempted=true;lastAttempt=over;
        // Copy the ring only for a real snapshot. The writer never sees live world state.
        long[] began=new long[count],took=new long[count],parts=new long[count*WIDTH];
        for(int i=0;i<count;i++){
            int row=(next+RING-1-i)%RING;
            began[i]=starts[row];took[i]=totals[row];
            System.arraycopy(phases,row*WIDTH,parts,i*WIDTH,WIDTH);
        }
        var snapshot=new Snapshot(tick,STAMP.format(LocalDateTime.now(clock)),began,took,parts);
        pendingNanos=total;
        pending=new FutureTask<>(()->write(snapshot));
        Thread.ofPlatform().daemon().name("calcite-stall-writer").start(pending);
    }

    private record Snapshot(long tick,String stamp,long[] began,long[] took,long[] parts){}
    private record Written(String name,String problem){}
    private record Existing(Path path,FileTime modified,String name){}

    private Written write(Snapshot snapshot){
        Path output=null;
        try{
            var debug=directory(folder.resolve("debug"));
            var into=directory(debug.resolve("snapshots"));
            byte[] bytes=text(snapshot).getBytes(StandardCharsets.UTF_8);
            for(int suffix=1;;suffix++){
                String name="stall-"+snapshot.stamp+(suffix==1?"":"-"+suffix)+".txt";
                var candidate=into.resolve(name);
                FileChannel file;
                var options=Set.<java.nio.file.OpenOption>of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
                try{
                    file=Files.getFileStore(into).supportsFileAttributeView("posix")
                            ?FileChannel.open(candidate,options,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                            :FileChannel.open(candidate,options);
                }catch(FileAlreadyExistsException occupied){
                    if(suffix==Integer.MAX_VALUE)throw occupied;
                    continue;
                }
                output=candidate;
                try(file){
                    var buffer=ByteBuffer.wrap(bytes);
                    while(buffer.hasRemaining())if(file.write(buffer)<=0)throw new IOException("snapshot write made no progress");
                }
                prune(into,output);
                return new Written("debug/snapshots/"+name,null);
            }
        }catch(IOException|RuntimeException failure){
            if(output!=null)try{Files.deleteIfExists(output);}catch(IOException ignored){}
            return new Written(null,failure.getClass().getSimpleName());
        }
    }

    private static Path directory(Path path)throws IOException{
        try{Files.createDirectory(path);}catch(FileAlreadyExistsException exists){}
        if(!Files.isDirectory(path,NOFOLLOW_LINKS))throw new IOException("snapshot path is not a directory");
        return path;
    }

    private static void prune(Path directory,Path newest){
        // A failed retention is retried on the next successful write; never discard this snapshot.
        try(var stream=Files.newDirectoryStream(directory,"stall-*.txt")){
            var found=new ArrayList<Existing>();
            for(var entry:stream){
                if(entry.equals(newest))continue;
                var info=Files.readAttributes(entry,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(info.isRegularFile())found.add(new Existing(entry,info.lastModifiedTime(),entry.getFileName().toString()));
            }
            found.sort(Comparator.comparing(Existing::modified).thenComparingInt(e->e.name.length()).thenComparing(Existing::name));
            for(int i=0;i<found.size()+1-KEPT;i++){
                try{Files.deleteIfExists(found.get(i).path);}catch(IOException ignored){}
            }
        }catch(IOException|RuntimeException ignored){}
    }

    private static String text(Snapshot s){
        var out=new StringBuilder("Calcite snapshot of a long tick\n\nOne tick took ");
        out.append(ms(s.took[0])).append(" ms, and then the server went on. All times are in milliseconds.\n\n");
        out.append("== Server ==\n\nCalcite Java\nMinecraft: ").append(MinecraftProtocol.VERSION_NAME)
                .append("\nJava: ").append(Runtime.version().feature()).append("\n\n== The tick ==\n\nTick ")
                .append(s.tick).append(": ").append(ms(s.took[0])).append(" ms\n");
        // These are measured Java phases, not fabricated native fine-grained profiler parts.
        var order=new ArrayList<Integer>(WIDTH);
        for(int i=0;i<WIDTH;i++)if(s.parts[i]>=50_000)order.add(i);
        order.sort((a,b)->Long.compare(s.parts[b],s.parts[a]));
        for(int i:order)out.append(PHASE_NAMES[i]).append(": ").append(ms(s.parts[i])).append('\n');
        int before=s.took.length-1;
        if(before==0)return out.toString();
        out.append("It started ").append(ms(s.began[0]-s.began[1])).append(" ms after the tick before it did.\n\n")
                .append("== The ").append(before).append(" ticks before it ==\n\n")
                .append("`after` is time since the previous tick began; Java whole-owner phases include plugin work.\n\n");
        var heads=new String[WIDTH+3];heads[0]="tick";heads[1]="after";heads[2]="took";
        System.arraycopy(PHASE_NAMES,0,heads,3,WIDTH);
        row(out,heads,heads);
        for(int i=1;i<=before;i++){
            var cells=new String[heads.length];cells[0]="-"+i;cells[1]=i==before?"-":ms(s.began[i]-s.began[i+1]);
            cells[2]=ms(s.took[i]);
            for(int p=0;p<WIDTH;p++)cells[p+3]=ms(s.parts[i*WIDTH+p]);
            row(out,heads,cells);
        }
        return out.toString();
    }

    private static String ms(long nanos){return String.format(Locale.ROOT,"%.1f",nanos/1_000_000.0);}
    private static void row(StringBuilder out,String[] heads,String[] cells){
        for(int i=0;i<cells.length;i++){
            out.append(" ".repeat(Math.max(0,Math.max(8,heads[i].length())-cells[i].length())))
                    .append(cells[i]).append(i+1==cells.length?'\n':' ').append(i+1==cells.length?"":" ");
        }
    }

    void poll(){
        if(pending==null||!pending.isDone())return;
        finish(0);
    }

    private void finish(long wait){
        if(pending==null)return;
        try{
            var written=pending.get(wait,TimeUnit.NANOSECONDS);
            String prefix=String.format(Locale.ROOT,"One tick took %.1f s. That tick and the ones before it",pendingNanos/1_000_000_000.0);
            report.accept(written.problem==null?prefix+" are in "+written.name:prefix+" couldn't be saved: "+written.problem);
            pending=null;
        }catch(TimeoutException timeout){
            // A slow disk may not hold up stop past the native ten-second bound.
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
        }catch(java.util.concurrent.ExecutionException failure){
            report.accept("Long tick snapshot couldn't be saved: "+failure.getCause().getClass().getSimpleName());
            pending=null;
        }
    }

    @Override public void close(){finish(TimeUnit.SECONDS.toNanos(10));}
}
