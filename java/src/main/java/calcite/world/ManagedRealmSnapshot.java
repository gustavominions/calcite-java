package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Non-destructive, exclusive cold copy of a managed Anvil realm.
 * Native D2610 snapshot keeps its source intact; this bounded Java local route
 * publishes a fresh directory rather than replacing an older snapshot.
 * No guest world handle, live unload, delete or provider access. */
public final class ManagedRealmSnapshot {
    private static final long MAX_BYTES=8L*1024*1024*1024;
    private static final int MAX_ENTRIES=65536,MAX_DEPTH=24;
    private static final Set<String> TOP=Set.of("region","entities","poi","data","calcite-world.dat","calcite-world-managed");
    private static final Set<String> FILES=Set.of("calcite-world.dat","calcite-world-managed");
    private static final Set<String> SAVED_DATA=Set.of("data/minecraft/world_border.dat","data/minecraft/chunk_tickets.dat",
            "data/minecraft/raids.dat","data/minecraft/ender_dragon_fight.dat","data/calcite/guards.dat");
    private static boolean known(Path relative,boolean directory){
        for(Path component:relative)if(!component.toString().matches("[A-Za-z0-9_.-]+"))return false;
        String name=relative.toString().replace('\\','/');
        if(relative.getNameCount()==1)return directory?!FILES.contains(name):FILES.contains(name);
        if(directory)return name.equals("data/minecraft")||name.equals("data/calcite");
        if(SAVED_DATA.contains(name))return true;
        return name.matches("(region|entities|poi)/(r\\.-?\\d+\\.-?\\d+\\.mca|c\\.-?\\d+\\.-?\\d+\\.mcc)");
    }
    private ManagedRealmSnapshot(){}
    public record Result(Path destination,int files,long bytes){}
    private record Entry(boolean directory,long size,java.nio.file.attribute.FileTime modified,Object key){}
    private static Entry fingerprint(BasicFileAttributes a){return new Entry(a.isDirectory(),a.isDirectory()?0:a.size(),a.lastModifiedTime(),a.fileKey());}
    private static Map<String,Entry> inventory(Path source)throws IOException{
        var entries=new TreeMap<String,Entry>();
        long[] total={0};
        Files.walkFileTree(source,EnumSet.noneOf(FileVisitOption.class),MAX_DEPTH,new SimpleFileVisitor<>(){
            private void add(Path path,BasicFileAttributes attrs)throws IOException{
                if(path.equals(source))return;
                var relative=source.relativize(path);
                String top=relative.getName(0).toString();
                String key=relative.toString().replace('\\','/');
                if(!TOP.contains(top)||relative.getNameCount()==1&&FILES.contains(top)==attrs.isDirectory()
                        ||relative.getNameCount()>1&&FILES.contains(path.getFileName().toString())
                        ||!known(relative,attrs.isDirectory()))
                    throw new IOException("unexpected or nested file in managed realm: "+key);
                if(attrs.isSymbolicLink()||!attrs.isDirectory()&&!attrs.isRegularFile())
                    throw new IOException("not a real managed realm file: "+key);
                if(entries.size()>=MAX_ENTRIES)throw new IOException("managed realm snapshot entry limit");
                if(attrs.isRegularFile()){
                    total[0]=Math.addExact(total[0],attrs.size());
                    if(total[0]>MAX_BYTES)throw new IOException("managed realm snapshot byte limit");
                    // Native owned Anvil files are not aliases of another real world.
                    try{
                        if(((Number)Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)).longValue()!=1)
                            throw new IOException("hard-linked managed realm file");
                    }catch(UnsupportedOperationException|IllegalArgumentException ignored){}
                }
                entries.put(key,fingerprint(attrs));
            }
            @Override public FileVisitResult preVisitDirectory(Path path,BasicFileAttributes attrs)throws IOException{
                add(path,attrs);return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path path,BasicFileAttributes attrs)throws IOException{
                add(path,attrs);
                if(attrs.isDirectory())throw new IOException("managed realm depth limit");
                return FileVisitResult.CONTINUE;
            }
        });
        return entries;
    }
    private static String digest(Path file,Path copy,Entry expected)throws IOException{
        var before=fingerprint(Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS));
        if(before.directory||!before.equals(expected))throw new IOException("managed realm file changed before copy");
        try(var in=Files.newInputStream(file,NOFOLLOW_LINKS);
            var out=copy==null?OutputStream.nullOutputStream():Files.newOutputStream(copy,StandardOpenOption.CREATE_NEW,NOFOLLOW_LINKS)){
            var sha=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[65536];long size=0;
            for(int n;(n=in.read(buffer))!=-1;){
                if((size+=n)>expected.size)throw new IOException("managed realm grew during snapshot");
                sha.update(buffer,0,n);out.write(buffer,0,n);
            }
            if(size!=expected.size||!expected.equals(fingerprint(Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS))))
                throw new IOException("managed realm file changed during snapshot");
            return HexFormat.of().formatHex(sha.digest());
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    static void absent(Path path)throws IOException{
        try{Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}
        catch(NoSuchFileException absent){return;}throw new IOException("nested world or conflicting snapshot path");
    }
    private static Map<String,Entry> validate(Path root,Path source,CompoundTag request)throws IOException{
        for(Path parent=source.getParent();!parent.equals(root);parent=parent.getParent())absent(parent.resolve("calcite-world.dat"));
        ManagedAnvilRealm.verify(root,source,request);
        var baseline=inventory(source);
        if(baseline.get("calcite-world-managed").size()!=0)throw new IOException("native managed marker is not empty");
        return baseline;
    }
    static void preflight(Path root,Path source,CompoundTag request)throws IOException {validate(root,source,request);}
    /** v2 records empty directories as well as file hashes. All paths are
     * regenerated from the bounded whitelist, never interpreted from a manifest. */
    static byte[] exactManifest(Path root,Path source,String dimension,CompoundTag request)throws IOException{
        var entries=validate(root,source,request);
        var rows=new TreeMap<String,String>();
        for(var entry:entries.entrySet())rows.put(entry.getKey(),entry.getValue().directory?"-":
                digest(source.resolve(entry.getKey()),null,entry.getValue()));
        if(!entries.equals(inventory(source)))throw new IOException("managed realm changed during manifest");
        return manifest(dimension,rows);
    }
    static byte[] journaledManifest(byte[] plain){
        return new String(plain,StandardCharsets.US_ASCII).replaceFirst("snapshot v2\n","snapshot v2 journaled\n").getBytes(StandardCharsets.US_ASCII);
    }
    private static byte[] manifest(String dimension,Map<String,String> rows){
        var out=new StringBuilder("calcite java managed realm snapshot v2\nworld=").append(dimension).append('\n');
        for(var row:rows.entrySet())out.append(row.getValue()).append('\t').append(row.getKey()).append('\n');
        return out.toString().getBytes(StandardCharsets.US_ASCII);
    }
    static byte[] copyExact(Path root,Path source,Path dest,String dimension,CompoundTag request)throws IOException{
        var before=exactManifest(root,source,dimension,request);
        var entries=validate(root,source,request);
        Files.createDirectory(dest);
        for(var entry:entries.entrySet()){
            var target=dest.resolve(entry.getKey());
            if(entry.getValue().directory)Files.createDirectory(target);
            else{
                digest(source.resolve(entry.getKey()),target,entry.getValue());
                try(var ch=java.nio.channels.FileChannel.open(target,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){ch.force(true);}
            }
        }
        for(var entry:entries.entrySet().stream().filter(e->e.getValue().directory)
                .sorted(Map.Entry.<String,Entry>comparingByKey().reversed()).toList())
            RescueFilesystem.syncDirectory(dest.resolve(entry.getKey()));
        RescueFilesystem.syncDirectory(dest);
        if(!Arrays.equals(before,exactManifest(root,source,dimension,request))||
                !Arrays.equals(before,exactManifest(root,dest,dimension,request)))
            throw new IOException("managed rollback copy differs from exact source");
        return before;
    }
    static Result write(Path root,Path source,String dimension,CompoundTag request)throws IOException{
        return write(root,source,dimension,request,null);
    }
    static Result write(Path root,Path source,String dimension,CompoundTag request,
            ManagedRealmPartialChunks.SnapshotJournal journal)throws IOException{
        var baseline=validate(root,source,request);
        long bytes=baseline.values().stream().mapToLong(Entry::size).sum();
        Path snapshots=root.resolve(".calcite-java-world-snapshots");
        try{Files.createDirectory(snapshots);RescueFilesystem.syncDirectory(root);}
        catch(FileAlreadyExistsException exists){
            if(!Files.isDirectory(snapshots,NOFOLLOW_LINKS))throw new IOException("snapshot root not a real directory",exists);
        }
        if(Files.getFileStore(snapshots).getUsableSpace()<bytes+1048576L)throw new IOException("insufficient snapshot storage");
        String name=UUID.randomUUID().toString();
        Path stage=snapshots.resolve(".pending-"+name),dest=snapshots.resolve("snapshot-"+name);
        Files.createDirectory(stage);
        try{
            var copied=Files.createDirectory(stage.resolve("world"));
            var hashes=new TreeMap<String,String>();
            for(var entry:baseline.entrySet()){
                Path to=copied.resolve(entry.getKey());
                if(entry.getValue().directory){Files.createDirectory(to);continue;}
                String hash=digest(source.resolve(entry.getKey()),to,entry.getValue());
                try(var channel=java.nio.channels.FileChannel.open(to,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
                var toEntry=fingerprint(Files.readAttributes(to,BasicFileAttributes.class,NOFOLLOW_LINKS));
                if(!hash.equals(digest(to,null,toEntry)))throw new IOException("snapshot copy verification failed");
                hashes.put(entry.getKey(),hash);
            }
            if(!baseline.equals(inventory(source)))throw new IOException("managed realm changed before snapshot publication");
            for(var row:hashes.entrySet())if(!row.getValue().equals(digest(source.resolve(row.getKey()),null,baseline.get(row.getKey()))))
                throw new IOException("managed realm source changed before snapshot publication");
            ManagedAnvilRealm.verify(root,source,request);
            // Marker and metadata are ordinary copied bytes, validated before and after the cut.
            Path manifest=stage.resolve("manifest.tsv");
            var rows=new TreeMap<>(hashes);
            for(var row:baseline.entrySet())if(row.getValue().directory)rows.put(row.getKey(),"-");
            byte[] image=manifest(dimension,rows);
            if(journal!=null)image=journaledManifest(image);
            Files.write(manifest,image,StandardOpenOption.CREATE_NEW,NOFOLLOW_LINKS);
            try(var channel=java.nio.channels.FileChannel.open(manifest,StandardOpenOption.WRITE,NOFOLLOW_LINKS)){channel.force(true);}
            for(var entry:baseline.entrySet().stream().filter(e->e.getValue().directory).sorted(Map.Entry.<String,Entry>comparingByKey().reversed()).toList())
                RescueFilesystem.syncDirectory(copied.resolve(entry.getKey()));
            RescueFilesystem.syncDirectory(copied);RescueFilesystem.syncDirectory(stage);
            if(journal!=null)journal.verify();
            absent(dest);
            Files.move(stage,dest,StandardCopyOption.ATOMIC_MOVE);
            RescueFilesystem.syncDirectory(snapshots);
            return new Result(dest,hashes.size(),bytes);
        }finally{
            if(Files.isDirectory(stage,NOFOLLOW_LINKS))try(var files=Files.walk(stage)){
                for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
    }
    public static int run(String[] args){
        boolean journaled=args[0].endsWith("-journaled");
        if(args.length!=(journaled?9:6)){System.err.println("Usage: --snapshot-managed-world[-journaled] WORLD OWNER:PATH DIMENSION_TYPE GENERATOR SEED [X Z JOURNAL_DIR]");return 2;}
        try{
            String dimension=args[2];int colon=dimension.indexOf(':');
            if(colon<=0)throw new IOException("managed world must include plugin namespace");
            String owner=dimension.substring(0,colon);
            var request=new CompoundTag(Map.of("dimension_type",new StringTag(args[3]),"generator",new StringTag(args[4]),"seed",new LongTag(Long.parseLong(args[5]))));
            try(var save=SavedWorldStart.open(Path.of(args[1]))){
                var result=journaled?save.snapshotManagedRealmJournaled(owner,dimension,request,
                        new ChunkPos(Integer.parseInt(args[6]),Integer.parseInt(args[7])),Path.of(args[8])):
                        save.snapshotManagedRealm(owner,dimension,request);
                System.out.println("Cold managed realm snapshot saved: "+result.destination()+" ("+result.files()+" files, "+result.bytes()+" bytes).");
            }
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Managed realm snapshot refused: "+failure.getMessage());return 1;}
    }
}
