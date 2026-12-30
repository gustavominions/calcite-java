package calcite.world;

import calcite.plugin.PluginHost;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.Named;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/** Real D2648 disjoint source admission across an unresolved provider batch and process loss. */
public final class ManagedProviderGeneratedAppendTest {
    private static final String ID="local:realm",WORLD="102030405060708090a0b0c0d0e0f001";
    private static final ChunkPos A=new ChunkPos(3,1),B=new ChunkPos(4,1),TORN=new ChunkPos(5,2);
    private static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Key key(ChunkPos at){return new Key(Kind.CHUNK,new Position(at.x(),at.z()));}
    private static Path expected(Path temp,ChunkPos at){return temp.resolve("source."+at.x()+"."+at.z()+".nbt");}
    private static Object identity(Path path)throws IOException{return Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey();}
    private static void properties(Path temp){
        System.setProperty("calcite.test.provider.trace",temp.resolve("provider-trace").toString());
        System.setProperty("calcite.test.provider.journal",temp.resolve("journal").toString());
    }
    private static void requireExact(ManagedProviderSaveQueue q,ChunkPos at,byte[] body,ManagedProviderSaveQueue.Stage stage)throws IOException{
        var row=q.read(key(at));require(row.stage()==stage&&Arrays.equals(row.row().payload().orElseThrow().bytes(),body),"source row stage and exact bytes "+at+" "+row.stage());
    }
    private static void child(Path temp,Path assets)throws Exception{
        Path root=temp.resolve("world"),journal=temp.resolve("journal"),file=journal.resolve("journal-1.bin");
        StockWorldInitializer.createFlat(root,assets,99);Path store=root.resolve("dimensions/local/realm/storage/local");
        Files.createDirectories(store);Path folder=store.getParent().getParent();
        Files.writeString(store.getParent().resolve("pin.txt"),"calcite storage pin\nformat=1\nprovider=local\nprovider-format=7\nworld="+WORLD+"\n");
        var descriptor=ManagedProviderGeneratedPartialTest.descriptor();
        try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){out.write(NbtCodec.writeNamed(new Named("",descriptor)));}
        Files.createDirectory(journal);properties(temp);
        var host=new PluginHost(temp.resolve("plugin-data"),Set.of("local"));
        host.loadTrusted(ManagedProviderRealmTest.jar(temp));
        var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor,journal,host);
        // Both cuts are authentically generated before any provider mutation; the
        // second covers a different center and provides a disjoint three-row batch.
        var a=queue.prepareGenerated(A,assets);var b=queue.prepareGenerated(B,assets);
        var ar=a.rows();var br=b.rows();
        var first=ar.keySet().stream().filter(at->at.x()==2).toList();
        var second=br.keySet().stream().filter(at->at.x()==4).toList();
        require(first.size()==3&&second.size()==3,"two genuine independent provider source groups");
        first.forEach(at->{try{Files.write(expected(temp,at),ar.get(at));}catch(IOException e){throw new UncheckedIOException(e);}});
        second.forEach(at->{try{Files.write(expected(temp,at),br.get(at));}catch(IOException e){throw new UncheckedIOException(e);}});
        Files.write(expected(temp,TORN),br.get(TORN));
        System.setProperty("calcite.test.provider.refuseChunk","true");
        synchronized(save){
            require(queue.handoffGenerated(a,first).retained()==3,"actual first generated handoff");
            ManagedProviderRealmTest.refused(queue::flush);
            var before=Files.readAllBytes(file);var same=identity(file);require(same!=null,"actual native journal file identity");
            var prior=RescueJournalFrames.read(before);
            require(prior.problem()==null&&prior.torn()==0&&prior.batches().stream().mapToInt(batch->batch.records().size()).sum()==3,"first refused complete journal");
            for(var at:first)requireExact(queue,at,ar.get(at),ManagedProviderSaveQueue.Stage.JOURNALED);
            require(queue.handoffGenerated(b,second).retained()==3,"new disjoint actual generated source while old provider refuses");
            for(var at:second)requireExact(queue,at,br.get(at),ManagedProviderSaveQueue.Stage.PACKED_ASIDE);
            ManagedProviderRealmTest.refused(queue::flush);
            byte[] appended=Files.readAllBytes(file);var whole=RescueJournalFrames.read(appended);
            require(same.equals(identity(file))&&appended.length>before.length&&Arrays.equals(before,0,before.length,appended,0,before.length),"same physical journal, immutable earlier full prefix");
            require(whole.problem()==null&&whole.torn()==0&&whole.batches().size()==prior.batches().size()+1&&
                    whole.batches().getLast().records().size()==3&&whole.batches().stream().mapToInt(batch->batch.records().size()).sum()==6,"one fresh native CRC frame, six durable rows");
            require(queue.status().journaled()==6&&queue.generatedStatus().waiting()==0&&queue.generatedStatus().accepted()==6&&queue.generatedStatus().latestAccepted()==b.number(),"new exact source acknowledged only after durable journal frame");
            for(var at:second)requireExact(queue,at,br.get(at),ManagedProviderSaveQueue.Stage.JOURNALED);
            require(queue.handoffGenerated(a,second).dropped()==3,"same-key older source never creates another mutation in unresolved journal");
            require(Arrays.equals(appended,Files.readAllBytes(file)),"same-key source leaves exact journal untouched");
            for(var at:second)require(!Files.exists(store.resolve("0."+at.x()+"."+at.z()+".dat")),"new disjoint source only handed to durable journal");
            // An interrupted future append is tolerated for cold recovery, never
            // reopened writable. The genuine new source remains packed, not acknowledged.
            Files.write(file,new byte[]{1,2,3},StandardOpenOption.APPEND);
            byte[] torn=Files.readAllBytes(file);
            require(queue.handoffGenerated(b,List.of(TORN)).retained()==1,"authentic source waits behind torn final append");
            ManagedProviderRealmTest.refused(queue::flush);
            require(Arrays.equals(torn,Files.readAllBytes(file))&&queue.generatedStatus().waiting()==1&&queue.generatedStatus().accepted()==6,"incomplete final frame cannot be extended or acknowledged");
            requireExact(queue,TORN,br.get(TORN),ManagedProviderSaveQueue.Stage.PACKED_ASIDE);
            for(var at:first)require(!Files.exists(store.resolve("0."+at.x()+"."+at.z()+".dat")),"first source still purely journaled");
            for(var at:second)require(!Files.exists(store.resolve("0."+at.x()+"."+at.z()+".dat")),"second source still purely journaled");
            require(Files.readAllLines(temp.resolve("provider-trace")).stream().noneMatch(line->line.startsWith("take 0 ")),"actual provider refused all six physical bodies before process loss");
            Files.write(temp.resolve("expected-refused-journal.bin"),torn);
            require(save.commandSeed()==99,"unrelated root settings unchanged");
            System.out.println("native journal append: prefix "+before.length+" bytes, complete "+appended.length+" bytes, six journaled rows, 1 packed after torn suffix; now process loss");
            System.out.flush();
            // Genuine process termination: leave the provider's refusal, exact
            // durable frames and memory-only last row behind; no fake lease release.
            Runtime.getRuntime().halt(0);
        }
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock assets");
        Path assets=Path.of(env);
        if(args.length==2&&args[0].equals("--child")){child(Path.of(args[1]),assets);throw new AssertionError("child returned");}
        Path temp=Files.createTempDirectory("managed-generated-append"),journal=temp.resolve("journal"),root=temp.resolve("world");
        try{
            var java=Path.of(System.getProperty("java.home"),"bin","java").toString();
            var process=new ProcessBuilder(java,"-Xmx1200m","-XX:ActiveProcessorCount=2","-Djava.io.tmpdir="+temp,
                    "-cp",System.getProperty("java.class.path"),ManagedProviderGeneratedAppendTest.class.getName(),"--child",temp.toString()).inheritIO().start();
            try{require(process.waitFor(240,TimeUnit.SECONDS)&&process.exitValue()==0,"actual provider child cut failed");}
            finally{if(process.isAlive()){process.destroyForcibly();process.waitFor();}}
            Path file=journal.resolve("journal-1.bin");
            byte[] held=Files.readAllBytes(file),expected=Files.readAllBytes(temp.resolve("expected-refused-journal.bin"));
            require(Arrays.equals(held,expected),"actual crash retained exact journal prefix and torn suffix");
            var cut=RescueJournalFrames.read(held);require(cut.problem()==null&&cut.torn()==3&&cut.batches().stream().mapToInt(batch->batch.records().size()).sum()==6,"six exact durable rows, incomplete tail");
            properties(temp);
            var descriptor=ManagedProviderGeneratedPartialTest.descriptor();
            try(var host=new PluginHost(temp.resolve("plugin-data"),Set.of("local"))){
                host.loadTrusted(temp.resolve("local.jar"));
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor,journal,host)){
                    synchronized(save){
                    for(int x:new int[]{2,4})for(int z=0;z<=2;z++){var at=new ChunkPos(x,z);requireExact(queue,at,Files.readAllBytes(expected(temp,at)),ManagedProviderSaveQueue.Stage.JOURNALED);}
                    require(queue.read(key(TORN)).stage()==ManagedProviderSaveQueue.Stage.PHYSICAL&&queue.read(key(TORN)).row().payload().isEmpty(),"memory-only source not made durable by process loss");
                    queue.flush();
                    for(int x:new int[]{2,4})for(int z=0;z<=2;z++){var at=new ChunkPos(x,z);requireExact(queue,at,Files.readAllBytes(expected(temp,at)),ManagedProviderSaveQueue.Stage.PHYSICAL);}
                    require(!Files.exists(file)&&save.commandSeed()==99,"complete cold recovery retires actual journal, root unchanged");
                    require(Files.readAllLines(temp.resolve("provider-trace")).stream().filter(line->line.startsWith("take 0 ")).count()==6,"true cold application wrote all six previously refused bodies exactly once");
                    }
                }
                try(var save=SavedWorldStart.open(root);var queue=save.openManagedProviderQueue("local",ID,descriptor,journal,host)){
                    for(int x:new int[]{2,4})for(int z=0;z<=2;z++){var at=new ChunkPos(x,z);requireExact(queue,at,Files.readAllBytes(expected(temp,at)),ManagedProviderSaveQueue.Stage.PHYSICAL);}
                    require(queue.read(key(TORN)).row().payload().isEmpty(),"memory-only source remains absent after cold reopen");
                }
            }
            System.out.println("actual D2648 disjoint append: six exact cold physical rows across genuine process loss, torn-tail append fenced, no same-key duplicate, one memory-only source absent");
        }finally{
            System.clearProperty("calcite.test.provider.trace");System.clearProperty("calcite.test.provider.journal");
            try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}
        }
    }
}
