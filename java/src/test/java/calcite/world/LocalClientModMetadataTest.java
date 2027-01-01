package calcite.world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Native directory display metadata only; no client mod is acquired or loaded. */
public final class LocalClientModMetadataTest {
    private static final String BASE="""
            id = "client-meta"
            name = "Client metadata"
            version = "1.2.3"
            api_version = "1.0"
            mc_version = "26.4.1"
            protocol = [779, 780]
            [dependencies]
            core = "^1.2"
            [soft-dependencies]
            optional = "*"
            [directory]
            summary = "Local client metadata fixture"
            category = "utility"
            """;
    private static final String ROW="""
            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 779
            calcite_version = "0.1.0"
            """;
    private static final String PORT="""
            [directory.port]
            upstream = "Original project"
            project_page = "https://example.invalid/project"
            authors = ["Original"]
            maintainers = ["Maintainer"]
            license_or_permission = "MIT"
            """;
    private static final String MOD="""
            [directory.compatibility.players]
            mod = "Lanterns"
            mod_version = "3.1.0"
            loader = "Fabric"
            loader_version = "0.18.0"
            """;
    private static final String DEPS="""
            [directory.compatibility.players.dependencies]
            "Fabric API" = "1.2.0"
            "Light.Core" = ">=2.0"
            """;
    private static final String INLINE_DEPS="dependencies = { \"Fabric API\" = \"1.2.0\", \"Light.Core\" = \">=2.0\" }\n";
    private static final String INLINE_MOD="players = { mod = \"Lanterns\", mod_version = \"3.1.0\", loader = \"Fabric\", loader_version = \"0.18.0\", dependencies = { \"Fabric API\" = \"1.2.0\", \"Light.Core\" = \">=2.0\" } }\n";
    private static final String NONE="players = \"no_client_install\"\n";
    private record Case(String name,String source,boolean lexicalRefusal){}
    private static Case valid(String name,String rows){return new Case(name,BASE+rows,false);}
    private static Case lexical(String name,String rows){return new Case(name,BASE+rows,true);}
    private static List<Case> cases(){return List.of(
            valid("explicit",PORT+ROW+MOD+DEPS+ROW.replace("779","780")+NONE),
            valid("inline-deps",PORT+ROW+MOD+INLINE_DEPS+ROW.replace("779","780")+NONE),
            valid("inline-mod",PORT+ROW+INLINE_MOD+ROW.replace("779","780")+NONE),
            valid("no-deps",ROW+MOD),
            valid("empty-deps",ROW+MOD+"dependencies = {}\n"),
            valid("two-mod-rows",ROW+MOD+DEPS+ROW.replace("779","780")+MOD.replace("Lanterns","Other")+INLINE_DEPS),
            valid("quoted-names",ROW+MOD+"dependencies = { \"Fabric API\u2605\" = '1.0', \"literal.dot\" = '2.0', \"A \\\"quote\\\"\" = '3.0' }\n"),
            valid("same-row-different-mod",ROW+MOD+DEPS+ROW+MOD.replace("Lanterns","Other")+DEPS),
            valid("duplicate-mod-row",ROW+MOD+DEPS+ROW+INLINE_MOD),
            valid("duplicate-reordered-deps",ROW+MOD+DEPS+ROW+MOD+"dependencies = { \"Light.Core\"=\">=2.0\", \"Fabric API\"=\"1.2.0\" }\n"),
            valid("missing-loader",ROW+MOD.replace("loader = \"Fabric\"\n","")),
            valid("wrong-loader",ROW+MOD.replace("loader = \"Fabric\"","loader = 7")),
            valid("unknown-field",ROW+MOD+"url = 'display-only'\n"),
            valid("wrong-deps",ROW+MOD+"dependencies = 1\n"),
            valid("wrong-dep-value",ROW+MOD+"dependencies = { light = 1 }\n"),
            valid("hidden-dep-name",ROW+MOD+"dependencies = { \"li\\u200Bght\" = '1' }\n"),
            valid("blank-dep-name",ROW+MOD+"dependencies = { \" \" = '1' }\n"),
            valid("blank-dep-value",ROW+MOD+"dependencies = { light = ' ' }\n"),
            valid("hidden-mod",ROW+MOD.replace("Lanterns","Lan\\u202Eterns")),
            valid("wrong-label",ROW+"players = 'everyone'\n"),
            valid("wrong-players-type",ROW+"players = 1\n"),
            valid("wrong-players-array",ROW+"players = ['Lanterns']\n"),
            valid("port-missing-players",PORT+ROW),
            valid("bad-pin",ROW.replace("779","778")+MOD+DEPS),
            valid("quoted-tables",ROW+MOD.replace("[directory.compatibility.players]","[ 'directory'.\"compatibility\" . 'players' ]")+DEPS),
            lexical("duplicate-client-table",ROW+MOD+MOD),
            lexical("duplicate-dependency-key",ROW+MOD+"dependencies = { light = '1', \"light\" = '2' }\n"),
            lexical("inline-table-collision",ROW+INLINE_MOD+MOD),
            lexical("dependency-table-collision",ROW+MOD+INLINE_DEPS+DEPS));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object actual,Object expected){check(Objects.equals(actual,expected),actual+" != "+expected);}
    private static String unhex(String value){return new String(HexFormat.of().parseHex(value),StandardCharsets.UTF_8);}
    private static String quote(String text){
        var out=new StringBuilder("\"");for(int at=0;at<text.length();at++){
            char c=text.charAt(at);if(c=='"'||c=='\\')out.append('\\');out.append(c);
        }return out.append('"').toString();
    }
    private static String map(Map<String,String> map){
        var out=new StringJoiner(",","{","}");map.forEach((k,v)->out.add(quote(k)+":"+quote(v)));return out.toString();
    }
    /** Same compact descriptive compatibility member as native listed_members; test projection,
     * not an API or directory upload. Ordered declared client dependencies remain ordered. */
    private static String canonical(LocalAssetManifest.Metadata metadata){
        var hard=new LinkedHashMap<String,String>();for(var dep:metadata.dependencies())if(!dep.soft())hard.put(dep.id(),dep.requirement());
        var rows=new StringJoiner(",","[","]");for(var row:metadata.directory().compatibility()){
            String players=quote("no_client_install");if(row.clientMod().isPresent()){
                var p=row.clientMod().orElseThrow();players="{\"mod\":"+quote(p.name())+",\"mod_version\":"+quote(p.version())+
                        ",\"loader\":"+quote(p.loader())+",\"loader_version\":"+quote(p.loaderVersion())+",\"dependencies\":"+map(p.dependencies())+"}";
            }
            rows.add("{\"mc_version\":"+quote(row.mcVersion())+",\"protocol\":"+row.protocol()+",\"server\":{\"calcite_version\":"+
                    quote(row.calciteVersion())+",\"dependencies\":"+map(hard)+"},\"players\":"+players+"}");
        }return rows.toString();
    }
    private static List<Path> writeCases(Path root)throws IOException{
        var paths=new ArrayList<Path>();var cases=cases();for(int i=0;i<cases.size();i++){
            var file=root.resolve(String.format(Locale.ROOT,"%02d-%s.toml",i,cases.get(i).name()));Files.writeString(file,cases.get(i).source());paths.add(file);
        }return paths;
    }
    private static void strictRefuse(String text)throws IOException{
        try{LocalAssetManifest.inspect(text);throw new AssertionError("invalid typed client metadata accepted");}
        catch(IOException expected){}
    }
    private static void physical(Path temp,List<Case> cases)throws Exception{
        var root=Files.createDirectory(temp.resolve("source"));var manifest=root.resolve("plugin.toml");
        var asset=root.resolve("assets/client-meta/items/example.json");Files.createDirectories(asset.getParent());Files.writeString(asset,"{}");
        Files.write(root.resolve("plugin.wasm"),new byte[]{0,97,115,109,1,0,0,0}); // inert header only; no code is used
        String expected=null;
        for(var item:cases.subList(0,3)){
            Files.writeString(manifest,item.source());var meta=LocalAssetManifest.inspectDirectory(item.source()).metadata();
            var artifact=LocalPluginBundleBuilder.build(root,temp.resolve(item.name()+".calcite"));
            var check=LocalDirectoryBundlePreflight.inspectMetadata(artifact.bundle());eq(check.manifest(),meta);eq(check.metadataProblems(),List.of());
            eq(LocalDirectoryBundlePreflight.inspectMetadata(artifact.bundle()),check);eq(check.archive().sha256(),artifact.sha256());
            if(expected==null)expected=canonical(meta);else eq(canonical(meta),expected);
            // Explicit inspection is not admission. The selected-source and pinned-bundle
            // asset/identity family deliberately still refuses these client declarations.
            try{LocalAssetManifest.requireLiteralIdentity(item.source(),"client-meta");throw new AssertionError("client metadata enabled data-pack identity gate");}
            catch(IOException refused){}
            Path denied=temp.resolve(item.name()+".zip");
            try{LocalMergedResourcePack.build(List.of(LocalMergedResourcePack.Input.bundle("client-meta",artifact.bundle(),artifact.sha256())),denied);
                throw new AssertionError("client metadata enabled pinned resource selection");}catch(IOException refused){}
            check(Files.notExists(denied),"refused client metadata published a resource pack");
            try{LocalMergedResourcePack.build(List.of(new LocalMergedResourcePack.Input("client-meta",root,true)),denied);
                throw new AssertionError("client metadata enabled loose source selection");}catch(IOException refused){}
            check(Files.notExists(denied),"refused source metadata published a resource pack");
        }
        Files.writeString(manifest,BASE+PORT+ROW+NONE+ROW.replace("779","780")+NONE);
        var plain=LocalPluginBundleBuilder.build(root,temp.resolve("plain.calcite"));
        var pack=LocalMergedResourcePack.build(List.of(LocalMergedResourcePack.Input.bundle("client-meta",plain.bundle(),plain.sha256())),temp.resolve("plain.zip")).orElseThrow();
        eq(Files.size(pack.archive().archive()),354L);eq(pack.archive().sha1(),"a005d78e74b2f3623cc248eca02999621958cdee");
        System.out.println("four actual checked local bundles; canonical client metadata, preserved source/bundle identity refusal and unchanged ordinary no-client ZIP 354 bytes SHA-1 "+pack.archive().sha1());
    }
    public static void main(String[] args)throws Exception {
        if(args.length==2&&args[0].equals("write-cases")){writeCases(Path.of(args[1]));return;}
        var temp=Files.createTempDirectory("local-client-mod-metadata");try{
            var cases=cases();List<String> nativeRows;
            if(args.length>0){
                var command=new ArrayList<String>();command.add(Path.of(args[0]).toAbsolutePath().toString());
                for(var p:writeCases(temp))command.add(p.toString());
                var process=new ProcessBuilder(command).redirectErrorStream(true).start();
                String output=new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
                check(process.waitFor(30,TimeUnit.SECONDS)&&process.exitValue()==0,output);nativeRows=output.lines().toList();
            }else try(var in=Objects.requireNonNull(LocalClientModMetadataTest.class.getResourceAsStream("/calcite/world/local-client-mod-native.tsv"))){
                nativeRows=new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
            }
            eq(nativeRows.size(),cases.size());int clean=0,diagnostics=0,lexical=0;
            for(int i=0;i<cases.size();i++){
                var item=cases.get(i);var parts=nativeRows.get(i).split("\t",-1);eq(parts.length,4);eq(parts[0],Integer.toString(i));
                if(item.lexicalRefusal()){
                    eq(parts[1],"parse");strictRefuse(item.source());lexical++;continue;
                }
                var check=LocalAssetManifest.inspectDirectory(item.source());String raw=unhex(parts[2]);
                List<String> problems=raw.isEmpty()?List.of():raw.lines().toList();
                check(check.problems().equals(problems),item.name()+" native "+problems+" != Java "+check.problems());
                eq(parts[1],Boolean.toString(problems.isEmpty()));diagnostics+=problems.size();
                if(problems.isEmpty()){
                    clean++;eq(canonical(check.metadata()),unhex(parts[3]));
                    if(check.metadata().directory().compatibility().stream().anyMatch(r->r.clientMod().isPresent()))strictRefuse(item.source());
                    else eq(LocalAssetManifest.inspect(item.source()),check.metadata());
                }
            }
            strictRefuse(BASE+ROW+MOD.replace("loader = \"Fabric\"\n",""));
            strictRefuse(BASE+ROW+MOD+"dependencies = { light = 1 }\n");
            strictRefuse(BASE+ROW+NONE+"[directory.unknown]\nname = 'x'\n");
            strictRefuse(BASE.replace("id = \"client-meta\"","id = \"minecraft\"")+ROW+INLINE_MOD);
            strictRefuse(BASE.replace("api_version = \"1.0\"","api_version = \"4294967296.1\"")+ROW+INLINE_MOD);
            var tooMany=new StringBuilder(BASE+ROW+MOD+"[directory.compatibility.players.dependencies]\n");
            for(int i=0;i<1025;i++)tooMany.append("mod").append(i).append(" = '1'\n");
            strictRefuse(tooMany.toString());
            physical(temp,cases);System.out.println("native "+cases.size()+" metadata rows: "+clean+" exact canonical compatibility documents, "+diagnostics+" ordered diagnostics, "+lexical+" lexical refusals");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
