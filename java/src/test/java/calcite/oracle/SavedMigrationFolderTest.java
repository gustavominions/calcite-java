package calcite.oracle;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public final class SavedMigrationFolderTest {
    public static void main(String[] args) throws Exception {
        var old=new CompoundTag(Map.of("Forced",new LongArrayTag(new long[]{-1,4L<<32|8L})));
        var loaded=load("minecraft:chunk_tickets",4189,old);
        assert loaded.readInt()==0 && loaded.readUnsignedByte()==1;
        var body=(CompoundTag)NbtCodec.readNetwork(loaded.readNBytes(loaded.readInt()));
        assert !body.children().containsKey("Forced");
        var tickets=(ListTag)body.children().get("tickets");
        assert tickets.elements().size()==2;
        var second=(CompoundTag)tickets.elements().get(1);
        assert second.children().get("chunk_pos").equals(new IntArrayTag(new int[]{8,4}));
        assert second.children().get("level").equals(new IntTag(31));
        assert loaded.read()==-1;

        var noUuid=new CompoundTag(Map.of("UUIDMost",new LongTag(1),"UUIDLeast",new LongTag(0)));
        var oldRaid=new CompoundTag(Map.of("Raids",new ListTag(10,List.of(new CompoundTag(Map.of(
                "Id",new IntTag(2),"HeroesOfTheVillage",new ListTag(10,List.of(noUuid))))))));
        var raid=load("minecraft:raids",2513,oldRaid);
        assert raid.readInt()==1 && raid.readUnsignedByte()==1;
        assert new String(raid.readNBytes(raid.readInt()),StandardCharsets.UTF_8)
                .equals("HeroesOfTheVillage contained invalid UUIDs.");
        assert raid.readUnsignedByte()==1;
        var migrated=(CompoundTag)NbtCodec.readNetwork(raid.readNBytes(raid.readInt()));
        var raider=(CompoundTag)((ListTag)migrated.children().get("raids")).elements().getFirst();
        assert raider.children().get("id").equals(new IntTag(2));
        assert ((ListTag)raider.children().get("heroes_of_the_village")).elements().getFirst().equals(noUuid);
        assert raid.read()==-1;

        var elsewhere=load("example:chunk_tickets",4189,old);
        assert elsewhere.readInt()==0 && elsewhere.readUnsignedByte()==1;
        assert NbtCodec.readNetwork(elsewhere.readNBytes(elsewhere.readInt())).equals(old);
        assert elsewhere.read()==-1;
    }

    private static DataInputStream load(String id,int version,CompoundTag data) throws Exception {
        byte[] fixture=NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(version),"data",data))));
        var operations=List.of(List.of("put","data/"+id.replace(':','/')+".dat",0L),
                List.of("open"),List.of("saved_load","",id));
        byte[] output=WorldFolderOracle.run(Map.of("ops",operations),List.of(fixture));
        var in=new DataInputStream(new ByteArrayInputStream(output));
        assert in.readInt()==0;
        assert in.readInt()==0 && in.readBoolean();
        return in;
    }
}
