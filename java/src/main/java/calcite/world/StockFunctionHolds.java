package calcite.world;

import calcite.pack.ServerFunctions;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Bounded Java-specific function quarantine metadata, under the cold world lease.
 * Native quarantine is ID-only; this local subset also requires the reviewed source digest. */
final class StockFunctionHolds {
    static final String NAME="calcite-java-function-holds.tsv";
    private static final int MAX_BYTES=65536,MAX_ENTRIES=128;
    private StockFunctionHolds(){}
    private static void validate(String name,String digest)throws IOException{
        if(name.length()>384||!name.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")||!digest.matches("[0-9a-f]{64}"))
            throw new IOException("invalid exact function hold receipt");
    }
    private static byte[] read(Path file)throws IOException{
        try{
            if(!Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS).isRegularFile())
                throw new IOException("function holds metadata is not a regular file");
        }catch(NoSuchFileException absent){return null;}
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS)){
            var bytes=in.readNBytes(MAX_BYTES+1);
            if(bytes.length>MAX_BYTES)throw new IOException("function holds metadata exceeds limit");
            return bytes;
        }
    }
    private static TreeMap<String,String> parse(byte[] raw)throws IOException{
        var holds=new TreeMap<String,String>();
        if(raw==null)return holds;
        for(byte b:raw)if((b&0xff)>127)throw new IOException("function holds metadata is not ASCII");
        String text=new String(raw,StandardCharsets.US_ASCII);
        if(text.isEmpty())return holds;
        if(!text.endsWith("\n"))throw new IOException("incomplete function hold metadata");
        for(String row:text.substring(0,text.length()-1).split("\n",-1)){
            var fields=row.split("\t",-1);
            if(fields.length!=2)throw new IOException("invalid function hold row");
            validate(fields[0],fields[1]);
            if(holds.putIfAbsent(fields[0],fields[1])!=null||holds.size()>MAX_ENTRIES)
                throw new IOException("duplicate or excessive function holds");
        }
        return holds;
    }
    static ServerFunctions open(Path root,ServerFunctions catalog,String selection,boolean replay)throws IOException{
        Path file=root.resolve(NAME);
        byte[] original=read(file);
        var holds=parse(original);
        if(replay&&(!holds.isEmpty()||selection!=null))throw new IOException("function holds unavailable in recording/replay owner");
        if(selection!=null){
            int sep=selection.indexOf('=');
            if(sep<=0)throw new IOException("function hold expects ID=SHA256");
            String name=selection.substring(0,sep),digest=selection.substring(sep+1);
            validate(name,digest);
            if(!catalog.matches(name,digest))throw new IOException("selected function source does not match the current catalog");
            if(!digest.equals(holds.get(name))){
                holds.put(name,digest);
                if(holds.size()>MAX_ENTRIES)throw new IOException("function holds metadata capacity");
                StringBuilder rows=new StringBuilder();
                holds.forEach((id,sha)->rows.append(id).append('\t').append(sha).append('\n'));
                byte[] next=rows.toString().getBytes(StandardCharsets.US_ASCII);
                if(next.length>MAX_BYTES)throw new IOException("function holds exceed metadata limit");
                Path tmp=Files.createTempFile(root,".calcite-function-hold-",".tmp");
                try{
                    try(var channel=FileChannel.open(tmp,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                        var input=ByteBuffer.wrap(next);while(input.hasRemaining())channel.write(input);
                        channel.force(true);
                    }
                    if(!Arrays.equals(original,read(file)))throw new IOException("function holds metadata changed during publication");
                    Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    RescueFilesystem.syncDirectory(root);
                }finally{Files.deleteIfExists(tmp);}
            }
        }
        return holds.isEmpty()?catalog:catalog.withExactHolds(holds);
    }
}
