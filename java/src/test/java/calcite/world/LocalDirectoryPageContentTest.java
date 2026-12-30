package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

/** Actual canonical bundle page files, direct native semantic witness and
 * physical read-only archive ownership; no loader or external file read. */
public final class LocalDirectoryPageContentTest {
    private static final String DESCRIPTION="assets/checked/about.md",TRANSLATION="assets/checked/texts.json";
    private static final String MANIFEST="""
            id = "checked"
            name = "Checked local"
            version = "1.0.0"
            api_version = "1.0"
            [directory]
            summary = "Checked page fixture"
            category = "utility"
            description_file = "assets/checked/about.md"
            translations_file = "assets/checked/texts.json"
            [[directory.compatibility]]
            mc_version = "26.4.1"
            protocol = 779
            calcite_version = "1.0.0"
            """;
    private record Example(String id,boolean description,byte[] body,String error,boolean nativeCall){}
    private static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static Example d(String id,String s,String error){return new Example(id,true,utf8(s),error,true);}
    private static Example t(String id,String s,String error){return new Example(id,false,utf8(s),error,true);}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static final String HIDDEN="it has a control, invisible or direction-changing character";
    private static final String GOOD_DESCRIPTION="Line one\r\nLine two\t🙂";
    private static final String GOOD_TRANSLATION="{\"pt\":{\"name\":\"Nome\",\"summary\":\"Resumo\",\"description\":\"Texto\\r\\nLinha\"},\"en\":{},\"ja\":{\"description\":\"\\uD83D\\uDE42\"}}";
    private static List<Example> examples(){
        return List.of(d("d-good",GOOD_DESCRIPTION,null),
                d("d-max","🙂".repeat(20000),null),
                d("d-codepoints","x".repeat(20001),"it's over 20000 characters"),
                d("d-bytes","🙂".repeat(20000)+"x","it's over 20000 characters"),
                d("d-blank"," \t\r\n\u00a0\u3000","it's blank"),
                d("d-cr","line\rnext","it has a CR that isn't before an LF"),
                d("d-cr-last","line\r","it has a CR that isn't before an LF"),
                d("d-bidi","line\u202enext",HIDDEN),d("d-variation","🙂\ufe0f",HIDDEN),
                d("d-section","§c",HIDDEN),d("d-ignorable",new String(Character.toChars(0xe0100)),HIDDEN),
                new Example("d-utf8",true,new byte[]{(byte)0xc3,0x28},"it isn't UTF-8",true),
                t("t-good",GOOD_TRANSLATION,null),
                t("t-empty","{\"pt\":{},\"en\":{}}",null),
                t("t-root","[]","translations must be an object"),
                t("t-locale","{\"de\":{}}","translations use en, zh, ja, es, pt, nb or sv"),
                t("t-object","{\"pt\":[]}", "translations.pt: a locale's translations must be an object"),
                t("t-field","{\"pt\":{\"href\":\"url\"}}","translations.pt: translations accept only name, summary and description"),
                t("t-type","{\"pt\":{\"name\":1}}","translations.pt.name: a translation must be text"),
                t("t-blank","{\"pt\":{\"summary\":\" \\u00a0\"}}","translations.pt.summary: it's blank"),
                t("t-hidden","{\"pt\":{\"name\":\"A\\u200d\"}}","translations.pt.name: "+HIDDEN),
                t("t-short-max","{\"pt\":{\"summary\":\""+"🙂".repeat(256)+"\"}}",null),
                t("t-short-over","{\"pt\":{\"summary\":\""+"🙂".repeat(257)+"\"}}","translations.pt.summary: it's over 256 characters"),
                t("t-long-max","{\"pt\":{\"description\":\""+"🙂".repeat(20000)+"\"}}",null),
                t("t-long-over","{\"pt\":{\"description\":\""+"x".repeat(20001)+"\"}}","translations.pt.description: it's over 20000 characters"),
                t("t-byte-max","{}"+" ".repeat(449998),null),
                t("t-long-cr","{\"pt\":{\"description\":\"x\\ry\"}}","translations.pt.description: it has a CR that isn't before an LF"),
                t("t-duplicate","{\"pt\":{\"name\":\"a\",\"na\\u006de\":\"b\"}}","an object names a member twice: \"name\""),
                t("t-duplicate-locale","{\"pt\":{},\"p\\u0074\":{}}","an object names a member twice: \"pt\""),
                t("t-depth","[".repeat(33)+"0"+"]".repeat(33),"it nests more than 32 deep"),
                t("t-surrogate","{\"pt\":{\"name\":\"\\ud800\"}}","it isn't JSON:"),
                t("t-syntax","{\"pt\":{,}}","it isn't JSON:"),
                new Example("t-utf8",false,new byte[]{(byte)0xc3,0x28},"translations must be UTF-8",true),
                new Example("t-byte-limit",false,utf8(" ".repeat(450001)),"exceeds 450000 bytes",false));
    }
    private static Object validate(Example row)throws IOException{
        return row.description?LocalDirectoryPageContent.description(row.body):LocalDirectoryPageContent.translations(row.body);
    }
    private static String report(Example row,String reason){
        return row.description?"plugin.toml: directory.description_file: `"+DESCRIPTION+"`: "+reason
                    :"plugin.toml: directory.translations_file: "+LocalDirectoryPageContent.escaped(reason);
    }
    private static void write(Path root,String name,byte[] bytes)throws IOException{
        Path p=root.resolve(name);Files.createDirectories(p.getParent());Files.write(p,bytes);
    }
    private static void damage(Path zip,String name)throws IOException{
        try(var file=FileChannel.open(zip,StandardOpenOption.READ,StandardOpenOption.WRITE)){
            long at=0;
            for(;;){
                var header=ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
                int n=file.read(header,at);if(n!=30)throw new IOException("fixture local record");
                header.flip();if(header.getInt(0)!=0x04034b50)break;
                int len=Short.toUnsignedInt(header.getShort(26));long packed=Integer.toUnsignedLong(header.getInt(18));
                var raw=ByteBuffer.allocate(len);if(file.read(raw,at+30)!=len)throw new IOException("fixture local name");
                long data=at+30+len;
                if(new String(raw.array(),StandardCharsets.UTF_8).equals(name)){
                    var one=ByteBuffer.allocate(1);if(file.read(one,data)!=1)throw new IOException("fixture empty");
                    one.array()[0]^=1;one.position(0);file.write(one,data);file.force(true);return;
                }
                at=data+packed;
            }
        }
        throw new IOException("fixture member absent");
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("checked-directory-page");
        try{
            var root=Files.createDirectory(temp.resolve("source"));write(root,"plugin.toml",utf8(MANIFEST));
            write(root,"assets/checked/items/a.json",utf8("{}"));
            var rows=examples();var nativeArgs=new ArrayList<String>();
            if(args.length>0)nativeArgs.add(Path.of(args[0]).toAbsolutePath().toString());
            for(var row:rows)if(row.nativeCall){
                var p=temp.resolve(row.id+".data");Files.write(p,row.body);
                nativeArgs.add(row.description?"d":"t");nativeArgs.add(p.toString());
            }
            Iterator<String> nativeRows=List.<String>of().iterator();
            if(args.length>0){
                var proc=new ProcessBuilder(nativeArgs).redirectErrorStream(true).start();
                var output=new String(proc.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
                check(proc.waitFor(30,TimeUnit.SECONDS)&&proc.exitValue()==0,output);
                nativeRows=output.lines().iterator();
            }
            int nativeCount=0;
            for(var row:rows){
                Object expected=null;String problem=null;
                try{expected=validate(row);check(row.error==null,"expected "+row.id+" "+row.error);}
                catch(IOException invalid){problem=invalid.getMessage();check(row.error!=null&&problem.startsWith(row.error),row.id+" "+problem);}
                if(args.length>0&&row.nativeCall){
                    check(nativeRows.hasNext(),"native row missing "+row.id);
                    String[] nativeRow=nativeRows.next().split("\t",2);
                    String payload=new String(HexFormat.of().parseHex(nativeRow[1]),StandardCharsets.UTF_8);
                    if(problem==null){
                        check(nativeRow[0].equals("ok"),row.id+" native refusal "+payload);
                        Object result=row.description?payload:JsonReader.parseDirectoryTree(payload);
                        check(expected.equals(result),row.id+" native normalized data differs");
                    }else{
                        check(nativeRow[0].equals("error"),row.id+" native accepted");
                        // Existing strict lexical readers have different parser
                        // positions/wording; compare the actual refusal for the
                        // malformed JSON/surrogate and exact semantic reasons.
                        check(row.error.equals("it isn't JSON:")?payload.startsWith(row.error):payload.equals(problem),
                                row.id+" native diagnostic differs "+payload+" / "+problem);
                    }
                    nativeCount++;
                }
                write(root,DESCRIPTION,row.description?row.body:utf8(GOOD_DESCRIPTION));
                write(root,TRANSLATION,row.description?utf8(GOOD_TRANSLATION):row.body);
                Path path=temp.resolve(row.id+".calcite");
                var bundle=LocalPluginBundleBuilder.build(root,path);
                try(var zip=new ZipFile(path.toFile())){
                    check(zip.stream().map(java.util.zip.ZipEntry::getName).toList().indexOf(DESCRIPTION)<zip.stream()
                            .map(java.util.zip.ZipEntry::getName).toList().indexOf("plugin.toml"),"fixture selected page precedes manifest");
                }
                var inspected=LocalDirectoryBundlePreflight.inspectMetadata(path);
                check(inspected.archive().problems().isEmpty()&&inspected.archive().sha256().equals(bundle.sha256()),row.id+" actual full archive witness");
                if(problem==null){
                    var page=inspected.pageContent().orElseThrow();
                    Object actual=row.description?page.description().orElseThrow():page.translations().orElseThrow();
                    check(actual.equals(expected)&&inspected.metadataProblems().isEmpty(),row.id+" normalized physical page");
                    var cold=LocalDirectoryBundlePreflight.inspectMetadata(path);
                    check(cold.equals(inspected),row.id+" cold physical page differs");
                }else{
                    check(inspected.pageContent().isEmpty()&&inspected.metadataProblems().equals(List.of(report(row,problem))),row.id+" actual physical diagnostic "+inspected.metadataProblems());
                }
            }
            check(args.length==0||!nativeRows.hasNext(),"unexpected native rows");
            Files.delete(root.resolve(DESCRIPTION));Files.delete(root.resolve(TRANSLATION));
            var missing=LocalDirectoryBundlePreflight.inspectMetadata(LocalPluginBundleBuilder.build(root,temp.resolve("missing.calcite")).bundle());
            check(missing.metadataProblems().equals(List.of("plugin.toml: directory.description_file: `"+DESCRIPTION+"` isn't in the bundle",
                    "plugin.toml: directory.translations_file: `"+TRANSLATION+"` isn't in the bundle"))&&missing.pageContent().isEmpty(),"missing selected files");
            // Invalid oversized metadata is not permission to omit its full
            // physical CRC check. Corrupt a private copy of such a ZIP and
            // demand structural refusal, even though its page isn't retained.
            Path bad=temp.resolve("corrupt.calcite");Files.copy(temp.resolve("d-bytes.calcite"),bad);damage(bad,DESCRIPTION);
            try{LocalDirectoryBundlePreflight.inspectMetadata(bad);throw new AssertionError("oversized selected CRC ignored");}
            catch(IOException expected){check(expected.getMessage().contains("entry")||expected.getMessage().contains("deflate"),expected.toString());}
            Path unrelated=temp.resolve("unrelated-corrupt.calcite");Files.copy(temp.resolve("d-blank.calcite"),unrelated);
            damage(unrelated,"assets/checked/items/a.json");
            try{LocalDirectoryBundlePreflight.inspectMetadata(unrelated);throw new AssertionError("unselected CRC ignored");}
            catch(IOException expected){check(expected.getMessage().contains("CRC")||expected.getMessage().contains("deflate"),expected.toString());}
            // Even a malformed selected manifest is not permission to omit
            // an earlier unrelated entry from the original structural pass.
            write(root,"plugin.toml",utf8(MANIFEST.replace("description_file = \"assets/checked/about.md\"","description_file = \"assets/checked/about.md\"\ndescription_file = 'assets/checked/duplicate.md'")));
            write(root,DESCRIPTION,utf8(GOOD_DESCRIPTION));write(root,TRANSLATION,utf8(GOOD_TRANSLATION));
            Path malformed=LocalPluginBundleBuilder.build(root,temp.resolve("malformed.calcite")).bundle();
            try{LocalDirectoryBundlePreflight.inspectMetadata(malformed);throw new AssertionError("duplicate manifest key accepted");}
            catch(IOException expected){check(expected.getMessage().contains("duplicate"),expected.toString());}
            damage(malformed,"assets/checked/items/a.json");
            try{LocalDirectoryBundlePreflight.inspectMetadata(malformed);throw new AssertionError("invalid manifest hid prior CRC");}
            catch(IOException expected){check(expected.getMessage().contains("CRC")||expected.getMessage().contains("deflate"),expected.toString());}
            // Actual pinned local player asset publication still excludes
            // the two selected directory-only files. Page validation is
            // not a new source path/loader or a permission grant.
            Path good=temp.resolve("d-good.calcite");var result=LocalMergedResourcePack.build(List.of(LocalMergedResourcePack.Input.bundle("checked",good,
                    calcite.plugin.LegacyBundle.sha256(good))),temp.resolve("pack.zip")).orElseThrow();
            try(var zip=new ZipFile(result.archive().archive().toFile())){
                check(zip.getEntry(DESCRIPTION)==null&&zip.getEntry(TRANSLATION)==null&&zip.getEntry("assets/checked/items/a.json")!=null,"page excluded from actual player asset pack");
            }
            System.out.println("LocalDirectoryPageContentTest: "+rows.size()+" real canonical bundles; "+nativeCount+" native decoded/diagnostic rows; exact physical hashes/cold, missing/oversized CRC failures, normalized page content and pack exclusion");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
