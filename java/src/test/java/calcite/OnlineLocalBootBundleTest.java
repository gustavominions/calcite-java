package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.VerifiedVanillaBundle;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.TreeSet;

/** The boot's actual catalogs share one authenticated local archive, even with no cache. */
public final class OnlineLocalBootBundleTest {
    public static void main(String[] args)throws Exception {
        if(args.length==2&&(args[0].equals("--boot-timing")||args[0].equals("--boot-indexed-timing"))){
            bootTiming(Path.of(args[1]),args[0].contains("indexed"));return;
        }
        if(args.length==2&&(args[0].equals("--manifest")||args[0].equals("--indexed-manifest"))){
            manifest(Path.of(args[1]),args[0].contains("indexed"));return;
        }
        if(args.length==2&&(args[0].equals("--boot")||args[0].equals("--boot-indexed"))){
            boot(Path.of(args[1]),args[0].contains("indexed"));return;
        }
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured).toAbsolutePath().normalize();
        Path scratch=Files.createTempDirectory("local-boot-bundle-");
        try{
            Path blocked=scratch.resolve("cache");
            byte[] sentinel={5,4,3,2,1};
            Files.write(blocked,sentinel);
            String classpath=String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path")
                    .split(java.util.regex.Pattern.quote(File.pathSeparator),-1))
                    .map(entry->Path.of(entry).toAbsolutePath().normalize().toString()).toList());
            boolean windows=System.getProperty("os.name").startsWith("Windows");
            Path executable=Path.of(System.getProperty("java.home"),"bin",windows?"java.exe":"java");
            for(String mode:java.util.List.of("--boot","--boot-indexed")){
                var child=new ProcessBuilder(executable.toString(),"-Xmx400m","-ea","-cp",classpath,
                        OnlineLocalBootBundleTest.class.getName(),mode,assets.toString())
                        .directory(scratch.toFile()).inheritIO().start();
                try{
                    if(!child.waitFor(90,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("local boot timed out");
                    if(child.exitValue()!=0)throw new AssertionError("local boot failed: "+child.exitValue());
                }finally{if(child.isAlive())child.destroyForcibly().waitFor();}
            }
            assert Files.isRegularFile(blocked)&&Arrays.equals(sentinel,Files.readAllBytes(blocked));
            assert !Files.exists(scratch.resolve("cache/vanilla-26.4.1.data"));
            try(var entries=Files.list(scratch)){
                assert entries.map(p->p.getFileName().toString()).sorted().toList().equals(java.util.List.of("cache","reads.jfr"));
            }
        }finally{
            try(var entries=Files.walk(scratch)){for(var entry:entries.sorted(Comparator.reverseOrder()).toList())Files.delete(entry);}
        }
    }

    private static void boot(Path assets,boolean indexed)throws Exception{
        assert Files.isRegularFile(Path.of("cache"));
        Path jar=assets.resolve("server-26.4.1.jar");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        Path capture=Path.of("reads.jfr");
        // JFR records actual file reads instead of a parser's claimed acquisition count.
        // Includes the nested station recipe pass and optional bundled language/Gson owner.
        try(var recording=new Recording()){
            recording.enable("jdk.FileRead").withThreshold(Duration.ZERO).withoutStackTrace();
            recording.setMaxSize(4<<20);
            recording.start();
            var rate=new TickRate();
            var bundle=indexed?VerifiedVanillaBundle.openIndexed(jar):VerifiedVanillaBundle.open(jar);
            var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),
                    (dim,edit)->{},rate::runs,true,true,bundle);
            assert factory.pluginLanguage().size()>1000;
            recording.stop();
            recording.dump(capture);
        }
        long bytes=0;
        for(var e:RecordingFile.readAllEvents(capture)){
            if(!e.getEventType().getName().equals("jdk.FileRead"))continue;
            String path=e.getString("path");
            if(path!=null&&Path.of(path).toAbsolutePath().normalize().equals(jar))
                bytes+=e.getLong("bytesRead");
        }
        if(bytes!=Files.size(jar))throw new AssertionError("boot bundle bytes read "+bytes+", expected "+Files.size(jar));
        // No global cached archive can satisfy a later invalid path.
        for(var bad:java.util.List.of(Path.of("cache"),Path.of("missing.jar"))){
            try {VerifiedVanillaBundle.open(bad);throw new AssertionError("unverified local data");}
            catch(IOException expected){assert expected.getMessage().contains("SHA-256");}
        }
        System.out.println("OnlineLocalBootBundleTest "+(indexed?"indexed":"default")+": all nine stock catalog readers, one "+bytes+"-byte local acquisition, cache obstruction preserved");
    }

    // Unprofiled, separate JVM A/B of the same real nine-consumer factory.
    private static void bootTiming(Path assets,boolean indexed)throws Exception{
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        long start=System.nanoTime();
        var jar=assets.resolve("server-26.4.1.jar");
        var bundle=indexed?VerifiedVanillaBundle.openIndexed(jar):VerifiedVanillaBundle.open(jar);
        var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),
                (dim,edit)->{},new TickRate()::runs,true,true,bundle);
        if(factory.pluginLanguage().size()<=1000)throw new AssertionError("stock language");
        System.out.printf(java.util.Locale.ROOT,"boot-ms=%.3f%n",(System.nanoTime()-start)/1e6);
    }

    private static void manifest(Path jar,boolean indexed)throws Exception{
        var bundle=indexed?VerifiedVanillaBundle.openIndexed(jar):VerifiedVanillaBundle.open(jar);
        var rows=new TreeSet<String>();
        try(var left=bundle.serverEntries();var right=bundle.serverEntries()){
            var digest=MessageDigest.getInstance("SHA-256");
            for(var e=left.getNextEntry();e!=null;e=left.getNextEntry()){
                var peer=right.getNextEntry();
                if(peer==null||!peer.getName().equals(e.getName()))throw new AssertionError("independent archive cursor");
                String name=e.getName();
                if(e.isDirectory()||!(name.startsWith("data/")||name.equals("assets/minecraft/lang/en_us.json")
                        ||name.equals("assets/minecraft/lang/deprecated.json")))continue;
                byte[] data=left.readNBytes(1+(1<<20)), repeated=right.readNBytes(1+(1<<20));
                if(data.length>1<<20||!Arrays.equals(data,repeated))throw new AssertionError("stock data mismatch "+name);
                if(!rows.add(name+"\t"+data.length+"\t"+HexFormat.of().formatHex(digest.digest(data))))
                    throw new AssertionError("duplicate stock asset "+name);
            }
            if(right.getNextEntry()!=null)throw new AssertionError("extra stock entries");
        }
        for(var row:rows)System.out.println(row);
    }
}
