package calcite.world;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Exact native ordinary listing diagnostics on actual checked local
 * bundles; listing eligibility does not authorize loading or assets. */
public final class LocalDirectoryListingRulesTest {
    private static final String BASE="""
            id = "listed"
            name = "Listed local"
            version = "1.0.0"
            api_version = "1.0"
            mc_version = "26.4.1"
            protocol = [779, 780]
            [dependencies]
            economy = "^1.2"
            [directory]
            summary = "Local exact listing"
            category = "utility"
            tags = ["utility", "local"]
            homepage = "https://example.invalid"
            source = "https://example.invalid/source"
            issues = "https://example.invalid/issues"
            license = "(MIT OR Apache-2.0) AND BSD-3-Clause"
            notes = "One note"
            commands = ["/listed open", "/listed close"]
            trailer = "https://example.invalid/video"
            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 779
            calcite_version = "1.0.0"
            players = "no_client_install"
            [directory.port]
            upstream = "Original project"
            project_page = "https://example.invalid/project"
            authors = ["Original"]
            maintainers = ["Maintainer"]
            license_or_permission = "MIT"
            """;
    private record Example(String id,String manifest){}
    private static Example change(String id,String before,String after){return new Example(id,BASE.replace(before,after));}
    private static String noPort(){return BASE.substring(0,BASE.indexOf("[directory.port]"));}
    private static final String ROW="""
            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 779
            calcite_version = "1.0.0"
            """;
    private static List<Example> cases(){
        return List.of(new Example("valid",BASE),
                new Example("valid-no-port",noPort().replace("players = \"no_client_install\"\n","")),
                new Example("missing-directory",BASE.substring(0,BASE.indexOf("[directory]"))),
                new Example("not-table-directory",BASE.substring(0,BASE.indexOf("[dependencies]"))+"directory = 'text'\n"),
                change("bad-name","name = \"Listed local\"","name = \"Listed\\u202e local\""),
                change("long-name","name = \"Listed local\"","name = \""+"🙂".repeat(257)+"\""),
                change("summary","summary = \"Local exact listing\"","summary = \"  \\u00a0\""),
                change("missing-summary","summary = \"Local exact listing\"",""),
                change("category","category = \"utility\"","category = \"Utility\""),
                change("missing-category","category = \"utility\"",""),
                change("tags","tags = [\"utility\", \"local\"]","tags = [\"utility\", \"utility\", \"Upper\", \"\"]"),
                change("tag-count","tags = [\"utility\", \"local\"]","tags = [\"a\", \"b\", \"c\", \"d\", \"e\", \"f\"]"),
                new Example("links",BASE.replace("https://example.invalid\"","http://example.invalid\"")
                        .replace("https://example.invalid/source","https://example..invalid/source")
                        .replace("https://example.invalid/issues","https://example.invalid:443/issues")),
                change("link-percent","https://example.invalid/source","https://example.invalid/%z0"),
                change("link-query","https://example.invalid/issues","https://example.invalid/issues?q=x"),
                change("link-domain","https://example.invalid/source","https://localhost/source"),
                change("trailer-download","https://example.invalid/video","https://example.invalid/Video.ZIP"),
                change("trailer-path","https://example.invalid/video","https://example.invalid"),
                change("license-end","(MIT OR Apache-2.0) AND BSD-3-Clause","MIT AND"),
                change("license-op","(MIT OR Apache-2.0) AND BSD-3-Clause","MIT or BSD"),
                change("license-exception","(MIT OR Apache-2.0) AND BSD-3-Clause","MIT WITH OR"),
                change("license-depth","(MIT OR Apache-2.0) AND BSD-3-Clause","(MIT"),
                change("license-ref","(MIT OR Apache-2.0) AND BSD-3-Clause","DocumentRef-test:LicenseRef-"),
                change("license-valid-ref","(MIT OR Apache-2.0) AND BSD-3-Clause","(DocumentRef-test:LicenseRef-local OR MIT+) AND GPL-2.0 WITH GCC-exception-2.0"),
                change("notes-cr","One note","one\\rtwo"),
                change("notes-max","One note","🙂".repeat(2000)),
                change("notes-over","One note","x".repeat(2001)),
                change("commands","commands = [\"/listed open\", \"/listed close\"]","commands = [\"listed\", \"/ bad\", \"/listed\", \"/listed\", \"/"+"a".repeat(129)+"\"]"),
                change("command-count","commands = [\"/listed open\", \"/listed close\"]","commands = ["+String.join(", ",Collections.nCopies(17,"\"/x\""))+"]"),
                change("port-authors","authors = [\"Original\"]","authors = []"),
                change("port-credits","authors = [\"Original\"]","authors = [\"Original\", \"Original\"]"),
                change("port-maintainers","maintainers = [\"Maintainer\"]",""),
                change("port-status","license_or_permission = \"MIT\"","license_or_permission = \"MIT\"\nstatus = 'official'"),
                change("port-page","https://example.invalid/project","https://example.invalid/a.jar"),
                new Example("empty-port",noPort()+"[directory.port]\n"),
                change("unknown-key","summary = \"Local exact listing\"","summary = \"Local exact listing\"\nunknown = 'text'"),
                new Example("missing-compatibility",BASE.substring(0,BASE.indexOf("[[directory.compatibility]]"))),
                new Example("not-array-compatibility",BASE.substring(0,BASE.indexOf("[[directory.compatibility]]"))+"compatibility = 'text'\n"),
                new Example("duplicate-row",noPort()+ROW),
                change("missing-players","players = \"no_client_install\"",""),
                new Example("pin-mismatches",BASE.replace("protocol = 779","protocol = 781")
                        .replace("mc_version = \"26.4.1\"\nprotocol = 781","mc_version = \"26.4.2\"\nprotocol = 781")));
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("local-native-listing");
        try{
            var root=Files.createDirectory(temp.resolve("source"));
            Path manifest=root.resolve("plugin.toml"),asset=root.resolve("assets/listed/items/a.json");
            Files.createDirectories(asset.getParent());Files.writeString(asset,"{}");
            var rows=cases();var nativeCommand=new ArrayList<String>();
            if(args.length>0)nativeCommand.add(Path.of(args[0]).toAbsolutePath().toString());
            for(var example:rows){
                Path copy=temp.resolve(example.id+".toml");Files.writeString(copy,example.manifest);
                nativeCommand.add(copy.toString());
            }
            Iterator<String> nativeRows=List.<String>of().iterator();
            if(args.length>0){
                var child=new ProcessBuilder(nativeCommand).redirectErrorStream(true).start();
                String output=new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
                check(child.waitFor(30,TimeUnit.SECONDS)&&child.exitValue()==0,output);
                nativeRows=output.lines().iterator();
            }
            int nativeCount=0,clean=0,problems=0;byte[] base=null;
            for(var example:rows){
                var checked=LocalAssetManifest.inspectDirectory(example.manifest);
                var messages=checked.problems();
                if(args.length>0){
                    var parts=nativeRows.next().split("\t",-1);
                    String raw=new String(HexFormat.of().parseHex(parts[2]),StandardCharsets.UTF_8);
                    List<String> expected=raw.isEmpty()?List.of():raw.lines().toList();
                    check(messages.equals(expected),example.id+" native diagnostics "+expected+" != "+messages);
                    check(Boolean.parseBoolean(parts[1])==messages.isEmpty(),example.id+" native listing status differs");
                    nativeCount++;
                }
                if(messages.isEmpty())clean++;else problems+=messages.size();
                Files.writeString(manifest,example.manifest);Path bundlePath=temp.resolve(example.id+".calcite");
                var bundle=LocalPluginBundleBuilder.build(root,bundlePath);
                var inspected=LocalDirectoryBundlePreflight.inspectMetadata(bundlePath);
                check(inspected.archive().sha256().equals(bundle.sha256())&&inspected.archive().problems().isEmpty(),example.id+" full physical archive");
                check(inspected.metadataProblems().equals(messages),example.id+" production listing problems "+inspected.metadataProblems()+" != "+messages);
                check(LocalDirectoryBundlePreflight.inspectMetadata(bundlePath).equals(inspected),example.id+" exact cold metadata");
                // Actual source/bundle asset selection still uses separate
                // decoded keys; even a listing diagnostic does not execute
                // or grant capabilities, or alter selected safe player assets.
                if(example.id.equals("valid")||example.id.equals("category")){
                    var pack=LocalMergedResourcePack.build(List.of(LocalMergedResourcePack.Input.bundle("listed",bundlePath,bundle.sha256())),temp.resolve(example.id+".zip")).orElseThrow();
                    byte[] bytes=Files.readAllBytes(pack.archive().archive());if(base==null)base=bytes;else check(Arrays.equals(base,bytes),"listing incorrectly controls local asset selection");
                }
            }
            check(args.length==0||!nativeRows.hasNext(),"unexpected native rows");
            check(clean>=4&&problems>=35,"coverage "+clean+"/"+problems);
            System.out.println("LocalDirectoryListingRulesTest: "+rows.size()+" physical canonical bundles, "+nativeCount+" exact native listing rows, "+clean+" clean and "+problems+" ordered diagnostics, exact cold/asset gate separation");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
