package calcite.world;

import calcite.plugin.TypedItemEntityRegistry;
import calcite.runtime.DeclaredEntityStorage;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeclaredEntityStorageTest {
    private static final String WISP="demo:wisp",ANCHOR="demo:anchor",TEMP="demo:transient";
    private static final ChunkPos AT=new ChunkPos(0,-1),NEIGHBOR=new ChunkPos(1,-1),BAD=new ChunkPos(2,-1);
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static StringTag text(String value){return new StringTag(value);}
    private static ListTag doubles(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag changed(CompoundTag root,String key,Tag value){
        var out=new LinkedHashMap<>(root.children());out.put(key,value);return tag(out);
    }
    private static CompoundTag entity(String name,int uuid,double x,double z){
        var out=new LinkedHashMap<String,Tag>();
        out.put("id",text(name));out.put("UUID",new IntArrayTag(new int[]{1,2,3,uuid}));
        out.put("Pos",doubles(x,64,z));return tag(out);
    }
    private static CompoundTag wisp(){
        // Native test.custom_entities fixture's body and two independent kept
        // keys; no riders in this explicit local owner profile.
        var out=new LinkedHashMap<>(entity(WISP,4,1.5,-2.5).children());
        out.put("Motion",doubles(11.0,-2.0,0.5));
        out.put("Rotation",new ListTag(5,List.of(new FloatTag(450f),new FloatTag(100f))));
        out.put("Silent",new ByteTag((byte)1));out.put("Glowing",new ByteTag((byte)0));
        out.put("Fire",new FloatTag(-1.25f));out.put("Air",new LongTag(303L));
        out.put("fall_distance",new FloatTag(4.5f));out.put("invulnerable_time",new IntTag(3));
        out.put("Tags",new ListTag(8,List.of(text("t"),text("t"))));
        out.put("data",text("{plugin:7}"));out.put("CustomName",tag(Map.of("text",text("wisp"))));
        out.put("later_key",tag(Map.of("a",new ByteTag((byte)1),"b",new IntArrayTag(new int[]{5,6}))));
        out.put("demo:charge",new IntTag(7));return tag(out);
    }
    private static TypedItemEntityRegistry registry(boolean reverse){
        var wisp=new TypedItemEntityRegistry.Named(WISP,tag(Map.of("width",new FloatTag(0f),
                "height",new FloatTag(0f),"eye_height",new FloatTag(0f),"tracking_range",new IntTag(0),
                "update_interval",new IntTag(1))));
        var anchor=new TypedItemEntityRegistry.Named(ANCHOR,tag(Map.of("no_gravity",new ByteTag((byte)1),
                "no_physics",new ByteTag((byte)1),"width",new FloatTag(1.25f))));
        var temp=new TypedItemEntityRegistry.Named(TEMP,tag(Map.of("saved",new ByteTag((byte)0))));
        return new TypedItemEntityRegistry(List.of(),reverse?List.of(anchor,wisp,temp):List.of(wisp,anchor,temp),
                GeneratedStateCodec.stock(),Map.of(),false);
    }
    private static void eq(Object got,Object expected){if(!Objects.equals(got,expected))throw new AssertionError(got+" != "+expected);}
    private static void bytes(byte[] got,byte[] expected){if(!Arrays.equals(got,expected))throw new AssertionError("entity bytes changed");}
    private static byte[] entityBytes(CompoundTag row)throws IOException{return NbtCodec.writeNamed(new Named("",row));}
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void reject(Checked body)throws Exception{
        try{body.run();throw new AssertionError("unsupported declared row accepted");}catch(ProtocolException expected){}
    }
    private static void refuse(Checked body)throws Exception{
        try{body.run();throw new AssertionError("unsupported sidecar write accepted");}catch(IOException expected){}
    }
    private static byte[] framed(Path path,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(path,at.regionX(),at.regionZ())){
            return region.readInlineRecord(at).orElseThrow();
        }
    }

    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("declared-entity-sidecar");
        try{
            var store=new ItemEntityAnvil(dir);var originalRegistry=registry(false);var named=store.declaredStorage(originalRegistry);
            for(int i=0;i<163;i++){
                eq(originalRegistry.entityId(originalRegistry.entityName(i)),i);
                eq(originalRegistry.entityName(i),TypedItemEntityRegistry.stockTemplate(i).name());
            }
            var source=wisp();
            var anchor=changed(entity(ANCHOR,5,5,-4),"NoGravity",new ByteTag((byte)0));
            var pig=changed(entity("minecraft:pig",6,8,-8),"opaque",new LongTag(73));
            var neighbor=entity("minecraft:cow",7,20,-8);
            var writes=new AtomicInteger();
            var root=EntityChunkData.writeCurrent(AT,List.of(source,pig,anchor));root=changed(root,"fixture",new LongTag(31));
            // Existing physical region file, then the actual sidecar owner.
            try(var region=AnvilRegionFile.open(dir,AT.regionX(),AT.regionZ(),true)){
                region.write(AT,entityBytes(root),AnvilCompression.DEFLATE,17);
            }
            store.write(Map.of(NEIGHBOR,store.read(NEIGHBOR)),Map.of(NEIGHBOR,List.of(neighbor)),19,writes::incrementAndGet);
            byte[] before=framed(dir,AT),untouched=framed(dir,NEIGHBOR);
            var captured=named.capture(AT);var rows=captured.entities();eq(rows.size(),3);
            var a=rows.get(0);eq(a.name(),WISP);eq(a.type(),originalRegistry.entityId(WISP));
            eq(a.uuid(),new UUID(4294967298L,12884901892L));
            eq(a.declaration().orElseThrow().width(),0.0f);eq(a.declaration().orElseThrow().height(),0.0f);
            eq(new ArrayList<>(a.kept().keySet()),List.of("later_key","demo:charge"));
            eq(a.kept().get("later_key"),source.children().get("later_key"));
            var expected=new HashMap<String,Tag>();
            expected.put("id",text(WISP));expected.put("Pos",doubles(1.5,64,-2.5));expected.put("Motion",doubles(0,-2,0.5));
            expected.put("Rotation",new ListTag(5,List.of(new FloatTag(90),new FloatTag(90))));
            expected.put("fall_distance",new DoubleTag(4.5));expected.put("Fire",new ShortTag((short)-2));
            expected.put("Air",new ShortTag((short)303));expected.put("OnGround",new ByteTag((byte)0));
            expected.put("Invulnerable",new ByteTag((byte)0));expected.put("PortalCooldown",new IntTag(0));
            expected.put("invulnerable_time",new IntTag(3));expected.put("UUID",new IntArrayTag(new int[]{1,2,3,4}));
            expected.put("CustomName",text("wisp"));expected.put("Silent",new ByteTag((byte)1));
            expected.put("Tags",new ListTag(8,List.of(text("t"))));expected.put("data",tag(Map.of("plugin",new IntTag(7))));
            expected.putAll(a.kept());
            eq(a.saved(),tag(expected));
            bytes(entityBytes(a.saved()),entityBytes(named.read(a.saved()).saved()));
            var b=rows.get(1);eq(b.declaration(),Optional.empty());bytes(entityBytes(b.saved()),entityBytes(pig));
            var c=rows.get(2);eq(c.declaration().orElseThrow().width(),1.25f);
            eq(c.saved().children().get("NoGravity"),new ByteTag((byte)1));
            eq(c.saved().children().get("Air"),new ShortTag((short)300));
            eq(c.saved().children().containsKey("NoPhysics"),false);
            bytes(before,framed(dir,AT)); // decode is read-only.
            var otherHolder=store.declaredStorage(originalRegistry);
            reject(()->otherHolder.write(captured,rows,21,writes::incrementAndGet));
            reject(()->named.write(captured,List.of(a,a,b),21,writes::incrementAndGet));
            reject(()->named.write(captured,List.of(a,otherHolder.read(pig)),21,writes::incrementAndGet));
            reject(()->named.write(captured,List.of(named.read(neighbor),a),21,writes::incrementAndGet));
            eq(writes.get(),1);bytes(before,framed(dir,AT));

            var saved=named.write(captured,rows,23,writes::incrementAndGet);
            eq(writes.get(),2);eq(saved.position(),AT);
            var persisted=store.read(AT);eq(persisted.root().children().get("fixture"),new LongTag(31));
            eq(persisted.entities(),rows.stream().map(DeclaredEntityStorage.NamedEntity::saved).toList());
            bytes(entityBytes(persisted.entities().get(1)),entityBytes(pig));bytes(untouched,framed(dir,NEIGHBOR));
            var reopenedStore=new ItemEntityAnvil(dir);var reordered=registry(true);var rebound=reopenedStore.declaredStorage(reordered);
            var reopened=rebound.capture(AT);var reboundWisp=reopened.entities().getFirst();
            eq(reboundWisp.uuid(),a.uuid());eq(reboundWisp.name(),WISP);eq(reboundWisp.type(),reordered.entityId(WISP));
            if(reboundWisp.type()==a.type())throw new AssertionError("local ID did not change");
            for(int i=0;i<rows.size();i++)bytes(entityBytes(reopened.entities().get(i).saved()),entityBytes(rows.get(i).saved()));
            reject(()->rebound.write(reopened,rows,24,writes::incrementAndGet));
            refuse(()->named.write(captured,rows,24,writes::incrementAndGet));
            eq(writes.get(),2);bytes(untouched,framed(dir,NEIGHBOR));

            // Flags belong to the body, not to the kept bag. Re-read a changed
            // ordinary saved value and observe the change, with no duplicate.
            var quiet=named.read(changed(changed(a.saved(),"Silent",new ByteTag((byte)0)),"Glowing",new ByteTag((byte)1)));
            eq(quiet.saved().children().containsKey("Silent"),false);eq(quiet.saved().children().get("Glowing"),new ByteTag((byte)1));
            eq(quiet.kept().containsKey("Silent"),false);eq(quiet.kept().containsKey("Glowing"),false);
            reject(()->named.read(changed(source,"UUID",new IntArrayTag(new int[]{1,2}))));
            reject(()->named.read(changed(source,"Pos",doubles(Double.NaN,0,0))));
            reject(()->named.read(changed(source,"Rotation",new ListTag(5,List.of(new FloatTag(Float.NaN),new FloatTag(0))))));
            reject(()->named.read(changed(source,"Team",text("red"))));
            reject(()->named.read(changed(source,"Passengers",new ListTag(10,List.of(pig)))));
            reject(()->named.read(changed(pig,"Passengers",new ListTag(10,List.of(source)))));
            reject(()->named.read(changed(source,"data",text("{invalid"))));
            reject(()->named.read(entity(TEMP,99,2,-2)));
            reject(()->named.read(entity("demo:unknown",98,2,-2)));
            // An unknown/unsaved entity in a physical sidecar is not deleted,
            // replaced or admitted by the typed holder.
            var unknown=entity("demo:unknown",98,34,-2);
            store.write(Map.of(BAD,store.read(BAD)),Map.of(BAD,List.of(unknown)),25,writes::incrementAndGet);
            byte[] badBytes=framed(dir,BAD);
            reject(()->named.capture(BAD));bytes(badBytes,framed(dir,BAD));
            eq(store.read(BAD).entities(),List.of(unknown));eq(writes.get(),3);
        }finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
        System.out.println("declared entity sidecar: 163 stock types, physical mixed UUID/type records, kept common-body fields and exact reopen/rebind, foreign/stale/unknown/rider refusals");
    }
}
