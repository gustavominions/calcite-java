package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Actual newly published managed Anvil owners; no injected fixture descriptor. */
public final class ManagedRealmCreationTest {
    private static final String TYPE="minecraft:the_end",GEN="minecraft:end",A="local:first",B="local:second",SAME="local:copy";
    private static final ChunkPos CENTER=new ChunkPos(100,100);
    private static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));}
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    @FunctionalInterface interface Attempt{void run()throws Exception;}
    private static void refuse(Attempt run)throws Exception{
        try{run.run();}catch(IOException expected){return;}throw new AssertionError("foreign managed creation admitted");
    }
    private static Path folder(Path root,String name){return root.resolve("dimensions/"+name.replace(':','/'));}
    private static Map<ChunkPos,byte[]> rows(Path root,String name)throws IOException{
        var out=new LinkedHashMap<ChunkPos,byte[]>();
        try(var file=AnvilRegionFile.openReadOnly(folder(root,name).resolve("region"),CENTER.regionX(),CENTER.regionZ())){
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var pos=new ChunkPos(100+x,100+z);out.put(pos,file.read(pos).orElseThrow());
            }
        }
        return out;
    }
    private static void cli(Path root,Path assets,String name,long seed)throws IOException{
        check(ServerMain.run(new String[]{"--create-managed-world",root.toString(),name,TYPE,GEN,Long.toString(seed),assets.toString()})==0,"actual creation CLI");
    }
    private static Map<ChunkPos,byte[]> generate(Path root,Path assets,String name,long seed)throws Exception{
        byte[] independent;
        try(var save=SavedWorldStart.open(root)){
            var actual=save.prepareManagedRealm("local",name,descriptor(seed),SurfaceAssets.open(assets.resolve("surface.json.gz")),
                    CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null).generation();
            check(actual.seed()==seed,"native plugin own seed differs");
            var job=actual.begin(CENTER);while(job.advance()){}
            independent=FreshStockLighting.finishStorage(CENTER,job.take().orElseThrow(),actual.sky(),SavedChunkTicks.WORLDGEN,
                    save.metadata().time(),GeneratedBlockRegistry.stock()).document().bytes();
        }
        String[] args={"--stage-managed-chunk",root.toString(),name,TYPE,GEN,Long.toString(seed),assets.toString(),"100","100"};
        check(ServerMain.run(args)==0,"new realm physical stage");
        var partial=rows(root,name);args[0]="--finish-managed-chunk";
        check(ServerMain.run(args)==0,"new realm physical FULL");
        var full=rows(root,name);
        check(Arrays.equals(independent,full.get(CENTER)),"resumed new realm differs from uninterrupted generator");
        for(var row:partial.entrySet())if(!row.getKey().equals(CENTER))
            check(Arrays.equals(row.getValue(),full.get(row.getKey())),"neighbor changed");
        return full;
    }
    public static void main(String[] args)throws Exception{
        var assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        var tmp=Files.createTempDirectory("managed-created-realms");var root=tmp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){
                refuse(()->save.createManagedRealm("foreign",A,descriptor(5),assets));
                refuse(()->save.createManagedRealm("local","local:../bad",descriptor(5),assets));
                refuse(()->save.createManagedRealm("local",A,new CompoundTag(Map.of("seed",new LongTag(5))),assets));
                refuse(()->save.createManagedRealm("local",A,descriptor(5),tmp.resolve("missing-assets")));
                check(!Files.exists(folder(root,A)),"invalid creation published a world");
                try{
                    save.createManagedRealm("local",A,descriptor(5),assets,phase->{
                        if(phase==ManagedRealmCreation.Phase.STAGED)throw new IOException("controlled staged cut");
                    });throw new AssertionError("missing staged cut");
                }catch(IOException expected){check(expected.getMessage().contains("controlled staged cut"),expected.toString());}
                check(!Files.exists(folder(root,A)),"private stage published too soon");
                try(var list=Files.list(folder(root,A).getParent())){
                    var stage=list.filter(p->p.getFileName().toString().startsWith("~calcite-new-")).findFirst().orElseThrow();
                    ManagedAnvilRealm.verify(root,stage,descriptor(5));
                }
            }
            cli(root,assets,A,5);
            try(var save=SavedWorldStart.open(root)){
                byte[] descriptor=Files.readAllBytes(folder(root,A).resolve("calcite-world.dat"));
                check(!save.createManagedRealm("local",A,descriptor(5),assets).created(),"existing world replaced");
                refuse(()->save.createManagedRealm("local",A,descriptor(12),assets));
                refuse(()->save.createManagedRealm("local",A+"/nested",descriptor(5),assets));
                check(Arrays.equals(descriptor,Files.readAllBytes(folder(root,A).resolve("calcite-world.dat"))),"existing descriptor changed");
                try{
                    save.createManagedRealm("local",B,descriptor(12),assets,phase->{
                        if(phase==ManagedRealmCreation.Phase.PUBLISHED)throw new IOException("controlled postpublication cut");
                    });throw new AssertionError("missing published cut");
                }catch(IOException expected){check(expected.getMessage().contains("controlled postpublication cut"),expected.toString());}
            }
            cli(root,assets,B,12);cli(root,assets,SAME,5);
            var first=generate(root,assets,A,5);var second=generate(root,assets,B,12);var same=generate(root,assets,SAME,5);
            int different=0;
            for(var pos:first.keySet()){
                check(Arrays.equals(first.get(pos),same.get(pos)),"same-seed separate owner physical row differs");
                if(!Arrays.equals(first.get(pos),second.get(pos)))different++;
            }
            check(different>0,"different managed seeds produced identical rows");
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77,"managed creation changed global root seed");}
            System.out.println("managed native creation: stage/publish cuts, 3 real separate worlds, "+different+"/9 different seeded physical rows, all nine same-seed rows exact, 3 uninterrupted FULL comparisons; root seed unchanged");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
