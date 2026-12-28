package calcite.plugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;

/** Actual local PluginHost record owner, including physical interrupted deletion cuts. */
public final class PluginRecordTombstoneTest {
    private static final PluginDataKey SAVED=PluginDataKey.global(PluginDataKey.Lifetime.SAVED,"owned");
    private static final PluginDataKey SESSION=PluginDataKey.global(PluginDataKey.Lifetime.SESSION,"temporary");
    private static final String LIVE="records-v1.bin",DELETE=LIVE+".delete",GONE=LIVE+".gone";
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("plugin-tombstone");
        try{
            Path owner=root.resolve("ridge"),sibling=root.resolve("other");
            var unrelated=new PluginDataStore(sibling);put(unrelated,"preserved");byte[] other=Files.readAllBytes(sibling.resolve(LIVE));
            var actual=new PluginDataStore(owner);put(actual,"first");
            Path file=owner.resolve(LIVE);byte[] old=Files.readAllBytes(file);
            Files.writeString(owner.resolve("unrelated.dat"),"untouched");
            actual.apply(Map.of(SAVED,Optional.empty(),SESSION,Optional.of(new byte[]{7})));
            actual.flush();
            check(actual.get(SESSION).isPresent()&&!Files.exists(file),"last saved removal was not durable");
            check(new PluginDataStore(owner,true).get(SAVED).isEmpty(),"removed record came back");
            check(Files.readString(owner.resolve("unrelated.dat")).equals("untouched")
                    &&Arrays.equals(other,Files.readAllBytes(sibling.resolve(LIVE))),"independent data changed");

            // The three real disk images possible after a cut: intent before
            // rename, after rename, after deletion of the old aside.
            for(int cut=0;cut<3;cut++){
                var path=root.resolve("cut"+cut);Files.createDirectory(path);
                Files.write(path.resolve(DELETE),marker(old));
                if(cut==0)Files.write(path.resolve(LIVE),old);
                if(cut==1)Files.write(path.resolve(GONE),old);
                var recovered=new PluginDataStore(path,true);
                try(var files=Files.list(path)){check(recovered.get(SAVED).isEmpty()&&files.findAny().isEmpty(),"interrupted deletion was not recovered");}
                put(recovered,"new");
                check(Arrays.equals(new PluginDataStore(path,true).get(SAVED).orElseThrow(),bytes("new")),"fresh checkpoint after deletion lost");
            }

            Path stale=root.resolve("stale");var newer=new PluginDataStore(stale);put(newer,"newer");
            var fresh=Files.readAllBytes(stale.resolve(LIVE));Files.write(stale.resolve(DELETE),marker(old));
            refused(()->new PluginDataStore(stale,true));
            check(Arrays.equals(fresh,Files.readAllBytes(stale.resolve(LIVE)))&&Files.exists(stale.resolve(DELETE)),"stale intent erased newer data");
            Path changed=root.resolve("changed");var live=new PluginDataStore(changed);put(live,"known");
            Files.write(changed.resolve(LIVE),fresh);
            live.apply(Map.of(SAVED,Optional.empty()));refused(live::flush);
            check(Arrays.equals(fresh,Files.readAllBytes(changed.resolve(LIVE)))&&!Files.exists(changed.resolve(DELETE)),"changed image erased");

            Path foreign=root.resolve("foreign");Files.createDirectory(foreign);
            Files.writeString(foreign.resolve(GONE),"unowned");refused(()->new PluginDataStore(foreign,true));
            check(Files.readString(foreign.resolve(GONE)).equals("unowned"),"unowned aside erased");
            System.out.println("ok");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static byte[] bytes(String value){return value.getBytes(java.nio.charset.StandardCharsets.UTF_8);}
    private static byte[] marker(byte[] body)throws Exception{
        return bytes("calcite plugin records deletion v1\nsha256="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body))+"\n");
    }
    private static void put(PluginDataStore store,String value)throws IOException{
        store.apply(Map.of(SAVED,Optional.of(bytes(value))));store.flush();
    }
    @FunctionalInterface private interface Call {void run()throws Exception;}
    private static void refused(Call call)throws Exception{try{call.run();throw new AssertionError("expected refusal");}catch(IOException expected){}}
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
}
