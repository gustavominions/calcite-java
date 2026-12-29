package calcite.world;

// MIT Calcite plugin/resource_assets.calx snapshot(Kind.Bundle).
import calcite.plugin.LegacyBundle;
import calcite.wire.ResourcePackDownloads;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read-only explicit pinned bundle. Its bytes are copied and hashed once to a
 * private local snapshot, selected assets inflated once to a flat private spool,
 * and original ZIP copy discarded. No executable is mapped/read as code and
 * no archive name is resolved to an output filesystem path. */
final class LocalBundleAssetSnapshot {
    private LocalBundleAssetSnapshot(){}
    private static final int PIECE=65536,MAX_FILES=16384;
    static final long TOTAL_SPOOL=2*ResourcePackDownloads.MAX_PACK_BYTES;
    record Asset(String name,long offset,int size,long crc){}
    record Captured(Path spool,BasicFileAttributes pin,List<Asset> assets,Set<String> excluded,long raw){}
    static final class Spools implements AutoCloseable{
        private Path directory;
        private long selected;
        Path directory()throws IOException{
            if(directory==null)directory=Files.createTempDirectory("calcite-asset-bundles-");
            return directory;
        }
        long remaining(){return TOTAL_SPOOL-selected;}
        void used(long bytes)throws IOException{
            if(bytes<0||bytes>remaining())throw new IOException("selected bundle asset spool exceeds local aggregate room");
            selected+=bytes;
        }
        @Override public void close(){
            if(directory==null)return;
            try(var files=Files.newDirectoryStream(directory)){
                for(Path file:files)Files.deleteIfExists(file);
            }catch(IOException failure){System.err.println("Local private bundle asset copy cleanup failed: "+failure.getMessage());}
            try{Files.deleteIfExists(directory);}catch(IOException failure){System.err.println("Local private bundle asset directory cleanup failed: "+failure.getMessage());}
        }
    }
    private static BasicFileAttributes attrs(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return a.isRegularFile()&&b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    private static void parents(Path p)throws IOException{
        for(;p!=null;p=p.getParent())if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("asset bundle needs real directories: "+p);
    }
    private static void interrupted()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("local bundle assets interrupted");
    }
    private static void write(FileChannel out,ByteBuffer b)throws IOException{
        while(b.hasRemaining())if(out.write(b)<=0)throw new IOException("short private bundle asset spool write");
    }
    private static void pin(Path input,String expected,Path destination)throws IOException{
        parents(input.getParent());var before=attrs(input);
        if(!before.isRegularFile()||before.size()>LegacyBundle.BUNDLE_MAX)throw new IOException("expected bounded real local .calcite bundle");
        MessageDigest sha;
        try{sha=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        var bytes=ByteBuffer.allocate(PIECE);long total=0;
        try(var in=FileChannel.open(input,StandardOpenOption.READ,NOFOLLOW_LINKS);
            var out=FileChannel.open(destination,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,NOFOLLOW_LINKS)){
            while(total<before.size()){
                interrupted();bytes.clear().limit((int)Math.min(bytes.capacity(),before.size()-total));
                int n=in.read(bytes);if(n<=0)throw new IOException("truncated selected local bundle");
                total+=n;sha.update(bytes.array(),0,n);write(out,bytes.flip());
            }
            if(in.size()!=total||out.size()!=total)throw new IOException("selected local bundle changed size");
        }
        parents(input.getParent());
        if(!same(before,attrs(input))||!expected.equals(HexFormat.of().formatHex(sha.digest())))
            throw new IOException("selected local bundle SHA-256 differs from pin");
    }

    static Captured capture(Path input,String expected,String id,Spools spools)throws IOException{
        if(input.getFileName()==null||!input.getFileName().toString().endsWith(".calcite"))throw new IOException("expected explicit pinned .calcite bundle");
        var directory=spools.directory();Path copy=Files.createTempFile(directory,"bundle-",".calcite");
        try{
            pin(input,expected,copy);
            var checked=LegacyBundle.inspect(copy);
            LocalAssetManifest.Metadata manifest=LocalAssetManifest.inspect(checked.manifest());
            if(!manifest.id().equals(id))throw new IOException("local asset manifest requires matching literal id, version and api_version");
            Set<String> excluded=manifest.directory().pageFiles();
            // Native Bundle.artifact.assets follows archive record order; unlike
            // loose source trees it isn't sorted before recording conflicts.
            var known=new HashSet<String>(checked.assetEntries());var selected=new ArrayList<ZipEntry>();long total=0;
            Path spool=Files.createTempFile(directory,"assets-",".raw");var captured=new ArrayList<Asset>();
            try(var zip=new ZipFile(copy.toFile(),UTF_8)){
                var entries=zip.entries();
                while(entries.hasMoreElements()){
                    var entry=entries.nextElement();String name=entry.getName();
                    if(entry.isDirectory()||!known.remove(name))continue;
                    if(name.indexOf('/',"assets/".length())<0||excluded.contains(name))continue;
                    if(selected.size()>=MAX_FILES)throw new IOException("asset snapshot has over "+MAX_FILES+" files");
                    if(entry.getSize()<0||entry.getSize()>LegacyBundle.ENTRY_MAX||entry.getSize()>ResourcePackDownloads.MAX_PACK_BYTES-total)
                        throw new IOException("resource pack assets exceed native raw limit");
                    total+=entry.getSize();selected.add(entry);
                }
                if(!known.isEmpty())throw new IOException("selected bundle changed its asset directory");
                spools.used(total);byte[] data=new byte[PIECE];long at=0;
                try(var out=FileChannel.open(spool,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){
                    for(ZipEntry entry:selected){
                        interrupted();int size=Math.toIntExact(entry.getSize());var crc=new CRC32();long wrote=0;
                        try(var in=zip.getInputStream(entry)){
                            while(wrote<size){
                                interrupted();int n=in.read(data,0,(int)Math.min(data.length,size-wrote));
                                if(n<=0)throw new IOException("truncated selected asset: "+entry.getName());
                                crc.update(data,0,n);write(out,ByteBuffer.wrap(data,0,n));wrote+=n;
                            }
                            if(in.read()!=-1)throw new IOException("selected asset exceeds declared extent: "+entry.getName());
                        }
                        if(crc.getValue()!=entry.getCrc())throw new IOException("selected asset CRC differs: "+entry.getName());
                        captured.add(new Asset(entry.getName(),at,size,crc.getValue()));at+=size;
                    }
                    if(out.size()!=total||at!=total)throw new IOException("selected bundle asset spool extent mismatch");
                }
            }
            return new Captured(spool,attrs(spool),List.copyOf(captured),excluded,total);
        }finally{Files.deleteIfExists(copy);}
    }
}
