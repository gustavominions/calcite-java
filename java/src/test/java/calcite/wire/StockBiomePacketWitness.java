package calcite.wire;

/** Test-only read of the same full or compact configuration packet chosen by the server. */
public final class StockBiomePacketWitness {
    private StockBiomePacketWitness(){}
    public static byte[] packet(PinnedVanillaRegistrySnapshot owner,boolean full,int slot){
        return (full?owner.fullPackets():owner.compactPackets()).get(slot).clone();
    }
}
