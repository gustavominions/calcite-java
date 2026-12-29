package calcite.pack;

import calcite.world.LevelData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Physical selected-world capture uses complete native ordinary ZIP rows. */
public final class PhysicalPackZipDirectoryTest {
    private static final HexFormat HEX=HexFormat.of();
    private record Expected(String group,String id,String bytes){}
    public static void main(String[] args)throws Exception{
        var zips=new LinkedHashMap<String,byte[]>();var expected=new HashMap<String,List<Expected>>();String refusal=null;
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PhysicalPackZipDirectoryTest.class
                .getResourceAsStream("physical-zip-native.tsv")),StandardCharsets.UTF_8))){
            for(String line;(line=in.readLine())!=null;){
                var f=line.split("\t",-1);
                switch(f[0]){
                    case "zip" -> zips.put(f[1],HEX.parseHex(f[2]));
                    case "winner" -> expected.computeIfAbsent(f[1],ignored->new ArrayList<>()).add(new Expected(f[2],f[3],f[4]));
                    case "refusal" -> refusal=f[1];
                    default -> throw new AssertionError(line);
                }
            }
        }
        check("zip END header not found".equals(refusal),"native truncated fixture refusal");
        Path world=Files.createTempDirectory("physical-pack-zip-directory"),dir=Files.createDirectory(world.resolve("datapacks"));
        try {
            for(var entry:zips.entrySet())Files.write(dir.resolve(entry.getKey()),entry.getValue());
            var both=ServerDataPacks.open(world,Optional.empty(),1);
            check(both.enabled().equals(List.of("vanilla","file/a.zip","file/z.zip")),"native selected order");
            verify(both,expected.get("both"));
            var saved=new LevelData.DataPacks(List.of("vanilla","file/a.zip"),List.of("file/z.zip"));
            var left=ServerDataPacks.open(world,Optional.of(saved),1);
            verify(left,expected.get("left"));
            check(left.enabled().equals(saved.enabled()),"native cold selected order");
            // These are only fixture copies, not an installed archive. The
            // previously retained capture must stay intact, and a fresh read
            // may not publish a pack with its final directory missing.
            Path archive=dir.resolve("a.zip");byte[] original=zips.get("a.zip");
            Files.write(archive,Arrays.copyOf(original,original.length-22));
            verify(both,expected.get("both"));verify(left,expected.get("left"));
            refuse(world);
            Files.write(archive,original);
            verify(ServerDataPacks.open(world,Optional.empty(),1),expected.get("both"));
            for(var e:zips.entrySet())check(Arrays.equals(e.getValue(),Files.readAllBytes(dir.resolve(e.getKey()))),"capture modified ZIP");
            // A standard Java-produced descriptor ZIP, including a UTF-8 name
            // ignored by the resource owner, retains the current ordinary flow.
            Path descriptor=dir.resolve("zz-descriptor.zip");
            try(var zip=new ZipOutputStream(Files.newOutputStream(descriptor))){
                entry(zip,"pack.mcmeta","{\"pack\":{\"description\":\"descriptor\",\"min_format\":129,\"max_format\":129}}");
                entry(zip,"data/minecraft/tags/timeline/night.json","{\"replace\":true,\"values\":[]}");
                entry(zip,"ignored/café.txt","ignored UTF-8 name");
            }
            var changed=ServerDataPacks.open(world,Optional.empty(),1);
            check(new String(changed.resource("minecraft","tags/timeline/night.json").orElseThrow(),StandardCharsets.UTF_8)
                    .equals("{\"replace\":true,\"values\":[]}"),"descriptor winner");
            check(changed.resource("minecraft","tags/timeline/day.json").isEmpty(),"later filter");
            // Java's ordinary large ZIP64 end/count must not turn the
            // existing 100,000-entry capture budget into a ZIP32 cap.
            Path wideWorld=Files.createDirectory(world.resolve("wide")),wideDir=Files.createDirectory(wideWorld.resolve("datapacks"));
            try(var zip=new ZipOutputStream(Files.newOutputStream(wideDir.resolve("wide.zip")))){
                entry(zip,"pack.mcmeta","{\"pack\":{\"description\":\"wide\",\"min_format\":129,\"max_format\":129}}");
                entry(zip,"data/minecraft/tags/timeline/day.json","{\"values\":[]}");
                for(int i=0;i<65_534;i++){
                    ZipEntry empty=new ZipEntry("ignored/"+i);
                    empty.setMethod(ZipEntry.STORED);empty.setSize(0);empty.setCompressedSize(0);empty.setCrc(0);
                    zip.putNextEntry(empty);zip.closeEntry();
                }
            }
            var wide=ServerDataPacks.open(wideWorld,Optional.empty(),1);
            check(wide.resource("minecraft","tags/timeline/day.json").isPresent()&&wide.enabled().contains("file/wide.zip"),"ZIP64 count");
            System.out.printf("physical pack ZIP directory: %d native archives, %d exact selected winner rows, stored/deflated/duplicate/overlay/filter/cold; native truncation refused and repaired, held capture unchanged; descriptor and 65,536-entry ZIP64 count retained%n",
                    zips.size(),expected.values().stream().mapToInt(List::size).sum());
        }finally{try(var paths=Files.walk(world)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
    private static void entry(ZipOutputStream zip,String name,String body)throws IOException{
        zip.putNextEntry(new ZipEntry(name));zip.write(body.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
    private static void verify(ServerDataPacks packs,List<Expected> rows){
        for(String group:List.of("tags/timeline","recipe")){
            var wanted=new LinkedHashMap<String,String>();
            for(var row:rows)if(group.equals(row.group)){
                int colon=row.id.indexOf(':');
                wanted.put(row.id.substring(0,colon+1)+row.id.substring(colon+group.length()+2,row.id.length()-5),row.bytes);
            }
            var actual=new LinkedHashMap<String,String>();
            packs.resources(group,".json").forEach((id,data)->actual.put(id,HEX.formatHex(data)));
            check(wanted.equals(actual)&&List.copyOf(wanted.keySet()).equals(List.copyOf(actual.keySet())),"native physical winner "+group);
        }
    }
    private static void refuse(Path world)throws IOException{
        try{ServerDataPacks.open(world,Optional.empty(),1);throw new AssertionError("truncated ZIP published as selected pack");}
        catch(IOException expected){check(expected.getMessage().equals("invalid captured pack ZIP: missing end of directory"),"wrong refusal "+expected);}
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
}
