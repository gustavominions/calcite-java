package calcite.wire;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** CAL-3159: actual owner-side publication of verified local ZIP files, including stock client ceiling. */
public final class ResourcePackSizeBoundaryTest {
    private static final long LIMIT=262_144_000;
    private static final byte[] ZERO=new byte[65_536];
    private static final byte[] META="{\"pack\":{\"description\":\"fixture\",\"min_format\":[104,0],\"max_format\":[104,0]}}".getBytes(StandardCharsets.UTF_8);
    private static final String ASSET="assets/fixture/textures/large.bin";

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resource-pack-cap");
        try(var downloads=new ResourcePackDownloads("/packs/")){
            var probe=root.resolve("probe.zip");
            archive(probe,0);
            long frame=Files.size(probe);
            Files.delete(probe);

            Path exact=root.resolve("exact.zip"),over=root.resolve("over.zip");
            archive(exact,LIMIT-frame);
            archive(over,LIMIT-frame+1);
            require(Files.size(exact)==LIMIT&&Files.size(over)==LIMIT+1,"ZIP fixture sizes");
            verify(exact,LIMIT-frame);
            verify(over,LIMIT-frame+1);

            var expected=sha1(exact);
            var seen=downloads.publish(exact,"owner pack.zip");
            require(seen.equals(expected),"exact local content address");
            try{
                downloads.publish(over,"owner pack.zip");
                throw new AssertionError("oversized actual ZIP was published");
            }catch(IOException expectedRefusal){
                require(expectedRefusal.getMessage().contains("262144000"),"wrong refusal: "+expectedRefusal);
            }
            require(downloads.withdraw(seen),"oversized refusal retired the prior publication");
            System.out.println("Valid sparse ZIP: "+LIMIT+" bytes accepted, "+(LIMIT+1)+" rejected; SHA-1 "+seen+"; previous publication retained.");
        }finally{
            try(var files=Files.walk(root)){
                for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);
            }
        }
    }

    private static String sha1(Path path)throws Exception{
        var digest=MessageDigest.getInstance("SHA-1");
        try(var stream=new DigestInputStream(Files.newInputStream(path),digest)){
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void verify(Path path,long payload)throws IOException{
        try(var zip=new ZipFile(path.toFile(),StandardCharsets.UTF_8)){
            require(zip.size()==2,"not two real ZIP entries");
            try(var in=zip.getInputStream(zip.getEntry("pack.mcmeta"))){
                require(Arrays.equals(META,in.readAllBytes()),"pack metadata bytes");
            }
            var entry=zip.getEntry(ASSET);
            require(entry.getSize()==payload&&entry.getCompressedSize()==payload,"STORED asset size");
            var crc=new CRC32();long count=0;
            try(var in=zip.getInputStream(entry)){
                var buf=new byte[ZERO.length];int n;
                while((n=in.read(buf))>=0){
                    if(n==0)continue;
                    require(Arrays.mismatch(buf,0,n,ZERO,0,n)==-1,"sparse asset content isn't zero");
                    crc.update(buf,0,n);count+=n;
                }
            }
            require(count==payload&&crc.getValue()==entry.getCrc(),"actual asset CRC/length");
        }
    }

    private static void archive(Path path,long payload)throws IOException{
        var crc=new CRC32();
        for(long left=payload;left>0;){
            int n=(int)Math.min(left,ZERO.length);crc.update(ZERO,0,n);left-=n;
        }
        try(var out=new ZipOutputStream(new SparseSink(path))){
            var metaCrc=new CRC32();metaCrc.update(META);
            out.putNextEntry(entry("pack.mcmeta",META.length,metaCrc.getValue()));
            out.write(META);out.closeEntry();
            out.putNextEntry(entry(ASSET,payload,crc.getValue()));
            for(long left=payload;left>0;){
                int n=(int)Math.min(left,ZERO.length);out.write(ZERO,0,n);left-=n;
            }
            out.closeEntry();
        }
    }

    private static ZipEntry entry(String name,long length,long crc){
        var out=new ZipEntry(name);
        out.setMethod(ZipEntry.STORED);out.setTimeLocal(LocalDateTime.of(1980,1,2,0,0));
        out.setSize(length);out.setCompressedSize(length);out.setCrc(crc);
        return out;
    }

    /** Skip only verified zero ranges. ZIP headers and central directory are physically written;
     * holes are ordinary zero-valued bytes when the real archive is read. */
    private static final class SparseSink extends OutputStream{
        final FileChannel channel;
        SparseSink(Path path)throws IOException{channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);}
        @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
        @Override public void write(byte[] data,int start,int len)throws IOException{
            if(len>=4096&&len<=ZERO.length&&Arrays.mismatch(data,start,start+len,ZERO,0,len)==-1){
                channel.position(channel.position()+len);return;
            }
            var buffer=ByteBuffer.wrap(data,start,len);
            while(buffer.hasRemaining())channel.write(buffer);
        }
        @Override public void close()throws IOException{channel.close();}
    }
    private static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
}
