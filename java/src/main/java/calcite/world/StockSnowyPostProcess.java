package calcite.world;

/** Stock SnowyBlock only changes its snowy property for the neighbor above. */
final class StockSnowyPostProcess {
    private StockSnowyPostProcess() {}

    static boolean supports(FeatureFacts facts, int state) {
        return facts.shape(state).equals("SnowyBlock") && facts.fluid(state) == 0;
    }

    static int after(FeatureFacts facts, int state, int above) {
        if (!supports(facts, state)) return -1;
        boolean snowy = facts.resolve("block", "#minecraft:snow").contains(FeatureFacts.block(above));
        return FeatureFacts.property(state, "snowy", Boolean.toString(snowy));
    }
}
