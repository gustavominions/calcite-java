package calcite.world;

// MIT Calcite plugin/packs.calx zip_folder/gather/zipped, CAL-3159 (#1747).
// Explicit local folder artifact; no plugin authority or network registration.
import calcite.plugin.CalciteV1ResourcePreview;
import calcite.wire.ResourcePackDownloads;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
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
    private record Entry(String name,long offset,int size){}
    @FunctionalInterface private interface Content {void write(ZipOutputStream zip,byte[] buffer)throws IOException;}
    @FunctionalInterface private interface Witness {void verify()throws IOException;}
    private record Asset(String name,long size,Content content){}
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
        validateNames(found.stream().map(Source::name).toList());
        return List.copyOf(found);
    }
    private static void validateNames(List<String> names)throws IOException{
        var seen=new HashSet<String>();var folders=new HashMap<String,String>();boolean meta=false;
        for(String name:names){
            String lower=name.toLowerCase(Locale.ROOT);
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

    private static void interrupted()throws InterruptedIOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("local resource pack build cancelled");
    }
    private static Path target(Path input,Path destination)throws IOException{
        Path target=Objects.requireNonNull(destination).toAbsolutePath().normalize(),parent=target.getParent();
        if(parent==null||target.getFileName()==null||!target.getFileName().toString().endsWith(".zip")||target.startsWith(input))
            throw new IOException("pack output must be a new ZIP outside its input folder");
        realParents(parent);if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists: "+target);return target;
    }
    /** Explicit real local directory to new real caller-owned output path. */
    public static Built build(Path directory,Path destination)throws IOException{
        Path root=Objects.requireNonNull(directory).toAbsolutePath().normalize();realParents(root);
        Path target=target(root,destination);var sources=gather(root);var assets=new ArrayList<Asset>(sources.size());
        for(var source:sources)assets.add(new Asset(source.name(),source.attrs().size(),(zip,buffer)->{
            realParents(source.path().getParent());
            if(!same(source.attrs(),attrs(source.path())))throw new IOException("pack source changed before read: "+source.name());
            long count=0;
            try(var in=Files.newInputStream(source.path(),StandardOpenOption.READ,NOFOLLOW_LINKS)){
                while(count<source.attrs().size()){
                    interrupted();int n=in.read(buffer,0,(int)Math.min(buffer.length,source.attrs().size()-count));
                    if(n<=0)throw new IOException("truncated pack source: "+source.name());zip.write(buffer,0,n);count+=n;
                }
                if(in.read()!=-1)throw new IOException("pack source grew while reading: "+source.name());
            }
            realParents(source.path().getParent());
            if(!same(source.attrs(),attrs(source.path())))throw new IOException("pack source changed while reading: "+source.name());
        }));
        return emit(target,assets,()->realParents(root));
    }

    // Native PACK_SOURCE_ENTRIES is encode_any(Tag.Compound): root type 10, each named tag
    // type 7 with a short name length, signed big-endian array length, bytes and root end 0.
    // Index only the entry offsets and names. No 250 MiB NBT/Zip copy in heap, no file extraction.
    private static final class EntryCursor {
        final FileChannel channel;final long end;final ByteBuffer block=ByteBuffer.allocate(PIECE);
        long at,base=-1;int held;
        EntryCursor(FileChannel channel,long end){this.channel=channel;this.end=end;}
        int next()throws IOException{
            if(at>=end)throw new IOException("truncated pack entries compound");
            if(at<base||at-base>=held){interrupted();base=at;block.clear();block.limit((int)Math.min(PIECE,end-at));
                held=channel.read(block,at);if(held<=0)throw new IOException("truncated pack entries compound");}
            return Byte.toUnsignedInt(block.array()[(int)(at++-base)]);
        }
        int shortWord()throws IOException{return next()<<8|next();}
        int intWord()throws IOException{return next()<<24|next()<<16|next()<<8|next();}
        void skip(long size)throws IOException{if(size<0||size>end-at)throw new IOException("truncated pack entry bytes");at+=size;}
    }
    private static List<Entry> entryIndex(FileChannel channel,long size)throws IOException{
        var cursor=new EntryCursor(channel,size);var entries=new ArrayList<Entry>();long raw=0;
        if(cursor.next()!=10)throw new IOException("the pack entries aren't an NBT compound");
        for(;;){
            int type=cursor.next();if(type==0)break;
            if(type!=7)throw new IOException("pack entry isn't a byte array");
            if(entries.size()>=MAX_FILES)throw new IOException("pack has over "+MAX_FILES+" files");
            int length=cursor.shortWord();if(length<1||length>200)throw new IOException("invalid portable pack entry name length");
            char[] nameBytes=new char[length];for(int i=0;i<length;i++){
                int b=cursor.next();if(b>=128)throw new IOException("invalid portable pack entry name");nameBytes[i]=(char)b;
            }
            String name=new String(nameBytes);
            if(name.endsWith("/")||CalciteV1ResourcePreview.nameFault(name).isPresent())throw new IOException("invalid portable pack entry: "+name);
            int bytes=cursor.intWord();if(bytes<0||bytes>LIMIT-raw)throw new IOException("the pack's files are over "+LIMIT+" bytes together");
            long offset=cursor.at;cursor.skip(bytes);raw+=bytes;entries.add(new Entry(name,offset,bytes));
        }
        if(cursor.at!=size)throw new IOException("trailing bytes in pack entries compound");
        entries.sort(Comparator.comparing(Entry::name));validateNames(entries.stream().map(Entry::name).toList());return List.copyOf(entries);
    }
    /** Explicit real local native unnamed-NBT entries file to a new ZIP. Neither extracting to
     * the filesystem nor allocating the full aggregate array is necessary. */
    public static Built buildEntries(Path entries,Path destination)throws IOException{
        Path source=Objects.requireNonNull(entries).toAbsolutePath().normalize();realParents(source.getParent());
        Path target=target(source,destination);var before=attrs(source);
        // The native async entries request itself is bounded to MAX_PACK, including its NBT
        // field headers. Folder sources separately bound aggregate raw file bytes to MAX_PACK.
        if(!before.isRegularFile()||before.size()>LIMIT)throw new IOException("pack entries require a real file of at most "+LIMIT+" encoded bytes");
        try(var channel=FileChannel.open(source,StandardOpenOption.READ,NOFOLLOW_LINKS)){
            if(!same(before,attrs(source))||channel.size()!=before.size())throw new IOException("pack entries source changed before indexing");
            var indexed=entryIndex(channel,before.size());var assets=new ArrayList<Asset>(indexed.size());
            for(var entry:indexed)assets.add(new Asset(entry.name,entry.size,(zip,buffer)->{
                var bytes=ByteBuffer.wrap(buffer);long at=entry.offset,end=at+entry.size;
                while(at<end){interrupted();bytes.clear();bytes.limit((int)Math.min(buffer.length,end-at));
                    int n=channel.read(bytes,at);if(n<=0)throw new IOException("truncated pack entry: "+entry.name);zip.write(buffer,0,n);at+=n;}
            }));
            return emit(target,assets,()->{
                realParents(source.getParent());if(!same(before,attrs(source))||channel.size()!=before.size())throw new IOException("pack entries source changed while reading");
            });
        }
    }
    private static Built emit(Path target,List<Asset> assets,Witness witness)throws IOException{
        Path parent=target.getParent();long raw=0;for(Asset asset:assets)raw+=asset.size;
        Path stage=Files.createTempFile(parent,".calcite-resource-",".pending");
        try{
            final MessageDigest digest;
            try{digest=MessageDigest.getInstance("SHA-1");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
            long packed;
            try(var file=Files.newOutputStream(stage,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,NOFOLLOW_LINKS);
                var sink=new BoundedSink(new DigestOutputStream(file,digest));
                var zip=new ZipOutputStream(sink,java.nio.charset.StandardCharsets.UTF_8)){
                byte[] buffer=new byte[PIECE];
                for(Asset asset:assets){interrupted();var entry=new ZipEntry(asset.name);entry.setTimeLocal(LocalDateTime.of(1980,1,2,0,0));
                    zip.putNextEntry(entry);asset.content.write(zip,buffer);zip.closeEntry();}
                zip.finish();zip.flush();packed=sink.count;
            }
            interrupted();witness.verify();
            if(Files.size(stage)!=packed||packed>LIMIT)throw new IOException("staged pack size changed");
            try(var file=FileChannel.open(stage,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){file.force(true);}
            realParents(parent);if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists: "+target);
            try{Files.createLink(target,stage);}catch(UnsupportedOperationException unsupported){throw new IOException("pack output requires no-replace local file publication",unsupported);}
            Files.delete(stage);RescueFilesystem.syncDirectory(parent);
            return new Built(target,packed,raw,assets.size(),HexFormat.of().formatHex(digest.digest()));
        }finally{Files.deleteIfExists(stage);}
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
