package calcite.pack;

import calcite.ServerMain;
import calcite.plugin.LegacyBundle;
import calcite.world.LevelData;
import calcite.world.LocalPluginBundleBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class LocalBundlePackOrderTest {
    private static final String ABOVE="{\"pack\":{\"description\":\"sample\",\"min_format\":129,\"max_format\":129}}";
    private static final String BELOW="{\"pack\":{\"description\":\"sample\",\"min_format\":129,\"max_format\":129},\"calcite\":{\"below_world\":true}}";
    private static final String STR="{\"pack\":{\"description\":\"sample\",\"min_format\":129,\"max_format\":129},\"calcite\":{\"below_world\":\"true\"}}";
    private static final String INVALID="{\"not_pack\":{}}";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void put(Path root,String path,String content)throws IOException{
        var file=root.resolve(path);Files.createDirectories(file.getParent());Files.writeString(file,content);
    }
    private static String text(byte[] bytes){return new String(bytes,StandardCharsets.UTF_8);}
    private static LocalPluginBundleBuilder.Built bundle(Path temp,String label,String id,String meta,String value,boolean nativeBuild,boolean data)throws Exception{
        Path root=Files.createDirectory(temp.resolve(label+"-source"));
        put(root,"plugin.toml","id = \""+id+"\"\nversion = \"1.0.0\"\napi_version = \"1.0\"\n");
        if(nativeBuild){
            Path file=root.resolve(ServerDataPacks.localNativeEntry());Files.createDirectories(file.getParent());Files.write(file,new byte[]{0,1,2});
        }else Files.write(root.resolve("plugin.wasm"),new byte[]{0,1,2});
        if(data){
            put(root,"data/sample/recipe/item.json",value);
            put(root,"data/sample/tags/item/items.json","{\"values\":[\"minecraft:stone\"]}");
        }
        put(root,"assets/sample/client.txt","client only");
        if(meta!=null)put(root,"pack.mcmeta",meta);
        return LocalPluginBundleBuilder.build(root,temp.resolve(label+".calcite"));
    }
    private static ServerDataPacks.BundleInput input(String id,LocalPluginBundleBuilder.Built built){
        return new ServerDataPacks.BundleInput(id,built.bundle(),built.sha256());
    }
    private static ServerDataPacks view(Path world,ServerDataPacks.BundleInput... inputs)throws Exception{
        return ServerDataPacks.inspectLocalBundles(world,Optional.empty(),1,List.of(inputs));
    }
    private static void refuse(Path world,ServerDataPacks.BundleInput input,String why)throws Exception{
        try{view(world,input);throw new AssertionError("accepted invalid projected bundle");}
        catch(IOException invalid){check(invalid.getMessage().contains(why),invalid.toString());}
    }
    private record Case(String label,String meta,String hash,String order,String winner,boolean below,boolean present){}
    private static final List<Case> CASES=List.of(
            new Case("missing",null,"2ccc2a9cf24ad2926352fa231d66f409637cf97cf83ce3b7d03988bd124f3415","vanilla,file/own,plugin/sample","plugin",false,true),
            new Case("above",ABOVE,"6b7c2f0739c9f71478d655f461b361b568bf682de07702711e55b0a218fedb97","vanilla,file/own,plugin/sample","plugin",false,true),
            new Case("below",BELOW,"1db6367d1db50618ec7f7bcd71b452126786e9926b15ff19548af464b450c503","vanilla,plugin/sample,file/own","world",true,true),
            new Case("string",STR,"fb2ce2ce65edd96217ec8be2b7e88643d33b94587309b7bf687cd1a4773dd817","vanilla,file/own,plugin/sample","plugin",false,true),
            new Case("invalid",INVALID,"b2fea88f0eb4f68d6d427eaf0923c5a7fb7a20a10e41d157989b59c49fb2228a","vanilla,file/own","world",false,false));
    private static String assertCase(Path world,ServerDataPacks.BundleInput input,Case c)throws Exception{
        var view=view(world,input);eq(String.join(",",view.enabled()),c.order);
        String winner=text(view.resource("sample","recipe/item.json").orElseThrow());eq(winner,c.winner);
        var receipt=view.bundleReceipts().getFirst();eq(receipt.dataHash(),c.hash);eq(receipt.belowWorld(),c.below);eq(receipt.present(),c.present);
        check(view.resource("sample","client.txt").isEmpty(),"client asset entered data pack");
        check(view.tagFragments("item").size()==(c.present?1:0),"tag layer count");
        check(view.bundleReceipts().size()==1,"bundle receipt count");
        return c.label+"\t"+receipt.dataHash()+"\t"+String.join(",",view.enabled())+"\t"+winner;
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("local-bundle-order");
        try{
            Path world=Files.createDirectory(temp.resolve("world"));
            put(world,"datapacks/own/pack.mcmeta","{\"pack\":{\"description\":\"own\",\"min_format\":129,\"max_format\":129}}");
            put(world,"datapacks/own/data/sample/recipe/item.json","world");
            var reports=new ArrayList<String>();var inputs=new HashMap<String,ServerDataPacks.BundleInput>();
            for(Case c:CASES){
                var built=bundle(temp,c.label,"sample",c.meta,"plugin",true,true);
                var pinned=input("sample",built);inputs.put(c.label,pinned);
                reports.add(assertCase(world,pinned,c));
                // Independent native archive from the reference, when supplied.
                if(args.length>1){
                    Path nativeArchive=Path.of(args[1]).resolve(c.label+".calcite");
                    eq(assertCase(world,new ServerDataPacks.BundleInput("sample",nativeArchive,LegacyBundle.sha256(nativeArchive)),c),reports.getLast());
                }
            }
            if(args.length>0)eq(Files.readAllLines(Path.of(args[0])),reports);
            var lower=inputs.get("below");var higher=input("other",bundle(temp,"high","other",ABOVE,"higher",true,true));
            var lowOther=input("lowother",bundle(temp,"low-other","lowother",BELOW,"lower2",true,true));
            var multi=view(world,higher,lower,lowOther);
            eq(multi.enabled(),List.of("vanilla","plugin/sample","plugin/lowother","file/own","plugin/other"));
            eq(text(multi.resource("sample","recipe/item.json").orElseThrow()),"higher");
            eq(multi.tagFragments("item").stream().map(f->f.source()).toList(),List.of("plugin/sample","plugin/lowother","plugin/other"));
            var saved=new LevelData.DataPacks(List.of("file/own","vanilla","plugin/other","plugin/sample"),List.of("plugin/other"));
            var disabled=ServerDataPacks.inspectLocalBundles(world,Optional.of(saved),1,List.of(lower,higher));
            // Native starts with saved explicit selections (even if disabled also lists it); plugin placement
            // still follows vanilla regardless of saved input order.
            eq(disabled.enabled(),List.of("file/own","vanilla","plugin/sample","plugin/other"));
            var onlyVanilla=ServerDataPacks.inspectLocalBundles(world,Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of("plugin/sample"))),1,List.of(lower));
            eq(onlyVanilla.enabled(),List.of("vanilla","file/own"));
            var descriptors=List.of(new PackOrder.Found("vanilla",PackOrder.Source.BUILT_IN),
                    new PackOrder.Found("file/own",PackOrder.Source.WORLD),
                    new PackOrder.Found("plugin/sample",PackOrder.Source.PLUGIN,0,true),
                    new PackOrder.Found("plugin/other",PackOrder.Source.PLUGIN,0,false));
            eq(PackOrder.newPacks(List.of("file/own"),descriptors,List.of("vanilla")),List.of("plugin/sample","file/own","plugin/other"));
            eq(PackOrder.reselect(descriptors,List.of("plugin/other","plugin/sample","vanilla")).enabled(),List.of("plugin/other","plugin/sample","vanilla"));
            var noData=input("empty",bundle(temp,"empty","empty",BELOW,"ignored",true,false));
            eq(view(world,noData).bundleReceipts().getFirst().present(),false);
            check(view(world,noData).enabled().equals(List.of("vanilla","file/own")),"metadata without data has no plugin pack");
            refuse(world,new ServerDataPacks.BundleInput("sample",lower.archive(),"0".repeat(64)),"SHA-256");
            refuse(world,new ServerDataPacks.BundleInput("changed",lower.archive(),lower.sha256()),"matching literal id");
            refuse(world,input("wasm",bundle(temp,"wasm","wasm",BELOW,"value",false,true)),"requires a native artifact");
            if(Files.getFileStore(temp).supportsFileAttributeView("posix")){
                var link=temp.resolve("link.calcite");Files.createSymbolicLink(link,lower.archive());
                refuse(world,new ServerDataPacks.BundleInput("sample",link,lower.sha256()),"SHA-256");
            }
            eq(ServerMain.run(new String[]{"--inspect-plugin-datapacks",world.toString(),"sample="+lower.sha256()+"="+lower.archive()}),0);
            // Retained detached data is not another disk lookup or live plugin service.
            var immutable=view(world,higher);Files.write(higher.archive(),new byte[]{9},StandardOpenOption.TRUNCATE_EXISTING);
            eq(text(immutable.resource("sample","recipe/item.json").orElseThrow()),"higher");
            refuse(world,higher,"SHA-256");
            eq(ServerDataPacks.open(world,Optional.empty(),1).enabled(),List.of("vanilla","file/own"));
            eq(text(ServerDataPacks.open(world,Optional.empty(),1).resource("sample","recipe/item.json").orElseThrow()),"world");
            System.out.println("green: five native D2686 bundle hashes/order/winners, physical local/native artifacts, exact metadata+tags, source/identity/pin and no-code refusals, detached immutable owner; live world startup unchanged");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
