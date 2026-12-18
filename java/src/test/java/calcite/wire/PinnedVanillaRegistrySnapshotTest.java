package calcite.wire;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class PinnedVanillaRegistrySnapshotTest {
    private static final List<ConfigurationPackets.KnownPack> CORE=List.of(
            new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"));

    private static byte[] sample(int change) throws Exception {
        var w=new PacketWriter().i32(0x43524731).i32(change==1?778:779);
        w.raw(new PacketWriter().byteArray(ConfigurationPackets.writeKnownPacks(CLIENTBOUND,
                change==2?List.of():CORE),1024).toByteArray());
        var order=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER;
        w.i32(change==3?33:order.size());
        var value=new NbtCodec.CompoundTag(java.util.Map.of("one",new NbtCodec.IntTag(4)));
        for(int i=0;i<order.size();i++) {
            String name=order.get(change==4&&i==1?0:i);
            var a=List.of(new ConfigurationPackets.RegistryEntry("minecraft:test",change==5&&i==0?value:null));
            var b=List.of(new ConfigurationPackets.RegistryEntry(change==6&&i==0?"minecraft:wrong":"minecraft:test",
                    change==7&&i==0?null:value));
            if(change==8&&i==0) {
                a=List.of(a.get(0),a.get(0));
                b=List.of(b.get(0),b.get(0));
            }
            w.byteArray(ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(name,a)),8192);
            w.byteArray(ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(name,b)),8192);
        }
        var tag=new ConfigurationPackets.TagIds("minecraft:test",List.of(change==9?1:0));
        var group=new ConfigurationPackets.RegistryTags(order.getFirst(),change==10?List.of(tag,tag):List.of(tag));
        w.byteArray(ConfigurationPackets.writeTags(change==11?List.of(group,group):List.of(group)),8192);
        if(change==12) w.u8(0);
        return w.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        var synthetic=sample(0);
        var snapshot=PinnedVanillaRegistrySnapshot.decode(synthetic);
        check(snapshot.compactPackets().size()==34 && snapshot.fullPackets().size()==34,"both branches retain 34 registries");
        check(snapshot.networkId("minecraft:dimension_type","minecraft:test").orElseThrow()==0 &&
                snapshot.networkId("minecraft:dimension_type","minecraft:missing").isEmpty(),"network index");
        byte[] compact=snapshot.compactPackets().getFirst();
        compact[0]=0;
        check(snapshot.compactPackets().getFirst()[0]!=0,"caller cannot mutate the snapshot");
        for(int i=1;i<=12;i++) {
            byte[] bad=sample(i);
            rejects(()->PinnedVanillaRegistrySnapshot.decode(bad));
        }
        rejects(()->PinnedVanillaRegistrySnapshot.decode(Arrays.copyOf(synthetic,synthetic.length-1)));
        rejects(()->PinnedVanillaRegistrySnapshot.load(new ByteArrayInputStream(synthetic)));
        rejects(()->PinnedVanillaRegistrySnapshot.load(new ByteArrayInputStream(new byte[PinnedVanillaRegistrySnapshot.MAX_BYTES+1])));

        String supplied=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(supplied!=null) {
            var nativeSnapshot=PinnedVanillaRegistrySnapshot.load(Path.of(supplied));
            int count=0;
            for(String id:PinnedVanillaRegistrySnapshot.REGISTRY_ORDER) count+=nativeSnapshot.entryCount(id);
            check(nativeSnapshot.entryCount("minecraft:worldgen/biome")==68 &&
                    nativeSnapshot.entryCount("minecraft:dimension_type")==4 &&
                    nativeSnapshot.networkId("minecraft:dimension_type","minecraft:overworld").orElseThrow()==0,
                    "pinned vanilla order and real world dimension ID");
            LoginConfigurationTest.pinnedSnapshotLoopback(nativeSnapshot);
            System.out.println("Pinned vanilla registry export: 34 ordered registries, "+count+" entries, compact/full loopbacks");
        }
        System.out.println("PinnedVanillaRegistrySnapshotTest: native order, paired packet integrity, tag ID bounds and input SHA fail closed");
    }
    private static void check(boolean ok,String what) { if(!ok) throw new AssertionError(what); }
    @FunctionalInterface private interface Attempt { void run() throws Exception; }
    private static void rejects(Attempt a) throws Exception {
        try { a.run(); } catch(ProtocolException expected) { return; }
        throw new AssertionError("invalid snapshot accepted");
    }
}
