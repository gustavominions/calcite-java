package calcite.runtime;

import calcite.world.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** CAL-3246: warn about unconsumed sibling storage, without opening or moving it. */
public final class OlderDimensionsStartupTest {
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("calcite-older-dimensions");
        try {
            detector(Files.createDirectory(root.resolve("detector")));
            startup(Files.createDirectory(root.resolve("startup")));
            System.out.println("older dimensions: independent read-only warnings, actual stock startup and passive-read exclusion");
        }finally {
            try(var files=Files.walk(root)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }

    private static void detector(Path root)throws Exception {
        var world=Files.createDirectory(root.resolve("custom realm"));
        var legacyNether=world.resolveSibling("custom realm_nether").resolve("DIM-1");
        var legacyEnd=world.resolveSibling("custom realm_the_end").resolve("DIM1");
        var nether=world.resolve("dimensions/minecraft/the_nether");
        var end=world.resolve("dimensions/minecraft/the_end");
        check(OlderDimensions.warnings(world).isEmpty(),"nothing present");
        Files.createDirectories(legacyNether.resolve("region"));
        Files.createDirectories(legacyEnd.resolve("region"));
        Files.createDirectories(nether.resolve("region"));
        Files.createDirectories(end.resolve("region"));
        Files.writeString(legacyNether.resolve("region/r.0.0.mcr"),"not an Anvil region");
        Files.createDirectory(legacyEnd.resolve("region/not-a-file.mca"));
        check(OlderDimensions.warnings(world).isEmpty(),"empty/non-region folders should not warn");
        Files.writeString(legacyNether.resolve("region/r.0.0.mca"),"opaque region contents");
        var before=snapshot(root);
        var one=OlderDimensions.warnings(world);
        check(one.size()==1&&one.getFirst().dimension().equals("Nether")
                &&one.getFirst().older().equals(legacyNether)&&one.getFirst().current().equals(nether),"Nether paths");
        check(one.getFirst().message().contains("stop the server")&&one.getFirst().message().contains("region, entities and poi")
                &&one.getFirst().message().contains("back up both worlds"),"manual migration warning");
        check(snapshot(root).equals(before),"diagnostic modified sibling or world");
        Files.writeString(legacyEnd.resolve("region/r.-1.0.mca"),"opaque end region");
        var two=OlderDimensions.warnings(world);
        check(two.size()==2&&two.getLast().older().equals(legacyEnd)&&two.getLast().current().equals(end),"End paths");
        Files.writeString(nether.resolve("region/r.9.0.mca.tmp"),"not a region");
        check(OlderDimensions.warnings(world).size()==2,"temporary region suppressed a warning");
        Files.writeString(nether.resolve("region/r.0.0.mca"),"already present");
        var last=OlderDimensions.warnings(world);
        check(last.size()==1&&last.getFirst().dimension().equals("End"),"own Nether suppresses only its warning");
        Files.writeString(end.resolve("region/r.0.0.mca"),"already present");
        check(OlderDimensions.warnings(world).isEmpty(),"already present own worlds");
        var links=Files.createDirectory(root.resolve("links"));
        var linkedWorld=Files.createDirectory(links.resolve("world"));
        // Linked folders/entries are not an invitation to traverse arbitrary
        // storage. On filesystems without links, the ordinary tests still run.
        try {
            Files.createSymbolicLink(links.resolve("world_nether"),legacyNether.getParent());
            check(OlderDimensions.warnings(linkedWorld).isEmpty(),"followed sibling directory link");
            var linkedEnd=Files.createDirectories(links.resolve("world_the_end/DIM1/region"));
            Files.createSymbolicLink(linkedEnd.resolve("r.0.0.mca"),legacyEnd.resolve("region/r.-1.0.mca"));
            check(OlderDimensions.warnings(linkedWorld).isEmpty(),"followed region-file link");
        }catch(UnsupportedOperationException|IOException unsupported){ /* optional filesystem capability */ }
    }

    private static void startup(Path root)throws Exception {
        var world=Files.createDirectory(root.resolve("saved map"));
        SavedWorldStartTest.setUp(world);
        var old=Files.createDirectories(root.resolve("saved map_nether/DIM-1/region"));
        var legacy=old.resolve("r.7.2.mca");
        Files.writeString(legacy,"not read or changed by diagnostic");
        var sibling=old.getParent().getParent();
        var before=snapshot(sibling);
        String first=opened(world,true);
        String second=opened(world,true);
        String passive=opened(world,false);
        check(first.lines().filter(l->l.contains("older Paper or Spigot")).count()==1&&second.equals(first),
                "cold stock startup warning missing or inconsistent: "+first);
        check(first.contains(old.getParent().toString())&&first.contains(world.resolve("dimensions/minecraft/the_nether").toString()),
                "startup warning missing both actual locations");
        check(!passive.contains("older Paper or Spigot"),"passive open emitted startup warning");
        check(snapshot(sibling).equals(before),"actual startup changed legacy sibling");
        check(!Files.exists(world.resolve("dimensions/minecraft/the_nether/region/r.7.2.mca"),NOFOLLOW_LINKS),
                "warning automatically copied a legacy region");
        // Once the actual own dimension has a region, cold startup is quiet.
        var own=Files.createDirectories(world.resolve("dimensions/minecraft/the_nether/region"));
        var at=new ChunkPos(0,0);
        try(var file=AnvilRegionFile.open(own,0,0,false)){
            ChunkNbtDocument.createFull(at,0).writeTo(file,AnvilCompression.DEFLATE,1);
        }
        check(!opened(world,true).contains("older Paper or Spigot"),"own region failed to suppress warning");
        check(snapshot(sibling).equals(before),"own region startup modified legacy sibling");
    }

    /** Exercise only the actual stock world's cold-open helper, never a network/session. */
    private static String opened(Path path,boolean stock)throws Exception {
        var open=PreparedCohortService.class.getDeclaredMethod("openWorld",Path.class,PreparedCohortService.RescueOptions.class,boolean.class);
        open.setAccessible(true);
        var out=new ByteArrayOutputStream();var previous=System.err;
        try(var capture=new PrintStream(out,true,StandardCharsets.UTF_8)){
            System.setErr(capture);
            try(var opened=(SavedWorldStart)open.invoke(null,path,null,stock)){
                check(opened!=null,"world owner did not open");
            }catch(InvocationTargetException failure){
                if(failure.getCause() instanceof Exception ex)throw ex;
                if(failure.getCause() instanceof Error ex)throw ex;
                throw new AssertionError(failure.getCause());
            }
        }finally{System.setErr(previous);}
        return out.toString(StandardCharsets.UTF_8);
    }

    private static Map<String,String> snapshot(Path root)throws Exception {
        var result=new TreeMap<String,String>();
        try(var files=Files.walk(root)){
            for(var p:files.toList()){
                String type=Files.isDirectory(p,NOFOLLOW_LINKS)?"dir":Files.isSymbolicLink(p)?"link "+Files.readSymbolicLink(p):
                        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
                result.put(root.relativize(p).toString(),type);
            }
        }
        return result;
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
