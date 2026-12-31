package calcite.world;

import java.util.Objects;

/** One native-shaped stock provider catalog per detached generation
 * context, shared by named and inline placed feature readers. No global
 * provider lookup or sharing across selected/custom feature owners. */
final class StockFeatureCatalog {
    private final FeatureFacts facts;
    private final CarverProviders.Bounds bounds;
    private final FeaturePredicates predicates;
    private final FeatureProviders providers;
    StockFeatureCatalog(FeatureFacts facts,CarverProviders.Bounds bounds){
        this.facts=Objects.requireNonNull(facts);this.bounds=Objects.requireNonNull(bounds);
        predicates=new FeaturePredicates(facts,bounds);
        providers=new FeatureProviders(facts,predicates,true);
    }
    boolean matches(FeatureFacts facts,CarverProviders.Bounds bounds){return this.facts==facts&&this.bounds.equals(bounds);}
    FeatureFacts facts(){return facts;}
    CarverProviders.Bounds bounds(){return bounds;}
    FeaturePredicates predicates(){return predicates;}
    FeatureProviders providers(){return providers;}
}
