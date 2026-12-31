package calcite.world;

// MIT Calcite plugin/resource_assets.calx, native snapshot/merge's stored ZIP.
import calcite.plugin.CalciteV1ResourcePreview;
import calcite.wire.ResourcePackDownloads;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.zip.CRC32;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Builds a resource pack from explicitly selected, ordered staging trees,
 * local typed-manifest source trees or pinned local bundle asset snapshots.
 * No executable or plugin code is loaded. This is not a plugin loader. */
public final class LocalMergedResourcePack {
    private LocalMergedResourcePack(){}
    private static final int MAX_FILES=16384,MAX_INPUTS=64,MAX_OBSERVATIONS=65536;
    private static final long MAX_BYTES=ResourcePackDownloads.MAX_PACK_BYTES;
    private static final byte[] META="{\"pack\":{\"description\":\"Plugin assets\",\"min_format\":[104,0],\"max_format\":[104,0]}}".getBytes(US_ASCII);

    public record Input(String id,Path root,boolean sourceManifest,String bundleSha256){
        public Input(String id,Path root){this(id,root,false,null);}
        public Input(String id,Path root,boolean sourceManifest){this(id,root,sourceManifest,null);}
        public static Input bundle(String id,Path archive,String pin){return new Input(id,archive,false,Objects.requireNonNull(pin));}
        public Input{
            if(id==null||!id.matches("[a-z][a-z0-9_-]{0,63}"))throw new IllegalArgumentException("invalid selected asset owner");
            root=Objects.requireNonNull(root).toAbsolutePath().normalize();
            if(bundleSha256!=null&&(sourceManifest||!bundleSha256.matches("[a-f0-9]{64}")))
                throw new IllegalArgumentException("expected explicit lowercase SHA-256 bundle pin");
        }
    }
    public record Conflict(String name,String winner,String previous){}
    public record Built(LocalResourcePackBuilder.Built archive,List<Conflict> conflicts,Map<String,String> modelOwners){
        public Built{conflicts=List.copyOf(conflicts);modelOwners=Map.copyOf(modelOwners);}
    }
    private record Source(String owner,String name,Path file,BasicFileAttributes pin,long offset,long size,long crc){
        Source(String owner,String name,Path file,BasicFileAttributes pin){this(owner,name,file,pin,0,pin.size(),-1);}
        boolean spooled(){return crc>=0;}
    }
    private record ManifestPin(String sha256,Set<String> excluded){}
    private record Capture(Input input,List<Source> files,ManifestPin manifest){}

    private static BasicFileAttributes attrs(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return a.isRegularFile()&&b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    private static void parents(Path p)throws IOException{
        for(;p!=null;p=p.getParent())if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("asset source needs real directories: "+p);
    }
    private static void interrupt()throws IOException{
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("asset merge cancelled");
    }
    private static String entryName(Path root,Path p){
        var name=new StringJoiner("/");
        for(Path part:root.relativize(p))name.add(part.toString());
        return name.toString();
    }
    private static void legal(String name)throws IOException{
        if(CalciteV1ResourcePreview.nameFault(name).isPresent())throw new IOException("invalid portable asset name: "+name);
    }
    private static void namesClash(Collection<String> names)throws IOException{
        var files=new HashSet<String>();var dirs=new HashMap<String,String>();
        for(String name:names){
            if(!files.add(name.toLowerCase(Locale.ROOT)))throw new IOException("asset entry case clash: "+name);
            for(int i=name.indexOf('/');i>=0;i=name.indexOf('/',i+1)){
                String folder=name.substring(0,i),prior=dirs.putIfAbsent(folder.toLowerCase(Locale.ROOT),folder);
                if(prior!=null&&!prior.equals(folder))throw new IOException("asset folder case clash: "+name);
            }
        }
        for(String name:files)if(dirs.containsKey(name))throw new IOException("asset file/folder clash: "+name);
    }
    private static ManifestPin manifest(Input input)throws IOException{
        Path file=input.root.resolve("plugin.toml");
        if(!input.sourceManifest){
            if(!Files.notExists(file,NOFOLLOW_LINKS))
                throw new IOException("use an already selected asset-only staging tree, or explicit source manifest mode");
            return new ManifestPin("",Set.of());
        }
        var before=attrs(file);if(!before.isRegularFile()||before.size()>1048576)throw new IOException("local asset manifest must be a regular bounded plugin.toml");
        byte[] raw;
        try(var in=Files.newInputStream(file,StandardOpenOption.READ,NOFOLLOW_LINKS)){raw=in.readNBytes(1048577);}
        parents(input.root);
        if(raw.length!=before.size()||!same(before,attrs(file)))throw new IOException("local asset manifest changed during read");
        String text=java.nio.charset.StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
        var selection=LocalAssetManifest.parse(text,input.id);
        try{return new ManifestPin(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)),selection.pageFiles());}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static Capture capture(Input input)throws IOException{
        parents(input.root);
        var manifest=manifest(input);
        Path assets=input.root.resolve("assets");
        var files=new ArrayList<Source>();var all=new ArrayList<String>();long[] raw={0};
        if(Files.notExists(assets,NOFOLLOW_LINKS))return new Capture(input,List.of(),manifest);
        parents(assets);
        Files.walkFileTree(assets,new SimpleFileVisitor<>(){
            @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes a)throws IOException{
                interrupt();parents(dir);legal(entryName(input.root,dir)+"/");return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes a)throws IOException{
                interrupt();if(!a.isRegularFile())throw new IOException("asset is not a real file: "+file);
                String name=entryName(input.root,file);legal(name);
                if(all.size()>=MAX_FILES)throw new IOException("asset snapshot has over "+MAX_FILES+" files");
                all.add(name);
                // Files directly in assets/ are not client namespace files.
                if(name.indexOf('/',"assets/".length())<0||manifest.excluded.contains(name))return FileVisitResult.CONTINUE;
                if(a.size()<0||a.size()>134217728L||a.size()>MAX_BYTES-raw[0])throw new IOException("asset snapshot exceeds "+MAX_BYTES+" bytes");
                if(!Files.isReadable(file))throw new IOException("asset source not readable: "+name);
                raw[0]+=a.size();files.add(new Source(input.id,name,file,a));return FileVisitResult.CONTINUE;
            }
        });
        namesClash(all);files.sort(Comparator.comparing(Source::name));
        return new Capture(input,List.copyOf(files),manifest);
    }

    /** Explicit native load order, not directory enumeration. Last exact-name owner wins.
     * A missing/empty set offers no pack. Case/shape collisions are rejected after merge. */
    public static Optional<Built> build(List<Input> inputs,Path destination)throws IOException{
        inputs=List.copyOf(inputs);
        if(inputs.isEmpty()||inputs.size()>MAX_INPUTS)throw new IOException("select between 1 and "+MAX_INPUTS+" local asset owners");
        Path target=Objects.requireNonNull(destination).toAbsolutePath().normalize(),parent=target.getParent();
        if(parent==null||!target.getFileName().toString().endsWith(".zip"))throw new IOException("expected new local ZIP");
        parents(parent);if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists");
        try(var spools=new LocalBundleAssetSnapshot.Spools()){
        var ids=new HashSet<String>();var roots=new HashSet<Path>();var captures=new ArrayList<Capture>();
        var chosen=new TreeMap<String,Source>();var conflicts=new ArrayList<Conflict>();long raw=0;int observed=0;
        for(Input input:inputs){
            if(!ids.add(input.id)||!roots.add(input.root))throw new IOException("duplicate selected asset owner/root");
            if(target.startsWith(input.root))throw new IOException("pack output must stay outside selected asset trees");
            List<Source> selected;
            if(input.bundleSha256!=null){
                var snapshot=LocalBundleAssetSnapshot.capture(input.root,input.bundleSha256,input.id,spools);
                var assets=new ArrayList<Source>(snapshot.assets().size());
                for(var asset:snapshot.assets())assets.add(new Source(input.id,asset.name(),snapshot.spool(),snapshot.pin(),asset.offset(),asset.size(),asset.crc()));
                selected=List.copyOf(assets);
            }else{
                var captured=capture(input);captures.add(captured);selected=captured.files;
            }
            observed+=selected.size();
            if(observed>MAX_OBSERVATIONS)throw new IOException("too many selected asset observations");
            for(Source source:selected){
                var prior=chosen.put(source.name,source);
                if(prior!=null){raw-=prior.size;conflicts.add(new Conflict(source.name,source.owner,prior.owner));}
                raw+=source.size;
            }
        }
        if(chosen.isEmpty())return Optional.empty();
        if(chosen.size()>MAX_FILES||raw>MAX_BYTES)throw new IOException("merged resource pack is too large");
        namesClash(chosen.keySet());
        // Native resource_assets.merge uses level=0, Unix mode 0100644, fixed DOS date 33,
        // metadata first and sorted names. Header overhead must fit the existing client cap.
        long packed=22+76+"pack.mcmeta".length()*2+META.length+raw;
        for(String name:chosen.keySet())packed+=76+name.length()*2;
        if(packed>MAX_BYTES)throw new IOException("stored merged ZIP exceeds "+MAX_BYTES+" bytes");
        Path stage=Files.createTempFile(parent,".calcite-assets-",".pending");
        try{
            var models=new TreeMap<String,String>();
            // Native Writer already knows the CRC before appending a local
            // header. Only these private immutable-spool winners carry that
            // exact checked CRC; loose source winners keep the existing path.
            boolean forward=chosen.values().stream().allMatch(Source::spooled);
            try(var file=FileChannel.open(stage,StandardOpenOption.READ,StandardOpenOption.WRITE,NOFOLLOW_LINKS);var writer=new StoredZip(file,forward)){
                writer.entry("pack.mcmeta",META);
                for(Source source:chosen.values()){
                    writer.entry(source);
                    // Retain the native winner for model provenance; not a model grant.
                    if(source.name.endsWith(".json")&&source.name.contains("/items/"))models.put(source.name,source.owner);
                }
                writer.finish();if(file.size()!=packed)throw new IOException("native stored ZIP length mismatch");
                file.force(true);
            }
            // A losing source cannot change the selected namespace or owner silently.
            for(Capture old:captures){
                var fresh=capture(old.input);
                if(!old.manifest.equals(fresh.manifest)||old.files.size()!=fresh.files.size())
                    throw new IOException("asset manifest or tree changed during merge");
                for(int i=0;i<old.files.size();i++){
                    var a=old.files.get(i);var b=fresh.files.get(i);
                    if(!a.name.equals(b.name)||!same(a.pin,b.pin))throw new IOException("asset tree changed during merge: "+a.name);
                }
            }
            final String hash;
            try(var stream=Files.newInputStream(stage,NOFOLLOW_LINKS)){
                var digest=MessageDigest.getInstance("SHA-1");byte[] buffer=new byte[65536];
                for(int n;(n=stream.read(buffer))!=-1;){interrupt();digest.update(buffer,0,n);}
                hash=HexFormat.of().formatHex(digest.digest());
            }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
            parents(parent);if(!Files.notExists(target,NOFOLLOW_LINKS))throw new IOException("pack output already exists");
            try{Files.createLink(target,stage);}catch(UnsupportedOperationException unsupported){throw new IOException("pack output requires no-replace local publication",unsupported);}
            Files.delete(stage);RescueFilesystem.syncDirectory(parent);
            return Optional.of(new Built(new LocalResourcePackBuilder.Built(target,packed,raw+META.length,chosen.size()+1,hash),conflicts,models));
        }finally{Files.deleteIfExists(stage);}
        }
    }

    private static final class StoredZip implements AutoCloseable {
        private final FileChannel file;
        private final boolean forward;
        private final ByteArrayOutputStream central=new ByteArrayOutputStream();
        private final ByteBuffer payload=ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
        private final Map<Path,FileChannel> spools=new HashMap<>();
        private int count;
        private long forwardAt;
        StoredZip(FileChannel file,boolean forward){this.file=file;this.forward=forward;}
        private long end()throws IOException{return forward?forwardAt:file.position();}
        private void write(ByteBuffer b)throws IOException{
            while(b.hasRemaining()){
                int n=file.write(b);if(n<=0)throw new IOException("short stored asset ZIP write");
                if(forward)forwardAt+=n;
            }
        }
        private static ByteBuffer bytes(int length){return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);}
        private static void local(ByteBuffer into,byte[] spelling,int size,int crc){
            into.putInt(0x04034b50).putShort((short)20).putShort((short)0x800)
                .putShort((short)0).putShort((short)0).putShort((short)33).putInt(crc).putInt(size).putInt(size)
                .putShort((short)spelling.length).putShort((short)0).put(spelling);
        }
        private int start(String name,int size,int crc)throws IOException{
            byte[] spelling=name.getBytes(US_ASCII);int offset=Math.toIntExact(end());
            var header=bytes(30+spelling.length);
            local(header,spelling,size,forward?crc:0);
            write(header.flip());return offset;
        }
        private void close(String name,int size,int offset,int crc)throws IOException{
            if(!forward){
                long end=file.position();file.position(offset+14L);write(bytes(4).putInt(crc).flip());file.position(end);
            }
            byte[] spelling=name.getBytes(US_ASCII);
            var header=bytes(46+spelling.length).putInt(0x02014b50).putShort((short)0x0314).putShort((short)20)
                .putShort((short)0x800).putShort((short)0).putShort((short)0).putShort((short)33)
                .putInt(crc).putInt(size).putInt(size).putShort((short)spelling.length)
                .putShort((short)0).putShort((short)0).putShort((short)0).putShort((short)0)
                .putInt(0100644<<16).putInt(offset).put(spelling);
            central.writeBytes(header.array());count++;
        }
        void entry(String name,byte[] contents)throws IOException{
            var crc=new CRC32();crc.update(contents);int value=(int)crc.getValue();
            int offset;
            if(forward&&contents.length<=payload.capacity()-30-name.length()){
                offset=Math.toIntExact(end());
                payload.clear();local(payload,name.getBytes(US_ASCII),contents.length,value);
                payload.put(contents);write(payload.flip());
            }else{
                offset=start(name,contents.length,value);write(ByteBuffer.wrap(contents));
            }
            close(name,contents.length,offset,value);
        }
        void entry(Source source)throws IOException{
            parents(source.file.getParent());if(!same(source.pin,attrs(source.file)))throw new IOException("asset changed before read: "+source.name);
            int size=Math.toIntExact(source.size),offset;var crc=new CRC32();
            if(source.spooled()){
                var in=spools.get(source.file);
                if(in==null){in=FileChannel.open(source.file,StandardOpenOption.READ,NOFOLLOW_LINKS);spools.put(source.file,in);}
                // The spool carries a verified CRC, but recheck all its
                // bytes during this read as the previous owner did.
                if(forward&&size<=payload.capacity()-30-source.name.length()){
                    offset=Math.toIntExact(end());payload.clear();
                    local(payload,source.name.getBytes(US_ASCII),size,(int)source.crc);
                    int first=payload.position();payload.limit(first+size);
                    long at=source.offset;
                    while(payload.hasRemaining()){
                        interrupt();int n=in.read(payload,at);
                        if(n<=0)throw new IOException("truncated asset: "+source.name);
                        at+=n;
                    }
                    crc.update(payload.array(),first,size);
                    if(crc.getValue()!=source.crc)throw new IOException("private bundle asset CRC differs: "+source.name);
                    // The same local header and small payload now need one
                    // sequential output write rather than separate writes
                    // and a seek/backpatch.
                    write(payload.flip());
                }else{
                    offset=start(source.name,size,(int)source.crc);
                    stream(source,in,size,crc);
                }
                if(crc.getValue()!=source.crc)throw new IOException("private bundle asset CRC differs: "+source.name);
            }else{
                offset=start(source.name,size,0);
                try(var in=FileChannel.open(source.file,StandardOpenOption.READ,NOFOLLOW_LINKS)){
                    stream(source,in,size,crc);
                    if(in.size()!=size)throw new IOException("asset grew while reading: "+source.name);
                }
            }
            parents(source.file.getParent());if(!same(source.pin,attrs(source.file)))throw new IOException("asset changed while reading: "+source.name);
            close(source.name,size,offset,(int)crc.getValue());
        }
        private void stream(Source source,FileChannel in,int size,CRC32 crc)throws IOException{
            int remaining=size;long at=source.offset;
            while(remaining>0){
                interrupt();payload.clear().limit(Math.min(payload.capacity(),remaining));int n=in.read(payload,at);
                if(n<=0)throw new IOException("truncated asset: "+source.name);
                crc.update(payload.array(),0,n);write(payload.flip());remaining-=n;at+=n;
            }
        }
        @Override public void close()throws IOException{
            IOException failure=null;for(var channel:spools.values())try{channel.close();}
            catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
            spools.clear();if(failure!=null)throw failure;
        }
        void finish()throws IOException{
            int at=Math.toIntExact(end());write(ByteBuffer.wrap(central.toByteArray()));
            write(bytes(22).putInt(0x06054b50).putShort((short)0).putShort((short)0).putShort((short)count)
                .putShort((short)count).putInt(central.size()).putInt(at).putShort((short)0).flip());
        }
    }

    public static int run(String[] args){
        boolean manifests=args[0].equals("--pack-resource-plugin-assets"),bundles=args[0].equals("--pack-resource-bundle-assets");
        if(args.length<3){System.err.println("Usage: "+args[0]+" NEW_LOCAL_ZIP "+(bundles?"ID=SHA256=LOCAL_CALCITE":"ID=LOCAL_DIR")+" ... (last owner wins)");return 2;}
        try{
            var inputs=new ArrayList<Input>();for(int i=2;i<args.length;i++){
                if(bundles){
                    String[] row=args[i].split("=",3);
                    if(row.length!=3||row[2].isBlank())throw new IllegalArgumentException("expected explicit ID=SHA256=LOCAL_CALCITE");
                    inputs.add(Input.bundle(row[0],Path.of(row[2]),row[1]));
                }else{
                    int eq=args[i].indexOf('=');if(eq<=0||eq==args[i].length()-1)throw new IllegalArgumentException("expected explicit ID=ASSET_ONLY_DIR");
                    inputs.add(new Input(args[i].substring(0,eq),Path.of(args[i].substring(eq+1)),manifests));
                }
            }
            var result=build(inputs,Path.of(args[1]));
            if(result.isEmpty())System.out.println("No selected client assets; no pack written.");
            else{
                var made=result.orElseThrow();
                for(var conflict:made.conflicts)System.out.printf("Asset %s: %s replaces %s%n",conflict.name,conflict.winner,conflict.previous);
                System.out.printf("Local merged resource pack: %d entries / %d ZIP bytes / SHA-1 %s%n",made.archive.files(),made.archive.size(),made.archive.sha1());
            }
            return 0;
        }catch(IOException|IllegalArgumentException invalid){System.err.println("Local asset merge refused: "+invalid.getMessage());return 1;}
    }
}
