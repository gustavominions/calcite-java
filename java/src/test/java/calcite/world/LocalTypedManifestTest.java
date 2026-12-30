package calcite.world;

import calcite.ServerMain;
import calcite.pack.ServerDataPacks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class LocalTypedManifestTest {
    private static final String TEXT="""
            id = "typed"
            name = "Typed settings"
            version = "1.2.3-beta.2+local"
            api_version = "1.26"
            mc_version = "26.4.1"
            protocol = [779, 780, 779]
            main = 'src/typed.calx'
            reloadable = false
            capabilities = [
                "commands", # repeated names preserve first native order
                "data_folder",
                "persistence",
                "commands",
            ]
            data_folder = "Typed_Data"
            query_services = ["clock", "clock", "status"]
            act_services = ["change"]
            service_undo = ["change", "change"]

            [dependencies]
            economy = "^1.2"
            [soft-dependencies]
            maps = "*"

            [directory]
            summary = "Typed local fixtures"
            category = "utility"
            tags = ["typed", "demo"]
            homepage = "https://example.invalid/typed"
            source = "https://example.invalid/typed/source"
            issues = "https://example.invalid/typed/issues"
            license = "MIT"
            notes = "Local read-only fixture"
            description_file = "assets/typed/page/about.md"
            translations_file = "assets/typed/page/texts.json"
            commands = ["/typed test", "/typed list"]
            trailer = "https://example.invalid/typed/video"

            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 779
            calcite_version = "0.1.0"
            players = "no_client_install"

            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 780
            calcite_version = "0.1.1"
            players = "no_client_install"

            [directory.port]
            upstream = "Example"
            project_page = "https://example.invalid/example"
            authors = ["Original"]
            maintainers = ["Maintainer"]
            license_or_permission = "MIT"
            """;
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    static void put(Path root,String name,String data)throws IOException{
        Path file=root.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,data);
    }
    static void refuse(String text,String why)throws Exception{
        try{LocalAssetManifest.inspect(text);throw new AssertionError("accepted invalid manifest "+why);}
        catch(IOException invalid){check(invalid.getMessage().contains(why),invalid.toString());}
    }
    static List<String> rows(LocalAssetManifest.Metadata m,String hash){
        var lines=new ArrayList<String>();var d=m.directory();
        lines.add("identity\t"+m.id()+"\t"+m.name()+"\t"+m.versionText()+"\t"+m.version()+"\t"+m.apiMajor()+"."+m.apiMinor());
        lines.add("pins\t"+m.mcVersion()+"\t"+String.join(",",m.protocols().stream().map(Object::toString).toList())+"\t"+m.main()+"\t"+m.reloadable());
        lines.add("requests\t"+String.join(",",m.capabilities())+"\t"+m.dataFolder().orElse("-"));
        lines.add("services\t"+String.join(",",m.queryServices().stream().sorted().toList())+"\t"+String.join(",",m.actServices().stream().sorted().toList())+"\t"+String.join(",",m.serviceUndo().stream().sorted().toList()));
        for(var dep:m.dependencies())lines.add("dependency\t"+dep.id()+"\t"+dep.requirement()+"\t"+dep.soft());
        lines.add("listing\t"+d.summary().orElseThrow()+"\t"+d.category().orElseThrow()+"\t"+String.join(",",d.tags())+"\t"+String.join(",",d.commands()));
        lines.add("page\t"+d.descriptionFile().orElse("-")+"\t"+d.translationsFile().orElse("-"));
        for(var row:d.compatibility())lines.add("row\t"+row.mcVersion()+"\t"+row.protocol()+"\t"+row.calciteVersion());
        var p=d.port().orElseThrow();lines.add("port\t"+p.upstream()+"\t"+p.projectPage()+"\t"+String.join(",",p.authors())+"\t"+String.join(",",p.maintainers())+"\t"+p.licenseOrPermission());
        lines.add("release\t"+m.directoryReleaseVersion().orElseThrow());
        lines.add("zip\t"+hash);return List.copyOf(lines);
    }
    static String nativeEntry(){
        String os=System.getProperty("os.name").toLowerCase(Locale.ROOT),abi=System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        String platform=os.startsWith("windows")?"windows":os.contains("mac")?"macos":"linux";
        String cpu=abi.equals("aarch64")||abi.equals("arm64")?"arm64":"x64";
        return "native/"+platform+"-"+cpu+(platform.equals("windows")?".dll":platform.equals("macos")?".dylib":".so");
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("local-typed-manifest");
        try{
            Path root=Files.createDirectory(temp.resolve("source"));
            put(root,"plugin.toml",TEXT);put(root,"assets/typed/page/about.md","description");
            put(root,"assets/typed/page/texts.json","{}");put(root,"assets/typed/items/clock.json","{}");
            put(root,"assets/about.md","not a namespace");
            put(root,"data/typed/recipe/item.json","fixture data");
            put(root,"src/typed.calx","inert source, not executed");
            put(root,nativeEntry(),"inert test file; it is not loaded");
            var meta=LocalAssetManifest.inspect(TEXT);
            eq(meta.version().toString(),"1.2.3-beta.2");eq(meta.directoryReleaseVersion(),Optional.of("1.2.3-beta.2"));
            eq(meta.protocols(),List.of(779L,780L,779L));eq(meta.capabilities(),List.of("commands","data_folder","persistence"));
            eq(meta.queryServices(),List.of("clock","status"));eq(meta.actServices(),List.of("change"));
            eq(meta.serviceUndo(),List.of("change"));eq(meta.reloadable(),false);
            eq(meta.dependencies(),List.of(new LocalAssetManifest.Dependency("economy","^1.2",false),new LocalAssetManifest.Dependency("maps","*",true)));
            eq(meta.directory().pageFiles(),Set.of("assets/typed/page/about.md","assets/typed/page/texts.json"));
            eq(meta.directory().homepage(),Optional.of("https://example.invalid/typed"));
            eq(meta.directory().port().orElseThrow().authors(),List.of("Original"));
            var made=LocalMergedResourcePack.build(List.of(new LocalMergedResourcePack.Input("typed",root,true)),temp.resolve("source.zip")).orElseThrow();
            Path cli=temp.resolve("cli.zip");
            eq(ServerMain.run(new String[]{"--pack-resource-plugin-assets",cli.toString(),"typed="+root}),0);
            check(Arrays.equals(Files.readAllBytes(made.archive().archive()),Files.readAllBytes(cli)),"source CLI typed manifest path");
            try(var zip=new java.util.zip.ZipFile(cli.toFile())){
                eq(zip.stream().map(java.util.zip.ZipEntry::getName).toList(),List.of("pack.mcmeta","assets/typed/items/clock.json"));
            }
            if(args.length>0){
                Path expected=temp.resolve("native.zip");
                var nativeRun=new ProcessBuilder(Path.of(args[0]).toAbsolutePath().toString(),root.toString(),expected.toString()).redirectErrorStream(true).start();
                String output=new String(nativeRun.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
                check(nativeRun.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)&&nativeRun.exitValue()==0,output);
                eq(output.lines().toList(),rows(meta,made.archive().sha1()));
                check(Arrays.equals(Files.readAllBytes(expected),Files.readAllBytes(cli)),"native actual typed snapshot/merge ZIP differs");
                System.out.println("native rows "+output.lines().count()+"; ZIP bytes "+Files.size(expected)+" SHA-1 "+made.archive().sha1());
            }
            var artifact=LocalPluginBundleBuilder.build(root,temp.resolve("typed.calcite"));
            var checked=LocalDirectoryBundlePreflight.inspectMetadata(artifact.bundle());
            eq(checked.manifest(),meta);eq(checked.archive().sha256(),artifact.sha256());eq(checked.metadataProblems(),List.of());
            eq(ServerMain.run(new String[]{"--inspect-plugin-metadata",artifact.bundle().toString()}),0);
            // Complete typed metadata can be packaged with the literal id after another
            // top-level field, as native permits. The older minimal literal-first path stays.
            put(root,"plugin.toml",TEXT.replace("id = \"typed\"\nname = \"Typed settings\"","name = \"Typed settings\"\nid = \"typed\""));
            var reordered=LocalPluginBundleBuilder.build(root,temp.resolve("reordered.calcite"));
            eq(LocalDirectoryBundlePreflight.inspectMetadata(reordered.bundle()).manifest(),meta);
            put(root,"plugin.toml",TEXT);
            Path world=Files.createDirectory(temp.resolve("world"));
            var projected=ServerDataPacks.inspectLocalBundles(world,Optional.empty(),1,List.of(new ServerDataPacks.BundleInput("typed",artifact.bundle(),artifact.sha256())));
            eq(projected.enabled(),List.of("vanilla","plugin/typed"));
            eq(new String(projected.resource("typed","recipe/item.json").orElseThrow(),StandardCharsets.UTF_8),"fixture data");
            eq(ServerDataPacks.open(world,Optional.empty(),1).enabled(),List.of("vanilla"));
            // Scalar protocol, default reloadable, default name, native short version are valid.
            var defaults=LocalAssetManifest.inspect("id = 'simple'\nversion = 'v1.2'\napi_version = '1'\nprotocol = 779\n");
            eq(defaults.name(),"simple");eq(defaults.version().toString(),"1.2.0");eq(defaults.protocols(),List.of(779L));
            eq(defaults.apiMinor(),0L);eq(defaults.reloadable(),true);eq(defaults.directoryReleaseVersion(),Optional.empty());
            // Separate defensive refusal cases, never execute a manifest field.
            refuse(TEXT.replace("reloadable = false","reloadable = 'false'"),"reloadable bool");
            refuse(TEXT.replace("protocol = [779, 780, 779]","protocol = [779, '780']"),"protocol integer");
            refuse(TEXT.replace("data_folder = \"Typed_Data\"","data_folder = \"../bad\""),"data_folder name");
            refuse(TEXT.replace("data_folder = \"Typed_Data\"","data_folder = \"config.toml\""),"data_folder reserved");
            refuse(TEXT.replace("data_folder = \"Typed_Data\"",""),"data_folder and capability");
            refuse(TEXT.replace("economy = \"^1.2\"","typed = \"^1.2\""),"dependency id");
            refuse(TEXT.replace("maps = \"*\"","economy = \"*\""),"duplicate");
            refuse(TEXT.replace("api_version = \"1.26\"","api_version = \"4294967296.1\""),"api_version");
            refuse(TEXT.replace("main = 'src/typed.calx'","main = '../outside.calx'"),"relative main");
            refuse(TEXT.replace("version = \"1.2.3-beta.2+local\"","version = \"01.2.3\""),"invalid plugin version");
            refuse(TEXT.replace("tags = [\"typed\", \"demo\"]","tags = [\"typed\", 4]"),"string array tags");
            refuse(TEXT.replace("[directory.port]","[directory.compatibility.players]"),"unsupported");
            refuse(TEXT.replace("protocol = 780","protocol = -1"),"directory compatibility protocol");
            // Native basic/literal strings, quoted key spellings, dotted
            // known table components with spaces, and CRLF multiline rules.
            String escaped=TEXT.replace("id = \"typed\"","\"i\\u0064\" = \"ty\\u0070ed\"")
                    .replace("name = \"Typed settings\"","name = \"\"\"\r\nTyped \\\"settings\\\" \\\r\n   v\\u0031\"\"\"")
                    .replace("main = 'src/typed.calx'","main = \"src\\u002ftyped.calx\"")
                    .replace("\"data_folder\",","\"data_\\u0066older\",")
                    .replace("[dependencies]","[\"depend\\u0065ncies\"]")
                    .replace("economy =","\"econo\\u006dy\" =")
                    .replace("[directory]","[ \"dir\\u0065ctory\" ]")
                    .replace("summary = \"Typed local fixtures\"","summary = \"Typed local \\U0001F642 fixtures\"")
                    .replace("notes = \"Local read-only fixture\"","notes = '''\r\nLine one\r\nLine two''''")
                    .replace("description_file = \"assets/typed/page/about.md\"","\"description_\\u0066ile\" = \"assets/typed/page/about\\u002emd\"")
                    .replace("translations_file = \"assets/typed/page/texts.json\"","translations_file = \"\"\"\r\nassets/typed/page/\\\r\n \ttexts.json\"\"\"")
                    .replace("[[directory.compatibility]]","[[ 'directory' . \"compatibility\" ]]")
                    .replace("[directory.port]","[ \"directory\" . 'port' ]");
            put(root,"plugin.toml",escaped);
            var decoded=LocalAssetManifest.inspect(escaped);
            eq(decoded.id(),"typed");eq(decoded.name(),"Typed \"settings\" v1");
            eq(decoded.directory().summary(),Optional.of("Typed local 🙂 fixtures"));
            eq(decoded.directory().notes(),Optional.of("Line one\nLine two'"));
            eq(decoded.directory().pageFiles(),meta.directory().pageFiles());eq(decoded.main(),meta.main());
            eq(decoded.capabilities(),meta.capabilities());eq(decoded.dependencies(),meta.dependencies());
            eq(decoded.directory().compatibility(),meta.directory().compatibility());eq(decoded.directory().port(),meta.directory().port());
            var syntaxPack=LocalMergedResourcePack.build(List.of(new LocalMergedResourcePack.Input("typed",root,true)),temp.resolve("syntax.zip")).orElseThrow();
            check(Arrays.equals(Files.readAllBytes(syntaxPack.archive().archive()),Files.readAllBytes(cli)),"decoded native source asset selection");
            if(args.length>0){
                Path expected=temp.resolve("native-syntax.zip");
                var nativeRun=new ProcessBuilder(Path.of(args[0]).toAbsolutePath().toString(),root.toString(),expected.toString()).redirectErrorStream(true).start();
                String output=new String(nativeRun.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
                check(nativeRun.waitFor(30,java.util.concurrent.TimeUnit.SECONDS)&&nativeRun.exitValue()==0,output);
                eq(output.lines().toList(),rows(decoded,syntaxPack.archive().sha1()));
                check(Arrays.equals(Files.readAllBytes(expected),Files.readAllBytes(syntaxPack.archive().archive())),"native escaped/quoted/multiline ZIP differs");
                System.out.println("native decoded syntax rows "+output.lines().count()+"; exact ZIP "+Files.size(expected)+" SHA-1 "+syntaxPack.archive().sha1());
            }
            var quotedBundle=LocalPluginBundleBuilder.build(root,temp.resolve("syntax.calcite"));
            eq(LocalDirectoryBundlePreflight.inspectMetadata(quotedBundle.bundle()).manifest(),decoded);
            var packFromBundle=LocalMergedResourcePack.build(List.of(LocalMergedResourcePack.Input.bundle("typed",quotedBundle.bundle(),quotedBundle.sha256())),temp.resolve("syntax-bundle.zip")).orElseThrow();
            check(Arrays.equals(Files.readAllBytes(packFromBundle.archive().archive()),Files.readAllBytes(cli)),"decoded pinned physical bundle selection");
            String minimal="id = 'simple'\nversion = '1.0.0'\napi_version = '1'\n";
            eq(LocalAssetManifest.inspect(minimal+"name = \"\\\"\\\\\\b\\t\\n\\f\\r\\u0041\\U0001F642\"\n").name(),"\"\\\b\t\n\f\rA🙂");
            eq(LocalAssetManifest.inspect(minimal+"name = \"raw\ttab\"\n").name(),"raw\ttab");
            eq(LocalAssetManifest.inspect(minimal+"name = \"\"\"one\"two\"\"\"\"\"\n").name(),"one\"two\"\"");
            refuse(minimal+"\"i\\u0064\" = 'simple'\n","duplicate");
            refuse(minimal+"name = \"\\uD800\"\n","Unicode scalar value");
            refuse(minimal+"name = \"\\U00110000\"\n","Unicode scalar value");
            refuse(minimal+"name = \"\\u000x\"\n","Unicode escape");
            refuse(minimal+"name = \"\\x\"\n","escape");
            refuse(minimal+"name = \"\"\"fold\\ x\"\"\"\n","not at line end");
            refuse(minimal+"name = \"\"\"unfinished","unclosed string");
            refuse(minimal+"name = \"loose\rline\"\n","control character");
            refuse(minimal+"\"directory.port\" = 'x'\n","quoted key");
            refuse(minimal+"[\"directory\"]\n[directory]\n","table");
            refuse(escaped.replace("ty\\u0070ed","\\u006dinecraft"),"matching literal id");
            refuse(escaped.replace("about\\u002emd","\\u002e\\u002e/about.md"),"portable");
            refuse(escaped.replace("src\\u002ftyped.calx","src\\u002f..\\u002foutside.calx"),"relative main");
            // Valid declarations but incompatible directory pins/review version remain distinct.
            put(root,"plugin.toml",TEXT.replace("protocol = 780","protocol = 781").replace("version = \"1.2.3-beta.2+local\"","version = \"v1.2\""));
            var mismatch=LocalPluginBundleBuilder.build(root,temp.resolve("mismatch.calcite"));
            var bad=LocalDirectoryBundlePreflight.inspectMetadata(mismatch.bundle());
            eq(bad.metadataProblems().size(),2);
            check(bad.metadataProblems().stream().anyMatch(s->s.contains("semver"))&&bad.metadataProblems().stream().anyMatch(s->s.contains("isn't among the protocols")),"metadata diagnostics");
            eq(ServerMain.run(new String[]{"--inspect-plugin-metadata",mismatch.bundle().toString()}),1);
            System.out.println("green: actual typed ordinary TOML source, exact native Manifest/listing/snapshot fields; checked local bundle metadata and selected resource consumers; no plugin load or grants");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
