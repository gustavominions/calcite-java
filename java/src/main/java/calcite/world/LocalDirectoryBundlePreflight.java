package calcite.world;

// MIT Calcite plugin/directory_inspect.calx end_record/layout/contents.
// Bounded explicit local artifact checks, not a directory service or upload.
import calcite.data.JsonReader;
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
import java.util.zip.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class LocalDirectoryBundlePreflight {
    private LocalDirectoryBundlePreflight(){}
    public static final long UPLOAD_MAX=134217728L;
    public static final int ENTRIES_MAX=8192,DIRECTORY_MAX=2097152,METADATA_MAX=16384,PROBLEMS_MAX=100;
    private static final int PIECE=65536,MAX_BATCH=64;
    static final LocalPackageInspectionGate LOCAL_GATE=new LocalPackageInspectionGate();
    public record Inspection(int files,long packed,long raw,String sha256,List<String> problems,int omittedProblems) {}
    public record BuildInspection(Inspection archive,List<LocalNativeBuildInspection.Report> nativeBuilds,boolean wasmPresent){
        public BuildInspection{nativeBuilds=List.copyOf(nativeBuilds);}
    }
    public record MetadataInspection(Inspection archive,LocalAssetManifest.Metadata manifest,List<String> metadataProblems,
                                     Optional<LocalDirectoryPageContent> pageContent){
        public MetadataInspection{metadataProblems=List.copyOf(metadataProblems);Objects.requireNonNull(pageContent);}
        public MetadataInspection(Inspection archive,LocalAssetManifest.Metadata manifest,List<String> metadataProblems){
            this(archive,manifest,metadataProblems,Optional.empty());
        }
    }
    private record Checked(BuildInspection builds,MetadataInspection metadata){}
    private record Entry(String name,LocalPluginBundleBuilder.Row row,long data) {}
    private static final class Problems {
        final List<String> found=new ArrayList<>();final int capacity;int omitted;
        Problems(){this(PROBLEMS_MAX);}
        Problems(int capacity){this.capacity=capacity;}
        void add(String message){if(found.size()<capacity)found.add(message);else omitted++;}
    }
    private static long u32(ByteBuffer b,int at){return Integer.toUnsignedLong(b.getInt(at));}
    private static int u16(ByteBuffer b,int at){return Short.toUnsignedInt(b.getShort(at));}
    private static byte[] bytes(ByteBuffer b){byte[] out=new byte[b.remaining()];b.get(out);return out;}
    private static void equal(ByteBuffer actual,ByteBuffer expected,String label)throws IOException{
        if(!actual.equals(expected))throw new IOException("noncanonical "+label);
    }
    private static ByteBuffer at(FileChannel in,long position,int length)throws IOException{
        if(length<0||position<0||position>in.size()||length>in.size()-position)throw new IOException("truncated bundle layout");
        var b=ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        read(in,position,b);return b.flip();
    }
    private static void read(FileChannel in,long position,ByteBuffer b)throws IOException{
        while(b.hasRemaining()){int n=in.read(b,position);if(n<=0)throw new IOException("truncated bundle data");position+=n;}
    }
    private static BasicFileAttributes attrs(Path p)throws IOException{return Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}
    private static boolean same(BasicFileAttributes a,BasicFileAttributes b){
        return b.isRegularFile()&&a.size()==b.size()&&a.lastModifiedTime().equals(b.lastModifiedTime())&&Objects.equals(a.fileKey(),b.fileKey());
    }
    private static void parents(Path p)throws IOException{
        for(;p!=null;p=p.getParent())if(!Files.isDirectory(p,NOFOLLOW_LINKS))throw new IOException("expected a real local directory: "+p);
    }
    private static long localEntryMax(String name){
        return name.equals("plugin.toml")||name.equals("pack.mcmeta")?LegacyBundle.MANIFEST_MAX:LegacyBundle.ENTRY_MAX;
    }
    private static void nativeName(String name)throws IOException{
        if(name.startsWith("native/")&&(name.indexOf('/',7)>=0||!(name.endsWith(".so")||name.endsWith(".dll")||name.endsWith(".dylib"))))
            throw new IOException("invalid direct native library entry: "+name);
    }
    private static boolean listed(String name){
        return name.equals("plugin.toml")||name.equals("plugin.wasm")||name.equals("pack.mcmeta")
                ||name.startsWith("native/")||name.startsWith("src/")||name.startsWith("data/")||name.startsWith("assets/");
    }
    private static void names(List<Entry> entries)throws IOException{
        var seen=new HashSet<String>();var dirs=new HashMap<String,String>();
        for(var e:entries){
            String n=e.name;
            if(!seen.add(n.toLowerCase(Locale.ROOT)))throw new IOException("bundle duplicate or case clash: "+n);
            for(int s=n.indexOf('/');s>=0;s=n.indexOf('/',s+1)){
                String p=n.substring(0,s);String previous=dirs.putIfAbsent(p.toLowerCase(Locale.ROOT),p);
                if(previous!=null&&!previous.equals(p))throw new IOException("bundle folder case clash: "+p);
            }
        }
        for(String n:seen)if(dirs.containsKey(n))throw new IOException("bundle file/folder clash: "+n);
    }
    private static MessageDigest sha(){
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static String utf8(byte[] raw)throws CharacterCodingException{
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
    }
    private static boolean packMeta(byte[] raw){
        try{return JsonReader.parseTree(utf8(raw)) instanceof Map<?,?> m&&m.get("pack") instanceof Map<?,?>;}
        catch(CharacterCodingException|IllegalArgumentException invalid){return false;}
    }

    private static List<Entry> layout(FileChannel file,ByteBuffer central,int count,long directory,Problems problems)throws IOException{
        var entries=new ArrayList<Entry>(count);long next=0,raw=0;int p=0;boolean manifest=false;
        for(int i=0;i<count;i++){
            if(p>central.limit()-46||u32(central,p)!=0x02014b50L)throw new IOException("central directory has fewer records than declared");
            int n=u16(central,p+28);
            if(n==0||n>200||n>central.limit()-p-46)throw new IOException("invalid central entry name length");
            var nameBytes=bytes(central.slice(p+46,n));
            String name=utf8(nameBytes);
            if(name.endsWith("/")||CalciteV1ResourcePreview.nameFault(name).isPresent())throw new IOException("invalid canonical bundle file name: "+name);
            int method=u16(central,p+10);long crc=u32(central,p+16),packed=u32(central,p+20),size=u32(central,p+24);
            var row=new LocalPluginBundleBuilder.Row(nameBytes,method,crc,packed,size,next);
            equal(central.slice(p,46+n),LocalPluginBundleBuilder.central(row),"central record: "+name);
            if(method==0&&packed!=size||method==8&&(size==0||packed>=size)||method!=0&&method!=8)
                throw new IOException("unsupported method or noncanonical entry sizes: "+name);
            if(next>directory||30L+n>directory-next)throw new IOException("local header overlaps central directory");
            long data=next+30+n;
            if(packed>directory-data)throw new IOException("entry overlaps central directory: "+name);
            equal(at(file,next,30+n),LocalPluginBundleBuilder.local(row),"local header: "+name);
            if(size>localEntryMax(name)||size>UPLOAD_MAX-raw)throw new IOException("directory raw or per-entry size limit: "+name);
            raw+=size;
            if(name.equals("plugin.toml")){
                if(size>METADATA_MAX)throw new IOException("plugin.toml exceeds 16 KiB directory limit");
                manifest=true;
            }
            nativeName(name);
            if(!listed(name))problems.add("file is not a listed bundle part: "+name);
            entries.add(new Entry(name,row,data));next=data+packed;p+=46+n;
        }
        if(p!=central.limit()||next!=directory)throw new IOException("bytes are not covered by canonical bundle records");
        if(!manifest)throw new IOException("bundle has no plugin.toml");
        names(entries);return entries;
    }

    /** Validate exactly the associated packed extent and inflated count/CRC.
     * Stream compressed bytes into the same overall checked SHA-256 in
     * physical file order. No payload is extracted or executed. */
    private static String contents(FileChannel file,Entry e,MessageDigest archive,byte[] input,byte[] plain,Problems problems,
            LocalNativeBuildInspection.Reader build,int retainPage,Map<String,byte[]> pages)throws IOException{
        var row=e.row;
        var local=at(file,row.offset(),30+row.name().length);
        equal(local,LocalPluginBundleBuilder.local(row),"local header read: "+e.name);
        archive.update(local);
        boolean metadata=e.name.equals("plugin.toml")||e.name.equals("pack.mcmeta");
        int retain=metadata?METADATA_MAX:retainPage;
        var kept=retain>0&&row.size()<=retain?new ByteArrayOutputStream((int)row.size()):null;
        var crc=new CRC32();long consumed=0,inflated=0;
        if(row.method()==0){
            while(consumed<row.packed()){
                int n=(int)Math.min(input.length,row.packed()-consumed);
                read(file,e.data+consumed,ByteBuffer.wrap(input,0,n));consumed+=n;inflated+=n;
                archive.update(input,0,n);crc.update(input,0,n);if(kept!=null)kept.write(input,0,n);
                if(build!=null)build.bytes(input,0,n);
            }
        }else{
            var zip=new Inflater(true);
            try{
                while(!zip.finished()){
                    if(zip.needsInput()){
                        if(consumed==row.packed())throw new IOException("truncated deflate data: "+e.name);
                        int n=(int)Math.min(input.length,row.packed()-consumed);
                        read(file,e.data+consumed,ByteBuffer.wrap(input,0,n));consumed+=n;
                        archive.update(input,0,n);zip.setInput(input,0,n);
                    }
                    int n=zip.inflate(plain);
                    if(n>row.size()-inflated)throw new IOException("entry inflates past declared size: "+e.name);
                    inflated+=n;crc.update(plain,0,n);if(kept!=null)kept.write(plain,0,n);
                    if(build!=null)build.bytes(plain,0,n);
                    if(n==0&&!zip.finished()&&(zip.needsDictionary()||!zip.needsInput()))
                        throw new IOException("broken deflate stream: "+e.name);
                }
                if(consumed!=row.packed()||zip.getRemaining()!=0)throw new IOException("trailing bytes inside compressed extent: "+e.name);
            }catch(DataFormatException invalid){throw new IOException("broken deflate stream: "+e.name,invalid);}
            finally{zip.end();}
        }
        if(inflated!=row.size()||crc.getValue()!=row.crc())throw new IOException("entry size or CRC differs: "+e.name);
        if(retainPage>0&&kept!=null)pages.put(e.name,kept.toByteArray());
        if(e.name.equals("plugin.toml"))return utf8(kept.toByteArray()); // bounded same-byte manifest witness
        if(e.name.equals("pack.mcmeta")){
            // Native reports 16 KiB oversize as a problem after the local
            // 1 MiB file bound. Even with a problem it checks the whole CRC.
            if(kept==null)problems.add("pack.mcmeta exceeds 16 KiB directory limit");
            else if(!packMeta(kept.toByteArray()))problems.add("pack.mcmeta is not a JSON object with a pack object");
        }
        return null;
    }

    public static Inspection inspect(Path archive)throws IOException {
        return inspect(archive,false,false).builds.archive;
    }

    /** Explicit native format/descriptor inspection, on the same canonical verified
     * stream as the structural check. No executable mapping, dynamic linker or trust. */
    public static BuildInspection inspectBuilds(Path archive)throws IOException{
        return inspect(archive,true,false).builds;
    }
    public static MetadataInspection inspectMetadata(Path archive)throws IOException{
        return inspect(archive,false,true).metadata;
    }
    private static Checked inspect(Path archive,boolean checkBuilds,boolean checkMetadata)throws IOException{
        Path path=Objects.requireNonNull(archive).toAbsolutePath().normalize();
        if(path.getFileName()==null||!path.getFileName().toString().endsWith(".calcite"))throw new IOException("expected a local .calcite file");
        parents(path.getParent());var before=attrs(path);
        if(!before.isRegularFile()||before.size()<22||before.size()>UPLOAD_MAX)throw new IOException("local bundle is not a regular ZIP within 128 MiB");
        var problems=new Problems();var digest=sha();
        try(var lease=LOCAL_GATE.start();var file=FileChannel.open(path,StandardOpenOption.READ,NOFOLLOW_LINKS)){
            long size=before.size(),endAt=size-22;
            if(file.size()!=size||!same(before,attrs(path)))throw new IOException("local bundle changed before inspection");
            var end=at(file,endAt,22);
            if(u32(end,0)!=0x06054b50L)throw new IOException("missing canonical ZIP end record");
            int count=u16(end,10);long directoryBytes=u32(end,12),directory=u32(end,16);
            equal(end,LocalPluginBundleBuilder.end(count,directoryBytes,directory),"end record");
            if(count>ENTRIES_MAX||directoryBytes>DIRECTORY_MAX)throw new IOException("directory entry count or central size exceeds native limit");
            if(directory>endAt||directoryBytes!=endAt-directory)throw new IOException("central directory extent is invalid");
            var central=at(file,directory,(int)directoryBytes);
            var entries=layout(file,central,count,directory,problems);
            // All local record names, local/central headers and declared raw
            // lengths have already been checked before any payload is inflated.
            long declared=0;for(var entry:entries)declared+=entry.row.size();
            lease.admitDeclared(declared);
            byte[] input=new byte[PIECE],plain=new byte[PIECE];long raw=0;
            var builds=new ArrayList<LocalNativeBuildInspection.Report>();boolean wasm=false,anyBuild=false;
            // The native inspector obtains the manifest before reading other
            // contents. A selected page may physically precede plugin.toml.
            // Pre-read only that bounded CRC-checked entry on this same held
            // file, then prove it unchanged in the complete archive stream.
            String manifest=null;LocalAssetManifest.Metadata parsed=null;IOException metadataRefusal=null;
            var pageBounds=new HashMap<String,Integer>();var pages=new HashMap<String,byte[]>();
            if(checkMetadata){
                var manifestEntry=entries.stream().filter(e->e.name.equals("plugin.toml")).findFirst().orElseThrow();
                try{
                    manifest=contents(file,manifestEntry,sha(),input,plain,new Problems(),null,0,pages);
                    parsed=LocalAssetManifest.inspect(manifest);
                    parsed.directory().descriptionFile().ifPresent(name->pageBounds.put(name,LocalDirectoryPageContent.DESCRIPTION_BYTES));
                    parsed.directory().translationsFile().ifPresent(name->pageBounds.put(name,LocalDirectoryPageContent.TRANSLATIONS_BYTES));
                }catch(IOException refused){
                    // Preserve the actual full structural/CRC pass even
                    // when the bounded metadata itself cannot be inspected.
                    metadataRefusal=refused;
                }
            }
            for(var entry:entries){
                LocalNativeBuildInspection.Reader reader=null;
                if(checkBuilds){
                    if(entry.name.equals("plugin.wasm")){wasm=true;anyBuild=true;}
                    if(entry.name.startsWith("native/")){
                        anyBuild=true;var key=LocalNativeBuildInspection.key(entry.name);
                        if(key.isEmpty())problems.add("targets: `"+entry.name+"` isn't a build the directory lists, such as native/linux-x64.so");
                        else reader=new LocalNativeBuildInspection.Reader(key.orElseThrow(),entry.name);
                    }
                }
                String text=contents(file,entry,digest,input,plain,problems,reader,pageBounds.getOrDefault(entry.name,0),pages);
                raw+=entry.row.size();
                if(checkMetadata&&text!=null&&manifest!=null&&!text.equals(manifest))throw new IOException("checked manifest changed during page inspection");
                if(reader!=null){
                    var report=reader.finish();builds.add(report);
                    for(var problem:report.problems())problems.add(problem);
                }
            }
            if(raw!=declared)throw new IOException("local package declared extent differs from completed inspection");
            if(checkBuilds&&!anyBuild)problems.add("targets: the bundle has neither plugin.wasm nor a native library");
            equal(at(file,directory,(int)directoryBytes),central,"central directory reread");
            equal(at(file,endAt,22),end,"end record reread");
            digest.update(central);digest.update(end);
            parents(path.getParent());
            if(file.size()!=size||!same(before,attrs(path)))throw new IOException("local bundle changed during inspection");
            var archiveReport=new Inspection(count,size,raw,HexFormat.of().formatHex(digest.digest()),List.copyOf(problems.found),problems.omitted);
            MetadataInspection metadata=null;
            if(checkMetadata){
                if(metadataRefusal!=null)throw metadataRefusal;
                if(manifest==null||parsed==null)throw new IOException("missing checked manifest");
                var issues=new Problems(PROBLEMS_MAX-problems.found.size());
                if(Set.of("admin","creators","opengraph-image","plugins","ports","studio").contains(parsed.id()))
                    issues.add("plugin.toml: reserved directory plugin ID");
                if(parsed.directoryReleaseVersion().isEmpty())issues.add("plugin.toml: version is not a directory semver release");
                var seen=new HashSet<List<Object>>();
                var rows=parsed.directory().compatibility();
                for(int i=0;i<rows.size();i++){
                    var row=rows.get(i);String at="plugin.toml: directory.compatibility["+i+"]";
                    if(!parsed.mcVersion().isEmpty()&&!row.mcVersion().equals(parsed.mcVersion()))
                        issues.add(at+".mc_version differs from manifest pin");
                    if(!parsed.protocols().isEmpty()&&!parsed.protocols().contains(row.protocol()))
                        issues.add(at+".protocol differs from manifest pins");
                    if(!seen.add(List.of(row.mcVersion(),row.protocol(),row.calciteVersion())))issues.add(at+" duplicate row");
                }
                String descriptionName=parsed.directory().descriptionFile().orElse(null),translationName=parsed.directory().translationsFile().orElse(null);
                Optional<String> description=Optional.empty();
                Optional<Map<String,Map<String,String>>> translations=Optional.empty();
                boolean described=false,translated=false,pageOkay=true;
                // All entries, including an oversized selected page, were
                // already fully inflated and CRC-checked in physical order.
                for(var entry:entries){
                    if(entry.name.equals(translationName)){
                        translated=true;
                        try{
                            if(entry.row.size()>LocalDirectoryPageContent.TRANSLATIONS_BYTES)
                                throw new IOException("exceeds "+LocalDirectoryPageContent.TRANSLATIONS_BYTES+" bytes");
                            var body=pages.get(entry.name);if(body==null)throw new IOException("can't be read");
                            translations=Optional.of(LocalDirectoryPageContent.translations(body));
                        }catch(IOException why){
                            issues.add("plugin.toml: directory.translations_file: "+LocalDirectoryPageContent.escaped(why.getMessage()));
                            pageOkay=false;
                        }
                    }
                    if(entry.name.equals(descriptionName)){
                        described=true;
                        try{
                            if(entry.row.size()>LocalDirectoryPageContent.DESCRIPTION_BYTES)
                                throw new IOException("it's over "+LocalDirectoryPageContent.DESCRIPTION_MAX+" characters");
                            var body=pages.get(entry.name);if(body==null)throw new IOException("can't be read");
                            description=Optional.of(LocalDirectoryPageContent.description(body));
                        }catch(IOException why){
                            issues.add("plugin.toml: directory.description_file: `"+LocalDirectoryPageContent.escaped(entry.name)+"`: "+why.getMessage());
                            pageOkay=false;
                        }
                    }
                }
                if(descriptionName!=null&&!described){
                    issues.add("plugin.toml: directory.description_file: `"+LocalDirectoryPageContent.escaped(descriptionName)+"` isn't in the bundle");
                    pageOkay=false;
                }
                if(translationName!=null&&!translated){
                    issues.add("plugin.toml: directory.translations_file: `"+LocalDirectoryPageContent.escaped(translationName)+"` isn't in the bundle");
                    pageOkay=false;
                }
                if(issues.omitted>0)issues.found.add("and "+issues.omitted+" more metadata problems");
                metadata=new MetadataInspection(archiveReport,parsed,issues.found,
                        pageOkay?Optional.of(new LocalDirectoryPageContent(description,translations)):Optional.empty());
            }
            return new Checked(new BuildInspection(archiveReport,builds,wasm),metadata);
        }
    }
    public enum BatchMode{
        STRUCTURAL(false,false),BUILDS(true,false),METADATA(false,true),ALL(true,true);
        final boolean builds,metadata;
        BatchMode(boolean builds,boolean metadata){this.builds=builds;this.metadata=metadata;}
    }
    public record BatchEntry(Path path,Optional<Inspection> archive,Optional<BuildInspection> builds,
                             Optional<MetadataInspection> metadata,Optional<String> refusal){
        public boolean clean(){
            return refusal.isEmpty()&&archive.isPresent()&&archive.orElseThrow().problems.isEmpty()
                    &&metadata.map(m->m.metadataProblems.isEmpty()).orElse(true);
        }
    }
    private record Indexed(int index,BatchEntry result){}

    /** Explicit offline local files, no unbounded submit queue. Two active tasks
     * use the same global inspection owner as the single-file entry points.
     * Completion order only affects scheduling, never the returned report order. */
    public static List<BatchEntry> inspectBatch(List<Path> archives,BatchMode mode)throws IOException,InterruptedException{
        Objects.requireNonNull(mode);if(archives.isEmpty()||archives.size()>MAX_BATCH)
            throw new IOException("select 1 to "+MAX_BATCH+" local package files");
        var paths=new ArrayList<Path>(archives.size());var seen=new HashSet<Path>();
        for(Path archive:archives){
            Path path=Objects.requireNonNull(archive).toAbsolutePath().normalize();
            if(!seen.add(path))throw new IOException("duplicate selected local package");
            paths.add(path);
        }
        var results=new BatchEntry[paths.size()];
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(LocalPackageInspectionGate.WORKERS)){
            var completions=new java.util.concurrent.ExecutorCompletionService<Indexed>(pool);
            var pending=new HashSet<java.util.concurrent.Future<Indexed>>();
            int started=0,done=0;
            try{
                while(done<paths.size()){
                    while(started<paths.size()&&pending.size()<LocalPackageInspectionGate.WORKERS){
                        final int index=started++;Path path=paths.get(index);
                        pending.add(completions.submit(()->new Indexed(index,inspectOne(path,mode))));
                    }
                    var future=completions.take();pending.remove(future);
                    var indexed=future.get();
                    results[indexed.index]=indexed.result;done++;
                }
            }catch(java.util.concurrent.ExecutionException failure){
                throw new IOException("local package inspection worker failed",failure.getCause());
            }finally{
                // The canonical file/lease scopes retain ownership until the
                // actual worker exits; cancellation never gives its slot away early.
                for(var future:pending)future.cancel(true);
                if(!pending.isEmpty())pool.shutdownNow();
            }
        }
        return List.of(results);
    }
    private static BatchEntry inspectOne(Path path,BatchMode mode){
        try{
            var result=inspect(path,mode.builds,mode.metadata);
            return new BatchEntry(path,Optional.of(result.builds.archive),
                    mode.builds?Optional.of(result.builds):Optional.empty(),Optional.ofNullable(result.metadata),Optional.empty());
        }catch(IOException|IllegalArgumentException invalid){
            return new BatchEntry(path,Optional.empty(),Optional.empty(),Optional.empty(),Optional.ofNullable(invalid.getMessage()).or(()->Optional.of("local package refused")));
        }
    }
    public static int runBatch(String[] args){
        if(args.length<3){System.err.println("Usage: --inspect-plugin-batch structural|builds|metadata|all LOCAL_CALCITE ...");return 2;}
        try{
            var mode=BatchMode.valueOf(args[1].toUpperCase(Locale.ROOT));var files=new ArrayList<Path>();
            for(int i=2;i<args.length;i++)files.add(Path.of(args[i]));
            var result=inspectBatch(files,mode);int clean=0;
            for(var item:result){
                String name=visibleMetadata(item.path.getFileName());
                if(item.refusal.isPresent()){System.err.println(name+": refused: "+visibleMetadata(item.refusal.orElseThrow()));continue;}
                var archive=item.archive.orElseThrow();
                System.out.printf(Locale.ROOT,"%s: %d files / %d raw bytes / SHA-256 %s%n",name,archive.files,archive.raw,archive.sha256);
                item.metadata.ifPresent(m->System.out.println("  manifest "+m.manifest.id()+" "+m.manifest.version()));
                item.builds.ifPresent(b->System.out.println("  native targets inspected: "+b.nativeBuilds.size()+"; Wasm present: "+b.wasmPresent));
                for(var p:archive.problems)System.out.println("  problem: "+visibleMetadata(p));
                if(archive.omittedProblems>0)System.out.println("  more problems: "+archive.omittedProblems);
                item.metadata.ifPresent(m->m.metadataProblems.forEach(p->System.out.println("  metadata: "+visibleMetadata(p))));
                if(item.clean())clean++;
            }
            System.out.println(clean+"/"+result.size()+" local files clean within selected checks. No plugin activation, trust approval or upload.");
            return clean==result.size()?0:1;
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();System.err.println("Local package batch interrupted.");return 1;}
        catch(IOException|IllegalArgumentException invalid){System.err.println("Local package batch refused: "+visibleMetadata(invalid.getMessage()));return 1;}
    }

    private static String visibleMetadata(Object value){
        var result=new StringBuilder();
        String.valueOf(value).codePoints().forEach(cp->{
            if(Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT)result.append(String.format(Locale.ROOT,"\\u{%x}",cp));
            else result.appendCodePoint(cp);
        });
        return result.toString();
    }
    public static int runMetadata(String[] args){
        if(args.length!=2){System.err.println("Usage: --inspect-plugin-metadata LOCAL_CALCITE");return 2;}
        try{
            var result=inspectMetadata(Path.of(args[1]));var m=result.manifest;
            System.out.printf(Locale.ROOT,"Local manifest metadata: %s version %s; ABI %d.%d; SHA-256 %s%n",m.id(),m.version(),m.apiMajor(),m.apiMinor(),result.archive.sha256);
            System.out.println("Declared protocols: "+m.protocols()+"; reloadable: "+m.reloadable());
            System.out.println("Declared capability requests (not grants): "+visibleMetadata(m.capabilities()));
            System.out.println("Declared dependencies: "+visibleMetadata(m.dependencies()));
            System.out.println("Directory compatibility rows: "+visibleMetadata(m.directory().compatibility()));
            System.out.println("Directory-only asset names: "+m.directory().pageFiles().stream().sorted().toList());
            for(var issue:result.archive.problems)System.out.println("Structural problem: "+issue);
            for(var issue:result.metadataProblems)System.out.println("Metadata problem: "+issue);
            System.out.println("Bounded ordinary typed manifest family only; no plugin activation, directory approval or upload.");
            return result.archive.problems.isEmpty()&&result.metadataProblems.isEmpty()?0:1;
        }catch(IOException|IllegalArgumentException invalid){System.err.println("Local manifest metadata refused: "+invalid.getMessage());return 1;}
    }

    public static int runBuilds(String[] args){
        if(args.length!=2){System.err.println("Usage: --inspect-plugin-builds LOCAL_CALCITE");return 2;}
        try{
            var result=inspectBuilds(Path.of(args[1]));var archive=result.archive;
            System.out.printf(Locale.ROOT,"Local native build inspection: %d files / %d raw bytes / %d ZIP bytes / SHA-256 %s%n",
                    archive.files,archive.raw,archive.packed,archive.sha256);
            for(var build:result.nativeBuilds){
                System.out.println(build.entry()+": native descriptor classification '"+build.reportedBadge()+"' (self-reported only; every native plugin still needs trust)");
                build.claim().ifPresent(claim->System.out.println("  ABI "+claim.abiVersion()+"; size "+claim.structSize()+"; claims trusted_required="+claim.trustedRequired()+" fuel="+claim.fuel()));
                build.note().ifPresent(System.out::println);
            }
            if(result.wasmPresent)System.out.println("plugin.wasm present; Wasm imports and engine validation are not checked by this native-build inspection.");
            for(var problem:archive.problems)System.out.println("Directory problem: "+problem);
            if(archive.omittedProblems>0)System.out.println("More directory problems: "+archive.omittedProblems);
            System.out.println("Read-only local format and descriptor claims; not code safety, loader acceptance or directory approval. No upload.");
            return archive.problems.isEmpty()?0:1;
        }catch(IOException|IllegalArgumentException invalid){System.err.println("Local native build inspection refused: "+invalid.getMessage());return 1;}
    }

    public static int run(String[] args){
        if(args.length!=2){System.err.println("Usage: --inspect-plugin-upload LOCAL_CALCITE");return 2;}
        try{
            var r=inspect(Path.of(args[1]));
            System.out.printf(Locale.ROOT,"Local directory structural check: %d files / %d raw bytes / %d ZIP bytes / SHA-256 %s%n",
                    r.files,r.raw,r.packed,r.sha256);
            for(String p:r.problems)System.out.println("Directory problem: "+p);
            if(r.omittedProblems>0)System.out.println("More directory problems: "+r.omittedProblems);
            System.out.println("Structural bytes only; manifest semantics, code safety and directory approval not checked. No upload.");
            return r.problems.isEmpty()?0:1;
        }catch(IOException|IllegalArgumentException invalid){System.err.println("Local directory structural check refused: "+invalid.getMessage());return 1;}
    }
}
