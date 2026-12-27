package calcite.world;

import calcite.config.OrderedProperties;
import calcite.data.JsonReader;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;
import java.util.regex.Pattern;

/** CAL-3272 exact native channel/filter rules and actual local ServerMain plan. */
public final class ReleasePlanOwnerTest {
    private static final String EARLY="2026-12-24T03:00:00Z",CUT="2026-12-25T18:00:00Z",LATE="2026-12-26T03:00:00Z",NEXT="2027-01-01T18:00:00Z";
    private static final String COMMIT="a".repeat(40);
    private static final String LINES="""
        {"version":"26.4.1","kind":"nightly","tag":"nightly-2026-12-26","commit":"late","built":"2026-12-26T04:00:00Z","changes":2,"builds":[]},
        {"version":"26.4","kind":"maintenance","tag":"26.4-2026-12-17","commit":"old","built":"2026-12-17T04:00:00Z","changes":1,"builds":[]}
        """;
    private static String release(String version,String minecraft,String commit,String base){
        return """
            {"version":"%s","tag":"v%s","minecraft":"%s","base":"%s","commit":"%s","built":"2026-12-26T12:00:00Z","changes":3,"plugin_api":"1.0.0","protocol":778,"wasmtime_version":"45.0.0"}
            """.formatted(version,version,minecraft,base,commit);
    }
    private static String manifest(List<String> releases) {
        return "{\"latest_version\":\"26.4.1\",\"lines\":["+LINES+"]"+(releases.isEmpty()?"":",\"releases\":["+String.join(",",releases)+"]")+"}";
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static List<String> tags(List<ReleasePlan.Line> lines){return lines.stream().map(l->l.build().tag()).toList();}
    private static WorldBuildRecord.Identity id(String tag,String base){return new WorldBuildRecord.Identity(tag,base,COMMIT);}
    private static void pure(){
        var sample=manifest(List.of(release("1.0.9","26.4.1","a",CUT),release("1.0.10","26.4.1","b",CUT),release("1.0.2","26.4","c",CUT),
                release("1.0","26.4.1","a",CUT),release("1.0.4","../x","a",CUT),"7","{}",
                "{\"version\":\"9.0.0\",\"tag\":\"nightly-2026-12-26\",\"minecraft\":\"26.4.1\"}"));
        var m=ReleasePlan.parse(sample).orElseThrow();
        eq(m.lines().size(),2);eq(m.releases().size(),3);
        eq(tags(m.inChannel(ReleasePlan.Channel.RELEASE)),List.of("v1.0.10","v1.0.2"));
        eq(tags(m.inChannel(ReleasePlan.Channel.NIGHTLY)),List.of("nightly-2026-12-26","26.4-2026-12-17"));
        var selected=m.inChannel(ReleasePlan.Channel.RELEASE).getFirst();
        eq(selected.version(),"26.4.1");eq(selected.kind(),"release");eq(selected.build().commit(),"b");
        eq(selected.build().protocol(),778);eq(selected.build().pluginApi(),"1.0.0");eq(selected.build().wasmtime(),"45.0.0");
        eq(ReleasePlan.parse("{\"lines\":[{\"version\":\"26.4.1\",\"tag\":\"v1.0.0\"},{\"version\":\"26.4\",\"tag\":\"26.4-2026-12-17\"}]}").orElseThrow().lines().size(),1);

        // Independent native manifest fields are admitted only when the line's
        // newest nightly row agrees with its own matching-tag build row.
        String metadata="""
          {"lines":[
          {"version":"26.4.1","tag":"nightly-26.4.1","plugin_api":"1.2.0","protocol":779,"wasmtime_version":"45.0.0","builds":[
            {"tag":"nightly-26.4.1","plugin_api":"1.2.0","protocol":778,"wasmtime_version":"45.1.0"},
            {"tag":"nightly-26.4.1","plugin_api":"1.3.0","protocol":779,"wasmtime_version":"45.0.0"},
            {"tag":"../x","protocol":779}]},
          {"version":"26.4","tag":"nightly-26.4","plugin_api":"1.2.0","protocol":779,"wasmtime_version":"45.0.0","builds":[
            {"tag":"nightly-26.3","plugin_api":"1.2.0","protocol":779,"wasmtime_version":"45.0.0"}]}],
          "releases":[{"tag":"v2.0.1","minecraft":"26.4.1","plugin_api":"01.0.0","protocol":2147483648,"wasmtime_version":"0.1.0"},
              {"tag":"v2.0.2","minecraft":"26.4.1","plugin_api":"65535.65535.0","protocol":2147483647,"wasmtime_version":"65535.65535.65535"},
              {"tag":"v2.0.3","minecraft":"26.4.1","plugin_api":"1.0.0","protocol":779.0,"wasmtime_version":"45.00.0"}]}
          """;
        var meta=ReleasePlan.parse(metadata).orElseThrow();var agree=meta.lines().getFirst();
        eq(agree.builds().size(),2);eq(agree.build().pluginApi(),"1.2.0");eq(agree.build().protocol(),779);eq(agree.build().wasmtime(),"45.0.0");
        var mismatch=meta.lines().getLast().build();
        eq(mismatch.pluginApi(),null);eq(mismatch.protocol(),null);eq(mismatch.wasmtime(),null);
        var invalid=meta.releases().getFirst().line().build();
        eq(invalid.pluginApi(),null);eq(invalid.protocol(),null);eq(invalid.wasmtime(),null);
        var boundary=meta.releases().get(1).line().build();
        eq(boundary.pluginApi(),"65535.65535.0");eq(boundary.protocol(),Integer.MAX_VALUE);eq(boundary.wasmtime(),"65535.65535.65535");
        eq(meta.releases().getLast().line().build().protocol(),null);eq(meta.releases().getLast().line().build().wasmtime(),null);
        eq(ReleasePlan.parse("{}"),Optional.empty());eq(ReleasePlan.parse("[1]"),Optional.empty());
        eq(ReleasePlan.parse("{\"lines\":{}}"),Optional.empty());
        eq(ReleasePlan.parse("{\"lines\":["+"[".repeat(65)+"]".repeat(65)+"]}"),Optional.empty());

        eq(ReleasePlan.setting(OrderedProperties.parse("update-channel=nightly\nupdate-channel:release\n")),"release");
        eq(ReleasePlan.setting(OrderedProperties.parse("update-channel=beta")),"auto");
        eq(ReleasePlan.setting(OrderedProperties.parse("update-channel=night\\\n ly")),"nightly");
        eq(ReleasePlan.channel("auto","v1.0.0"),ReleasePlan.Channel.RELEASE);
        eq(ReleasePlan.channel("auto","nightly"),ReleasePlan.Channel.NIGHTLY);
        eq(ReleasePlan.channel("auto",""),ReleasePlan.Channel.NIGHTLY);
        eq(ReleasePlan.channel("release","nightly"),ReleasePlan.Channel.RELEASE);
        eq(ReleasePlan.channel("nightly","v1.0.0"),ReleasePlan.Channel.NIGHTLY);
        eq(ReleasePlan.compareVersions("26.4","26.4.0"),0);eq(ReleasePlan.compareVersions("26.10","26.9"),1);
        eq(ReleasePlan.compareVersions("26.4.1","26.4"),1);

        var future=ReleasePlan.parse(manifest(List.of(release("1.0.9","26.4.1","a",CUT),
                release("1.0.10","26.4.1","b",CUT),release("1.1.0","26.5","c",NEXT)))).orElseThrow();
        eq(ReleasePlan.plan(future,"release","26.4.1",id("nightly-2026-12-26",LATE)).status(),ReleasePlan.Status.RELEASE_LATER);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("nightly-2026-12-24",EARLY)).status(),ReleasePlan.Status.AVAILABLE);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("nightly-2026-12-25",CUT)).status(),ReleasePlan.Status.AVAILABLE);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("v1.0.9",NEXT)).status(),ReleasePlan.Status.AVAILABLE);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("v1.0.10",EARLY)).status(),ReleasePlan.Status.CURRENT);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("v1.1.0",EARLY)).status(),ReleasePlan.Status.CURRENT);
        eq(ReleasePlan.plan(future,"release","26.4.1",id("nightly","soon")).status(),ReleasePlan.Status.RELEASE_LATER);
        eq(ReleasePlan.plan(future,"nightly","26.4.1",id("nightly-2026-12-26",EARLY)).status(),ReleasePlan.Status.CURRENT);
        eq(ReleasePlan.plan(future,"release","26.3",id("v1.0.9",EARLY)).status(),ReleasePlan.Status.NO_BUILD);
        eq(tags(ReleasePlan.plan(future,"release","26.4.1",id("v1.0.9",EARLY)).upgrades()),List.of("v1.1.0"));
        eq(tags(ReleasePlan.plan(future,"nightly","26.4",id("nightly",EARLY)).upgrades()),List.of("nightly-2026-12-26"));
    }

    /** Actual code source containing the world record owner, not an unrelated
     * classpath metadata resource. Synthetic stamped JAR is fixture-only. */
    private static Path stamp(Path path,String tag,String base)throws Exception{
        try(var out=new JarOutputStream(Files.newOutputStream(path))){
            for(String file:List.of("calcite/world/WorldBuildRecord.class","calcite/world/WorldBuildRecord$Identity.class")){
                out.putNextEntry(new JarEntry(file));
                try(var in=WorldBuildRecord.class.getResourceAsStream("/"+file)){out.write(in.readAllBytes());}
                out.closeEntry();
            }
            if(tag!=null){
                out.putNextEntry(new JarEntry("META-INF/calcite-build.txt"));
                out.write((tag+"\n"+base+"\n"+COMMIT+"\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
            }
        }
        return path;
    }
    private record Result(int status,String log){}
    private static Result cli(Path root,Path stamp,Path manifest,Path settings)throws Exception{
        String exe=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        String classpath=stamp.toAbsolutePath()+File.pathSeparator+String.join(File.pathSeparator,
                Arrays.stream(System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator)))
                        .map(p->Path.of(p).toAbsolutePath().toString()).toList());
        var args=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",exe).toString(),"-XX:-UsePerfData",
                "-Xmx160m","-XX:ActiveProcessorCount=2","-cp",classpath,"calcite.ServerMain","--release-plan",manifest.toString()));
        if(settings!=null)args.addAll(List.of("--settings",settings.toString()));
        var process=new ProcessBuilder(args).directory(root.toFile()).redirectErrorStream(true).start();
        // Tiny exact fixture output: no files written by the child.
        if(!process.waitFor(30,TimeUnit.SECONDS)){process.destroyForcibly();throw new AssertionError("release plan did not exit");}
        byte[] bytes=process.getInputStream().readAllBytes();
        return new Result(process.exitValue(),new String(bytes,java.nio.charset.StandardCharsets.UTF_8));
    }
    private static Map<?,?> output(Result result){
        eq(result.status(),0);return (Map<?,?>)JsonReader.parseTree(result.log());
    }
    private static void actual(Path root)throws Exception{
        Path m=root.resolve("releases.json"),settings=root.resolve("calcite.properties");
        Files.writeString(m,manifest(List.of(release("1.0.9","26.4.1","a",CUT),release("1.0.10","26.4.1","b",CUT),release("1.1.0","26.5","c",NEXT))));
        Files.writeString(settings,"# preserve me\nupdate-channel=nightly\nupdate-channel:release\n");
        var mark=FileTime.fromMillis(946684800000L);
        Files.setLastModifiedTime(m,mark);Files.setLastModifiedTime(settings,mark);
        byte[] beforeM=Files.readAllBytes(m),beforeSettings=Files.readAllBytes(settings);
        var dev=stamp(root.resolve("dev.jar"),null,null);
        var release=stamp(root.resolve("release.jar"),"v1.0.9",NEXT);
        var nightly=stamp(root.resolve("nightly.jar"),"nightly-2026-12-26",LATE);
        var same=stamp(root.resolve("same.jar"),"nightly-2026-12-25",CUT);

        var output=output(cli(root,dev,m,null));
        eq(output.get("read_only"),true);eq(output.get("installation_supported"),false);eq(output.get("manifest_kind"),"native_release_metadata");eq(output.get("stamped"),false);eq(output.get("channel"),"release");
        eq(output.get("status"),"available");eq(output.get("current_tag"),"");
        eq(((Map<?,?>)output.get("candidate")).get("tag"),"v1.0.10");
        output=output(cli(root,release,m,null));
        eq(output.get("stamped"),true);eq(output.get("current_tag"),"v1.0.9");eq(output.get("current_base"),NEXT);
        eq(output.get("current_commit"),COMMIT);eq(output.get("status"),"available");
        eq(((Map<?,?>)((List<?>)output.get("upgrades")).getFirst()).get("version"),"26.5");
        output=output(cli(root,nightly,m,null));eq(output.get("status"),"release_later");eq(output.get("channel"),"release");
        output=output(cli(root,same,m,null));eq(output.get("status"),"available");
        var auto=root.resolve("explicit-auto.properties");Files.writeString(auto,"update-channel=auto\n");
        output=output(cli(root,nightly,m,auto));eq(output.get("channel"),"nightly");eq(output.get("status"),"current");
        output=output(cli(root,release,m,auto));eq(output.get("channel"),"release");eq(output.get("status"),"available");
        output=output(cli(root,dev,m,auto));eq(output.get("channel"),"nightly");eq(output.get("status"),"available");

        // No default settings file is created by an unstamped local check.
        Path emptySettings=Files.createDirectory(root.resolve("empty-settings"));
        output=output(cli(emptySettings,dev,m,null));eq(output.get("channel"),"nightly");
        eq(Files.notExists(emptySettings.resolve("calcite.properties")),true);
        // Native two-MiB boundary accepts exactly that many bytes.
        var boundaryFile=root.resolve("boundary.json");
        Files.writeString(boundaryFile,new String(beforeM,java.nio.charset.StandardCharsets.UTF_8)
                +" ".repeat(ReleasePlan.MAX_META_BYTES-beforeM.length));
        eq(Files.size(boundaryFile),(long)ReleasePlan.MAX_META_BYTES);
        output=output(cli(root,release,boundaryFile,null));eq(output.get("status"),"available");
        var malformed=root.resolve("bad.json");Files.writeString(malformed,"{\"lines\":[");
        eq(cli(root,release,malformed,null).status(),1);
        var large=root.resolve("large.json");Files.write(large,new byte[ReleasePlan.MAX_META_BYTES+1]);
        eq(cli(root,release,large,null).status(),1);
        eq(cli(root,release,m,root.resolve("missing.properties")).status(),1);
        if(Files.getFileStore(root).supportsFileAttributeView("posix")){
            var alias=root.resolve("alias.json");Files.createSymbolicLink(alias,m.getFileName());
            eq(cli(root,release,alias,null).status(),1);
        }
        eq(Arrays.equals(beforeM,Files.readAllBytes(m)),true);eq(Arrays.equals(beforeSettings,Files.readAllBytes(settings)),true);
        eq(Files.getLastModifiedTime(m),mark);eq(Files.getLastModifiedTime(settings),mark);
        try(var files=Files.list(root)){eq(files.noneMatch(p->p.getFileName().toString().endsWith(".prev")||p.getFileName().toString().endsWith(".new")),true);}
    }

    public static void main(String[] args)throws Exception{
        pure();Path root=Files.createTempDirectory("local-release-plan");
        try{actual(root);}finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("CAL-3272 source-native channel/filter/metadata/version/downgrade matrix; actual dev/release/nightly code source local CLI and bounded file refusal, manifest/settings bytes and mtime preserved");
    }
}
