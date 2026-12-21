package calcite.world;

/** Exhaustively checks primitive block and property lookups against the old decoder. */
public final class FeatureFactsLookupTest {
    private static int original(VanillaWorldRegistries.Block b,int state,String key,String value) {
        int[] indices=b.indices(state-b.first());
        int offset=0;
        boolean present=false;
        for(int i=0;i<b.props().length;i++) {
            var property=b.props()[i];
            int choice=indices[i];
            if(property.name().equals(key)) {
                choice=property.index(value);
                present=true;
                if(choice<0)return -1;
            }
            offset=offset*property.options().length+choice;
        }
        return present?b.first()+offset:-1;
    }

    public static void main(String[] args) {
        var registry=VanillaWorldRegistries.v26_4_1();
        for(int state=0;state<37840;state++) {
            var block=registry.blockAt(state);
            int id=FeatureFacts.blockId(state);
            if(registry.definitionAt(id)!=block) throw new AssertionError("block "+state);
            if(FeatureFacts.property(state,"missing","missing")!=-1)throw new AssertionError();
            for(var prop:block.props()) {
                for(String value:prop.options())
                    if(FeatureFacts.property(state,prop.name(),value)!=original(block,state,prop.name(),value))
                        throw new AssertionError("property "+state+" "+prop.name()+" "+value);
                if(FeatureFacts.property(state,prop.name(),"missing")!=original(block,state,prop.name(),"missing"))
                    throw new AssertionError("invalid property "+state);
            }
        }
        System.out.println("All 37,840 block states and property choices match");
    }
}
