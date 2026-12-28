package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class ManagedRealmRollbackTest {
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
    private static final String NAME="local:arena";
    private static String id(ManagedRealmSnapshot.Result snap){return snap.destination().getFileName().toString().substring("snapshot-".length());}
    private static void edit(Path realm,long n)throws Exception{
        var chunk=new ChunkPos(1,-2);
        for(String kind:List.of("region","entities","poi")){
            try(var file=AnvilRegionFile.open(realm.resolve(kind),0,-1,true)){
                file.write(chunk,NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("fixture",new LongTag(n),"kind",new StringTag(kind))))),AnvilCompression.DEFLATE,321+(int)n);
                file.force();
            }
        }
        Files.delete(realm.resolve("data/minecraft/world_border.dat"));
        compressed(realm.resolve("data/minecraft/world_border.dat"),new CompoundTag(Map.of("data",new CompoundTag(Map.of("seed",new LongTag(n))))));
    }
    private static ManagedRealmRollback.Result resume(Path root,String id)throws Exception{
        try(var save=SavedWorldStart.open(root)){return save.rollbackManagedRealm("local",NAME,descriptor(5),id,true);}
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("managed-realm-rollback");var root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,99);
            var a=realm(root,NAME,5);var b=realm(root,"local:other",12);
            var initial=bytes(a);var other=bytes(b);
            ManagedRealmSnapshot.Result snapshot,foreign;
            try(var save=SavedWorldStart.open(root)){
                snapshot=save.snapshotManagedRealm("local",NAME,descriptor(5));
                foreign=save.snapshotManagedRealm("local","local:other",descriptor(12));
            }
            String snap=id(snapshot);byte[] originalManifest=Files.readAllBytes(snapshot.destination().resolve("manifest.tsv"));
            edit(a,6);var before=bytes(a);
            try(var save=SavedWorldStart.open(root)){
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),id(foreign),false));
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(12),snap,false));
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),"../anything",false));
                Files.createDirectory(a.resolve("storage"));
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false));
                Files.delete(a.resolve("storage"));
                Path manifests=snapshot.destination().resolve("manifest.tsv");
                Files.writeString(manifests,"wrong");
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false));
                Files.write(manifests,originalManifest);
                // Empty optional directories are part of the v2 witness.
                Files.createDirectory(snapshot.destination().resolve("world/data/calcite"));
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false));
                Files.delete(snapshot.destination().resolve("world/data/calcite"));
                Path receiptDir=Files.createDirectory(root.resolve(".calcite-java-managed-stages"));
                Path receipt=Files.createFile(receiptDir.resolve(SavedWorldWritePlan.digest(NAME.getBytes(java.nio.charset.StandardCharsets.US_ASCII))+".txt"));
                refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false));
                Files.delete(receipt);Files.delete(receiptDir);
                same(before,bytes(a));
                var result=save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false);
                same(before,bytes(result.previous()));same(initial,bytes(a));
            }
            // Each real interruption occurs after its directory publication and
            // sync, then restores on an independent exclusive lease.
            int n=10;
            for(var phase:ManagedRealmRollback.Phase.values()){
                edit(a,n++);before=bytes(a);
                try(var save=SavedWorldStart.open(root)){
                    try{
                        save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false,reached->{
                            if(reached==phase)throw new IOException("controlled rollback interruption "+phase);
                        });throw new AssertionError("cut not reached");
                    }catch(IOException expected){check(expected.getMessage().contains("controlled rollback interruption"),expected.toString());}
                }
                if(phase==ManagedRealmRollback.Phase.PREPARED)same(before,bytes(a));
                if(phase==ManagedRealmRollback.Phase.PREVIOUS_MOVED)check(Files.notExists(a),"previous move not exposed");
                if(phase==ManagedRealmRollback.Phase.REPLACEMENT_MOVED)same(initial,bytes(a));
                try(var save=SavedWorldStart.open(root)){
                    refuse(()->save.snapshotManagedRealm("local",NAME,descriptor(5)));
                    refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),snap,false));
                    refuse(()->save.rollbackManagedRealm("local",NAME,descriptor(5),id(foreign),true));
                }
                var result=resume(root,snap);same(before,bytes(result.previous()));same(initial,bytes(a));
                same(initial,bytes(snapshot.destination().resolve("world")));same(other,bytes(b));
                check(Arrays.equals(originalManifest,Files.readAllBytes(snapshot.destination().resolve("manifest.tsv"))),"snapshot manifest changed");
                try(var file=AnvilRegionFile.openReadOnly(a.resolve("region"),0,-1)){
                    check(file.read(new ChunkPos(1,-2)).isPresent(),"restored terrain cold opens");
                }
            }
            edit(a,19);before=bytes(a);
            check(ServerMain.run(new String[]{"--rollback-managed-world",root.toString(),NAME,OVER,"minecraft:normal","5",snap})==0,"actual rollback CLI");
            same(initial,bytes(a));same(other,bytes(b));
            try(var list=Files.list(root.resolve(".calcite-java-world-rollbacks"))){
                var txs=list.toList();check(txs.size()==5,"five retained previous worlds");
                for(var tx:txs)check(Files.isDirectory(tx.resolve("previous")),"previous world was discarded");
                boolean found=false;for(var tx:txs){var saved=bytes(tx.resolve("previous"));
                    if(Arrays.equals(saved.get("region/r.0.-1.mca"),before.get("region/r.0.-1.mca"))){same(before,saved);found=true;}
                }check(found,"CLI original not retained");
            }
            System.out.println("managed rollback: five physical restores incl 3 interrupted cuts, five complete previous backups, exact source snapshots and foreign realm, 8 refusals");
        }finally{try(var f=Files.walk(tmp)){for(var p:f.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
