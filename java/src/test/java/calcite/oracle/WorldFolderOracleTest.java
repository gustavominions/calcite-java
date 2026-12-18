package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

public final class WorldFolderOracleTest {
    public static void main(String[] args) throws Exception {
        var open=List.of("open");
        var close=List.of("close");
        var level=new CompoundTag(Map.of("version",new IntTag(19133),"DataVersion",new IntTag(5141),"typed",new StringTag("fixture")));
        byte[] gz=gzip(new CompoundTag(Map.of("Data",level)));
        var data=run(List.of(List.of("put","level.dat_old",0L),open,List.of("has"),List.of("load"),List.of("check"),close),
                List.of(gz));
        assert data.readInt()==0;
        assert data.readInt()==0 && data.readBoolean();
        assert data.readInt()==0 && data.readBoolean();
        assert data.readInt()==2;
        assert data.readByte()==1 && text(data).equals("Failed to load world data from world/level.dat");
        assert data.readByte()==0 && text(data).equals("Attempting to use fallback world/level.dat_old");
        assert data.readBoolean();
        assert NbtCodec.readNamed(bytes(data),NbtCodec.DEFAULT_LIMITS).tag().equals(level);
        assert data.readInt()==0 && data.readByte()==3 && data.readInt()==5141;
        assert data.readInt()==0 && data.readInt()==2;
        assert text(data).equals("level.dat") && data.readByte()==2;
        assert NbtCodec.readNamed(bytes(data),NbtCodec.DEFAULT_LIMITS).tag().equals(new CompoundTag(Map.of("Data",level)));
        assert text(data).equals("session.lock") && data.readByte()==0 && text(data).equals("☃");
        assert data.read()==-1;

        var forbidden=run(List.of(List.of("link","nested/reference","<folder>external-placeholder"),open),List.of());
        assert forbidden.readInt()==0 && forbidden.readInt()==0 && !forbidden.readBoolean();
        assert text(forbidden).endsWith("world/nested/reference->external-placeholder");
        var allowed=run(List.of(List.of("dir","real"),List.of("put","real/file",0L),
                List.of("link","alias","<folder>world/real/file"),List.of("allow",1L),open,close),
                List.of(raw("controlled fixture bytes"),raw("[prefix]<folder>world/real/")));
        for(int i=0;i<4;i++) assert allowed.readInt()==0;
        assert allowed.readInt()==0 && allowed.readBoolean();
        assert allowed.readInt()==0 && allowed.readInt()==4;
        assert text(allowed).equals("alias") && allowed.readByte()==0 && text(allowed).equals("controlled fixture bytes");

        var saved=run(List.of(open,List.of("saved_save","minecraft:the_end","qa:example",0L),
                        List.of("saved_load","minecraft:the_end","qa:example"),close),
                List.of(NbtCodec.writeNetwork(new IntTag(71))));
        assert saved.readInt()==0 && saved.readBoolean();
        assert saved.readInt()==0 && saved.readByte()==0;
        assert saved.readInt()==0 && saved.readByte()==1;
        assert bytes(saved).length==5;

        var migration=WorldFolderPlayers.upgrade(new CompoundTag(Map.of("DataVersion",new IntTag(4313),
                "SpawnX",new IntTag(-9),"SpawnY",new IntTag(73),"SpawnZ",new IntTag(14),"SpawnForced",new ByteTag((byte)1))));
        var respawn=(CompoundTag)migration.data().children().get("respawn");
        assert respawn.children().get("pos").equals(new IntArrayTag(new int[]{-9,73,14}));
        assert respawn.children().get("dimension").equals(new StringTag("minecraft:overworld"));
        assert respawn.children().get("forced").equals(new ByteTag((byte)1));
        assert migration.thrown()==null;

        var progress=WorldFolderProgress.decode(raw("{\"a\":1,\"z\":null,\"a\":2,\"DataVersion\":1e10000}"));
        assert WorldFolderProgress.version(progress)==null;
        assert WorldFolderProgress.encode(progress,false).equals("{\"a\":2,\"z\":null,\"DataVersion\":1e10000}");
        assert !WorldFolderProgress.encode(progress,true).contains("\"z\"");

        try {
            run(List.of(List.of("put","../untrusted",0L)),List.of(raw("inert")));
            throw new AssertionError("accepted path outside the virtual world's folder");
        } catch(IllegalArgumentException expected) {
            assert expected.getMessage().contains("isn't in the world's folder");
        }
        try {
            WorldFolderPlayers.upgrade(new CompoundTag(Map.of("DataVersion",new IntTag(100),
                    "Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("flint_and_steel"),"Count",new ByteTag((byte)1))))))));
            throw new AssertionError("claimed an unported legacy item variant");
        } catch(UnsupportedOperationException expected) {
            assert expected.getMessage().contains("legacy item");
        }
    }

    private static DataInputStream run(List<?> ops,List<byte[]> blobs) throws Exception {
        return new DataInputStream(new ByteArrayInputStream(WorldFolderOracle.run(Map.of("ops",ops),blobs)));
    }
    private static String text(DataInputStream in) throws Exception { return new String(bytes(in),StandardCharsets.UTF_8); }
    private static byte[] bytes(DataInputStream in) throws Exception { return in.readNBytes(in.readInt()); }
    private static byte[] raw(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static byte[] gzip(CompoundTag root) throws Exception {
        var out=new ByteArrayOutputStream();
        try(var zipped=new GZIPOutputStream(out)) { zipped.write(NbtCodec.writeNamed(new Named("",root))); }
        return out.toByteArray();
    }
}
