package calcite.world;

import calcite.plugin.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Cold managed-provider owner. It reads the provider's own physical store under the real save
 * lease; no fallback to Anvil, provider registration, arbitrary guest file grants or unsynced write.
 * Shared provider rescue replay is not supported by this slice: an existing empty dedicated journal
 * directory is required before a provider record may be read. */
public final class ManagedProviderRealm {
    private ManagedProviderRealm(){}
    public record Row(Key key,Optional<Revision> revision,Optional<CalciteV1StorageSections.Value> payload){}
    public record Result(String world,int format,List<Row> rows,Map<Kind,List<Position>> regions,
                         Map<Key,List<Long>> presence){
        public Result{rows=List.copyOf(rows);regions=Map.copyOf(regions);presence=Map.copyOf(presence);}
    }
    /** Unforgeable outside this leased owner, tied to exact thread, directory identities, pin and metadata. */
    public static final class Binding {
        private final Thread owner=Thread.currentThread();
        private final FileLock lease;
        private final String dimension,target;
        private final StorageProviderPin.Pin pin;
        private final Path worldRoot,folder,directory,journal;
        private final Map<Path,Object> directoryKeys;
        private final WorldTimeFiles.Image descriptor,pinImage;
        private boolean active=true;
        private Binding(Path root,Path folder,String dimension,String target,StorageProviderPin.Pin pin,Path journal,
                        FileLock lease)throws IOException{
            this.worldRoot=root;this.folder=folder;this.dimension=dimension;this.target=target;this.pin=pin;
            this.directory=folder.resolve("storage").resolve(pin.provider());this.journal=journal;this.lease=lease;
            this.descriptor=WorldTimeFiles.Image.capture(folder.resolve("calcite-world.dat"));
            this.pinImage=WorldTimeFiles.Image.capture(folder.resolve("storage/pin.txt"));
            var dirs=new LinkedHashMap<Path,Object>();
            for(Path leaf:List.of(directory,journal))for(Path p=leaf;p!=null;p=p.getParent())dirs.putIfAbsent(p,dirKey(p));
            directoryKeys=Map.copyOf(dirs);requireCurrent();
        }
        public String provider(){return pin.provider();}
        public int format(){return pin.format();}
        public String world(){return pin.world();}
        public String dimension(){return dimension;}
        public String target(){return target;}
        public Path directory(){return directory;}
        public void requireCurrent()throws IOException{
            if(!active||Thread.currentThread()!=owner||!lease.isValid()||lease.isShared())throw new IOException("managed provider owner ended");
            for(var entry:directoryKeys.entrySet())if(!Objects.equals(entry.getValue(),dirKey(entry.getKey())))
                throw new IOException("managed provider directory identity changed");
            descriptor.verify();pinImage.verify();
            if(!StorageProviderPin.read(folder).filter(pin::equals).isPresent())throw new IOException("managed provider pin changed");
            absent(worldRoot.resolve(".calcite-world-ops"));absent(folder.resolve("storage/pin.txt.part"));
            for(Path p=folder.getParent();!p.equals(worldRoot);p=p.getParent())absent(p.resolve("calcite-world.dat"));
            for(String leaf:List.of("region","entities","poi","calcite-world-managed"))absent(folder.resolve(leaf));
            try(var paths=Files.list(journal)){if(paths.findAny().isPresent())throw new IOException("managed provider requires rescue recovery first");}
        }
    }
    private static Object dirKey(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isDirectory()||attrs.fileKey()==null)throw new IOException("managed provider requires an identified real directory");
        return attrs.fileKey();
    }
    private static void absent(Path path)throws IOException{
        try{Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);}catch(NoSuchFileException ok){return;}
        throw new IOException("managed provider refuses pending or mixed storage: "+path.getFileName());
    }
    static Result read(Path root,Path folder,String id,CompoundTag expected,Path givenJournal,FileLock lease,
                       PluginHost host,List<Key> requested)throws IOException{
        if(expected==null||!expected.children().keySet().equals(Set.of("dimension_type","generator","seed","storage"))
                ||!(expected.children().get("dimension_type") instanceof StringTag type)
                ||!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(type.value())
                ||!(expected.children().get("generator") instanceof StringTag generator)||generator.value().isBlank()
                ||!(expected.children().get("seed") instanceof LongTag)
                ||!(expected.children().get("storage") instanceof StringTag target)
                ||!target.value().matches("[a-z][a-z0-9_-]{0,63}:[a-z0-9_-][a-z0-9_./-]{0,127}")
                ||target.value().equals("minecraft:anvil"))throw new IOException("requires exact managed provider settings");
        Path journal=givenJournal.toAbsolutePath().normalize();
        if(journal.startsWith(root)||root.startsWith(journal))throw new IOException("provider rescue directory must be dedicated and outside the save");
        for(Path p=folder.getParent();!p.equals(root);p=p.getParent())absent(p.resolve("calcite-world.dat"));
        var file=folder.resolve("calcite-world.dat");var attrs=Files.readAttributes(file,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!attrs.isRegularFile()||attrs.size()>65536)throw new IOException("invalid managed provider metadata");
        try(var input=Files.newInputStream(file,NOFOLLOW_LINKS)){
            if(!expected.equals(NbtCodec.readCompressedNamed(input,new NbtCodec.Limits(16,256,65536,256)).tag()))
                throw new IOException("managed provider settings differ");
        }
        var pin=StorageProviderPin.read(folder).orElseThrow(()->new IOException("missing managed provider pin"));
        List<Key> keys=List.copyOf(requested);
        if(keys.isEmpty()||keys.size()>32||new HashSet<>(keys).size()!=keys.size())throw new IOException("invalid managed provider read batch");
        for(var key:keys)if(Math.abs((long)key.position().x())>=1_875_000||Math.abs((long)key.position().z())>=1_875_000)
            throw new IOException("managed provider chunk outside world bounds");
        var binding=new Binding(root,folder,id,target.value(),pin,journal,lease);
        try{
            byte[] captured=binding.descriptor.bytes();
            if(captured==null||captured.length>65536||!expected.equals(NbtCodec.readCompressedNamed(new java.io.ByteArrayInputStream(captured),
                    new NbtCodec.Limits(16,256,65536,256)).tag()))throw new IOException("managed provider metadata changed before bind");
            var result=host.readManagedStorage(binding,view->{
                var regions=new EnumMap<Kind,List<Position>>(Kind.class);
                for(var kind:Kind.values()){
                    var found=List.copyOf(view.regions(kind));
                    if(found.size()>4096||new HashSet<>(found).size()!=found.size())throw new IOException("invalid provider region list");
                    for(var pos:found)if(Math.abs((long)pos.x())>58600||Math.abs((long)pos.z())>58600)throw new IOException("provider region too far");
                    regions.put(kind,found);
                }
                var masks=new LinkedHashMap<Key,List<Long>>();var rows=new ArrayList<Row>();long size=0;
                for(var key:keys){
                    var pos=key.position();var region=new Key(key.kind(),new Position(pos.x()>>5,pos.z()>>5));
                    if(!masks.containsKey(region)){
                        var mask=List.copyOf(view.presence(region));
                        if(mask.size()!=16)throw new IOException("invalid provider presence bitmap");masks.put(region,mask);
                    }
                    Row row=switch(view.read(key)){
                        case CalciteV1StorageSession.Missing ignored->new Row(key,Optional.empty(),Optional.empty());
                        case CalciteV1StorageSession.Record record->new Row(key,Optional.of(record.revision()),record.payload());
                        case CalciteV1StorageSession.Sections split->new Row(key,Optional.of(split.revision()),Optional.of(split.joined()));
                        case CalciteV1StorageSession.Broken broken->throw new IOException(broken.reason());
                        case CalciteV1StorageSession.ReadFailed failed->throw new IOException(failed.reason());
                    };
                    if(key.kind()==Kind.CHUNK&&row.revision().isPresent()&&row.payload().isEmpty())throw new IOException("provider chunk tombstone unsupported");
                    if(row.payload().isPresent()){
                        byte[] bytes=row.payload().get().bytes();size+=bytes.length;
                        if(size>16L*1024*1024)throw new IOException("managed provider read batch exceeds 16 MiB");
                        if(key.kind()==Kind.CHUNK){var doc=ChunkNbtDocument.read(bytes);
                            if(!doc.position().equals(new ChunkPos(pos.x(),pos.z())))throw new IOException("provider chunk position differs");
                        }else{
                            var doc=ChunkSidecarNbt.read(bytes);
                            if(key.kind()==Kind.ENTITIES){var coords=ChunkSidecarNbt.fixedInts(doc.children().get("Position"),2);
                                if(coords.error()!=null||coords.numbers()[0]!=pos.x()||coords.numbers()[1]!=pos.z())throw new IOException("provider entity position differs");}
                        }
                    }
                    rows.add(row);
                }
                return new Result(pin.world(),pin.format(),rows,regions,masks);
            });
            binding.requireCurrent();return result;
        }finally{binding.active=false;}
    }
}
