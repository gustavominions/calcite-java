package calcite.world;

// MIT Calcite plugin/pack.calx and directory_inspect.calx canonical ZIP32 shape (#1833).
import calcite.plugin.CalciteV1ResourcePreview;
import calcite.plugin.LegacyBundle;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Explicit local plugin folder to a new canonical-shape .calcite file.
 * No loader execution, directory service, network or upload authority. */
public final class LocalPluginBundleBuilder {
    private LocalPluginBundleBuilder(){}
    public static final int FILES_MAX=65534, DIRECTORY_FILES_MAX=8192, DIRECTORY_MANIFEST_MAX=16384;
    public static final long DIRECTORY_BYTES_MAX=134217728L;
    private static final int PIECE=65536;
    private static final List<String> ROOT_FILES=List.of("plugin.toml","plugin.wasm","pack.mcmeta");
    private static final List<String> ROOT_FOLDERS=List.of("native","src","data","assets");
    public enum Warning { FILES, SIZE, UNPACKED, MANIFEST, PACK_META }
    public record Built(Path bundle,int files,long raw,long packed,String sha256,List<Warning> warnings) {}
    private record Source(Path path,String name,BasicFileAttributes attrs) {}
    record Row(byte[] name,int method,long crc,long packed,long size,long offset) {}

    public static List<Warning> warnings(int files,long packed,long raw,long manifest,long packMeta) {
        var out=new ArrayList<Warning>(5);
        if(files>DIRECTORY_FILES_MAX)out.add(Warning.FILES);
        if(packed>DIRECTORY_BYTES_MAX)out.add(Warning.SIZE);
        if(raw>DIRECTORY_BYTES_MAX)out.add(Warning.UNPACKED);
        if(manifest>DIRECTORY_MANIFEST_MAX)out.add(Warning.MANIFEST);
        if(packMeta>DIRECTORY_MANIFEST_MAX)out.add(Warning.PACK_META);
        return List.copyOf(out);
    }
    private static void parents(Path path)throws IOException{
        for(Path p=path;p!=null;p=p.getParent())
            if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("expected a real directory: "+p);
    }
    private static BasicFileAttributes attrs(Path path)throws IOException{
        return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
    }
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    private static long max(String name){
        return name.equals("plugin.toml")||name.equals("pack.mcmeta")?LegacyBundle.MANIFEST_MAX:LegacyBundle.ENTRY_MAX;
    }
    private static String entryName(Path root,Path p){
        StringJoiner n=new StringJoiner("/");for(Path part:root.relativize(p))n.add(part.toString());return n.toString();
    }
    private static boolean dot(Path p){return p.getFileName().toString().startsWith(".");}
    private static void add(Path root,Path path,BasicFileAttributes a,List<Source> found,long[] raw)throws IOException{
        String name=entryName(root,path);
        if(!a.isRegularFile())throw new IOException("bundle entry is not a regular file: "+name);
        if(CalciteV1ResourcePreview.nameFault(name).isPresent())throw new IOException("invalid portable bundle entry: "+name);
        if(name.startsWith("native/")&&(name.indexOf('/',7)>=0||!(name.endsWith(".so")||name.endsWith(".dll")||name.endsWith(".dylib"))))
            throw new IOException("not a native library directly in native/: "+name);
        if(found.size()>=FILES_MAX)throw new IOException("bundle has more than "+FILES_MAX+" files");
        if(a.size()<0||a.size()>max(name))throw new IOException("bundle entry exceeds "+max(name)+" bytes: "+name);
        if(a.size()>LegacyBundle.BUNDLE_MAX-raw[0])throw new IOException("bundle raw contents exceed 512 MiB");
        raw[0]+=a.size();found.add(new Source(path,name,a));
    }
    private static List<Source> gather(Path root,long[] raw)throws IOException{
        var found=new ArrayList<Source>();
        for(String name:ROOT_FILES){
            Path path=root.resolve(name);BasicFileAttributes attr;
            try{attr=attrs(path);}catch(NoSuchFileException absent){
                if(name.equals("plugin.toml"))throw new IOException("missing plugin.toml");continue;
            }
            add(root,path,attr,found,raw);
        }
        for(String folder:ROOT_FOLDERS){
            Path path=root.resolve(folder);BasicFileAttributes attr;
            try{attr=attrs(path);}catch(NoSuchFileException absent){continue;}
            if(!attr.isDirectory())throw new IOException("bundle top folder must be a real directory: "+folder);
            Files.walkFileTree(path,new SimpleFileVisitor<Path>(){
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                    if(dot(dir))return FileVisitResult.SKIP_SUBTREE;
                    if(!a.isDirectory()||!Files.isDirectory(dir,NOFOLLOW_LINKS))throw new IOException("not a real folder: "+dir);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f,BasicFileAttributes a)throws IOException{
                    if(!dot(f))add(root,f,a,found,raw);return FileVisitResult.CONTINUE;
                }
            });
        }
        found.sort(Comparator.comparing(Source::name));
        var seen=new HashSet<String>();var folders=new HashMap<String,String>();
        for(Source source:found){
            String n=source.name();String lower=n.toLowerCase(Locale.ROOT);
            if(!seen.add(lower))throw new IOException("bundle name clash ignoring case: "+n);
            for(int at=n.indexOf('/');at>=0;at=n.indexOf('/',at+1)){
                String f=n.substring(0,at);String prior=folders.putIfAbsent(f.toLowerCase(Locale.ROOT),f);
                if(prior!=null&&!prior.equals(f))throw new IOException("bundle folder case clash: "+f);
            }
        }
        for(String n:seen)if(folders.containsKey(n))throw new IOException("bundle file/folder clash: "+n);
        return List.copyOf(found);
    }

    // Preserve the original minimal literal-first packing path, including intentionally
    // incomplete manifests (packing is not acceptance). For a non-first id, admit
    // only the complete shared bounded typed family, never hunt for a later id in
    // unsupported syntax or permit native reserved namespaces.
    private static final Pattern ID=Pattern.compile("id\\s*=\\s*(?:\"([a-z][a-z0-9_-]{0,63})\"|'([a-z][a-z0-9_-]{0,63})')\\s*(?:#.*)?");
    private static void manifest(byte[] raw)throws IOException{
        String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
        String first=text.lines().map(String::strip).filter(l->!l.isEmpty()&&!l.startsWith("#")).findFirst().orElse("");
        var parsed=ID.matcher(first);
        String id;
        if(parsed.matches())id=parsed.group(1)!=null?parsed.group(1):parsed.group(2);
        else try{id=LocalAssetManifest.inspect(text).id();}
        catch(IOException refused){throw new IOException("local bundle requires a plain literal plugin id or complete ordinary typed manifest",refused);}
        if(id.equals("minecraft")||id.equals("calcite"))throw new IOException("reserved plugin id: "+id);
    }
    private static MessageDigest digest(){
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static ByteBuffer little(int n){return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);}
    private static void u16(ByteBuffer b,int v){b.putShort((short)v);}
    private static void u32(ByteBuffer b,long v){b.putInt((int)v);}
    static ByteBuffer local(Row e){
        var b=little(30+e.name.length);u32(b,0x04034b50);u16(b,20);u16(b,0x800);u16(b,e.method);
        u16(b,0);u16(b,33);u32(b,e.crc);u32(b,e.packed);u32(b,e.size);u16(b,e.name.length);u16(b,0);
        b.put(e.name).flip();return b;
    }
    static ByteBuffer central(Row e){
        var b=little(46+e.name.length);u32(b,0x02014b50);u16(b,0x314);u16(b,20);u16(b,0x800);u16(b,e.method);
        u16(b,0);u16(b,33);u32(b,e.crc);u32(b,e.packed);u32(b,e.size);u16(b,e.name.length);
        for(int i=0;i<4;i++)u16(b,0);u32(b,0x81A40000L);u32(b,e.offset);b.put(e.name).flip();return b;
    }
    static ByteBuffer end(int count,long size,long directory){
        var b=little(22);u32(b,0x06054b50);u16(b,0);u16(b,0);u16(b,count);u16(b,count);
        u32(b,size);u32(b,directory);u16(b,0);return b.flip();
    }
    private static void write(FileChannel file,ByteBuffer data)throws IOException{
        if(data.remaining()>LegacyBundle.BUNDLE_MAX-file.position())throw new IOException("bundle packed bytes exceed 512 MiB");
        while(data.hasRemaining())if(file.write(data)<=0)throw new IOException("can't write staged bundle");
    }
    private static void patch(FileChannel file,long pos,ByteBuffer data)throws IOException{
        while(data.hasRemaining()){int n=file.write(data,pos);if(n<=0)throw new IOException("can't patch staged bundle");pos+=n;}
    }
    private static void verify(Source source,FileChannel input)throws IOException{
        parents(source.path.getParent());
        if(input.size()!=source.attrs.size()||!same(source.attrs,attrs(source.path)))
            throw new IOException("bundle source changed: "+source.name);
    }
    private static int read(FileChannel input,byte[] data,int length)throws IOException {
        int n=input.read(ByteBuffer.wrap(data,0,length));
        if(n<=0)throw new IOException("bundle source truncated");
        return n;
    }
    private static void eof(FileChannel input,Source source)throws IOException{
        if(input.read(ByteBuffer.allocate(1))!=-1)throw new IOException("bundle source grew: "+source.name);
        verify(source,input);
    }

    /** Stream compression to the private seekable artifact. If raw deflate
     * cannot be smaller, truncate it and read the same file again in stored
     * form, verifying both content digests and the measured open file size. */
    private static Row entry(FileChannel output,Source source,byte[] read,byte[] deflated)throws IOException{
        byte[] name=source.name.getBytes(StandardCharsets.US_ASCII);long size=source.attrs.size(),offset=output.position();
        write(output,local(new Row(name,0,0,0,size,offset)));
        long payload=output.position();var crc=new CRC32();var sha=digest();long count=0,packed=0;
        boolean stored=size==0;var text=source.name.equals("plugin.toml")?new ByteArrayOutputStream((int)size):null;
        var zip=size==0?null:new Deflater(Deflater.DEFAULT_COMPRESSION,true);
        try(var input=FileChannel.open(source.path,StandardOpenOption.READ,NOFOLLOW_LINKS)){
            verify(source,input);
            while(count<size){
                int n=read(input,read,(int)Math.min(read.length,size-count));count+=n;
                crc.update(read,0,n);sha.update(read,0,n);if(text!=null)text.write(read,0,n);
                if(!stored){
                    zip.setInput(read,0,n);
                    while(!zip.needsInput()){
                        int out=zip.deflate(deflated);
                        if(out==0&&zip.needsInput())break;
                        if(out<=0)throw new IOException("deflate did not consume local source");
                        if(packed+out>=size){stored=true;break;}
                        write(output,ByteBuffer.wrap(deflated,0,out));packed+=out;
                    }
                }
            }
            if(!stored){
                zip.finish();
                while(!zip.finished()){
                    int out=zip.deflate(deflated);
                    if(out<=0)throw new IOException("deflate did not finish");
                    if(packed+out>=size){stored=true;break;}
                    write(output,ByteBuffer.wrap(deflated,0,out));packed+=out;
                }
            }
            eof(input,source);
            if(text!=null)manifest(text.toByteArray());
            if(stored){
                output.truncate(payload).position(payload);input.position(0);var replay=digest();count=0;
                while(count<size){
                    int n=read(input,read,(int)Math.min(read.length,size-count));count+=n;
                    replay.update(read,0,n);write(output,ByteBuffer.wrap(read,0,n));
                }
                eof(input,source);
                if(!MessageDigest.isEqual(replay.digest(),sha.digest()))throw new IOException("bundle source changed between reads: "+source.name);
                packed=size;
            }
        }finally{if(zip!=null)zip.end();}
        var row=new Row(name,stored?0:8,crc.getValue(),packed,size,offset);
        patch(output,offset,local(row));return row;
    }

    public static Built build(Path input,Path output)throws IOException{
        Path root=Objects.requireNonNull(input).toAbsolutePath().normalize();
        Path target=Objects.requireNonNull(output).toAbsolutePath().normalize(),parent=target.getParent();
        if(parent==null||target.getFileName()==null||!target.getFileName().toString().endsWith(".calcite")||target.startsWith(root))
            throw new IOException("bundle output must be a new .calcite outside its local input folder");
        parents(root);parents(parent);
        if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("bundle output already exists");
        long[] raw={0};var found=gather(root,raw);
        Path stage=Files.createTempFile(parent,".calcite-bundle-",".pending");
        try{
            long packed,manifest=0,meta=0;var rows=new ArrayList<Row>(found.size());
            byte[] read=new byte[PIECE],deflated=new byte[PIECE];
            try(var file=FileChannel.open(stage,StandardOpenOption.WRITE,StandardOpenOption.READ,NOFOLLOW_LINKS)){
                for(var source:found){
                    parents(source.path.getParent());var row=entry(file,source,read,deflated);rows.add(row);
                    if(source.name.equals("plugin.toml"))manifest=row.size;
                    if(source.name.equals("pack.mcmeta"))meta=row.size;
                }
                long directory=file.position();
                for(var row:rows)write(file,central(row));
                write(file,end(rows.size(),file.position()-directory,directory));
                packed=file.position();file.force(true);
            }
            if(Files.size(stage)!=packed)throw new IOException("staged bundle size changed");
            String hash=LegacyBundle.sha256(stage);
            parents(parent);
            // New output is an explicit local pathname. Never replace a racing
            // file/link, even on a provider whose atomic rename replaces it.
            try{Files.createLink(target,stage);}catch(UnsupportedOperationException unsupported){
                throw new IOException("local bundle requires no-replace publication",unsupported);
            }
            Files.delete(stage);RescueFilesystem.syncDirectory(parent);
            return new Built(target,found.size(),raw[0],packed,hash,warnings(found.size(),packed,raw[0],manifest,meta));
        }finally{Files.deleteIfExists(stage);}
    }
    public static int run(String[] args){
        if(args.length!=3){System.err.println("Usage: --pack-plugin LOCAL_FOLDER NEW_LOCAL_CALCITE_BUNDLE");return 2;}
        try{
            var b=build(Path.of(args[1]),Path.of(args[2]));
            System.out.printf(Locale.ROOT,"Local plugin bundle: %d files / %d raw bytes / %d packed bytes / SHA-256 %s%n",
                    b.files,b.raw,b.packed,b.sha256);
            for(var warning:b.warnings)System.out.println("Directory limit exceeded: "+warning.name().toLowerCase(Locale.ROOT));
            return 0;
        }catch(IOException|IllegalArgumentException failure){System.err.println("Local plugin bundle refused: "+failure.getMessage());return 1;}
    }
}
