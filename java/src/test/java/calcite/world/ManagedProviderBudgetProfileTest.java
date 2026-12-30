package calcite.world;

import calcite.config.LocalStorageBudgetSettings;
import calcite.config.OrderedProperties;
import calcite.plugin.*;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Existing trusted local provider and real physical save/recovery with the
 * native configured CPU, healthy/faulted wall and recovery policies. */
public final class ManagedProviderBudgetProfileTest {
    private static final String ID="local:realm",TARGET="local:store",WORLD="102030405060708090a0b0c0d0e0f001";
    private static void check(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static void cold(Path root,Path journal,PluginHost host,ManagedProviderRealm.Edit edit)throws IOException{
        try(var save=SavedWorldStart.open(root)){
            var row=save.readManagedProvider("local",ID,ManagedProviderRealmTest.descriptor(TARGET),journal,host,List.of(edit.key())).rows().getFirst();
            check(row.payload().equals(edit.payload()),"exact cold typed provider row");
        }
    }
    private static ManagedProviderRealm.Commit write(SavedWorldStart save,Path journal,PluginHost host,ManagedProviderRealm.Edit edit)throws IOException{
        return save.writeManagedProvider("local",ID,ManagedProviderRealmTest.descriptor(TARGET),journal,host,List.of(edit));
    }
    private static ManagedProviderRealm.Commit recover(Path root,Path journal,PluginHost host)throws IOException{
        try(var save=SavedWorldStart.open(root)){return save.recoverManagedProvider("local",ID,ManagedProviderRealmTest.descriptor(TARGET),journal,host);}
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);var temp=Files.createTempDirectory("provider-budget-profile");var root=temp.resolve("world");
        try{
            StockWorldInitializer.createFlat(root,assets,99);
            var store=Files.createDirectories(root.resolve("dimensions/local/realm/storage/local"));
            var folder=store.getParent().getParent();
            Files.writeString(store.getParent().resolve("pin.txt"),"calcite storage pin\nformat=1\nprovider=local\nprovider-format=7\nworld="+WORLD+"\n");
            try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){
                out.write(NbtCodec.writeNamed(new Named("",ManagedProviderRealmTest.descriptor(TARGET))));
            }
            ManagedProviderRealmTest.row(store,Kind.POI,ChunkSidecarNbt.write(new CompoundTag(Map.of("Sections",new CompoundTag(Map.of())))));
            Path journal=Files.createDirectory(temp.resolve("journal")),journalFile=journal.resolve("journal-1.bin"),trace=temp.resolve("trace");
            var jar=ManagedProviderRealmTest.jar(temp);
            System.setProperty("calcite.test.provider.trace",trace.toString());
            System.setProperty("calcite.test.provider.journal",journal.toString());
            var settings=LocalStorageBudgetSettings.load(OrderedProperties.parse("plugin-worldgen-budget-ms=100\nplugin-fault-window-seconds=2\n"));
            check(settings.worldgenMillis()==100&&settings.faultWindowSeconds()==2,"exact configured operator values");
            ManagedProviderRealm.Edit healthy,cpu,wall,expired;
            try(var host=new PluginHost(temp.resolve("plugins"),Set.of("local"),settings)){
                host.loadTrusted(jar);
                try(var save=SavedWorldStart.open(root)){
                    healthy=ManagedProviderRealmTest.nextPoi(save,journal,host,11);
                    System.setProperty("calcite.test.provider.slowFlush","650");
                    long began=System.nanoTime();
                    check(write(save,journal,host,healthy).accepted()==1,"healthy configured slow flush");
                    check(System.nanoTime()-began>=600_000_000L&&!Files.exists(journalFile),"healthy wall floor remains ten seconds");
                    System.clearProperty("calcite.test.provider.slowFlush");
                    cpu=ManagedProviderRealmTest.nextPoi(save,journal,host,12);
                    System.setProperty("calcite.test.provider.cpuFlush","250");
                    ManagedProviderRealmTest.budgetRefused(()->write(save,journal,host,cpu),"provider CPU budget exceeded");
                    check(Files.exists(journalFile),"configured CPU fault retained exact journal");
                }
                // The exact same 250ms CPU callback now succeeds under the
                // native recovery floor, not an ordinary retry or new write.
                check(recover(root,journal,host).accepted()==1,"recovery CPU floor");
                System.clearProperty("calcite.test.provider.cpuFlush");
                cold(root,journal,host,cpu);
                try(var save=SavedWorldStart.open(root)){
                    wall=ManagedProviderRealmTest.nextPoi(save,journal,host,13);
                    System.setProperty("calcite.test.provider.slowFlush","750");
                    System.setProperty("calcite.test.provider.ignoreOnce","true");
                    long began=System.nanoTime();
                    ManagedProviderRealmTest.budgetRefused(()->write(save,journal,host,wall),"provider wall budget exceeded");
                    // Native configured recent-fault backstop is 4×100ms;
                    // the ignored interruption's real 150ms completion must
                    // also have returned before the lease can be released.
                    check(System.nanoTime()-began>=500_000_000L&&Files.exists(journalFile),"raw wall guard waits real physical completion");
                }
                System.clearProperty("calcite.test.provider.slowFlush");System.clearProperty("calcite.test.provider.ignoreOnce");
                var late=recover(root,journal,host);
                check(late.alreadyDurable()==1&&late.accepted()==0,"exact late write already durable; skip duplicate");
                cold(root,journal,host,wall);
                Thread.sleep(2100); // actual configured two-second fault window
                try(var save=SavedWorldStart.open(root)){
                    expired=ManagedProviderRealmTest.nextPoi(save,journal,host,14);
                    System.setProperty("calcite.test.provider.slowFlush","650");
                    check(write(save,journal,host,expired).accepted()==1,"expired fault restored healthy ten-second floor");
                }
                System.clearProperty("calcite.test.provider.slowFlush");
                cold(root,journal,host,expired);
            }
            // The native per-plugin configured budget is host-owned. An
            // override cannot add an untrusted ID to the host or load any jar.
            try(var forbidden=new PluginHost(temp.resolve("forbidden"),Set.of("local"),
                    new LocalStorageBudgetSettings(100,2,Map.of("foreign",250)))){
                throw new AssertionError("unknown override admitted");
            }catch(IllegalArgumentException expected){check(!Files.exists(temp.resolve("forbidden")),"foreign override did not create host");}
            var overridden=new LocalStorageBudgetSettings(100,2,Map.of("local",250));
            ManagedProviderRealm.Edit own;
            try(var host=new PluginHost(temp.resolve("plugins"),Set.of("local"),overridden)){
                host.loadTrusted(jar);
                try(var save=SavedWorldStart.open(root)){
                    own=ManagedProviderRealmTest.nextPoi(save,journal,host,15);
                    System.setProperty("calcite.test.provider.cpuFlush","180");
                    check(write(save,journal,host,own).accepted()==1,"trusted operator override applies actual CPU budget");
                }
                System.clearProperty("calcite.test.provider.cpuFlush");
                cold(root,journal,host,own);
            }
            check(!Files.exists(journalFile),"all accepted physical rows retired exact journal");
            var logs=Files.readAllLines(trace);
            check(logs.contains("cpu interrupted")&&logs.contains("flush interrupted"),"raw real provider interruption witnesses");
            System.out.println("configured local provider: global100ms/healthy10s/recent400ms/recovery30s, exact two-second expiry, actual late durable skip, trusted250ms override, five cold rows");
        }finally{
            for(String flag:List.of("trace","journal","slowFlush","cpuFlush","ignoreOnce"))System.clearProperty("calcite.test.provider."+flag);
            try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
