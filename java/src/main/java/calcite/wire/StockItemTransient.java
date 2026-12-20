package calcite.wire;

/** Passive values on the detached wire only: not persisted, interpreted or acted on. */
public sealed interface StockItemTransient extends ScalarItemStacks.Value {
    int wireValue();

    enum MapStep implements StockItemTransient {
        LOCK, SCALE;

        public int wireValue() { return ordinal(); }

        static MapStep read(PacketReader r) throws ProtocolException {
            return StockItemWireDiagnostic.varInt(r) == 1 ? SCALE : LOCK;
        }
    }

    record TradeCost(int wireValue) implements StockItemTransient {}
}
