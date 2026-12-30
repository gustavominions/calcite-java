package calcite.world;

import calcite.ServerMain;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

import static calcite.world.LocalMergedResourcePackTest.*;

public final class LocalSourceAssetManifestTest {
    static final String ONE="""
            id = "one"
            version = "1.0.0"
            api_version = "1.0"
            name = "one"

            [directory]
            description_file = "assets/demo/page/about.md"
            translations_file = 'assets/demo/page/strings.json'
            """;
    static final String TWO="""
            id = 'two'
            version = "1.0.0"
            api_version = "1.0"

            [directory]
            description_file = "assets/demo/page/about2.md"
            """;
    static final String EMPTY="""
            id = "empty"
            version = "1.0.0"
            api_version = "1.0"

            [directory]
            description_file = "assets/demo/page/about.md"
            translations_file = "assets/demo/page/strings.json"
            """;
    static LocalMergedResourcePack.Input source(String id,Path path){return new LocalMergedResourcePack.Input(id,path,true);}
    static void manifestRefusal(Path root,String manifest,Path output,String why)throws Exception{
        Files.writeString(root.resolve("plugin.toml"),manifest);
        refuse(List.of(source("one",root)),output,why);
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("manifest-selected-assets");
        try{
            Path a=Files.createDirectory(temp.resolve("a")),b=Files.createDirectory(temp.resolve("b")),e=Files.createDirectory(temp.resolve("empty"));
            put(a,"plugin.toml",ONE);put(b,"plugin.toml",TWO);put(e,"plugin.toml",EMPTY);
            put(a,model,"first-model");put(a,"assets/demo/page/about.md","page one");put(a,"assets/demo/page/strings.json","translations");
            put(a,"assets/about.md","root ignored");put(a,lang,"first");put(b,model,"second-model");
            put(b,"assets/demo/page/about2.md","page two");put(b,lang,"second");put(b,"assets/demo/page/other.md","ordinary asset");
            put(a,"src/must-not-run.calx","not executed");put(a,"plugin.wasm",new byte[]{1,2,3});
            put(e,"assets/demo/page/about.md","not served");put(e,"assets/demo/page/strings.json","not served");
            check(LocalMergedResourcePack.build(List.of(source("empty",e)),temp.resolve("empty.zip")).isEmpty(),"page-only plugin generated a client pack");
            var inputs=List.of(source("one",a),source("two",b));
            Path cli=temp.resolve("merged.zip");
            eq(ServerMain.run(new String[]{"--pack-resource-plugin-assets",cli.toString(),"one="+a,"two="+b}),0);
            byte[] actual=Files.readAllBytes(cli);
            if(args.length>0)check(Arrays.equals(actual,Files.readAllBytes(Path.of(args[0]))),"native actual source snapshot mismatch");
            eq(sha(actual),"1c850b70852dc307fb0100b5bc530accb4dd3a3a8660daf93a46d5fee6edf402");
            var merged=LocalMergedResourcePack.build(inputs,temp.resolve("worker.zip")).orElseThrow();
            check(Arrays.equals(actual,Files.readAllBytes(merged.archive().archive())),"deterministic source archive");
            eq(merged.modelOwners(),Map.of(model,"two"));eq(merged.conflicts(),List.of(
                    new LocalMergedResourcePack.Conflict(model,"two","one"),new LocalMergedResourcePack.Conflict(lang,"two","one")));
            try(var zip=new ZipFile(cli.toFile())){
                eq(zip.stream().map(java.util.zip.ZipEntry::getName).toList(),List.of("pack.mcmeta",model,lang,"assets/demo/page/other.md"));
            }
            // Existing staging mode must not silently admit a manifest-bearing source.
            refuse(List.of(owner("one",a)),temp.resolve("no-auto.zip"),"asset-only");
            manifestRefusal(a,ONE.replace("id = \"one\"","id = \"other\""),temp.resolve("wrong-id.zip"),"matching literal id");
            manifestRefusal(a,ONE+"description_file = 'assets/demo/page/other.md'\n",temp.resolve("duplicate.zip"),"duplicate");
            manifestRefusal(a,ONE.replace("[directory]","[directory.compatibility]"),temp.resolve("unsupported.zip"),"unsupported");
            manifestRefusal(a,ONE.replace("about.md","../about.md"),temp.resolve("path.zip"),"portable");
            String escaped=ONE.replace("id = \"one\"","\"i\\u0064\" = \"o\\u006ee\"")
                    .replace("about.md","about\\u002emd")
                    .replace("[directory]","[ \"dir\\u0065ctory\" ]")
                    .replace("name = \"one\"","name = \"\"\"\none\"\"\"");
            Files.writeString(a.resolve("plugin.toml"),escaped);
            var exact=LocalMergedResourcePack.build(inputs,temp.resolve("escaped.zip")).orElseThrow();
            check(Arrays.equals(Files.readAllBytes(exact.archive().archive()),actual),"decoded safe strings changed page exclusions");
            manifestRefusal(a,ONE.replace("about.md","about\\u002gmd"),temp.resolve("escape.zip"),"Unicode escape");
            manifestRefusal(a,ONE.replace("about.md","\\u002e\\u002e/about.md"),temp.resolve("escaped-path.zip"),"portable");
            manifestRefusal(a,ONE+"\n\"description_\\u0066ile\" = 'assets/demo/page/other.md'\n",temp.resolve("quoted-duplicate.zip"),"duplicate");
            manifestRefusal(a,ONE.replace("name = \"one\"","name = \"\"\"one"),temp.resolve("multiline.zip"),"unclosed string");
            manifestRefusal(a,ONE.replace("version = \"1.0.0\"","version = \"1.0.0\"\nflags = [\"a\"]"),temp.resolve("array.zip"),"unsupported");
            Files.writeString(a.resolve("plugin.toml"),ONE.replace("[directory]","[directory] # page table").replace("name = \"one\"","name = \"one # literal\""));
            var comments=LocalMergedResourcePack.build(inputs,temp.resolve("comments.zip")).orElseThrow();
            check(Arrays.equals(Files.readAllBytes(comments.archive().archive()),actual),"comment or literal hash changed exclusions");
            if(Files.getFileStore(temp).supportsFileAttributeView("posix")){
                Files.delete(a.resolve("plugin.toml"));Files.createSymbolicLink(a.resolve("plugin.toml"),b.resolve("plugin.toml"));
                refuse(List.of(source("one",a)),temp.resolve("symlink.zip"),"regular");
                Files.delete(a.resolve("plugin.toml"));
            }
            Files.writeString(a.resolve("plugin.toml"),escaped);var base=LocalMergedResourcePack.build(List.of(source("one",a)),temp.resolve("base.zip")).orElseThrow();
            live(temp,base.archive(),exact.archive(),a.resolve("plugin.toml"));
            System.out.println("green: native source snapshot plus exact byte-identical merge and explicit page-file filters; unsupported manifest family refuses; production pinned worker and cold successor");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
