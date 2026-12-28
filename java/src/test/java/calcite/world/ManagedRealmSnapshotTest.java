package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmSnapshotTest {
    private static final String OVER="minecraft:overworld";
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag descriptor(long seed){
        return new CompoundTag(Map.of("dimension_type",new StringTag(OVER),"generator",new StringTag("minecraft:normal"),"seed",new LongTag(seed)));
    }
    private static void compressed(Path p,CompoundTag data)throws IOException{
        try(var out=new GZIPOutputStream(Files.newOutputStream(p))){out.write(NbtCodec.writeNamed(new Named("",data)));}
    }
    private static Path realm(Path root,String name,long seed)throws Exception{
        var dir=root.resolve("dimensions/"+name.replace(':','/'));
        for(String sub:List.of("region","entities","poi","data/minecraft"))Files.createDirectories(dir.resolve(sub));
        Files.createFile(dir.resolve("calcite-world-managed"));
        compressed(dir.resolve("calcite-world.dat"),descriptor(seed));
        compressed(dir.resolve("data/minecraft/world_border.dat"),new CompoundTag(Map.of("data",new CompoundTag(Map.of("seed",new LongTag(seed))))));
        var chunk=new ChunkPos(1,-2);
        for(String leaf:List.of("region","entities","poi")){
            try(var file=AnvilRegionFile.open(dir.resolve(leaf),chunk.regionX(),chunk.regionZ(),false)){
                file.write(chunk,NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("fixture",new LongTag(seed),"kind",new StringTag(leaf))))),
                        AnvilCompression.DEFLATE,123);
            }
        }
        return dir;
    }
    private static Map<String,byte[]> bytes(Path path)throws Exception{
        var out=new TreeMap<String,byte[]>();
        try(var f=Files.walk(path)){for(var p:f.toList())if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))out.put(path.relativize(p).toString(),Files.readAllBytes(p));}
        return out;
    }
    private static void same(Map<String,byte[]> a,Map<String,byte[]> b){check(a.keySet().equals(b.keySet()),"file identities");for(String k:a.keySet())check(Arrays.equals(a.get(k),b.get(k)),k);}
    private interface Attempt{void run()throws Exception;}
    private static void refuse(Attempt action)throws Exception{try{action.run();}catch(IOException expected){return;}throw new AssertionError("unsupported managed realm admitted");}
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("managed-realm-snapshots");var root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,99);
            var a=realm(root,"local:w5",5);var b=realm(root,"local:w12",12);
            var aBefore=bytes(a);var bBefore=bytes(b);
            try(var save=SavedWorldStart.open(root)){
                refuse(()->save.snapshotManagedRealm("other","local:w5",descriptor(5)));
                refuse(()->save.snapshotManagedRealm("local","local:w5",descriptor(12)));
                Files.createDirectory(a.resolve("storage"));refuse(()->save.snapshotManagedRealm("local","local:w5",descriptor(5)));Files.delete(a.resolve("storage"));
                var secret=a.resolve("data/minecraft/private.db");Files.writeString(secret,"must never enter backup");
                refuse(()->save.snapshotManagedRealm("local","local:w5",descriptor(5)));Files.delete(secret);
                var alias=a.resolve("region/r.9.9.mca");
                try{
                    Files.createSymbolicLink(alias,b.resolve("region/r.0.-1.mca"));
                    refuse(()->save.snapshotManagedRealm("local","local:w5",descriptor(5)));Files.delete(alias);
                }catch(UnsupportedOperationException|FileSystemException ignored){}
                var nested=a.resolve("data/minecraft/calcite-world.dat");Files.createFile(nested);
                refuse(()->save.snapshotManagedRealm("local","local:w5",descriptor(5)));Files.delete(nested);
                var result=save.snapshotManagedRealm("local","local:w5",descriptor(5));
                check(result.files()==aBefore.size()&&result.bytes()==aBefore.values().stream().mapToLong(f->f.length).sum(),"bounded count");
                same(aBefore,bytes(result.destination().resolve("world")));
                check(Files.readString(result.destination().resolve("manifest.tsv")).contains("world=local:w5"),"manifest realm");
                same(aBefore,bytes(a));same(bBefore,bytes(b));
            }
            check(ServerMain.run(new String[]{"--snapshot-managed-world",root.toString(),"local:w12",OVER,"minecraft:normal","12"})==0,"actual local CLI");
            var snapshots=root.resolve(".calcite-java-world-snapshots");
            try(var files=Files.list(snapshots)){
                var list=files.toList();check(list.size()==2&&list.stream().allMatch(p->p.getFileName().toString().startsWith("snapshot-")),"two independent atomic snapshots");
                for(var snap:list){var body=bytes(snap.resolve("world"));
                    if(Files.readString(snap.resolve("manifest.tsv")).contains("world=local:w5"))same(aBefore,body);else same(bBefore,body);
                    var region=snap.resolve("world/region");
                    try(var file=AnvilRegionFile.openReadOnly(region,0,-1)){check(file.read(new ChunkPos(1,-2)).isPresent(),"copied MCA opens cold");}
                }
            }
            same(aBefore,bytes(a));same(bBefore,bytes(b));
            System.out.println("managed realm snapshot: two actual independently cold MCA sets, exact physical bytes/manifest, wrong owner/seed/provider/database/nested world refused");
        }finally{try(var f=Files.walk(tmp)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
