package calcite.world;

/** Native Facts.extra_facts/fluid_bits for the passive predicates of a fresh,
 * explicitly bound detached feature owner. A short per declared state contains
 * legacy solidity, replaceability, six full-support faces, and one fluid byte.
 * The stock facts paths remain separate; no active custom block behavior. */
final class DeclaredFeatureStateFacts {
    private final FeatureFacts stock;
    private final int base;
    private final short[] extra;

    DeclaredFeatureStateFacts(GeneratedBlockDeclarations.Bound bound,FeatureFacts stock) {
        this.stock=stock;
        base=ChunkProperties.vanilla26_4_1().stateCount();
        var overrides=bound.predicateOverrides();
        if(overrides.size()!=bound.templates().size()) {
            extra=null; // A legacy manually assembled Bound is not a predicate receipt.
            return;
        }
        extra=new short[overrides.size()];
        for(int i=0;i<extra.length;i++) {
            int template=bound.template(base+i);
            var row=overrides.get(i);
            var shape=bound.registry().shapeOverride(base+i);
            if(shape==null)throw new IllegalArgumentException("declared predicate lacks bound shape facts");
            // Shape-derived legacy solidity differs from heightmap blocksMotion.
            Boolean solid=shape.legacySolid();
            boolean legacy=solid==null?stock.solid(template):solid;
            boolean replaceable=row.replaceable()==null?stock.replaceable(template):row.replaceable();
            int bits=(legacy?1:0)|(replaceable?2:0);
            for(int d=0;d<6;d++) {
                boolean sturdy=shape.sturdy()!=null?shape.sturdy().full(d):stock.sturdy(template,d);
                if(sturdy)bits|=1<<(2+d);
            }
            int fluid=row.fluidBits()==null?stock.packedFluid(template):row.fluidBits();
            extra[i]=(short)(bits|(fluid<<8));
        }
    }
    private int row(int state) {
        if(extra==null)throw new UnsupportedOperationException("declared feature lacks bound predicate facts");
        return extra[state-base]&65535;
    }
    boolean solid(int s){return s<base?stock.solid(s):(row(s)&1)!=0;}
    boolean replaceable(int s){return s<base?stock.replaceable(s):(row(s)&2)!=0;}
    boolean sturdy(int s,int face){return s<base?stock.sturdy(s,face):(row(s)&(1<<(face+2)))!=0;}
    int packedFluid(int s){return s<base?stock.packedFluid(s):row(s)>>>8;}
}
