package calcite.world;

// MIT Calcite plugin/packs.calx zip_folder/gather/zipped, CAL-3159 (#1747).
// Explicit local folder artifact; no plugin authority or network registration.
import calcite.plugin.CalciteV1ResourcePreview;
import calcite.wire.ResourcePackDownloads;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class LocalResourcePackBuilder {
    private LocalResourcePackBuilder(){}
    public static final int MAX_FILES=16384;
    private static final long LIMIT=ResourcePackDownloads.MAX_PACK_BYTES;
    private static final int PIECE=65536;
    private record Source(Path path,String name,BasicFileAttributes attrs){}
    public record Built(Path archive,long size,long rawBytes,int files,String sha1){}

    private static void realParents(Path path)throws IOException{
        for(Path p=path;p!=null;p=p.getParent())
            if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("expected a real directory: "+p);
    }
    private static BasicFileAttributes attrs(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())
                &&Objects.equals(a.fileKey(),b.fileKey());
    }
    private static boolean hidden(Path p){return p.getFileName().toString().startsWith(".");}
    private static String name(Path root,Path path){
        var result=new StringJoiner("/");
        for(Path part:root.relativize(path))result.add(part.toString());
        return result.toString();
    }

    /** Native gathers regular files, omits dot-prefixed entries, sorts
     * names and bounds actual aggregate uncompressed bytes before zipping. */
    private static List<Source> gather(Path root)throws IOException{
        var found=new ArrayList<Source>();
        long[] raw={0};
        Files.walkFileTree(root,new SimpleFileVisitor<Path>(){
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                if(!dir.equals(root)&&hidden(dir))return FileVisitResult.SKIP_SUBTREE;
                if(!a.isDirectory()||!Files.isDirectory(dir,NOFOLLOW_LINKS))
                    throw new IOException("pack folder is not a real directory: "+dir);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes a)throws IOException{
                if(hidden(file))return FileVisitResult.CONTINUE;
                if(!a.isRegularFile())throw new IOException("pack entry is a link or another special file: "+file);
                String name=name(root,file);
                if(CalciteV1ResourcePreview.nameFault(name).isPresent())
                    throw new IOException("invalid portable pack entry: "+name);
                if(found.size()>=MAX_FILES)throw new IOException("pack has over "+MAX_FILES+" files");
                if(a.size()<0||a.size()>LIMIT-raw[0])
                    throw new IOException("the pack's files are over "+LIMIT+" bytes together");
                raw[0]+=a.size();found.add(new Source(file,name,a));
                return FileVisitResult.CONTINUE;
            }
        });
        found.sort(Comparator.comparing(Source::name));
        validateNames(found);
        return List.copyOf(found);
    }
    private static void validateNames(List<Source> sources)throws IOException{
        var seen=new HashSet<String>();var folders=new HashMap<String,String>();boolean meta=false;
        for(Source source:sources){
            String name=source.name();String lower=name.toLowerCase(Locale.ROOT);
            if(!seen.add(lower))throw new IOException("two pack entries share a name when case is ignored");
            for(int slash=name.indexOf('/');slash>=0;slash=name.indexOf('/',slash+1)){
                String folder=name.substring(0,slash);
                String prior=folders.putIfAbsent(folder.toLowerCase(Locale.ROOT),folder);
                if(prior!=null&&!prior.equals(folder))throw new IOException("two pack folders share a name when case is ignored");
            }
            if(name.equals("pack.mcmeta"))meta=true;
        }
        for(String lower:seen)if(folders.containsKey(lower))throw new IOException("pack entry is also a folder when case is ignored");
        if(!meta)throw new IOException("there's no pack.mcmeta at the root of the pack");
    }

    /** Output ceiling includes headers, compressed assets and central directory. */
    private static final class BoundedSink extends FilterOutputStream{
        long count;
        BoundedSink(OutputStream target){super(target);}
        private void room(int n)throws IOException{
            if(n<0||n>LIMIT-count)throw new IOException("the zipped pack is over "+LIMIT+" bytes");
        }
        @Override public void write(int value)throws IOException{room(1);out.write(value);count++;}
        @Override public void write(byte[] b,int off,int n)throws IOException{room(n);out.write(b,off,n);count+=n;}
    }

    /** Explicit real local directory to new real caller-owned output path.
     * Existing files never replaced, output not automatically served. */
    public static Built build(Path directory,Path destination)throws IOException{
        Path root=Objects.requireNonNull(directory).toAbsolutePath().normalize();
        Path target=Objects.requireNonNull(destination).toAbsolutePath().normalize(),parent=target.getParent();
        if(parent==null||target.getFileName()==null||!target.getFileName().toString().endsWith(".zip")
                ||target.startsWith(root))
            throw new IOException("pack output must be a new ZIP outside its input folder");
        realParents(root);realParents(parent);
        if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists: "+target);
        var sources=gather(root);
        long raw=0;for(Source source:sources)raw+=source.attrs().size();
        Path stage=Files.createTempFile(parent,".calcite-resource-",".pending");
        try{
            final MessageDigest digest;
            try{digest=MessageDigest.getInstance("SHA-1");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
            long packed;
            try(var file=Files.newOutputStream(stage,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,NOFOLLOW_LINKS);
                var sink=new BoundedSink(new DigestOutputStream(file,digest));
                var zip=new ZipOutputStream(sink,java.nio.charset.StandardCharsets.UTF_8)){
                byte[] buffer=new byte[PIECE];
                for(Source source:sources){
                    realParents(source.path().getParent());
                    if(!same(source.attrs(),attrs(source.path())))throw new IOException("pack source changed before read: "+source.name());
                    var entry=new ZipEntry(source.name());entry.setTimeLocal(LocalDateTime.of(1980,1,2,0,0));
                    zip.putNextEntry(entry);
                    long count=0;
                    try(var in=Files.newInputStream(source.path(),StandardOpenOption.READ,NOFOLLOW_LINKS)){
                        while(count<source.attrs().size()){
                            int n=in.read(buffer,0,(int)Math.min(buffer.length,source.attrs().size()-count));
                            if(n<=0)throw new IOException("truncated pack source: "+source.name());
                            zip.write(buffer,0,n);count+=n;
                        }
                        if(in.read()!=-1)throw new IOException("pack source grew while reading: "+source.name());
                    }
                    realParents(source.path().getParent());
                    if(!same(source.attrs(),attrs(source.path())))throw new IOException("pack source changed while reading: "+source.name());
                    zip.closeEntry();
                }
                zip.finish();zip.flush();packed=sink.count;
            }
            if(Files.size(stage)!=packed||packed>LIMIT)throw new IOException("staged pack size changed");
            try(var file=FileChannel.open(stage,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){file.force(true);}
            realParents(parent);
            if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists: "+target);
            // Same-parent complete private inode, published atomically
            // without replacement. A plain Unix rename can replace a
            // competing file created after a no-replace existence check.
            // A provider without hardlink support fails closed instead.
            try{Files.createLink(target,stage);}
            catch(UnsupportedOperationException unsupported){
                throw new IOException("pack output requires no-replace local file publication",unsupported);
            }
            Files.delete(stage);
            RescueFilesystem.syncDirectory(parent);
            return new Built(target,packed,raw,sources.size(),HexFormat.of().formatHex(digest.digest()));
        } finally {Files.deleteIfExists(stage);}
    }

    public static int run(String[] args){
        if(args.length!=3){System.err.println("Usage: --pack-resource-folder LOCAL_FOLDER NEW_LOCAL_ZIP");return 2;}
        try{
            var made=build(Path.of(args[1]),Path.of(args[2]));
            System.out.printf(Locale.ROOT,"Local resource pack: %d files / %d raw bytes / %d ZIP bytes / SHA-1 %s%n",
                    made.files(),made.rawBytes(),made.size(),made.sha1());
            return 0;
        }catch(IOException|IllegalArgumentException invalid){
            System.err.println("Local resource pack refused: "+invalid.getMessage());return 1;
        }
    }
}
